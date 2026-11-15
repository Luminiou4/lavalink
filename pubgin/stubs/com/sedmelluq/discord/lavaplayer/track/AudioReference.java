package com.sedmelluq.discord.lavaplayer.track;

public class AudioReference implements AudioItem {
    public static final AudioReference NO_TRACK = new AudioReference(null, null);

    public final String identifier;
    public final String title;

    public AudioReference(String identifier, String title) {
        this.identifier = identifier;
        this.title = title;
    }
}
