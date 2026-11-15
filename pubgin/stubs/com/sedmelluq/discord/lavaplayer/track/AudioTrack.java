package com.sedmelluq.discord.lavaplayer.track;

import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;

public interface AudioTrack extends AudioItem {
    AudioTrackInfo getInfo();
    AudioSourceManager getSourceManager();
}
