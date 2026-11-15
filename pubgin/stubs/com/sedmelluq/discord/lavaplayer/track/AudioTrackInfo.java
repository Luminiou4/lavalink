package com.sedmelluq.discord.lavaplayer.track;
public class AudioTrackInfo {
    public final String title, author, identifier, uri, artworkUrl, isrc;
    public final long length; public final boolean isStream;
    public AudioTrackInfo(String title, String author, long length, String identifier, boolean isStream, String uri) {
        this(title, author, length, identifier, isStream, uri, null, null);
    }
    public AudioTrackInfo(String title, String author, long length, String identifier, boolean isStream, String uri, String artworkUrl, String isrc) {
        this.title = title; this.author = author; this.length = length; this.identifier = identifier;
        this.isStream = isStream; this.uri = uri; this.artworkUrl = artworkUrl; this.isrc = isrc;
    }
}