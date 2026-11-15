package dev.lavalink.facebook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@Component("customFacebookConfig")
@ConfigurationProperties(prefix = "plugins.facebook")
public class FacebookConfig {
    private boolean enabled = true;
    private boolean preferHd = true;
    private List<String> providers = new ArrayList<>(Arrays.asList("ytsearch:%QUERY%"));

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public boolean isPreferHd() { return preferHd; }
    public void setPreferHd(boolean preferHd) { this.preferHd = preferHd; }
    public List<String> getProviders() { return providers; }
    public void setProviders(List<String> providers) {
        if (providers != null && !providers.isEmpty()) {
            this.providers = new ArrayList<>(providers);
        }
    }
}
