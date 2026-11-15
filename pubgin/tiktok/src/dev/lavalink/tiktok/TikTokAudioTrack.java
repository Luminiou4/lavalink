package dev.lavalink.tiktok;

import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.DelegatedAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.InternalAudioTrack;
import com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor;

public class TikTokAudioTrack extends DelegatedAudioTrack {
    private final String playbackUrl;
    private final String fallbackUrl;
    private final TikTokAudioSourceManager sourceManager;

    public TikTokAudioTrack(AudioTrackInfo trackInfo, String playbackUrl, TikTokAudioSourceManager sourceManager) {
        this(trackInfo, playbackUrl, "", sourceManager);
    }

    public TikTokAudioTrack(AudioTrackInfo trackInfo, String playbackUrl, String fallbackUrl, TikTokAudioSourceManager sourceManager) {
        super(trackInfo);
        this.playbackUrl = playbackUrl != null ? playbackUrl : "";
        this.fallbackUrl = fallbackUrl != null ? fallbackUrl : "";
        this.sourceManager = sourceManager;
    }

    public String getPlaybackUrl() {
        return playbackUrl;
    }

    public String getFallbackUrl() {
        return fallbackUrl;
    }

    @Override
    public void process(LocalAudioTrackExecutor localExecutor) throws Exception {
        if (!playbackUrl.isEmpty()) {
            try {
                AudioItem item = sourceManager.getHttpAudioSourceManager().loadItem(null, new AudioReference(playbackUrl, trackInfo.title));
                if (item instanceof InternalAudioTrack) {
                    processDelegate((InternalAudioTrack) item, localExecutor);
                    return;
                }
            } catch (Exception primaryErr) {
                if (fallbackUrl.isEmpty() || fallbackUrl.equals(playbackUrl)) {
                    throw primaryErr;
                }
            }
        }
        if (!fallbackUrl.isEmpty() && !fallbackUrl.equals(playbackUrl)) {
            AudioItem fallbackItem = sourceManager.getHttpAudioSourceManager().loadItem(null, new AudioReference(fallbackUrl, trackInfo.title));
            if (fallbackItem instanceof InternalAudioTrack) {
                processDelegate((InternalAudioTrack) fallbackItem, localExecutor);
                return;
            }
        }
        throw new IllegalStateException("Unable to load playable TikTok stream for: " + trackInfo.uri);
    }

    @Override
    public AudioSourceManager getSourceManager() {
        return sourceManager;
    }
}
