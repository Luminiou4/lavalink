package dev.lavalink.instagram;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customInstagramPlugin")
public class InstagramPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(InstagramPlugin.class);
    private final InstagramConfig config;

    public InstagramPlugin(InstagramConfig config) {
        this.config = config != null ? config : new InstagramConfig();
        log.info("====================================================");
        log.info(">>> Loading Instagram Audio Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("Instagram plugin disabled via plugins.instagram.enabled=false");
            return manager;
        }
        InstagramAudioSourceManager sm = new InstagramAudioSourceManager(config, manager);
        log.info("Registering InstagramAudioSourceManager (preferAudioDash={})", config.isPreferAudioDash());
        manager.registerSourceManager(sm);
        return manager;
    }
}
