package dev.lavalink.nhaccuatui;

import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.DelegatedAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.InternalAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public class NhacCuaTuiAudioTrack extends DelegatedAudioTrack {
    private static final Logger log = LoggerFactory.getLogger(NhacCuaTuiAudioTrack.class);
    private static final Pattern VERSION_MARKER_PATTERN = Pattern.compile(
            "\\b(?:remix|lofi|lo-fi|cover|speed\\s*up|sped\\s*up|nightcore|mashup|karaoke|instrumental|beat|acoustic|live|slowed|reverb)\\b",
            Pattern.CASE_INSENSITIVE
    );
    private final NhacCuaTuiAudioSourceManager sourceManager;

    public NhacCuaTuiAudioTrack(AudioTrackInfo trackInfo, NhacCuaTuiAudioSourceManager sourceManager) {
        super(trackInfo);
        this.sourceManager = sourceManager;
    }

    @Override
    protected AudioTrack makeShallowClone() {
        return new NhacCuaTuiAudioTrack(trackInfo, sourceManager);
    }

    @Override
    public AudioSourceManager getSourceManager() {
        return sourceManager;
    }

    @Override
    public void process(LocalAudioTrackExecutor localExecutor) throws Exception {
        AudioPlayerManager manager = sourceManager.getAudioPlayerManager();
        List<String> streamUrls = sourceManager.fetchFreshStreamUrls(trackInfo.identifier);

        boolean hasFlac = hasFlacUrl(streamUrls);
        boolean triedDirect = false;
        if (hasFlac) {
            triedDirect = true;
            if (tryPlayDirect(streamUrls, localExecutor)) {
                return;
            }
        }

        // If NCT only gave MP3 (or failed) while preferFlac is on, check Deezer FLAC first when matched strictly.
        if (sourceManager.isPreferFlac() && !hasFlac && manager != null) {
            InternalAudioTrack losslessMirror = resolveMirror(manager, true, 6);
            if (losslessMirror != null) {
                log.debug("Upgraded NhacCuaTui MP3 track '{}' to lossless mirror '{}'",
                        trackInfo.title, safeSourceName(losslessMirror));
                processDelegate(losslessMirror, localExecutor);
                return;
            }
        }

        if (!triedDirect && tryPlayDirect(streamUrls, localExecutor)) {
            return;
        }

        // Edge URL may have been cached; purge and re-scrape once if playback failed.
        sourceManager.invalidateStreamCache(trackInfo.identifier);
        List<String> refreshed = sourceManager.getStreamUrls(trackInfo.identifier, true);
        if (!refreshed.equals(streamUrls) && tryPlayDirect(refreshed, localExecutor)) {
            return;
        }

        if (manager != null) {
            InternalAudioTrack mirror = resolveMirror(manager, false, 10);
            if (mirror != null) {
                log.debug("Playing NhacCuaTui track '{}' via mirror '{}'",
                        trackInfo.title, safeSourceName(mirror));
                processDelegate(mirror, localExecutor);
                return;
            }
        }

        throw new FriendlyException(
                "NhacCuaTui track unavailable (VIP or blocked) and no mirror found: " + trackInfo.title,
                FriendlyException.Severity.COMMON,
                null
        );
    }

    private static boolean hasFlacUrl(List<String> urls) {
        if (urls == null) return false;
        for (String u : urls) {
            if (u != null && u.toLowerCase(Locale.ROOT).contains(".flac")) {
                return true;
            }
        }
        return false;
    }

    private boolean tryPlayDirect(List<String> streamUrls, LocalAudioTrackExecutor localExecutor) {
        for (String url : streamUrls) {
            try {
                AudioItem direct = sourceManager.getHttpAudioSourceManager().loadItem(
                        null,
                        new AudioReference(url, trackInfo.title)
                );
                if (direct instanceof InternalAudioTrack) {
                    log.debug("Streaming NhacCuaTui direct audio for '{}' ({})", trackInfo.title, trackInfo.identifier);
                    processDelegate((InternalAudioTrack) direct, localExecutor);
                    return true;
                }
            } catch (Exception err) {
                log.debug("Direct NCT stream '{}' failed for '{}': {}", url, trackInfo.title, err.getMessage());
            }
        }
        return false;
    }

    private InternalAudioTrack resolveMirror(AudioPlayerManager manager, boolean losslessOnly, int timeoutSec) {
        String title = trackInfo.title != null ? trackInfo.title.trim() : "";
        String author = trackInfo.author != null ? trackInfo.author.trim() : "";
        String query = (title + " " + author).trim();
        InternalAudioTrack unverifiedFallback = null;
        for (String template : sourceManager.getProviders()) {
            if (template == null || template.trim().isEmpty()) continue;
            String expanded = template
                    .replace("%QUERY%", query)
                    .replace("%TITLE%", title)
                    .replace("%AUTHOR%", author)
                    .trim();
            if (expanded.isEmpty()) continue;
            String lower = expanded.toLowerCase(Locale.ROOT);
            if (lower.startsWith("nct") || lower.contains("nhaccuatui.com")) continue;
            if (losslessOnly && !isLosslessProvider(lower)) continue;

            AudioTrack candidate = loadMirrorCandidate(manager, expanded, timeoutSec, false);
            if (candidate instanceof InternalAudioTrack) {
                if (isConfidentMatch(candidate)) {
                    return (InternalAudioTrack) candidate;
                }
                if (!losslessOnly && unverifiedFallback == null) {
                    unverifiedFallback = (InternalAudioTrack) candidate;
                }
            }
        }
        return losslessOnly ? null : unverifiedFallback;
    }

    private static boolean isLosslessProvider(String lowerIdentifier) {
        return lowerIdentifier.startsWith("dzsearch:")
                || lowerIdentifier.startsWith("dzisrc:")
                || lowerIdentifier.startsWith("tdsearch:")
                || lowerIdentifier.startsWith("tidal:");
    }

    private AudioTrack loadMirrorCandidate(AudioPlayerManager manager, String identifier, int timeoutSec, boolean strictMatch) {
        CompletableFuture<AudioItem> cf = new CompletableFuture<>();
        manager.loadItem(identifier, new AudioLoadResultHandler() {
            @Override public void trackLoaded(AudioTrack track) { cf.complete(track); }
            @Override public void playlistLoaded(AudioPlaylist playlist) {
                if (playlist == null) { cf.complete(null); return; }
                if (playlist.getSelectedTrack() != null) { cf.complete(playlist.getSelectedTrack()); return; }
                List<AudioTrack> tracks = playlist.getTracks();
                cf.complete((tracks == null || tracks.isEmpty()) ? null : pickBestTrack(tracks, strictMatch));
            }
            @Override public void noMatches() { cf.complete(null); }
            @Override public void loadFailed(FriendlyException exception) { cf.complete(null); }
        });
        try {
            AudioItem item = cf.get(timeoutSec, TimeUnit.SECONDS);
            if (item instanceof AudioTrack candidate) {
                if (strictMatch && !isConfidentMatch(candidate)) {
                    return null;
                }
                return candidate;
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private AudioTrack pickBestTrack(List<AudioTrack> candidates, boolean strictMatch) {
        long targetMs = trackInfo.length;
        AudioTrack bestStrict = null;
        long bestStrictDiff = Long.MAX_VALUE;
        AudioTrack bestLoose = null;
        long bestLooseDiff = Long.MAX_VALUE;
        int limit = Math.min(candidates.size(), 5);
        for (int i = 0; i < limit; i++) {
            AudioTrack c = candidates.get(i);
            if (c == null || c.getInfo() == null) continue;
            long diff = (targetMs > 0 && c.getInfo().length > 0)
                    ? Math.abs(c.getInfo().length - targetMs)
                    : Long.MAX_VALUE - 1;
            if (isConfidentMatch(c)) {
                if (bestStrict == null || diff < bestStrictDiff) {
                    bestStrictDiff = diff;
                    bestStrict = c;
                }
            } else if (!strictMatch) {
                if (bestLoose == null || diff < bestLooseDiff) {
                    bestLooseDiff = diff;
                    bestLoose = c;
                }
            }
        }
        return bestStrict != null ? bestStrict : (strictMatch ? null : (bestLoose != null ? bestLoose : candidates.get(0)));
    }

    private boolean isConfidentMatch(AudioTrack candidate) {
        AudioTrackInfo ci = candidate.getInfo();
        if (ci == null) return false;
        if (trackInfo.length > 0 && ci.length > 0 && Math.abs(ci.length - trackInfo.length) > 15_000L) {
            return false;
        }
        String wantNorm = normalizeText(trackInfo.title);
        String gotNorm = normalizeText(ci.title);
        if (wantNorm.isEmpty() || gotNorm.isEmpty()) return false;
        if (VERSION_MARKER_PATTERN.matcher(wantNorm).find() != VERSION_MARKER_PATTERN.matcher(gotNorm).find()) {
            return false;
        }
        if (gotNorm.contains(wantNorm) || wantNorm.contains(gotNorm)) {
            return true;
        }
        String[] wantTokens = wantNorm.split("\\s+");
        int matched = 0;
        for (String tok : wantTokens) {
            if (tok.length() >= 2 && gotNorm.contains(tok)) {
                matched++;
            }
        }
        return wantTokens.length > 0 && (matched * 2 >= wantTokens.length);
    }

    private static String normalizeText(String raw) {
        if (raw == null) return "";
        String nfd = Normalizer.normalize(raw, Normalizer.Form.NFD);
        return nfd.replaceAll("\\p{M}+", "")
                .replace('\u0111', 'd').replace('\u0110', 'd')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static String safeSourceName(InternalAudioTrack track) {
        if (track == null || track.getSourceManager() == null) {
            return "unknown";
        }
        return track.getSourceManager().getSourceName();
    }
}
