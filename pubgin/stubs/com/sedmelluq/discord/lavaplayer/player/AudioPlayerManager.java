package com.sedmelluq.discord.lavaplayer.player;

import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import java.util.concurrent.Future;

public interface AudioPlayerManager {
    void registerSourceManager(AudioSourceManager sourceManager);
    Future<Void> loadItem(String identifier, AudioLoadResultHandler handler);
}
