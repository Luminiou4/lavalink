package dev.lavalink.tidal;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customTidalPlugin")
public class TidalPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(TidalPlugin.class);

    private final TidalConfig config;

    public TidalPlugin(TidalConfig config) {
        this.config = config != null ? config : new TidalConfig();
        log.info("====================================================");
        log.info(">>> Loading Tidal OpenAPI v2 Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("Tidal plugin is disabled via plugins.tidal.enabled=false");
            return manager;
        }
        TidalAudioSourceManager sourceManager = new TidalAudioSourceManager(config, manager);
        if (!sourceManager.isConfigured()) {
            log.warn("Tidal plugin skipped: missing clientId/clientSecret");
            return manager;
        }
        log.info("Registering TidalAudioSourceManager (countryCode={}, providers={})",
                sourceManager.getCountryCode(), config.getProviders());
        manager.registerSourceManager(sourceManager);
        return manager;
    }
}
