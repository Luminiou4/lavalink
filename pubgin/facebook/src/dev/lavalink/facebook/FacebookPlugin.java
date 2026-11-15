package dev.lavalink.facebook;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customFacebookPlugin")
public class FacebookPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(FacebookPlugin.class);
    private final FacebookConfig config;

    public FacebookPlugin(FacebookConfig config) {
        this.config = config != null ? config : new FacebookConfig();
        log.info("====================================================");
        log.info(">>> Loading Facebook Audio Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("Facebook plugin disabled via plugins.facebook.enabled=false");
            return manager;
        }
        FacebookAudioSourceManager sm = new FacebookAudioSourceManager(config, manager);
        log.info("Registering FacebookAudioSourceManager (preferHd={})", config.isPreferHd());
        manager.registerSourceManager(sm);
        return manager;
    }
}
