package dev.lavalink.threads;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customThreadsPlugin")
public class ThreadsPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(ThreadsPlugin.class);
    private final ThreadsConfig config;

    public ThreadsPlugin(ThreadsConfig config) {
        this.config = config != null ? config : new ThreadsConfig();
        log.info("====================================================");
        log.info(">>> Loading Threads Audio Plugin v1.0.0 <<<");
        log.info("====================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        if (!config.isEnabled()) {
            log.info("Threads plugin disabled via plugins.threads.enabled=false");
            return manager;
        }
        ThreadsAudioSourceManager sm = new ThreadsAudioSourceManager(config, manager);
        log.info("Registering ThreadsAudioSourceManager");
        manager.registerSourceManager(sm);
        return manager;
    }
}
