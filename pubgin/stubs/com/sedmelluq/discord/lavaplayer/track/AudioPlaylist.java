package com.sedmelluq.discord.lavaplayer.track;

import java.util.List;

public interface AudioPlaylist extends AudioItem {
    String getName();
    List<AudioTrack> getTracks();
    AudioTrack getSelectedTrack();
    boolean isSearchResult();
}
