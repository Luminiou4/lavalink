import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import dev.lavalink.ncs.NcsAudioSourceManager;
import dev.lavalink.ncs.NcsAudioTrack;
import dev.lavalink.ncs.NcsConfig;
import dev.lavalink.ncs.NcsPlugin;
import dev.lavalink.nhaccuatui.NhacCuaTuiAudioSourceManager;
import dev.lavalink.nhaccuatui.NhacCuaTuiAudioTrack;
import dev.lavalink.nhaccuatui.NhacCuaTuiConfig;
import dev.lavalink.nhaccuatui.NhacCuaTuiPlugin;
import dev.lavalink.zingmp3.ZingMp3AudioSourceManager;
import dev.lavalink.zingmp3.ZingMp3AudioTrack;
import dev.lavalink.zingmp3.ZingMp3Config;
import dev.lavalink.zingmp3.ZingMp3Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;

public class SmokeAll {
    private static final class DummyManager implements AudioPlayerManager {
        final List<AudioSourceManager> sources = new ArrayList<>();

        @Override
        public void registerSourceManager(AudioSourceManager sourceManager) {
            sources.add(sourceManager);
        }

        @Override
        public Future<Void> loadItem(String identifier, AudioLoadResultHandler handler) {
            handler.noMatches();
            return CompletableFuture.completedFuture(null);
        }
    }

    private static void describeItem(String label, AudioItem item) {
        if (item == null) {
            System.out.println("  [NULL] " + label);
            return;
        }
        if (item instanceof AudioTrack t) {
            AudioTrackInfo i = t.getInfo();
            System.out.printf("  [TRACK] %s -> title=%s | author=%s | len=%dms | id=%s | uri=%s | art=%s%n",
                    label, i.title, i.author, i.length, i.identifier, i.uri, i.artworkUrl);
        } else if (item instanceof AudioPlaylist p) {
            System.out.printf("  [PLAYLIST] %s -> name=%s | isSearch=%s | count=%d%n",
                    label, p.getName(), p.isSearchResult(), p.getTracks().size());
            int limit = Math.min(3, p.getTracks().size());
            for (int idx = 0; idx < limit; idx++) {
                AudioTrackInfo i = p.getTracks().get(idx).getInfo();
                System.out.printf("     #%d title=%s | author=%s | len=%dms | id=%s%n",
                        idx + 1, i.title, i.author, i.length, i.identifier);
            }
        } else {
            System.out.println("  [OTHER] " + label + " -> " + item.getClass().getName());
        }
    }

    private static void require(boolean cond, String msg) {
        if (!cond) {
            throw new IllegalStateException("ASSERTION FAILED: " + msg);
        }
    }

