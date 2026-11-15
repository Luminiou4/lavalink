package dev.lavalink.ncs;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customNcsPlugin")
public class NcsPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(NcsPlugin.class);
    private final NcsConfig config;

    public NcsPlugin(NcsConfig config) {
        this.config = config != null ? config : new NcsConfig();
        log.info("====================================================");
        log.info(">>> Loading NCS (NoCopyrightSounds) Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("NCS plugin disabled via plugins.ncs.enabled=false");
            return manager;
        }
        NcsAudioSourceManager sm = new NcsAudioSourceManager(config, manager);
        log.info("Registering NcsAudioSourceManager (searchLimit={}, playlistLoadLimit={})",
                config.getSearchLimit(), config.getPlaylistLoadLimit());
        manager.registerSourceManager(sm);
        return manager;
    }
}
