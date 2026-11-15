package dev.lavalink.tiktok;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.http.HttpAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioReference;
import com.sedmelluq.discord.lavaplayer.track.AudioTrack;
import com.sedmelluq.discord.lavaplayer.track.AudioTrackInfo;
import com.sedmelluq.discord.lavaplayer.track.BasicAudioPlaylist;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TikTokAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(TikTokAudioSourceManager.class);
    private static final Pattern TIKTOK_URL_PATTERN = Pattern.compile("^(https?://)?(www\\.|vt\\.|vm\\.|m\\.|v\\.)?tiktok\\.com/.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("/(?:video|photo)/(\\d+)");
    private static final String SEARCH_PREFIX = "tiktoksearch:";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private final HttpAudioSourceManager httpAudioSourceManager;

    public TikTokAudioSourceManager() {
        this.httpAudioSourceManager = new HttpAudioSourceManager();
    }

    public HttpAudioSourceManager getHttpAudioSourceManager() {
        return httpAudioSourceManager;
    }

    @Override
    public String getSourceName() {
        return "tiktok";
    }

    @Override
    public AudioItem loadItem(AudioPlayerManager manager, AudioReference reference) {
        if (reference == null || reference.identifier == null) {
            return null;
        }
        String id = reference.identifier.trim();
        if (id.startsWith(SEARCH_PREFIX)) {
            String query = id.substring(SEARCH_PREFIX.length()).trim();
            return query.isEmpty() ? null : searchTikTok(query);
        }
        if (TIKTOK_URL_PATTERN.matcher(id).matches()) {
            return loadTikTokUrl(id);
        }
        return null;
    }

    private AudioItem loadTikTokUrl(String tiktokUrl) {
        try {
            log.info("Fetching TikTok metadata for: {}", tiktokUrl);
            String apiUrl = "https://www.tikwm.com/api/?url=" + URLEncoder.encode(tiktokUrl, StandardCharsets.UTF_8.name());
            String raw = fetchJson(apiUrl, "https://www.tikwm.com/");
            if (raw == null || raw.isEmpty()) {
                log.warn("Empty response from TikWM for: {}", tiktokUrl);
                return null;
            }
            Map<String, Object> root = asMap(SimpleJson.parse(raw));
            if (root == null || asLong(root.get("code"), -1L) != 0L) {
                log.warn("TikWM API returned non-zero code {}: {}", root != null ? root.get("code") : null, tiktokUrl);
                return null;
            }
            Map<String, Object> data = asMap(root.get("data"));
            if (data == null) {
                return null;
            }

            TikTokAudioTrack track = buildTrackFromData(data, tiktokUrl, true);
            if (track == null) {
                log.warn("No playable audio URL found for TikTok: {}", tiktokUrl);
            }
            return track;
        } catch (Exception e) {
            log.error("Failed to load TikTok track from {}: {}", tiktokUrl, e.getMessage());
            return null;
        }
    }

    private AudioItem searchTikTok(String query) {
        try {
            log.info("Searching TikTok for keyword: {}", query);
            String apiUrl = "https://www.tikwm.com/api/feed/search?keywords="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                    + "&count=10&cursor=0&web=1&hd=1";
            String raw = fetchJson(apiUrl, "https://www.tikwm.com/");
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            Map<String, Object> root = asMap(SimpleJson.parse(raw));
            if (root == null || asLong(root.get("code"), -1L) != 0L) {
                return null;
            }
            Map<String, Object> data = asMap(root.get("data"));
            List<Object> videos = data != null ? asList(data.get("videos")) : null;
            if (videos == null || videos.isEmpty()) {
                return null;
            }

            List<AudioTrack> tracks = new ArrayList<>();
            for (Object item : videos) {
                if (tracks.size() >= 10) {
                    break;
                }
                Map<String, Object> video = asMap(item);
                if (video == null) {
                    continue;
                }
                TikTokAudioTrack track = buildTrackFromData(video, null, false);
                if (track != null) {
                    tracks.add(track);
                }
            }
            if (tracks.isEmpty()) {
                return null;
            }
            return new BasicAudioPlaylist("TikTok Search: " + query, tracks, null, true);
        } catch (Exception e) {
            log.error("Failed to search TikTok for {}: {}", query, e.getMessage());
            return null;
        }
    }

    private TikTokAudioTrack buildTrackFromData(Map<String, Object> data, String inputUrl, boolean allowOEmbedFallback) {
        Map<String, Object> authorObj = asMap(data.get("author"));
        Map<String, Object> musicInfo = asMap(data.get("music_info"));

        String videoId = firstNonBlank(asString(data.get("id")), asString(data.get("video_id")));
        if (videoId.isEmpty() && inputUrl != null) {
            Matcher m = VIDEO_ID_PATTERN.matcher(inputUrl);
            if (m.find()) {
                videoId = m.group(1);
            }
        }

        String uniqueId = authorObj != null ? asString(authorObj.get("unique_id")) : "";
        String canonicalUri = inputUrl != null && !inputUrl.isEmpty() ? inputUrl : "";
        if (canonicalUri.isEmpty() && !videoId.isEmpty()) {
            if (!uniqueId.isEmpty()) {
                canonicalUri = "https://www.tiktok.com/@" + uniqueId + "/video/" + videoId;
            } else {
                canonicalUri = "https://www.tiktok.com/video/" + videoId;
            }
        }

        String musicUrl = normalizeMediaUrl(firstNonBlank(
                asString(data.get("music")),
                musicInfo != null ? asString(musicInfo.get("play")) : ""
        ));
        String playUrl = normalizeMediaUrl(firstNonBlank(
                asString(data.get("play")),
                asString(data.get("wmplay"))
        ));

        String playbackUrl;
        String fallbackUrl;
        long videoDurSec = asLong(data.get("duration"), 0L);
        long musicDurSec = musicInfo != null ? asLong(musicInfo.get("duration"), 0L) : 0L;
        long durationSec;

        if (!musicUrl.isEmpty()) {
            playbackUrl = musicUrl;
            fallbackUrl = playUrl;
            durationSec = musicDurSec > 0 ? musicDurSec : videoDurSec;
        } else {
            playbackUrl = playUrl;
            fallbackUrl = "";
            durationSec = videoDurSec > 0 ? videoDurSec : musicDurSec;
        }
        if (playbackUrl.isEmpty()) {
            return null;
        }

        String title = firstNonBlank(
                asString(data.get("title")),
                musicInfo != null ? asString(musicInfo.get("title")) : ""
        );
        String author = firstNonBlank(
                authorObj != null ? asString(authorObj.get("nickname")) : "",
                uniqueId.isEmpty() ? "" : "@" + uniqueId,
                musicInfo != null ? asString(musicInfo.get("author")) : ""
        );
        String artworkUrl = normalizeMediaUrl(firstNonBlank(
                asString(data.get("cover")),
                asString(data.get("origin_cover")),
                asString(data.get("ai_dynamic_cover")),
                musicInfo != null ? asString(musicInfo.get("cover")) : "",
                authorObj != null ? asString(authorObj.get("avatar")) : ""
        ));

        if (allowOEmbedFallback && !canonicalUri.isEmpty() && (title.isEmpty() || author.isEmpty() || artworkUrl.isEmpty())) {
            Map<String, Object> oembed = fetchOEmbed(canonicalUri);
            if (oembed != null) {
                if (title.isEmpty()) {
                    title = asString(oembed.get("title"));
                }
                if (author.isEmpty()) {
                    String oembedAuthor = asString(oembed.get("author_name"));
                    String oembedHandle = asString(oembed.get("author_unique_id"));
                    author = firstNonBlank(oembedAuthor, oembedHandle.isEmpty() ? "" : "@" + oembedHandle);
                }
                if (artworkUrl.isEmpty()) {
                    artworkUrl = normalizeMediaUrl(asString(oembed.get("thumbnail_url")));
                }
            }
        }

        if (title.isEmpty()) {
            title = videoId.isEmpty() ? "TikTok Audio" : "TikTok #" + videoId;
        }
        if (author.isEmpty()) {
            author = "TikTok Creator";
        }
        if (artworkUrl.isEmpty()) {
            artworkUrl = null;
        }

        long durationMs = durationSec > 0 ? durationSec * 1000L : -1L;
        String identifier = !videoId.isEmpty() ? videoId : canonicalUri;

        log.info("Found TikTok stream: '{}' by '{}' ({}ms) -> {}", title, author, durationMs, playbackUrl);
        AudioTrackInfo info = new AudioTrackInfo(title, author, durationMs, identifier, false, canonicalUri, artworkUrl, null);
        return new TikTokAudioTrack(info, playbackUrl, fallbackUrl, this);
    }

    private Map<String, Object> fetchOEmbed(String tiktokUrl) {
        try {
            String endpoint = "https://www.tiktok.com/oembed?url=" + URLEncoder.encode(tiktokUrl, StandardCharsets.UTF_8.name());
            String raw = fetchJson(endpoint, "https://www.tiktok.com/");
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            return asMap(SimpleJson.parse(raw));
        } catch (Exception ignored) {
            return null;
        }
    }

    private String fetchJson(String endpoint, String referer) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "application/json, text/plain, */*");
        if (referer != null && !referer.isEmpty()) {
            conn.setRequestProperty("Referer", referer);
        }

        int status = conn.getResponseCode();
        if (status >= 400) {
            throw new IOException("HTTP status " + status);
        }

        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private static String normalizeMediaUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (trimmed.startsWith("//")) {
            return "https:" + trimmed;
        }
        if (trimmed.startsWith("/")) {
            return "https://www.tikwm.com" + trimmed;
        }
        return trimmed;
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null) {
                String trimmed = c.trim();
                if (!trimmed.isEmpty() && !"null".equalsIgnoreCase(trimmed)) {
                    return trimmed;
                }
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
        if (obj == null) {
            return "";
        }
        return String.valueOf(obj).trim();
    }

    private static long asLong(Object obj, long fallback) {
        if (obj instanceof Number) {
            return ((Number) obj).longValue();
        }
        if (obj instanceof String) {
            try {
                return Long.parseLong(((String) obj).trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    @Override
    public boolean isTrackEncodable(AudioTrack track) {
        return true;
    }

    @Override
    public void encodeTrack(AudioTrack track, DataOutput output) throws IOException {
        TikTokAudioTrack tk = (TikTokAudioTrack) track;
        String combined = tk.getPlaybackUrl();
        if (tk.getFallbackUrl() != null && !tk.getFallbackUrl().isEmpty()) {
            combined = combined + "\n" + tk.getFallbackUrl();
        }
        output.writeUTF(combined);
    }

    @Override
    public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String combined = input.readUTF();
        int sep = combined.indexOf('\n');
        String primary = sep >= 0 ? combined.substring(0, sep) : combined;
        String fallback = sep >= 0 ? combined.substring(sep + 1) : "";
        return new TikTokAudioTrack(trackInfo, primary, fallback, this);
    }

    @Override
    public void shutdown() {
        httpAudioSourceManager.shutdown();
    }

    private static final class SimpleJson {
        private final String src;
        private int pos;

        private SimpleJson(String src) {
            this.src = src;
        }

        static Object parse(String json) {
            if (json == null || json.isEmpty()) {
                return null;
            }
            SimpleJson p = new SimpleJson(json);
            return p.readValue();
        }

        private void skipWhitespace() {
            while (pos < src.length()) {
                char ch = src.charAt(pos);
                if (ch == ' ' || ch == '\t' || ch == '\r' || ch == '\n') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private Object readValue() {
            skipWhitespace();
            if (pos >= src.length()) {
                return null;
            }
            char ch = src.charAt(pos);
            if (ch == '{') {
                return readObject();
            }
            if (ch == '[') {
                return readArray();
            }
            if (ch == '"') {
                return readString();
            }
            if (ch == 't' && src.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (ch == 'f' && src.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            if (ch == 'n' && src.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            return readNumber();
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            skipWhitespace();
            if (pos < src.length() && src.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (pos < src.length()) {
                skipWhitespace();
                if (pos >= src.length() || src.charAt(pos) != '"') {
                    break;
                }
                String key = readString();
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ':') {
                    pos++;
                }
                Object val = readValue();
                map.put(key, val);
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ',') {
                    pos++;
                } else if (pos < src.length() && src.charAt(pos) == '}') {
                    pos++;
                    break;
                } else {
                    break;
                }
            }
            return map;
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            skipWhitespace();
            if (pos < src.length() && src.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (pos < src.length()) {
                list.add(readValue());
                skipWhitespace();
                if (pos < src.length() && src.charAt(pos) == ',') {
                    pos++;
                } else if (pos < src.length() && src.charAt(pos) == ']') {
                    pos++;
                    break;
                } else {
                    break;
                }
            }
            return list;
        }

        private String readString() {
            StringBuilder sb = new StringBuilder();
            pos++; // '"'
            while (pos < src.length()) {
                char ch = src.charAt(pos++);
                if (ch == '"') {
                    return sb.toString();
                }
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
                                String hex = src.substring(pos, pos + 4);
                                try {
                                    sb.append((char) Integer.parseInt(hex, 16));
                                    pos += 4;
                                } catch (NumberFormatException ignored) {
                                    sb.append("\\u");
                                }
                            }
                            break;
                        default:
                            sb.append(esc);
                            break;
                    }
                } else {
                    sb.append(ch);
                }
            }
            return sb.toString();
        }

        private Number readNumber() {
            int start = pos;
            boolean isFloat = false;
            while (pos < src.length()) {
                char ch = src.charAt(pos);
                if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') {
                    if (ch == '.' || ch == 'e' || ch == 'E') {
                        isFloat = true;
                    }
                    pos++;
                } else {
                    break;
                }
            }
            String token = src.substring(start, pos);
            try {
                return isFloat ? Double.valueOf(token) : Long.valueOf(token);
            } catch (NumberFormatException e) {
                return 0L;
            }
        }
    }
}
