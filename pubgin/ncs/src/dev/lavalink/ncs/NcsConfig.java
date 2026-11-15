package dev.lavalink.ncs;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customNcsConfig")
@ConfigurationProperties(prefix = "plugins.ncs")
public class NcsConfig {
    private boolean enabled = true;
    private int searchLimit = 10;
    private int playlistLoadLimit = 50;
    private List<String> providers = new ArrayList<>(Arrays.asList(
            "ytsearch:%QUERY% NCS"
    ));

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getSearchLimit() { return searchLimit; }
    public void setSearchLimit(int searchLimit) { this.searchLimit = searchLimit; }
    public int getPlaylistLoadLimit() { return playlistLoadLimit; }
    public void setPlaylistLoadLimit(int playlistLoadLimit) { this.playlistLoadLimit = playlistLoadLimit; }
    public List<String> getProviders() { return providers; }
    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
