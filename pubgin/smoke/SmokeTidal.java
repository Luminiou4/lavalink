import dev.lavalink.tidal.*;
import com.sedmelluq.discord.lavaplayer.player.*;
import com.sedmelluq.discord.lavaplayer.source.*;
import com.sedmelluq.discord.lavaplayer.track.*;
import com.sedmelluq.discord.lavaplayer.track.playback.LocalAudioTrackExecutor;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class Smoke {
    public static void main(String[] args) throws Exception {
        TidalConfig cfg = new TidalConfig();
        TidalPlugin plugin = new TidalPlugin(cfg);
        final List<AudioSourceManager> registered = new ArrayList<>();
        final List<String> mirrorQueries = new ArrayList<>();

        AudioPlayerManager mgr = new AudioPlayerManager() {
            @Override
            public void registerSourceManager(AudioSourceManager sm) {
                registered.add(sm);
            }

            @Override
            public Future<Void> loadItem(String identifier, AudioLoadResultHandler handler) {
                mirrorQueries.add(identifier);
                handler.noMatches();
                return CompletableFuture.completedFuture(null);
            }
        };

        plugin.configure(mgr);
        if (registered.size() != 1 || !(registered.get(0) instanceof TidalAudioSourceManager)) {
            throw new AssertionError("TidalAudioSourceManager not registered");
        }
        TidalAudioSourceManager src = (TidalAudioSourceManager) registered.get(0);

        // 1. Track
        AudioItem tItem = src.loadItem(mgr, new AudioReference("https://tidal.com/browse/track/251380837?u", null));
        if (!(tItem instanceof TidalAudioTrack)) {
            throw new AssertionError("Expected TidalAudioTrack, got: " + tItem);
        }
        TidalAudioTrack track = (TidalAudioTrack) tItem;
        AudioTrackInfo ti = track.getInfo();
        System.out.println("TRACK=" + ti.title + " | AUTHOR=" + ti.author + " | LEN=" + ti.length + " | ISRC=" + ti.isrc + " | ART=" + ti.artworkUrl);
        if (ti.isrc == null || ti.isrc.isEmpty() || ti.length <= 0 || ti.artworkUrl == null) {
            throw new AssertionError("Missing track metadata/isrc/artwork");
        }

        // 2. Encode / Decode roundtrip
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        src.encodeTrack(track, new DataOutputStream(baos));
        AudioTrack decoded = src.decodeTrack(ti, new DataInputStream(new ByteArrayInputStream(baos.toByteArray())));
        if (!(decoded instanceof TidalAudioTrack)) {
            throw new AssertionError("Decode failed");
        }

        // 3. Mirror resolution order verification (expects dzisrc first, then ytsearch ISRC, dzsearch, ytsearch)
        try {
            track.process(null);
        } catch (Exception expectedNoMirrorInStub) {
            System.out.println("MIRROR_QUERIES=" + mirrorQueries);
            if (mirrorQueries.size() < 4 || !mirrorQueries.get(0).equals("dzisrc:" + ti.isrc)) {
                throw new AssertionError("Unexpected mirror query order: " + mirrorQueries);
            }
        }

        // 4. Album
        AudioItem aItem = src.loadItem(mgr, new AudioReference("https://tidal.com/browse/album/251380836", null));
        if (!(aItem instanceof AudioPlaylist)) {
            throw new AssertionError("Expected AudioPlaylist for album");
        }
        AudioPlaylist album = (AudioPlaylist) aItem;
        System.out.println("ALBUM=" + album.getName() + " | TRACKS=" + album.getTracks().size());
        if (album.getTracks().size() < 16) {
            throw new AssertionError("Expected 16 album tracks, got " + album.getTracks().size());
        }

        // 5. Playlist (paginated > 20 tracks)
        AudioItem pItem = src.loadItem(mgr, new AudioReference("https://tidal.com/browse/playlist/0d7307f4-d5f4-47c0-92a4-3f12833f8257", null));
        if (!(pItem instanceof AudioPlaylist)) {
            throw new AssertionError("Expected AudioPlaylist for playlist");
        }
        AudioPlaylist pl = (AudioPlaylist) pItem;
        System.out.println("PLAYLIST=" + pl.getName() + " | TRACKS=" + pl.getTracks().size());
        if (pl.getTracks().size() <= 20) {
            throw new AssertionError("Expected paginated >20 playlist tracks, got " + pl.getTracks().size());
        }

        // 6. Artist
        AudioItem arItem = src.loadItem(mgr, new AudioReference("https://tidal.com/browse/artist/1566", null));
        if (!(arItem instanceof AudioPlaylist) || ((AudioPlaylist) arItem).getTracks().isEmpty()) {
            throw new AssertionError("Expected artist top tracks");
        }
        System.out.println("ARTIST=" + ((AudioPlaylist) arItem).getName() + " | TRACKS=" + ((AudioPlaylist) arItem).getTracks().size());

        // 7. Search (tdsearch:)
        AudioItem sItem = src.loadItem(mgr, new AudioReference("tdsearch:beyonce", null));
        if (!(sItem instanceof AudioPlaylist) || !((AudioPlaylist) sItem).isSearchResult() || ((AudioPlaylist) sItem).getTracks().isEmpty()) {
            throw new AssertionError("Expected tdsearch results");
        }
        System.out.println("SEARCH=" + ((AudioPlaylist) sItem).getName() + " | TRACKS=" + ((AudioPlaylist) sItem).getTracks().size());

        // 8. Recommendations (tdrec:)
        AudioItem rItem = src.loadItem(mgr, new AudioReference("tdrec:251380837", null));
        if (!(rItem instanceof AudioPlaylist) || ((AudioPlaylist) rItem).getTracks().isEmpty()) {
            throw new AssertionError("Expected tdrec recommendations");
        }
        System.out.println("REC=" + ((AudioPlaylist) rItem).getName() + " | TRACKS=" + ((AudioPlaylist) rItem).getTracks().size());

        System.out.println("ALL_SMOKE_TESTS_PASSED=true");
    }
}
