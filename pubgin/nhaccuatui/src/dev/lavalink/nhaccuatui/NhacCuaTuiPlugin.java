package dev.lavalink.nhaccuatui;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customNhacCuaTuiPlugin")
public class NhacCuaTuiPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(NhacCuaTuiPlugin.class);
    private final NhacCuaTuiConfig config;

    public NhacCuaTuiPlugin(NhacCuaTuiConfig config) {
        this.config = config != null ? config : new NhacCuaTuiConfig();
        log.info("====================================================");
        log.info(">>> Loading NhacCuaTui Lossless Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("NhacCuaTui plugin disabled via plugins.nhaccuatui.enabled=false");
            return manager;
        }
        NhacCuaTuiAudioSourceManager sm = new NhacCuaTuiAudioSourceManager(config, manager);
        log.info("Registering NhacCuaTuiAudioSourceManager (preferFlac={}, searchLimit={})",
                config.isPreferFlac(), config.getSearchLimit());
        manager.registerSourceManager(sm);
        return manager;
    }
}
