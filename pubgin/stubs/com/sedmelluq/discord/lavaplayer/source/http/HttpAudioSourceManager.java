package com.sedmelluq.discord.lavaplayer.source.http;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.track.*;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.impl.client.HttpClientBuilder;

import java.util.function.Consumer;
import java.util.function.Function;

public class HttpAudioSourceManager {
    public AudioItem loadItem(AudioPlayerManager manager, AudioReference reference) { return null; }
    public void configureRequests(Function<RequestConfig, RequestConfig> configurator) {}
    public void configureBuilder(Consumer<HttpClientBuilder> configurator) {}
    public void shutdown() {}
}