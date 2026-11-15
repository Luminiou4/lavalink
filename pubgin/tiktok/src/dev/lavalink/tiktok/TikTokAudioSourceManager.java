package dev.lavalink.tiktok;

import com.sedmelluq.discord.lavaplayer.player.AudioLoadResultHandler;
import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
import com.sedmelluq.discord.lavaplayer.source.http.HttpAudioSourceManager;
import com.sedmelluq.discord.lavaplayer.tools.FriendlyException;
import com.sedmelluq.discord.lavaplayer.track.AudioItem;
import com.sedmelluq.discord.lavaplayer.track.AudioPlaylist;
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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class TikTokAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(TikTokAudioSourceManager.class);
    private static final Pattern TIKTOK_URL_PATTERN = Pattern.compile("^(https?://)?(www\\.|vt\\.|vm\\.|m\\.|v\\.)?tiktok\\.com/.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DOUYIN_URL_PATTERN = Pattern.compile("^(https?://)?([a-z0-9-]+\\.)?(douyin\\.com|iesdouyin\\.com)/.*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("/(?:video|photo)/(\\d+)");
    private static final Pattern DOUYIN_ID_PATTERN = Pattern.compile("(?:share/video/|/video/|modal_id=)(\\d+)");
    private static final Pattern BING_U_LINK_PATTERN = Pattern.compile("u=a1(aHR0[A-Za-z0-9_-]+)");
    private static final String SEARCH_PREFIX = "tiktoksearch:";
    private static final String DOUYIN_SEARCH_PREFIX = "douyinsearch:";
    private static final String DOUYIN_SHORT_SEARCH_PREFIX = "dysearch:";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String MOBILE_UA = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public TikTokAudioSourceManager() {
        this(null);
    }

    public TikTokAudioSourceManager(AudioPlayerManager manager) {
        this.httpAudioSourceManager = new HttpAudioSourceManager();
        if (manager != null) {
            this.audioPlayerManagerRef.set(manager);
        }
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
        if (manager != null) {
            audioPlayerManagerRef.compareAndSet(null, manager);
        }
        AudioPlayerManager effectiveMgr = manager != null ? manager : audioPlayerManagerRef.get();
        if (reference == null || reference.identifier == null) {
            return null;
        }
        String id = reference.identifier.trim();
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.startsWith(SEARCH_PREFIX)) {
            String query = id.substring(SEARCH_PREFIX.length()).trim();
            return query.isEmpty() ? null : searchTikTokOrDouyin(effectiveMgr, query, "TikTok Search: " + query, false);
        }
        if (lower.startsWith(DOUYIN_SEARCH_PREFIX)) {
            String query = id.substring(DOUYIN_SEARCH_PREFIX.length()).trim();
            return query.isEmpty() ? null : searchTikTokOrDouyin(effectiveMgr, query, "Douyin Search: " + query, true);
        }
        if (lower.startsWith(DOUYIN_SHORT_SEARCH_PREFIX)) {
            String query = id.substring(DOUYIN_SHORT_SEARCH_PREFIX.length()).trim();
            return query.isEmpty() ? null : searchTikTokOrDouyin(effectiveMgr, query, "Douyin Search: " + query, true);
        }
        if (DOUYIN_URL_PATTERN.matcher(id).matches()) {
            return loadDouyinUrl(effectiveMgr, id);
        }
        if (TIKTOK_URL_PATTERN.matcher(id).matches()) {
            return loadTikTokUrl(effectiveMgr, id);
        }
        return null;
    }

    private AudioItem loadTikTokUrl(AudioPlayerManager manager, String tiktokUrl) {
        try {
            log.info("Fetching TikTok metadata for: {}", tiktokUrl);
            String apiUrl = "https://www.tikwm.com/api/?url=" + URLEncoder.encode(tiktokUrl, StandardCharsets.UTF_8.name());
            Map<String, Object> root = fetchTikWmJson(apiUrl);
            if (root != null && asLong(root.get("code"), -1L) == 0L) {
                Map<String, Object> data = asMap(root.get("data"));
                if (data != null) {
                    TikTokAudioTrack track = buildTrackFromData(data, tiktokUrl, true);
                    if (track != null) {
                        return track;
                    }
                }
            }
            Map<String, Object> oembed = fetchOEmbed(tiktokUrl);
            if (oembed != null && manager != null) {
                String q = (asString(oembed.get("title")) + " " + asString(oembed.get("author_name"))).trim();
                if (!q.isEmpty()) {
                    AudioItem mirrored = delegateMirror(manager, q);
                    if (mirrored != null) return mirrored;
                }
            }
            log.warn("No playable audio URL found for TikTok: {}", tiktokUrl);
            return null;
        } catch (Exception e) {
            log.error("Failed to load TikTok track from {}: {}", tiktokUrl, e.getMessage());
            return null;
        }
    }

    private AudioItem loadDouyinUrl(AudioPlayerManager manager, String douyinUrl) {
        String fullUrl = douyinUrl.startsWith("http") ? douyinUrl : "https://" + douyinUrl;
        try {
            log.info("Fetching Douyin metadata for: {}", fullUrl);
            String resolvedUrl = resolveRedirects(fullUrl, MOBILE_UA);
            String awemeId = "";
            Matcher m = DOUYIN_ID_PATTERN.matcher(resolvedUrl);
            if (m.find()) {
                awemeId = m.group(1);
            } else {
                Matcher origM = DOUYIN_ID_PATTERN.matcher(fullUrl);
                if (origM.find()) {
                    awemeId = origM.group(1);
                }
            }

            if (!awemeId.isEmpty()) {
                AudioItem direct = loadDouyinSharePage(awemeId, resolvedUrl);
                if (direct != null) {
                    return direct;
                }
            }
            AudioItem tikwm = loadTikTokUrl(null, resolvedUrl);
            if (tikwm != null) {
                return tikwm;
            }
            if (manager != null && !awemeId.isEmpty()) {
                return delegateMirror(manager, "douyin " + awemeId);
            }
            return null;
        } catch (Exception e) {
            log.error("Failed to load Douyin track from {}: {}", fullUrl, e.getMessage());
            return loadTikTokUrl(manager, fullUrl);
        }
    }

    private AudioItem loadDouyinSharePage(String awemeId, String canonicalUrl) {
        try {
            String shareUrl = "https://www.iesdouyin.com/share/video/" + awemeId + "/";
            String html = fetchUrlString(shareUrl, "https://www.iesdouyin.com/", MOBILE_UA);
            int marker = html.indexOf("_ROUTER_DATA");
            if (marker < 0) {
                return null;
            }
            int eq = html.indexOf('=', marker);
            int brace = eq >= 0 ? html.indexOf('{', eq) : -1;
            if (brace < 0) {
                return null;
            }
            int endScript = html.indexOf("</script>", brace);
            String jsonRaw = (endScript > brace ? html.substring(brace, endScript) : html.substring(brace)).trim();
            while (jsonRaw.endsWith(";")) {
                jsonRaw = jsonRaw.substring(0, jsonRaw.length() - 1).trim();
            }

            Map<String, Object> root = asMap(SimpleJson.parse(jsonRaw));
            Map<String, Object> loaderData = asMap(root != null ? root.get("loaderData") : null);
            if (loaderData == null) {
                return null;
            }
            Map<String, Object> page = asMap(loaderData.get("video_(id)/page"));
            if (page == null) {
                for (Object val : loaderData.values()) {
                    Map<String, Object> candidate = asMap(val);
                    if (candidate != null && candidate.containsKey("videoInfoRes")) {
                        page = candidate;
                        break;
                    }
                }
            }
            Map<String, Object> videoInfoRes = asMap(page != null ? page.get("videoInfoRes") : null);
            List<Object> items = asList(videoInfoRes != null ? videoInfoRes.get("item_list") : null);
            if (items == null || items.isEmpty()) {
                return null;
            }
            Map<String, Object> item = asMap(items.get(0));
            if (item == null) {
                return null;
            }

            Map<String, Object> music = asMap(item.get("music"));
            Map<String, Object> playUrlObj = asMap(music != null ? music.get("play_url") : null);
            String musicUrl = firstUrlFromList(asList(playUrlObj != null ? playUrlObj.get("url_list") : null));

            Map<String, Object> video = asMap(item.get("video"));
            Map<String, Object> playAddr = asMap(video != null ? video.get("play_addr") : null);
            String videoUrl = firstUrlFromList(asList(playAddr != null ? playAddr.get("url_list") : null));
            if (!videoUrl.isEmpty()) {
                videoUrl = videoUrl.replace("playwm", "play");
            }

            String primary = !musicUrl.isEmpty() ? musicUrl : videoUrl;
            String fallback = (!musicUrl.isEmpty() && !videoUrl.isEmpty()) ? videoUrl : "";
            if (primary.isEmpty()) {
                return null;
            }

            Map<String, Object> authorObj = asMap(item.get("author"));
            String author = firstNonBlank(
                    authorObj != null ? asString(authorObj.get("nickname")) : "",
                    music != null ? asString(music.get("author")) : "",
                    "Douyin Creator"
            );
            String title = firstNonBlank(
                    asString(item.get("desc")),
                    music != null ? asString(music.get("title")) : "",
                    "Douyin #" + awemeId
            );
            Map<String, Object> coverObj = asMap(video != null ? video.get("cover") : null);
            Map<String, Object> musicCover = asMap(music != null ? music.get("cover_large") : null);
            String artwork = firstNonBlank(
                    firstUrlFromList(asList(coverObj != null ? coverObj.get("url_list") : null)),
                    firstUrlFromList(asList(musicCover != null ? musicCover.get("url_list") : null))
            );

            long vidDurMs = asLong(video != null ? video.get("duration") : null, 0L);
            if (vidDurMs <= 0) {
                long rawDur = asLong(item.get("duration"), 0L);
                vidDurMs = rawDur > 0 && rawDur < 1000 ? rawDur * 1000L : rawDur;
            }
            if (vidDurMs <= 0 && music != null) {
                long mSec = asLong(music.get("duration"), 0L);
                vidDurMs = mSec > 0 ? mSec * 1000L : 0L;
            }

            String finalUri = (canonicalUrl != null && !canonicalUrl.isEmpty())
                    ? canonicalUrl
                    : "https://www.douyin.com/video/" + awemeId;

            AudioTrackInfo info = new AudioTrackInfo(
                    title,
                    author,
                    Math.max(0L, vidDurMs),
                    awemeId,
                    false,
                    finalUri,
                    artwork.isEmpty() ? null : artwork,
                    null
            );
            log.info("Found Douyin stream: '{}' by '{}' ({}ms)", title, author, info.length);
            return new TikTokAudioTrack(info, primary, fallback, this);
        } catch (Exception e) {
            log.debug("Douyin _ROUTER_DATA parse failed for {}: {}", awemeId, e.getMessage());
            return null;
        }
    }

    private static String firstUrlFromList(List<Object> list) {
        if (list == null) return "";
        for (Object item : list) {
            String u = asString(item);
            if (u.startsWith("http")) return u;
        }
        return "";
    }

    private String resolveRedirects(String startUrl, String ua) {
        String current = startUrl;
        for (int hop = 0; hop < 6; hop++) {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(7000);
                conn.setReadTimeout(7000);
                conn.setRequestProperty("User-Agent", ua);
                int status = conn.getResponseCode();
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (status >= 300 && status < 400 && loc != null && !loc.isEmpty()) {
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                break;
            } catch (Exception ignored) {
                break;
            }
        }
        return current;
    }

    private AudioItem searchTikTokOrDouyin(AudioPlayerManager manager, String query, String playlistTitle, boolean isDouyin) {
        try {
            log.info("Searching {} for keyword: {}", isDouyin ? "Douyin" : "TikTok", query);
            String apiUrl = "https://www.tikwm.com/api/feed/search?keywords="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8.name())
                    + "&count=10&cursor=0&web=1&hd=1";
            Map<String, Object> root = null;
            try {
                root = fetchTikWmJson(apiUrl);
            } catch (IOException ioe) {
                log.debug("TikWM search unavailable ({}), trying fallback", ioe.getMessage());
            }
            Map<String, Object> data = (root != null && asLong(root.get("code"), -1L) == 0L) ? asMap(root.get("data")) : null;
            List<Object> videos = data != null ? asList(data.get("videos")) : null;
            if (videos != null && !videos.isEmpty()) {
                List<AudioTrack> tracks = new ArrayList<>();
                for (Object item : videos) {
                    if (tracks.size() >= 10) break;
                    Map<String, Object> video = asMap(item);
                    if (video == null) continue;
                    TikTokAudioTrack track = buildTrackFromData(video, null, false);
                    if (track != null) tracks.add(track);
                }
                if (!tracks.isEmpty()) {
                    return new BasicAudioPlaylist(playlistTitle, tracks, null, true);
                }
            }
        } catch (Exception e) {
            log.debug("TikWM search error for {}: {}", query, e.getMessage());
        }

        if (isDouyin) {
            List<AudioTrack> dyTracks = new ArrayList<>();
            for (String dyUrl : searchBingDouyinUrls(query, 3)) {
                Matcher idM = DOUYIN_ID_PATTERN.matcher(dyUrl);
                if (idM.find()) {
                    AudioItem item = loadDouyinSharePage(idM.group(1), dyUrl);
                    if (item instanceof AudioTrack) {
                        dyTracks.add((AudioTrack) item);
                    }
                }
            }
            if (!dyTracks.isEmpty()) {
                return new BasicAudioPlaylist(playlistTitle, dyTracks, null, true);
            }
        }

        if (manager != null) {
            AudioItem mirrored = delegateMirror(manager, query + (isDouyin ? " douyin" : " tiktok"));
            if (mirrored != null) {
                return mirrored;
            }
        }
        return AudioReference.NO_TRACK;
    }

    public List<String> searchBingDouyinUrls(String query, int limit) {
        Set<String> urls = new LinkedHashSet<>();
        try {
            String searchUrl = "https://www.bing.com/search?q="
                    + URLEncoder.encode("site:douyin.com/video " + query, StandardCharsets.UTF_8.name());
            String html = fetchUrlString(searchUrl, "https://www.bing.com/", USER_AGENT);
            Matcher m = BING_U_LINK_PATTERN.matcher(html);
            while (m.find() && urls.size() < limit) {
                try {
                    String b64 = m.group(1);
                    int mod = b64.length() % 4;
                    if (mod != 0) b64 += "====".substring(mod);
                    String decoded = new String(Base64.getUrlDecoder().decode(b64), StandardCharsets.UTF_8);
                    if (decoded.contains("douyin.com/video/")) {
                        urls.add(decoded);
                    }
                } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            log.debug("Bing Douyin discovery failed for {}: {}", query, e.getMessage());
        }
        return new ArrayList<>(urls);
    }

    private AudioItem delegateMirror(AudioPlayerManager manager, String query) {
        if (manager == null || query == null || query.trim().isEmpty()) {
            return null;
        }
        try {
            CompletableFuture<AudioItem> cf = new CompletableFuture<>();
            manager.loadItem("ytsearch:" + query.trim(), new AudioLoadResultHandler() {
                @Override public void trackLoaded(AudioTrack track) { cf.complete(track); }
                @Override public void playlistLoaded(AudioPlaylist playlist) { cf.complete(playlist); }
                @Override public void noMatches() { cf.complete(null); }
                @Override public void loadFailed(FriendlyException exception) { cf.complete(null); }
            });
            return cf.get();
        } catch (Exception e) {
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

        long durationMs = durationSec > 0 ? durationSec * 1000L : 0L;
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

    private Map<String, Object> fetchTikWmJson(String endpoint) throws IOException {
        for (int attempt = 0; attempt < 2; attempt++) {
            String raw = fetchJson(endpoint, "https://www.tikwm.com/");
            if (raw == null || raw.isEmpty()) {
                return null;
            }
            Map<String, Object> root = asMap(SimpleJson.parse(raw));
            if (root != null && asLong(root.get("code"), 0L) == -1L
                    && asString(root.get("msg")).toLowerCase(Locale.ROOT).contains("limit")
                    && attempt == 0) {
                try {
                    Thread.sleep(1150L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return root;
                }
                continue;
            }
            return root;
        }
        return null;
    }

    private String fetchJson(String endpoint, String referer) throws IOException {
        return fetchUrlString(endpoint, referer, USER_AGENT);
    }

    private String fetchUrlString(String endpoint, String referer, String ua) throws IOException {
        URL url = new URL(endpoint);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("User-Agent", ua);
        conn.setRequestProperty("Accept", "application/json, text/html, text/plain, */*");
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
