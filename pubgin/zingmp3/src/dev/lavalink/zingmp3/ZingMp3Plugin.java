package dev.lavalink.zingmp3;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customZingMp3Plugin")
public class ZingMp3Plugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ZingMp3Plugin.class);
    private final ZingMp3Config config;

    public ZingMp3Plugin(ZingMp3Config config) {
        this.config = config != null ? config : new ZingMp3Config();
        log.info("====================================================");
        log.info(">>> Loading Zing MP3 Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("Zing MP3 plugin disabled via plugins.zingmp3.enabled=false");
            return manager;
        }
        ZingMp3AudioSourceManager sm = new ZingMp3AudioSourceManager(config, manager);
        log.info("Registering ZingMp3AudioSourceManager (quality={}, searchLimit={})",
                config.getPreferredQuality(), config.getSearchLimit());
        manager.registerSourceManager(sm);
        return manager;
    }
}
