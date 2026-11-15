package com.sedmelluq.discord.lavaplayer.source;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.track.*;
import java.io.*;
public interface AudioSourceManager {
    String getSourceName();
    AudioItem loadItem(AudioPlayerManager manager, AudioReference reference);
    boolean isTrackEncodable(AudioTrack track);
    void encodeTrack(AudioTrack track, DataOutput output) throws IOException;
    AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException;
    void shutdown();
}