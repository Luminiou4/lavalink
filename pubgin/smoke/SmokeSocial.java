import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import dev.lavalink.facebook.FacebookAudioTrack;
import dev.lavalink.facebook.FacebookConfig;
import dev.lavalink.facebook.FacebookPlugin;
import dev.lavalink.instagram.InstagramAudioTrack;
import dev.lavalink.instagram.InstagramConfig;
import dev.lavalink.instagram.InstagramPlugin;
import dev.lavalink.threads.ThreadsAudioTrack;
import dev.lavalink.threads.ThreadsConfig;
import dev.lavalink.threads.ThreadsPlugin;
import dev.lavalink.tiktok.TikTokAudioSourceManager;
import dev.lavalink.tiktok.TikTokAudioTrack;
import dev.lavalink.tiktok.TikTokPlugin;
import dev.lavalink.x.XAudioTrack;
import dev.lavalink.x.XConfig;
import dev.lavalink.x.XPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

public class SmokeSocial {
    private static final class DummyManager implements AudioPlayerManager {
        final List<AudioSourceManager> sources = new ArrayList<>();
        final List<String> mirrorQueries = new ArrayList<>();
        @Override public void registerSourceManager(AudioSourceManager s) { sources.add(s); }
        @Override public Future<Void> loadItem(String identifier, AudioLoadResultHandler handler) {
            mirrorQueries.add(identifier);
            if (identifier != null && identifier.startsWith("ytsearch:")) {
                AudioTrackInfo fakeMirror = new AudioTrackInfo(
                        "MirrorResult(" + identifier + ")", "Mirror", 120000L, identifier, false, identifier, null, null);
                // Verify search delegation reaches downstream provider cleanly
                handler.playlistLoaded(new com.sedmelluq.discord.lavaplayer.track.BasicAudioPlaylist(
                        "Mirror: " + identifier,
                        Collections.singletonList(new com.sedmelluq.discord.lavaplayer.track.DelegatedAudioTrack(fakeMirror) {
                            @Override public void process(com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor e) {}
                            @Override public AudioSourceManager getSourceManager() { return null; }
                        }),
                        null,
                        true));
                return CompletableFuture.completedFuture(null);
            }
            handler.noMatches();
            return CompletableFuture.completedFuture(null);
        }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) throw new IllegalStateException("ASSERTION FAILED: " + msg);
    }

    private static void showTrack(String label, AudioTrack t, String streamUrl) {
        AudioTrackInfo i = t.getInfo();
        System.out.printf("  [OK] %s -> title=%s | author=%s | len=%dms | id=%s | art=%s | stream=%s%n",
                label, i.title, i.author, i.length, i.identifier,
                i.artworkUrl != null, streamUrl.substring(0, Math.min(80, streamUrl.length())));
    }

    public static void main(String[] args) throws Exception {
        DummyManager mgr = new DummyManager();
        new TikTokPlugin().configure(mgr);
        new InstagramPlugin(new InstagramConfig()).configure(mgr);
        new FacebookPlugin(new FacebookConfig()).configure(mgr);
        new ThreadsPlugin(new ThreadsConfig()).configure(mgr);
        new XPlugin(new XConfig()).configure(mgr);

        require(mgr.sources.size() == 5, "Expected 5 sources");
        AudioSourceManager tt = mgr.sources.get(0);
        AudioSourceManager ig = mgr.sources.get(1);
        AudioSourceManager fb = mgr.sources.get(2);
        AudioSourceManager th = mgr.sources.get(3);
        AudioSourceManager x  = mgr.sources.get(4);

        System.out.println("=== 1. TIKTOK / DOUYIN ===");
        AudioItem ttItem = tt.loadItem(mgr, new AudioReference("https://www.tiktok.com/@tiktok/video/7106594312292453675", null));
        require(ttItem instanceof TikTokAudioTrack, "TikTok URL failed");
        showTrack("TikTok URL", (AudioTrack) ttItem, ((TikTokAudioTrack) ttItem).getPlaybackUrl());
        List<String> dyUrls = ((TikTokAudioSourceManager) tt).searchBingDouyinUrls("nhac hoa", 5);
        require(!dyUrls.isEmpty(), "Douyin Bing discovery returned empty");
        System.out.printf("  [OK] Douyin search URLs discovered=%d -> first=%s%n", dyUrls.size(), dyUrls.get(0));
        AudioItem dySearch = tt.loadItem(mgr, new AudioReference("douyinsearch:nhac hoa", null));
        require(dySearch instanceof AudioPlaylist && !((AudioPlaylist) dySearch).getTracks().isEmpty(), "Douyin search returned empty");
        AudioPlaylist dp = (AudioPlaylist) dySearch;
        System.out.printf("  [OK] douyinsearch -> name=%s | count=%d%n", dp.getName(), dp.getTracks().size());

        System.out.println("\n=== 2. INSTAGRAM ===");
        AudioItem igItem = ig.loadItem(mgr, new AudioReference("https://www.instagram.com/reel/DfsGt_WvvsH/", null));
        require(igItem instanceof InstagramAudioTrack, "Instagram Reel failed");
        showTrack("Instagram Reel", (AudioTrack) igItem, ((InstagramAudioTrack) igItem).getPrimaryUrl());
        require(((AudioTrack) igItem).getInfo().length > 0, "Instagram duration missing");

        System.out.println("\n=== 3. FACEBOOK ===");
        AudioItem fbItem = fb.loadItem(mgr, new AudioReference("https://www.facebook.com/watch/?v=10153231379946729", null));
        require(fbItem instanceof FacebookAudioTrack, "Facebook Watch failed");
        showTrack("Facebook Watch", (AudioTrack) fbItem, ((FacebookAudioTrack) fbItem).getPrimaryUrl());
        require(((AudioTrack) fbItem).getInfo().length > 0, "Facebook duration missing");

        System.out.println("\n=== 4. THREADS ===");
        AudioItem thItem = th.loadItem(mgr, new AudioReference("https://www.threads.com/@mosseri/post/De90Pbuk52l", null));
        require(thItem instanceof ThreadsAudioTrack, "Threads Post failed");
        showTrack("Threads Post", (AudioTrack) thItem, ((ThreadsAudioTrack) thItem).getPrimaryUrl());
        require(((AudioTrack) thItem).getInfo().length > 0, "Threads duration missing");

        System.out.println("\n=== 5. X (TWITTER) ===");
        AudioItem xItem = x.loadItem(mgr, new AudioReference("https://x.com/SpaceX/status/1845442658397049011", null));
        require(xItem instanceof XAudioTrack, "X Status failed");
        showTrack("X Status", (AudioTrack) xItem, ((XAudioTrack) xItem).getPrimaryUrl());
        require(((AudioTrack) xItem).getInfo().length > 0, "X duration missing");

        System.out.println("\nALL 5 SOCIAL PLUGINS SMOKE-TESTED SUCCESSFULLY!");
    }
}
