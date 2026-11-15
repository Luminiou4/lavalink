package dev.lavalink.zingmp3;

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

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

public class ZingMp3AudioTrack extends DelegatedAudioTrack {
    private static final Logger log = LoggerFactory.getLogger(ZingMp3AudioTrack.class);
    private final ZingMp3AudioSourceManager sourceManager;

    public ZingMp3AudioTrack(AudioTrackInfo trackInfo, ZingMp3AudioSourceManager sourceManager) {
        super(trackInfo);
        this.sourceManager = sourceManager;
    }

    @Override
    protected AudioTrack makeShallowClone() {
        return new ZingMp3AudioTrack(trackInfo, sourceManager);
    }

    @Override
    public AudioSourceManager getSourceManager() {
        return sourceManager;
    }

    @Override
    public void process(LocalAudioTrackExecutor localExecutor) throws Exception {
        String streamUrl = sourceManager.fetchPlayableStreamUrl(trackInfo.identifier);
        if (streamUrl != null && !streamUrl.isEmpty()) {
            try {
                AudioItem direct = sourceManager.getHttpAudioSourceManager().loadItem(
                        null,
                        new AudioReference(streamUrl, trackInfo.title)
                );
                if (direct instanceof InternalAudioTrack) {
                    log.debug("Streaming Zing MP3 direct audio for '{}' ({})", trackInfo.title, trackInfo.identifier);
                    processDelegate((InternalAudioTrack) direct, localExecutor);
                    return;
                }
            } catch (Exception directErr) {
                log.warn("Direct Zing MP3 stream failed for '{}', falling back to mirrors: {}",
                        trackInfo.title, directErr.getMessage());
            }
        }

        AudioPlayerManager manager = sourceManager.getAudioPlayerManager();
        if (manager != null) {
            InternalAudioTrack mirror = resolveMirror(manager);
            if (mirror != null) {
                log.debug("Playing Zing MP3 track '{}' via mirror '{}'",
                        trackInfo.title, mirror.getSourceManager().getSourceName());
                processDelegate(mirror, localExecutor);
                return;
            }
        }

        throw new FriendlyException(
                "Zing MP3 track unavailable (VIP or geo-blocked) and no mirror found: " + trackInfo.title,
                FriendlyException.Severity.COMMON,
                null
        );
    }

    private InternalAudioTrack resolveMirror(AudioPlayerManager manager) {
        String title = trackInfo.title != null ? trackInfo.title.trim() : "";
        String author = trackInfo.author != null ? trackInfo.author.trim() : "";
        String query = (title + " " + author).trim();
        for (String template : sourceManager.getProviders()) {
            if (template == null || template.trim().isEmpty()) {
                continue;
            }
            String expanded = template
                    .replace("%QUERY%", query)
                    .replace("%TITLE%", title)
                    .replace("%AUTHOR%", author)
                    .trim();
            if (expanded.isEmpty()) {
                continue;
            }
            String lower = expanded.toLowerCase();
            if (lower.startsWith("zmp3") || lower.startsWith("zmsearch:") || lower.contains("zingmp3.vn")) {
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
            public void trackLoaded(AudioTrack track) { cf.complete(track); }

            @Override
            public void playlistLoaded(AudioPlaylist playlist) {
                if (playlist == null) { cf.complete(null); return; }
                if (playlist.getSelectedTrack() != null) { cf.complete(playlist.getSelectedTrack()); return; }
                List<AudioTrack> tracks = playlist.getTracks();
                cf.complete((tracks == null || tracks.isEmpty()) ? null : tracks.get(0));
            }

            @Override
            public void noMatches() { cf.complete(null); }

            @Override
            public void loadFailed(FriendlyException exception) { cf.complete(null); }
        });
        try {
            AudioItem item = cf.get(15, TimeUnit.SECONDS);
            return (item instanceof AudioTrack) ? (AudioTrack) item : null;
        } catch (Exception e) {
            return null;
        }
    }
}
