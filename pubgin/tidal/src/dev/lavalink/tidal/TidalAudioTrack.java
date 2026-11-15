package dev.lavalink.tidal;

import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.DelegatedAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.InternalAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class TidalAudioTrack extends DelegatedAudioTrack {
    private static final Logger log = LoggerFactory.getLogger(TidalAudioTrack.class);

    private final TidalAudioSourceManager sourceManager;
    private final String albumName;
    private final String albumUrl;
    private final String artistUrl;

    public TidalAudioTrack(AudioTrackInfo trackInfo, TidalAudioSourceManager sourceManager) {
        this(trackInfo, "", "", "", sourceManager);
    }

    public TidalAudioTrack(
            AudioTrackInfo trackInfo,
            String albumName,
            String albumUrl,
            String artistUrl,
            TidalAudioSourceManager sourceManager
    ) {
        super(trackInfo);
        this.albumName = albumName != null ? albumName : "";
        this.albumUrl = albumUrl != null ? albumUrl : "";
        this.artistUrl = artistUrl != null ? artistUrl : "";
        this.sourceManager = sourceManager;
    }

    public String getAlbumName() {
        return albumName;
    }

    public String getAlbumUrl() {
        return albumUrl;
    }

    public String getArtistUrl() {
        return artistUrl;
    }

    @Override
    protected AudioTrack makeShallowClone() {
        return new TidalAudioTrack(trackInfo, albumName, albumUrl, artistUrl, sourceManager);
    }

    @Override
    public AudioSourceManager getSourceManager() {
        return sourceManager;
    }

    @Override
    public void process(LocalAudioTrackExecutor localExecutor) throws Exception {
        AudioPlayerManager manager = sourceManager.getAudioPlayerManager();
        if (manager == null) {
            throw new FriendlyException(
                    "Lavalink AudioPlayerManager unavailable for Tidal mirror playback",
                    FriendlyException.Severity.FAULT,
                    null
            );
        }

        InternalAudioTrack mirrored = resolveMirror(manager);
        if (mirrored == null) {
            throw new FriendlyException(
                    "No playable mirror found for Tidal track: " + trackInfo.title + " - " + trackInfo.author,
                    FriendlyException.Severity.COMMON,
                    null
            );
        }

        log.debug("Playing Tidal track '{}' ({}) via mirror source '{}'",
                trackInfo.title, trackInfo.identifier, mirrored.getSourceManager().getSourceName());
        processDelegate(mirrored, localExecutor);
    }

    private InternalAudioTrack resolveMirror(AudioPlayerManager manager) {
        String isrc = trackInfo.isrc != null ? trackInfo.isrc.trim() : "";
        String title = trackInfo.title != null ? trackInfo.title.trim() : "";
        String author = trackInfo.author != null ? trackInfo.author.trim() : "";
        String query = (title + " " + author).trim();

        for (String template : sourceManager.getProviders()) {
            if (template == null || template.trim().isEmpty()) {
                continue;
            }
            if (template.contains("%ISRC%") && isrc.isEmpty()) {
                continue;
            }
            String expanded = template
                    .replace("%ISRC%", isrc)
                    .replace("%QUERY%", query)
                    .replace("%TITLE%", title)
                    .replace("%AUTHOR%", author)
                    .trim();
            if (expanded.isEmpty()) {
                continue;
            }
            // Guard against accidental self-recursion
            String lower = expanded.toLowerCase();
            if (lower.startsWith("tdsearch:") || lower.startsWith("tdrec:") || lower.contains("tidal.com/")) {
                continue;
            }

            AudioTrack candidate = loadMirrorCandidate(manager, expanded);
            if (candidate instanceof InternalAudioTrack) {
                return (InternalAudioTrack) candidate;
            }
        }
        return null;
    }

    private AudioTrack loadMirrorCandidate(AudioPlayerManager manager, String identifier) {
        CompletableFuture<AudioItem> cf = new CompletableFuture<>();
        manager.loadItem(identifier, new AudioLoadResultHandler() {
            @Override
            public void trackLoaded(AudioTrack track) {
                cf.complete(track);
            }

            @Override
            public void playlistLoaded(AudioPlaylist playlist) {
                if (playlist == null) {
                    cf.complete(null);
                    return;
                }
                if (playlist.getSelectedTrack() != null) {
                    cf.complete(playlist.getSelectedTrack());
                    return;
                }
                List<AudioTrack> tracks = playlist.getTracks();
                if (tracks == null || tracks.isEmpty()) {
                    cf.complete(null);
                    return;
                }
                cf.complete(pickBestTrack(tracks));
            }

            @Override
            public void noMatches() {
                cf.complete(null);
            }

            @Override
            public void loadFailed(FriendlyException exception) {
                log.debug("Mirror query '{}' failed: {}", identifier, exception != null ? exception.getMessage() : "unknown");
                cf.complete(null);
            }
        });

        try {
            AudioItem item = cf.get(15, TimeUnit.SECONDS);
            return (item instanceof AudioTrack) ? (AudioTrack) item : null;
        } catch (Exception e) {
            log.debug("Mirror query '{}' timed out or interrupted: {}", identifier, e.getMessage());
            return null;
        }
    }

    private AudioTrack pickBestTrack(List<AudioTrack> candidates) {
        long targetMs = trackInfo.length;
        String targetIsrc = trackInfo.isrc != null ? trackInfo.isrc.trim() : "";

        AudioTrack best = candidates.get(0);
        long bestDiff = Long.MAX_VALUE;
        int limit = Math.min(candidates.size(), 5);

        for (int i = 0; i < limit; i++) {
            AudioTrack c = candidates.get(i);
            if (c == null || c.getInfo() == null) {
                continue;
            }
            AudioTrackInfo ci = c.getInfo();
            if (!targetIsrc.isEmpty() && ci.isrc != null && targetIsrc.equalsIgnoreCase(ci.isrc.trim())) {
                return c;
            }
            if (targetMs > 0 && ci.length > 0) {
                long diff = Math.abs(ci.length - targetMs);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = c;
                }
            }
        }
        return best;
    }
}
