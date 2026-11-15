package dev.lavalink.nhaccuatui;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.http.HttpAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.BasicAudioPlaylist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class NhacCuaTuiAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(NhacCuaTuiAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "nctsearch:";
    public static final String TRACK_PREFIX = "ncttrack:";
    public static final String ALBUM_PREFIX = "nctalbum:";
    public static final String PLAYLIST_PREFIX = "nctplaylist:";
    public static final String ARTIST_PREFIX = "nctartist:";

    private static final String BASE_URL = "https://www.nhaccuatui.com";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern NUXT_SCRIPT_PATTERN = Pattern.compile(
            "<script[^>]*id=\"__NUXT_DATA__\"[^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern MODERN_URL_PATTERN = Pattern.compile(
            "^https?://(?:www\\.|m\\.)?nhaccuatui\\.com/(song|album|playlist|artist)/([^/?#]+)(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LEGACY_URL_PATTERN = Pattern.compile(
            "^https?://(?:www\\.|m\\.)?nhaccuatui\\.com/(bai-hat|playlist)/[^/]+\\.([A-Za-z0-9]+)\\.html(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );

    private final NhacCuaTuiConfig config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public NhacCuaTuiAudioSourceManager(NhacCuaTuiConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new NhacCuaTuiConfig();
        this.httpAudioSourceManager = new HttpAudioSourceManager();
        if (manager != null) {
            this.audioPlayerManagerRef.set(manager);
        }
    }

    public HttpAudioSourceManager getHttpAudioSourceManager() { return httpAudioSourceManager; }
    public AudioPlayerManager getAudioPlayerManager() { return audioPlayerManagerRef.get(); }
    public List<String> getProviders() { return config.getProviders(); }

    @Override
    public String getSourceName() {
        return "nhaccuatui";
    }

    @Override
    public AudioItem loadItem(AudioPlayerManager manager, AudioReference reference) {
        if (manager != null) {
            audioPlayerManagerRef.compareAndSet(null, manager);
        }
        if (reference == null || reference.identifier == null) {
            return null;
        }
        String id = reference.identifier.trim();
        if (id.isEmpty()) {
            return null;
        }

        try {
            String lower = id.toLowerCase(Locale.ROOT);
            if (lower.startsWith(SEARCH_PREFIX)) {
                String q = id.substring(SEARCH_PREFIX.length()).trim();
                return q.isEmpty() ? AudioReference.NO_TRACK : searchTracks(q);
            }
            if (lower.startsWith(TRACK_PREFIX)) {
                String k = id.substring(TRACK_PREFIX.length()).trim();
                return k.isEmpty() ? AudioReference.NO_TRACK : loadSong(k);
            }
            if (lower.startsWith(ALBUM_PREFIX)) {
                String k = id.substring(ALBUM_PREFIX.length()).trim();
                return k.isEmpty() ? AudioReference.NO_TRACK : loadCollection("album", k);
            }
            if (lower.startsWith(PLAYLIST_PREFIX)) {
                String k = id.substring(PLAYLIST_PREFIX.length()).trim();
                return k.isEmpty() ? AudioReference.NO_TRACK : loadCollection("playlist", k);
            }
            if (lower.startsWith(ARTIST_PREFIX)) {
                String k = id.substring(ARTIST_PREFIX.length()).trim();
                return k.isEmpty() ? AudioReference.NO_TRACK : loadArtist(k);
            }

            Matcher modern = MODERN_URL_PATTERN.matcher(id);
            if (modern.matches()) {
                String kind = modern.group(1).toLowerCase(Locale.ROOT);
                String key = modern.group(2);
                switch (kind) {
                    case "song": return loadSong(key);
                    case "album": return loadCollection("album", key);
                    case "playlist": return loadCollection("playlist", key);
                    case "artist": return loadArtist(key);
                    default: return null;
                }
            }

            Matcher legacy = LEGACY_URL_PATTERN.matcher(id);
            if (legacy.matches()) {
                String kind = legacy.group(1).toLowerCase(Locale.ROOT);
                String key = legacy.group(2);
                return "bai-hat".equals(kind) ? loadSong(key) : loadCollection("playlist", key);
            }

            return null;
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("NhacCuaTui loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("NhacCuaTui lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
        }
    }

    public AudioItem loadSong(String key) throws IOException {
        Map<String, Object> data = fetchNuxtDataSection(BASE_URL + "/song/" + urlEncode(key));
        if (data == null) return AudioReference.NO_TRACK;
        Map<String, Object> detail = asMap(data.get("dataDetail:" + key));
        if (detail == null) {
            detail = findDetailMap(data, "dataDetail:");
        }
        if (detail == null || Boolean.TRUE.equals(detail.get("__detailUnavailable"))) {
            return AudioReference.NO_TRACK;
        }
        AudioTrack track = buildTrack(detail);
        return track != null ? track : AudioReference.NO_TRACK;
    }

    public AudioItem loadCollection(String kind, String key) throws IOException {
        Map<String, Object> data = fetchNuxtDataSection(BASE_URL + "/" + kind + "/" + urlEncode(key));
        if (data == null) return AudioReference.NO_TRACK;
        Map<String, Object> detail = asMap(data.get("dataDetail:" + key));
        if (detail == null) {
            detail = findDetailMap(data, "dataDetail:");
        }
        if (detail == null || Boolean.TRUE.equals(detail.get("__detailUnavailable"))) {
            return AudioReference.NO_TRACK;
        }
        String name = firstNonBlank(asString(detail.get("name")), asString(detail.get("title")), "NhacCuaTui Playlist");
        List<AudioTrack> tracks = buildTrackList(asList(detail.get("listSong")), Math.max(1, config.getPlaylistLoadLimit()));
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist(name, tracks, null, false);
    }

    public AudioItem loadArtist(String artistKey) throws IOException {
        Map<String, Object> data = fetchNuxtDataSection(BASE_URL + "/artist/" + urlEncode(artistKey));
        if (data == null) return AudioReference.NO_TRACK;
        Map<String, Object> detail = asMap(data.get("artistDataDetail"));
        if (detail == null) return AudioReference.NO_TRACK;
        String name = firstNonBlank(asString(detail.get("name")), asString(detail.get("fullName")), "NhacCuaTui Artist");
        List<AudioTrack> tracks = buildTrackList(asList(detail.get("listSong")), Math.max(1, config.getArtistLoadLimit()));
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist(name + " - NhacCuaTui", tracks, null, false);
    }

    public AudioItem searchTracks(String query) throws IOException {
        Map<String, Object> data = fetchNuxtDataSection(BASE_URL + "/tim-kiem/bai-hat?q=" + urlEncode(query));
        if (data == null) return AudioReference.NO_TRACK;
        Map<String, Object> resObj = asMap(data.get("search-category-result"));
        Map<String, Object> resData = asMap(resObj != null ? resObj.get("data") : null);
        List<Object> songs = asList(resData != null ? resData.get("songs") : null);
        List<AudioTrack> tracks = buildTrackList(songs, Math.max(1, config.getSearchLimit()));
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist("NhacCuaTui Search: " + query, tracks, null, true);
    }

    public List<String> fetchFreshStreamUrls(String key) {
        List<String> out = new ArrayList<>();
        try {
            Map<String, Object> data = fetchNuxtDataSection(BASE_URL + "/song/" + urlEncode(key));
            if (data == null) return out;
            Map<String, Object> detail = asMap(data.get("dataDetail:" + key));
            if (detail == null) detail = findDetailMap(data, "dataDetail:");
            if (detail == null) return out;

            List<Object> streamList = asList(detail.get("streamURL"));
            if (streamList == null) return out;

            String flacUrl = "";
            String hqUrl = "";
            String stdUrl = "";
            List<String> extraUrls = new ArrayList<>();

            for (Object itemObj : streamList) {
                Map<String, Object> item = asMap(itemObj);
                if (item == null) continue;
                boolean onlyVip = Boolean.TRUE.equals(item.get("onlyVIP"));
                long status = asLong(item.get("status"), 1L);
                String stream = asString(item.get("stream"));
                String type = asString(item.get("type")).toLowerCase(Locale.ROOT);
                if (onlyVip || status != 1L || (!stream.startsWith("http://") && !stream.startsWith("https://"))) {
                    continue;
                }
                if ("lossless".equals(type) || stream.contains(".flac")) {
                    flacUrl = stream;
                } else if ("320".equals(type) || stream.contains("_hq.mp3")) {
                    hqUrl = stream;
                } else if ("128".equals(type)) {
                    stdUrl = stream;
                } else {
                    extraUrls.add(stream);
                }
            }

            if (config.isPreferFlac() && !flacUrl.isEmpty()) out.add(flacUrl);
            if (!hqUrl.isEmpty()) out.add(hqUrl);
            if (!stdUrl.isEmpty()) out.add(stdUrl);
            if (!config.isPreferFlac() && !flacUrl.isEmpty()) out.add(flacUrl);
            out.addAll(extraUrls);
        } catch (Exception e) {
            log.debug("Failed to extract NCT stream URLs for {}: {}", key, e.getMessage());
        }
        return out;
    }

    private List<AudioTrack> buildTrackList(List<Object> items, int limit) {
        List<AudioTrack> tracks = new ArrayList<>();
        if (items == null) return tracks;
        for (Object obj : items) {
            if (tracks.size() >= limit) break;
            Map<String, Object> map = asMap(obj);
            if (map != null) {
                AudioTrack t = buildTrack(map);
                if (t != null) tracks.add(t);
            }
        }
        return tracks;
    }

    private AudioTrack buildTrack(Map<String, Object> song) {
        String key = asString(song.get("key"));
        if (key.isEmpty()) return null;
        String title = firstNonBlank(asString(song.get("name")), asString(song.get("title")), "NhacCuaTui Track " + key);
        String author = firstNonBlank(asString(song.get("artistName")), extractListArtistNames(song), "Unknown Artist");
        long durationSec = asLong(song.get("duration"), 0L);
        long durationMs = durationSec > 0 ? durationSec * 1000L : 0L;
        String artwork = firstNonBlank(asString(song.get("image")), asString(song.get("bgImage")));
        String uri = BASE_URL + "/song/" + key;

        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                key,
                false,
                uri,
                artwork.isEmpty() ? null : artwork,
                null
        );
        return new NhacCuaTuiAudioTrack(info, this);
    }

    private static String extractListArtistNames(Map<String, Object> song) {
        List<Object> artists = asList(song.get("listArtist"));
        if (artists == null || artists.isEmpty()) return "";
        List<String> names = new ArrayList<>();
        for (Object obj : artists) {
            Map<String, Object> a = asMap(obj);
            if (a != null) {
                String n = asString(a.get("name"));
                if (!n.isEmpty() && !names.contains(n)) names.add(n);
            }
        }
        return String.join(", ", names);
    }

    private static Map<String, Object> findDetailMap(Map<String, Object> data, String prefix) {
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (e.getKey() != null && e.getKey().startsWith(prefix)) {
                Map<String, Object> m = asMap(e.getValue());
                if (m != null) return m;
            }
        }
        return null;
    }

    private Map<String, Object> fetchNuxtDataSection(String pageUrl) throws IOException {
        String html = httpGetString(pageUrl);
        if (html == null || html.isEmpty()) return null;
        Matcher m = NUXT_SCRIPT_PATTERN.matcher(html);
        if (!m.find()) return null;
        Object parsed = SimpleJson.parse(m.group(1).trim());
        List<Object> arr = asList(parsed);
        if (arr == null || arr.isEmpty()) return null;
        Map<String, Object> root = asMap(NuxtDecoder.decode(arr));
        return root != null ? asMap(root.get("data")) : null;
    }

    private static String httpGetString(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "text/html,application/xhtml+xml");
        conn.setRequestProperty("Accept-Language", "vi-VN,vi;q=0.9,en;q=0.8");
        conn.setRequestProperty("Accept-Encoding", "gzip");

        int code = conn.getResponseCode();
        InputStream in = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return "";
        String enc = conn.getContentEncoding();
        if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
            in = new GZIPInputStream(in);
        }
        String body;
        try (InputStream stream = in) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            body = new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
        if (code == 404) return "";
        if (code >= 400) throw new IOException("NCT HTTP " + code + " for " + urlStr);
        return body;
    }

    private static final class NuxtDecoder {
        private final List<Object> arr;
        private final Map<Integer, Object> cache = new HashMap<>();
        private final Set<Integer> visiting = new HashSet<>();

        private NuxtDecoder(List<Object> arr) {
            this.arr = arr;
        }

        static Object decode(List<Object> arr) {
            return new NuxtDecoder(arr).resolveIndex(0);
        }

        private Object resolveIndex(int idx) {
            if (idx < 0 || idx >= arr.size()) return null;
            if (cache.containsKey(idx)) return cache.get(idx);
            if (!visiting.add(idx)) return null;

            Object raw = arr.get(idx);
            Object result;
            if (raw instanceof List) {
                @SuppressWarnings("unchecked")
                List<Object> list = (List<Object>) raw;
                if (list.size() == 2 && list.get(0) instanceof String) {
                    String tag = (String) list.get(0);
                    if ("ShallowReactive".equals(tag) || "Reactive".equals(tag) || "Ref".equals(tag) || "ShallowRef".equals(tag)) {
                        if (list.get(1) instanceof Number) {
                            result = resolveIndex(((Number) list.get(1)).intValue());
                            cache.put(idx, result);
                            visiting.remove(idx);
                            return result;
                        }
                    } else if ("Set".equals(tag)) {
                        List<Object> empty = new ArrayList<>();
                        cache.put(idx, empty);
                        visiting.remove(idx);
                        return empty;
                    } else if ("Null".equals(tag) || "Undefined".equals(tag) || "EmptyRef".equals(tag) || "EmptyShallowRef".equals(tag)) {
                        cache.put(idx, null);
                        visiting.remove(idx);
                        return null;
                    }
                }
                List<Object> out = new ArrayList<>(list.size());
                cache.put(idx, out);
                for (Object elem : list) {
                    out.add(resolveValue(elem));
                }
                result = out;
            } else if (raw instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> map = (Map<String, Object>) raw;
                Map<String, Object> out = new LinkedHashMap<>(map.size());
                cache.put(idx, out);
                for (Map.Entry<String, Object> entry : map.entrySet()) {
                    out.put(entry.getKey(), resolveValue(entry.getValue()));
                }
                result = out;
            } else {
                result = raw;
                cache.put(idx, result);
            }
            visiting.remove(idx);
            return result;
        }

        private Object resolveValue(Object v) {
            if (v instanceof Number) {
                return resolveIndex(((Number) v).intValue());
            }
            return v;
        }
    }

    private static String urlEncode(String val) {
        try { return URLEncoder.encode(val, StandardCharsets.UTF_8.name()); } catch (Exception e) { return val; }
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null) {
                String t = c.trim();
                if (!t.isEmpty() && !"null".equalsIgnoreCase(t)) return t;
            }
        }
        return "";
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object obj) { return (obj instanceof Map) ? (Map<String, Object>) obj : null; }
    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object obj) { return (obj instanceof List) ? (List<Object>) obj : null; }
    private static String asString(Object obj) { return obj == null ? "" : String.valueOf(obj).trim(); }
    private static long asLong(Object obj, long fallback) {
        if (obj instanceof Number) return ((Number) obj).longValue();
        if (obj instanceof String) {
            try { return Long.parseLong(((String) obj).trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Override public boolean isTrackEncodable(AudioTrack track) { return true; }
    @Override public void encodeTrack(AudioTrack track, DataOutput output) throws IOException {}
    @Override public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        return new NhacCuaTuiAudioTrack(trackInfo, this);
    }
    @Override public void shutdown() {
        httpAudioSourceManager.shutdown();
    }

    private static final class SimpleJson {
        private final String src;
        private int pos;
        private SimpleJson(String src) { this.src = src; }
        static Object parse(String json) {
            if (json == null || json.isEmpty()) return null;
            return new SimpleJson(json).readValue();
        }
        private void skipWhitespace() {
            while (pos < src.length()) {
                char ch = src.charAt(pos);
                if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') pos++; else break;
            }
        }
        private Object readValue() {
            skipWhitespace();
            if (pos >= src.length()) return null;
            char ch = src.charAt(pos);
            if (ch == '{') return readObject();
            if (ch == '[') return readArray();
            if (ch == '"') return readString();
            if (ch == 't' && src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (ch == 'f' && src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (ch == 'n' && src.startsWith("null", pos)) { pos += 4; return null; }
            return readNumber();
        }
        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; skipWhitespace();
            if (pos < src.length() && src.charAt(pos) == '}') { pos++; return map; }
            while (pos < src.length()) {
                skipWhitespace();
                if (pos >= src.length() || src.charAt(pos) != '"') break;
                String key = readString();
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ':') pos++;
                map.put(key, readValue());
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ',') pos++;
                else if (pos < src.length() && src.charAt(pos) == '}') { pos++; break; }
                else break;
            }
            return map;
        }
        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; skipWhitespace();
            if (pos < src.length() && src.charAt(pos) == ']') { pos++; return list; }
            while (pos < src.length()) {
                list.add(readValue());
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ',') pos++;
                else if (pos < src.length() && src.charAt(pos) == ']') { pos++; break; }
                else break;
            }
            return list;
        }
        private String readString() {
            StringBuilder sb = new StringBuilder();
            pos++;
            while (pos < src.length()) {
                char ch = src.charAt(pos++);
                if (ch == '"') return sb.toString();
                if (ch == '\\' && pos < src.length()) {
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 <= src.length()) {
                                try {
                                    sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                                    pos += 4;
                                } catch (NumberFormatException ignored) { sb.append("\\u"); }
                            }
                            break;
                        default: sb.append(esc); break;
                    }
                } else sb.append(ch);
            }
            return sb.toString();
        }
        private Number readNumber() {
            int start = pos; boolean isFloat = false;
            while (pos < src.length()) {
                char ch = src.charAt(pos);
                if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') {
                    if (ch == '.' || ch == 'e' || ch == 'E') isFloat = true;
                    pos++;
                } else break;
            }
            String token = src.substring(start, pos);
            try { return isFloat ? Double.valueOf(token) : Long.valueOf(token); } catch (NumberFormatException e) { return 0L; }
        }
    }
}
