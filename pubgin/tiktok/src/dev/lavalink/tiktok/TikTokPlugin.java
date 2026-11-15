package dev.lavalink.tiktok;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import dev.arbjerg.lavalink.api.AudioPlayerManagerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service("customTikTokPlugin")
public class TikTokPlugin implements AudioPlayerManagerConfiguration {
    private static final Logger log = LoggerFactory.getLogger(TikTokPlugin.class);

    public TikTokPlugin() {
        log.info("=================================================");
        log.info(">>> Loading TikTok Audio Plugin v1.0.0 (Eni x Luminious) <<<");
        log.info("=================================================");
    }

    @Override
    public AudioPlayerManager configure(AudioPlayerManager manager) {
        log.info("Registering TikTok/Douyin AudioSourceManager to Lavalink...");
        manager.registerSourceManager(new TikTokAudioSourceManager(manager));
        return manager;
    }
}
