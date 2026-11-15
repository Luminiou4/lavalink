package com.sedmelluq.discord.lavaplayer.track;

import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor;

public abstract class DelegatedAudioTrack implements InternalAudioTrack {
    protected final AudioTrackInfo trackInfo;

    protected DelegatedAudioTrack(AudioTrackInfo trackInfo) {
        this.trackInfo = trackInfo;
    }

    @Override
    public AudioTrackInfo getInfo() {
        return trackInfo;
    }

    protected AudioTrack makeShallowClone() {
        return this;
    }

    public abstract void process(LocalAudioTrackExecutor localExecutor) throws Exception;

    @Override
    public abstract AudioSourceManager getSourceManager();

    protected void processDelegate(InternalAudioTrack delegate, LocalAudioTrackExecutor localExecutor) throws Exception {}
}
