package dev.lavalink.tidal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customTidalConfig")
@ConfigurationProperties(prefix = "plugins.tidal")
public class TidalConfig {
    private boolean enabled = true;
    private String clientId = "IlDNdQe19A99mvrk";
    private String clientSecret = "q4eiijSRxxj6mI9BKy1lAGA27PTbYnTRzBe8l6XsUdA=";
    private String countryCode = "US";
    private String token = "";
    private int searchLimit = 10;
    private int playlistLoadLimit = 100;
    private int albumLoadLimit = 100;
    private int artistLoadLimit = 50;
    private int recommendationsLimit = 20;
    private List<String> providers = new ArrayList<>(Arrays.asList(
            "dzisrc:%ISRC%",
            "ytsearch:\"%ISRC%\"",
            "dzsearch:%QUERY%",
            "ytsearch:%QUERY%"
    ));

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getToken() {
        return token;
    }

    public void setToken(String token) {
        this.token = token;
    }

    public int getSearchLimit() {
        return searchLimit;
    }

    public void setSearchLimit(int searchLimit) {
        this.searchLimit = searchLimit;
    }

    public int getPlaylistLoadLimit() {
        return playlistLoadLimit;
    }

    public void setPlaylistLoadLimit(int playlistLoadLimit) {
        this.playlistLoadLimit = playlistLoadLimit;
    }

    public int getAlbumLoadLimit() {
        return albumLoadLimit;
    }

    public void setAlbumLoadLimit(int albumLoadLimit) {
        this.albumLoadLimit = albumLoadLimit;
    }

    public int getArtistLoadLimit() {
        return artistLoadLimit;
    }

    public void setArtistLoadLimit(int artistLoadLimit) {
        this.artistLoadLimit = artistLoadLimit;
    }

    public int getRecommendationsLimit() {
        return recommendationsLimit;
    }

    public void setRecommendationsLimit(int recommendationsLimit) {
        this.recommendationsLimit = recommendationsLimit;
    }

    public List<String> getProviders() {
        return providers;
    }

    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
