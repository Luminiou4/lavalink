package dev.lavalink.instagram;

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

public class InstagramAudioTrack extends DelegatedAudioTrack {
    private static final Logger log = LoggerFactory.getLogger(InstagramAudioTrack.class);

    private final String primaryUrl;
    private final String fallbackUrl;
    private final InstagramAudioSourceManager sourceManager;

    public InstagramAudioTrack(AudioTrackInfo trackInfo, String primaryUrl, String fallbackUrl, InstagramAudioSourceManager sourceManager) {
        super(trackInfo);
        this.primaryUrl = primaryUrl != null ? primaryUrl : "";
        this.fallbackUrl = fallbackUrl != null ? fallbackUrl : "";
        this.sourceManager = sourceManager;
    }

    public String getPrimaryUrl() { return primaryUrl; }
    public String getFallbackUrl() { return fallbackUrl; }

    @Override
    protected AudioTrack makeShallowClone() {
        return new InstagramAudioTrack(trackInfo, primaryUrl, fallbackUrl, sourceManager);
    }

    @Override
    public AudioSourceManager getSourceManager() {
        return sourceManager;
    }

    @Override
    public void process(LocalAudioTrackExecutor localExecutor) throws Exception {
        for (String url : new String[]{primaryUrl, fallbackUrl}) {
            if (url != null && !url.isEmpty()) {
                try {
                    AudioItem item = sourceManager.getHttpAudioSourceManager().loadItem(null, new AudioReference(url, trackInfo.title));
                    if (item instanceof InternalAudioTrack) {
                        processDelegate((InternalAudioTrack) item, localExecutor);
                        return;
                    }
                } catch (Exception e) {
                    log.debug("Instagram stream load failed ({}): {}", url, e.getMessage());
                }
            }
        }
        AudioPlayerManager manager = sourceManager.getAudioPlayerManager();
        List<String> providers = sourceManager.getProviders();
        if (manager != null && providers != null) {
            String query = trackInfo.author + " " + trackInfo.title;
            for (String p : providers) {
                if (p == null || p.trim().isEmpty()) continue;
                String id = p.replace("%QUERY%", query);
                CompletableFuture<AudioTrack> cf = new CompletableFuture<>();
                manager.loadItem(id, new AudioLoadResultHandler() {
                    @Override public void trackLoaded(AudioTrack track) { cf.complete(track); }
                    @Override public void playlistLoaded(AudioPlaylist playlist) {
                        List<AudioTrack> t = playlist.getTracks();
                        cf.complete(t.isEmpty() ? null : t.get(0));
                    }
                    @Override public void noMatches() { cf.complete(null); }
                    @Override public void loadFailed(FriendlyException exception) { cf.complete(null); }
                });
                try {
                    AudioTrack mirrored = cf.get(12, TimeUnit.SECONDS);
                    if (mirrored instanceof InternalAudioTrack) {
                        processDelegate((InternalAudioTrack) mirrored, localExecutor);
                        return;
                    }
                } catch (Exception ignored) {
                }
            }
        }
        throw new IllegalStateException("No playable Instagram stream found for: " + trackInfo.uri);
    }
}