    public static void main(String[] args) throws Exception {
        DummyManager mgr = new DummyManager();

        new ZingMp3Plugin(new ZingMp3Config()).configure(mgr);
        new NhacCuaTuiPlugin(new NhacCuaTuiConfig()).configure(mgr);
        new NcsPlugin(new NcsConfig()).configure(mgr);

        require(mgr.sources.size() == 3, "Expected 3 registered sources, got " + mgr.sources.size());

        ZingMp3AudioSourceManager zing = (ZingMp3AudioSourceManager) mgr.sources.get(0);
        NhacCuaTuiAudioSourceManager nct = (NhacCuaTuiAudioSourceManager) mgr.sources.get(1);
        NcsAudioSourceManager ncs = (NcsAudioSourceManager) mgr.sources.get(2);

        System.out.println("=== 1. ZING MP3 ===");
        AudioItem zSearch = zing.loadItem(mgr, new AudioReference("zmp3search:lac troi", null));
        describeItem("zmp3search:lac troi", zSearch);
        require(zSearch instanceof AudioPlaylist zp && !zp.getTracks().isEmpty(), "Zing search returned no tracks");
        String zId = ((AudioPlaylist) zSearch).getTracks().get(0).getInfo().identifier;

        AudioItem zSearch2 = zing.loadItem(mgr, new AudioReference("zmsearch:son tung", null));
        describeItem("zmsearch:son tung", zSearch2);
        require(zSearch2 instanceof AudioPlaylist zp2 && !zp2.getTracks().isEmpty(), "Zing zmsearch returned no tracks");

        AudioItem zTrack = zing.loadItem(mgr, new AudioReference("https://zingmp3.vn/bai-hat/Lac-Troi/" + zId + ".html", null));
        describeItem("zing track url", zTrack);
        require(zTrack instanceof ZingMp3AudioTrack, "Zing track URL did not resolve ZingMp3AudioTrack");
        String zStream = zing.fetchPlayableStreamUrl(zId);
        System.out.println("  [ZING STREAM] id=" + zId + " -> " + zStream);
        require(zStream != null && zStream.startsWith("http"), "Zing stream URL missing for free track " + zId);

        AudioItem zChart = zing.loadItem(mgr, new AudioReference("zmp3chart:", null));
        describeItem("zmp3chart:", zChart);
        require(zChart instanceof AudioPlaylist zc && zc.getTracks().size() >= 10, "Zing chart returned too few tracks");

        AudioItem zArtist = zing.loadItem(mgr, new AudioReference("https://zingmp3.vn/Son-Tung-M-TP", null));
        describeItem("zing artist url", zArtist);
        require(zArtist instanceof AudioPlaylist za && !za.getTracks().isEmpty(), "Zing artist returned no tracks");

        AudioItem zPlaylist = zing.loadItem(mgr, new AudioReference("zmp3playlist:ZWZB969E", null));
        describeItem("zmp3playlist:ZWZB969E", zPlaylist);
        require(zPlaylist instanceof AudioPlaylist zpl && !zpl.getTracks().isEmpty(), "Zing playlist returned no tracks");

        System.out.println("\n=== 2. NHACCUATUI ===");
        AudioItem nSearch = nct.loadItem(mgr, new AudioReference("nctsearch:lac troi", null));
        describeItem("nctsearch:lac troi", nSearch);
        require(nSearch instanceof AudioPlaylist np && !np.getTracks().isEmpty(), "NCT search returned no tracks");

        AudioItem nSong = nct.loadItem(mgr, new AudioReference("https://www.nhaccuatui.com/song/kM9SkAzMbTKV", null));
        describeItem("nct song url", nSong);
        require(nSong instanceof NhacCuaTuiAudioTrack, "NCT song URL did not resolve NhacCuaTuiAudioTrack");
        List<String> nStreams = nct.fetchFreshStreamUrls("kM9SkAzMbTKV");
        System.out.println("  [NCT STREAMS] count=" + nStreams.size() + " first=" + (nStreams.isEmpty() ? "NONE" : nStreams.get(0)));
        require(!nStreams.isEmpty(), "NCT returned no stream URLs for kM9SkAzMbTKV");

        AudioItem nAlbum = nct.loadItem(mgr, new AudioReference("https://www.nhaccuatui.com/playlist/D6rzW4Azu6Wn", null));
        describeItem("nct playlist url", nAlbum);
        require(nAlbum instanceof AudioPlaylist nap && !nap.getTracks().isEmpty(), "NCT playlist returned no tracks");

        AudioItem nArtist = nct.loadItem(mgr, new AudioReference("https://www.nhaccuatui.com/artist/63207", null));
        describeItem("nct artist url", nArtist);
        require(nArtist instanceof AudioPlaylist nar && !nar.getTracks().isEmpty(), "NCT artist returned no tracks");

        System.out.println("\n=== 3. NCS ===");
        AudioItem cSearch = ncs.loadItem(mgr, new AudioReference("ncssearch:on & on", null));
        describeItem("ncssearch:on & on", cSearch);
        require(cSearch instanceof AudioPlaylist cp && !cp.getTracks().isEmpty(), "NCS search returned no tracks");

        AudioItem cTrack = ncs.loadItem(mgr, new AudioReference("https://ncs.io/EYESONUS", null));
        describeItem("ncs track url", cTrack);
        require(cTrack instanceof NcsAudioTrack, "NCS track URL did not resolve NcsAudioTrack");
        String cStream = ((NcsAudioTrack) cTrack).getStreamUrl();
        System.out.println("  [NCS STREAM] -> " + cStream);
        require(cStream != null && cStream.startsWith("http"), "NCS stream URL missing");

        AudioItem cArtist = ncs.loadItem(mgr, new AudioReference("https://ncs.io/artist/73/cartoon", null));
        describeItem("ncs artist url", cArtist);
        require(cArtist instanceof AudioPlaylist ca && !ca.getTracks().isEmpty(), "NCS artist returned no tracks");

        AudioItem cCatalog = ncs.loadItem(mgr, new AudioReference("ncsmusic:", null));
        describeItem("ncsmusic:", cCatalog);
        require(cCatalog instanceof AudioPlaylist cc && !cc.getTracks().isEmpty(), "NCS catalog returned no tracks");

        System.out.println("\nALL 3 PLUGINS SMOKE-TESTED SUCCESSFULLY!");
    }
}
