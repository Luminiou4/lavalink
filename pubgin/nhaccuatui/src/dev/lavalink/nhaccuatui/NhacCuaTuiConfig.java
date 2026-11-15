package dev.lavalink.nhaccuatui;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customNhacCuaTuiConfig")
@ConfigurationProperties(prefix = "plugins.nhaccuatui")
public class NhacCuaTuiConfig {
    private boolean enabled = true;
    private boolean preferFlac = true;
    private int searchLimit = 10;
    private int playlistLoadLimit = 100;
    private int artistLoadLimit = 50;
    private List<String> providers = new ArrayList<>(Arrays.asList(
            "dzsearch:%QUERY%",
            "ytsearch:%QUERY%"
    ));

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isPreferFlac() { return preferFlac; }
    public void setPreferFlac(boolean preferFlac) { this.preferFlac = preferFlac; }
    public int getSearchLimit() { return searchLimit; }
    public void setSearchLimit(int searchLimit) { this.searchLimit = searchLimit; }
    public int getPlaylistLoadLimit() { return playlistLoadLimit; }
    public void setPlaylistLoadLimit(int playlistLoadLimit) { this.playlistLoadLimit = playlistLoadLimit; }
    public int getArtistLoadLimit() { return artistLoadLimit; }
    public void setArtistLoadLimit(int artistLoadLimit) { this.artistLoadLimit = artistLoadLimit; }
    public List<String> getProviders() { return providers; }
    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
