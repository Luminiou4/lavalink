package dev.lavalink.zingmp3;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customZingMp3Config")
@ConfigurationProperties(prefix = "plugins.zingmp3")
public class ZingMp3Config {
    private boolean enabled = true;
    private String apiKey = "X5BM3w8N7MKozC0B85o4KMlzLZKhV00y";
    private String secretKey = "acOrvUS15XRW2o9JksiK1KgQ6Vbds8ZW";
    private String appVersion = "1.22.4";
    private int searchLimit = 10;
    private int playlistLoadLimit = 100;
    private int artistLoadLimit = 40;
    private String preferredQuality = "lossless";
    private boolean preferLossless = true;
    private List<String> providers = new ArrayList<>(Arrays.asList(
            "dzsearch:%QUERY%",
            "ytsearch:%QUERY%"
    ));

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getSecretKey() { return secretKey; }
    public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
    public String getAppVersion() { return appVersion; }
    public void setAppVersion(String appVersion) { this.appVersion = appVersion; }
    public int getSearchLimit() { return searchLimit; }
    public void setSearchLimit(int searchLimit) { this.searchLimit = searchLimit; }
    public int getPlaylistLoadLimit() { return playlistLoadLimit; }
    public void setPlaylistLoadLimit(int playlistLoadLimit) { this.playlistLoadLimit = playlistLoadLimit; }
    public int getArtistLoadLimit() { return artistLoadLimit; }
    public void setArtistLoadLimit(int artistLoadLimit) { this.artistLoadLimit = artistLoadLimit; }
    public String getPreferredQuality() { return preferredQuality; }
    public void setPreferredQuality(String preferredQuality) { this.preferredQuality = preferredQuality; }
    public boolean isPreferLossless() { return preferLossless; }
    public void setPreferLossless(boolean preferLossless) { this.preferLossless = preferLossless; }
    public List<String> getProviders() { return providers; }
    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
