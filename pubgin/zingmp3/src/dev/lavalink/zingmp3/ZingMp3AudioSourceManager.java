package dev.lavalink.zingmp3;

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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class ZingMp3AudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(ZingMp3AudioSourceManager.class);

    public static final String SEARCH_PREFIX = "zmp3search:";
    public static final String SHORT_SEARCH_PREFIX = "zmsearch:";
    public static final String TRACK_PREFIX = "zmp3track:";
    public static final String ALBUM_PREFIX = "zmp3album:";
    public static final String PLAYLIST_PREFIX = "zmp3playlist:";
    public static final String ARTIST_PREFIX = "zmp3artist:";
    public static final String CHART_PREFIX = "zmp3chart:";

    private static final String BASE_URL = "https://zingmp3.vn";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern MEDIA_URL_PATTERN = Pattern.compile(
            "^https?://(?:(?:www|m)\\.)?(?:zingmp3\\.vn|mp3\\.zing\\.vn)/(bai-hat|album|playlist)/[^/]+/([A-Za-z0-9]+)\\.html(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ARTIST_URL_PATTERN = Pattern.compile(
            "^https?://(?:(?:www|m)\\.)?(?:zingmp3\\.vn|mp3\\.zing\\.vn)/(?:nghe-si/)?(?!bai-hat/|album/|playlist/|zing-chart|tim-kiem|video-clip|top100|chu-de|hub|radio|api/)([A-Za-z0-9._-]+?)(?:/(?:bai-hat|album|single|video|tieu-su))?(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern CHART_URL_PATTERN = Pattern.compile(
            "^https?://(?:(?:www|m)\\.)?(?:zingmp3\\.vn|mp3\\.zing\\.vn)/zing-chart(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<String> HASHED_KEYS = Arrays.asList("ctime", "id", "type", "page", "count", "version");

    private final ZingMp3Config config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();
    private final ConcurrentHashMap<String, String> cookies = new ConcurrentHashMap<>();
    private final Object sessionLock = new Object();

    private volatile boolean sessionReady = false;
    private volatile long sessionRefreshedAtMs = 0L;
    private volatile long clockOffsetMs = 0L;

    public ZingMp3AudioSourceManager(ZingMp3Config config, AudioPlayerManager manager) {
        this.config = config != null ? config : new ZingMp3Config();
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
        return "zingmp3";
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
            if (lower.startsWith(SHORT_SEARCH_PREFIX)) {
                String q = id.substring(SHORT_SEARCH_PREFIX.length()).trim();
                return q.isEmpty() ? AudioReference.NO_TRACK : searchTracks(q);
            }
            if (lower.startsWith(TRACK_PREFIX)) {
                String tid = id.substring(TRACK_PREFIX.length()).trim();
                return tid.isEmpty() ? AudioReference.NO_TRACK : loadTrack(tid);
            }
            if (lower.startsWith(ALBUM_PREFIX)) {
                String aid = id.substring(ALBUM_PREFIX.length()).trim();
                return aid.isEmpty() ? AudioReference.NO_TRACK : loadPlaylist(aid);
            }
            if (lower.startsWith(PLAYLIST_PREFIX)) {
                String pid = id.substring(PLAYLIST_PREFIX.length()).trim();
                return pid.isEmpty() ? AudioReference.NO_TRACK : loadPlaylist(pid);
            }
            if (lower.startsWith(ARTIST_PREFIX)) {
                String alias = id.substring(ARTIST_PREFIX.length()).trim();
                return alias.isEmpty() ? AudioReference.NO_TRACK : loadArtist(alias);
            }
            if (lower.equals("zmp3chart") || lower.startsWith(CHART_PREFIX) || CHART_URL_PATTERN.matcher(id).matches()) {
                return loadChart();
            }

            Matcher mediaM = MEDIA_URL_PATTERN.matcher(id);
            if (mediaM.matches()) {
                String kind = mediaM.group(1).toLowerCase(Locale.ROOT);
                String encodeId = mediaM.group(2);
                if ("bai-hat".equals(kind)) {
                    return loadTrack(encodeId);
                }
                return loadPlaylist(encodeId);
            }

            Matcher artM = ARTIST_URL_PATTERN.matcher(id);
            if (artM.matches()) {
                return loadArtist(artM.group(1));
            }
            return null;
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Zing MP3 loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("Zing MP3 lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
        }
    }

    public AudioItem loadTrack(String encodeId) throws IOException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("id", encodeId);
        Map<String, Object> root = apiGet("/api/v2/song/get/info", params);
        Map<String, Object> data = asMap(root != null ? root.get("data") : null);
        if (data == null) {
            return AudioReference.NO_TRACK;
        }
        AudioTrack track = buildTrack(data);
        return track != null ? track : AudioReference.NO_TRACK;
    }

    public AudioItem loadPlaylist(String encodeId) throws IOException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("id", encodeId);
        Map<String, Object> root = apiGet("/api/v2/page/get/playlist", params);
        Map<String, Object> data = asMap(root != null ? root.get("data") : null);
        if (data == null) {
            return AudioReference.NO_TRACK;
        }
        String title = firstNonBlank(asString(data.get("title")), "Zing MP3 Playlist");
        Map<String, Object> songObj = asMap(data.get("song"));
        List<Object> items = asList(songObj != null ? songObj.get("items") : null);
        List<AudioTrack> tracks = buildTrackList(items, Math.max(1, config.getPlaylistLoadLimit()));
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist(title, tracks, null, false);
    }

    public AudioItem loadArtist(String alias) throws IOException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("alias", alias);
        Map<String, Object> root = apiGet("/api/v2/page/get/artist", params);
        Map<String, Object> data = asMap(root != null ? root.get("data") : null);
        if (data == null) {
            return AudioReference.NO_TRACK;
        }
        String name = firstNonBlank(asString(data.get("name")), alias);
        List<Object> sections = asList(data.get("sections"));
        List<AudioTrack> tracks = new ArrayList<>();
        int limit = Math.max(1, config.getArtistLoadLimit());
        if (sections != null) {
            for (Object secObj : sections) {
                Map<String, Object> sec = asMap(secObj);
                if (sec != null && "song".equalsIgnoreCase(asString(sec.get("sectionType")))) {
                    tracks.addAll(buildTrackList(asList(sec.get("items")), limit - tracks.size()));
                    if (tracks.size() >= limit) {
                        break;
                    }
                }
            }
        }
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist(name + " - Zing MP3", tracks, null, false);
    }

    public AudioItem loadChart() throws IOException {
        Map<String, Object> root = apiGet("/api/v2/page/get/chart-home", Collections.emptyMap());
        Map<String, Object> data = asMap(root != null ? root.get("data") : null);
        Map<String, Object> rtChart = asMap(data != null ? data.get("RTChart") : null);
        List<Object> items = asList(rtChart != null ? rtChart.get("items") : null);
        List<AudioTrack> tracks = buildTrackList(items, Math.max(1, config.getPlaylistLoadLimit()));
        return tracks.isEmpty() ? AudioReference.NO_TRACK : new BasicAudioPlaylist("#zingchart Top Tracks", tracks, null, false);
    }

    public AudioItem searchTracks(String query) throws IOException {
        int limit = Math.max(1, config.getSearchLimit());
        Map<String, String> params = new LinkedHashMap<>();
        params.put("q", query);
        params.put("type", "song");
        params.put("page", "1");
        params.put("count", String.valueOf(limit));
        Map<String, Object> root = apiGet("/api/v2/search", params);
        Map<String, Object> data = asMap(root != null ? root.get("data") : null);
        List<Object> items = asList(data != null ? data.get("items") : null);
        List<AudioTrack> tracks = buildTrackList(items, limit);
        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist("Zing MP3 Search: " + query, tracks, null, true);
    }

    public String fetchPlayableStreamUrl(String encodeId) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("id", encodeId);
            Map<String, Object> root = apiGet("/api/v2/song/get/streaming", params);
            if (root == null || asLong(root.get("err"), -1L) != 0L) {
                return "";
            }
            Map<String, Object> data = asMap(root.get("data"));
            if (data == null) {
                return "";
            }
            String u320 = asString(data.get("320"));
            String u128 = asString(data.get("128"));
            if ("128".equals(config.getPreferredQuality())) {
                if (isHttpUrl(u128)) return u128;
                if (isHttpUrl(u320)) return u320;
            } else {
                if (isHttpUrl(u320)) return u320;
                if (isHttpUrl(u128)) return u128;
            }
            return "";
        } catch (Exception e) {
            log.debug("Failed to fetch Zing MP3 streaming URL for {}: {}", encodeId, e.getMessage());
            return "";
        }
    }

    private List<AudioTrack> buildTrackList(List<Object> items, int limit) {
        List<AudioTrack> tracks = new ArrayList<>();
        if (items == null) {
            return tracks;
        }
        for (Object obj : items) {
            if (tracks.size() >= limit) {
                break;
            }
            Map<String, Object> map = asMap(obj);
            if (map != null) {
                AudioTrack t = buildTrack(map);
                if (t != null) {
                    tracks.add(t);
                }
            }
        }
        return tracks;
    }

    private AudioTrack buildTrack(Map<String, Object> song) {
        String id = asString(song.get("encodeId"));
        if (id.isEmpty()) {
            return null;
        }
        String title = firstNonBlank(asString(song.get("title")), "Zing MP3 Track " + id);
        String author = firstNonBlank(asString(song.get("artistsNames")), "Unknown Artist");
        long durationSec = asLong(song.get("duration"), 0L);
        long durationMs = durationSec > 0 ? durationSec * 1000L : 0L;
        String artwork = firstNonBlank(asString(song.get("thumbnailM")), asString(song.get("thumbnail")));
        String link = asString(song.get("link"));
        String uri = link.startsWith("/") ? (BASE_URL + link) : (BASE_URL + "/bai-hat/" + id + ".html");

        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                id,
                false,
                uri,
                artwork.isEmpty() ? null : artwork,
                null
        );
        return new ZingMp3AudioTrack(info, this);
    }

    private void ensureSession(boolean forceRefresh) throws IOException {
        long now = System.currentTimeMillis();
        if (!forceRefresh && sessionReady && (now - sessionRefreshedAtMs) < 1800_000L) {
            return;
        }
        synchronized (sessionLock) {
            now = System.currentTimeMillis();
            if (!forceRefresh && sessionReady && (now - sessionRefreshedAtMs) < 1800_000L) {
                return;
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(BASE_URL + "/").openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept-Encoding", "gzip");
            conn.getResponseCode();
            captureResponseMetadata(conn);
            readAllAndClose(conn);
            sessionReady = true;
            sessionRefreshedAtMs = System.currentTimeMillis();
        }
    }

    private Map<String, Object> apiGet(String apiPath, Map<String, String> queryParams) throws IOException {
        ensureSession(false);
        Map<String, Object> res = executeSignedGet(apiPath, queryParams);
        if (res == null || asLong(res.get("err"), 0L) == -116L) {
            ensureSession(true);
            res = executeSignedGet(apiPath, queryParams);
        }
        return res;
    }

    private Map<String, Object> executeSignedGet(String apiPath, Map<String, String> extraParams) throws IOException {
        long serverNowSec = (System.currentTimeMillis() + clockOffsetMs) / 1000L;
        String ctime = String.valueOf(serverNowSec);
        String version = config.getAppVersion();

        Map<String, String> fullParams = new LinkedHashMap<>(extraParams);
        fullParams.put("ctime", ctime);
        fullParams.put("version", version);

        TreeMap<String, String> hashed = new TreeMap<>();
        for (String key : HASHED_KEYS) {
            String val = fullParams.get(key);
            if (val != null && !val.isEmpty()) {
                hashed.put(key, val);
            }
        }
        StringBuilder hashInput = new StringBuilder();
        for (Map.Entry<String, String> e : hashed.entrySet()) {
            hashInput.append(e.getKey()).append('=').append(e.getValue());
        }

        String sha256Hex = sha256Hex(hashInput.toString());
        String sig = hmacSha512Hex(apiPath + sha256Hex, config.getSecretKey());

        fullParams.put("sig", sig);
        fullParams.put("apiKey", config.getApiKey());

        StringBuilder urlBuilder = new StringBuilder(BASE_URL).append(apiPath).append('?');
        boolean first = true;
        for (Map.Entry<String, String> e : fullParams.entrySet()) {
            if (!first) urlBuilder.append('&');
            first = false;
            urlBuilder.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue()));
        }

        HttpURLConnection conn = (HttpURLConnection) new URL(urlBuilder.toString()).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Referer", BASE_URL + "/");
        conn.setRequestProperty("Accept", "application/json, text/plain, */*");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        String cookieHeader = buildCookieHeader();
        if (!cookieHeader.isEmpty()) {
            conn.setRequestProperty("Cookie", cookieHeader);
        }

        captureResponseMetadata(conn);
        String body = readAllAndClose(conn);
        return asMap(SimpleJson.parse(body));
    }

    private void captureResponseMetadata(HttpURLConnection conn) {
        String dateHdr = conn.getHeaderField("Date");
        if (dateHdr != null && !dateHdr.isEmpty()) {
            try {
                long srvMs = ZonedDateTime.parse(dateHdr.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
                this.clockOffsetMs = srvMs - System.currentTimeMillis();
            } catch (Exception ignored) {
            }
        }
        Map<String, List<String>> hdrs = conn.getHeaderFields();
        if (hdrs == null) return;
        for (Map.Entry<String, List<String>> entry : hdrs.entrySet()) {
            if (entry.getKey() != null && "Set-Cookie".equalsIgnoreCase(entry.getKey()) && entry.getValue() != null) {
                for (String rawCookie : entry.getValue()) {
                    int semi = rawCookie.indexOf(';');
                    String kv = semi >= 0 ? rawCookie.substring(0, semi) : rawCookie;
                    int eq = kv.indexOf('=');
                    if (eq > 0) {
                        cookies.put(kv.substring(0, eq).trim(), kv.substring(eq + 1).trim());
                    }
                }
            }
        }
    }

    private String buildCookieHeader() {
        if (cookies.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : cookies.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String readAllAndClose(HttpURLConnection conn) throws IOException {
        int code = conn.getResponseCode();
        InputStream in = (code >= 400) ? conn.getErrorStream() : conn.getInputStream();
        if (in == null) return "";
        String enc = conn.getContentEncoding();
        if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
            in = new GZIPInputStream(in);
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = stream.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String sha256Hex(String input) throws IOException {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IOException("SHA-256 error", e);
        }
    }

    private static String hmacSha512Hex(String data, String key) throws IOException {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            return toHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IOException("HMAC-SHA512 error", e);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static boolean isHttpUrl(String u) {
        return u != null && (u.startsWith("http://") || u.startsWith("https://"));
    }

    private static String urlEncode(String val) {
        try {
            return URLEncoder.encode(val, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return val;
        }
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
    private static Map<String, Object> asMap(Object obj) {
        return (obj instanceof Map) ? (Map<String, Object>) obj : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object obj) {
        return (obj instanceof List) ? (List<Object>) obj : null;
    }

    private static String asString(Object obj) {
        return obj == null ? "" : String.valueOf(obj).trim();
    }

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
        return new ZingMp3AudioTrack(trackInfo, this);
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
