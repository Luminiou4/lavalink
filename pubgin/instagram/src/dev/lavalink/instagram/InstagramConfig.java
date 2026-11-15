package dev.lavalink.instagram;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customInstagramConfig")
@ConfigurationProperties(prefix = "plugins.instagram")
public class InstagramConfig {
    private boolean enabled = true;
    private boolean preferAudioDash = true;
    private List<String> providers = new ArrayList<>(Arrays.asList("ytsearch:%QUERY%"));

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isPreferAudioDash() { return preferAudioDash; }
    public void setPreferAudioDash(boolean preferAudioDash) { this.preferAudioDash = preferAudioDash; }
    public List<String> getProviders() { return providers; }
    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
