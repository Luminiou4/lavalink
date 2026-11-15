package dev.lavalink.instagram;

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
import org.apache.http.HttpRequestInterceptor;
import org.apache.http.client.config.RequestConfig;
import org.apache.http.config.SocketConfig;
import org.apache.http.impl.client.DefaultHttpRequestRetryHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public class InstagramAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(InstagramAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "igsearch:";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern IG_URL_PATTERN = Pattern.compile(
            "^(?:https?://)?(?:(?:www|m)\\.)?(?:instagram\\.com|instagr\\.am)/(?:[^/]+/)?(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern MPD_FIELD = Pattern.compile("\"video_dash_manifest\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern MPD_DURATION = Pattern.compile("mediaPresentationDuration=\"([^\"]+)\"");
    private static final Pattern MPD_AUDIO_URL = Pattern.compile("contentType=\"audio\".*?<BaseURL>(.*?)</BaseURL>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern VIDEO_VERSIONS = Pattern.compile("\"video_versions\":\\[\\{[^\\]]*?\"url\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern USERNAME_PAT = Pattern.compile("\"username\":\"([^\"]+)\"");

    private final InstagramConfig config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public InstagramAudioSourceManager(InstagramConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new InstagramConfig();
        this.httpAudioSourceManager = new HttpAudioSourceManager();
        this.httpAudioSourceManager.configureRequests(req -> RequestConfig.copy(req)
                .setConnectTimeout(10_000)
                .setConnectionRequestTimeout(10_000)
                .setSocketTimeout(20_000)
                .build());
        this.httpAudioSourceManager.configureBuilder(builder -> builder
                .setUserAgent(USER_AGENT)
                .setMaxConnTotal(64)
                .setMaxConnPerRoute(16)
                .setDefaultSocketConfig(SocketConfig.custom()
                        .setSoTimeout(20_000)
                        .setRcvBufSize(65_536)
                        .setSndBufSize(65_536)
                        .setTcpNoDelay(true)
                        .setSoKeepAlive(true)
                        .build())
                .setRetryHandler(new DefaultHttpRequestRetryHandler(3, true))
                .addInterceptorFirst((HttpRequestInterceptor) (request, context) -> {
                    if (!request.containsHeader("Referer")) {
                        request.addHeader("Referer", "https://www.instagram.com/");
                    }
                    if (!request.containsHeader("Accept")) {
                        request.addHeader("Accept", "*/*");
                    }
                }));
        if (manager != null) {
            this.audioPlayerManagerRef.set(manager);
        }
    }

    public HttpAudioSourceManager getHttpAudioSourceManager() { return httpAudioSourceManager; }
    public AudioPlayerManager getAudioPlayerManager() { return audioPlayerManagerRef.get(); }
    public List<String> getProviders() { return config.getProviders(); }

    @Override
    public String getSourceName() {
        return "instagram";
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
                return q.isEmpty() ? AudioReference.NO_TRACK : delegateSearch(manager, q);
            }

            Matcher m = IG_URL_PATTERN.matcher(id);
            if (!m.matches()) {
                return null;
            }
            String shortcode = m.group(1);
            String targetUrl = id.startsWith("http") ? id : ("https://www.instagram.com/reel/" + shortcode + "/");
            return loadMedia(shortcode, targetUrl);
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Instagram loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("Instagram lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
        }
    }

    private AudioItem delegateSearch(AudioPlayerManager manager, String query) {
        if (manager == null) return AudioReference.NO_TRACK;
        for (String p : config.getProviders()) {
            if (p == null || p.trim().isEmpty()) continue;
            try {
                CompletableFuture<AudioItem> cf = new CompletableFuture<>();
                manager.loadItem(p.replace("%QUERY%", query), new AudioLoadResultHandler() {
                    @Override public void trackLoaded(AudioTrack track) { cf.complete(track); }
                    @Override public void playlistLoaded(AudioPlaylist playlist) { cf.complete(playlist); }
                    @Override public void noMatches() { cf.complete(null); }
                    @Override public void loadFailed(FriendlyException exception) { cf.complete(null); }
                });
                AudioItem res = cf.get(12, TimeUnit.SECONDS);
                if (res != null) return res;
            } catch (Exception ignored) {}
        }
        return AudioReference.NO_TRACK;
    }

    public AudioItem loadMedia(String shortcode, String canonicalUrl) throws IOException {
        String html = httpGetSsr(canonicalUrl);
        if (html == null || html.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        String audioDashUrl = "";
        String videoProgUrl = "";
        long durationMs = 0L;

        Matcher mpdM = MPD_FIELD.matcher(html);
        if (mpdM.find()) {
            String mpd = unescapeJsonString(mpdM.group(1));
            Matcher dm = MPD_DURATION.matcher(mpd);
            if (dm.find()) {
                durationMs = parseIsoDurationMs(dm.group(1));
            }
            Matcher am = MPD_AUDIO_URL.matcher(mpd);
            if (am.find()) {
                audioDashUrl = am.group(1).replace("&amp;", "&").trim();
            }
        }

        Matcher vvM = VIDEO_VERSIONS.matcher(html);
        if (vvM.find()) {
            videoProgUrl = unescapeJsonString(vvM.group(1)).trim();
        }

        String primary = (config.isPreferAudioDash() && !audioDashUrl.isEmpty()) ? audioDashUrl : videoProgUrl;
        String fallback = (config.isPreferAudioDash() && !audioDashUrl.isEmpty()) ? videoProgUrl : audioDashUrl;

        String ogTitle = extractMeta(html, "og:title");
        String ogDesc = extractMeta(html, "og:description");
        String ogImage = extractMeta(html, "og:image");

        String author = "";
        if (!ogTitle.isEmpty()) {
            int onIg = ogTitle.indexOf(" on Instagram:");
            if (onIg > 0) {
                author = ogTitle.substring(0, onIg).trim();
            }
        }
        if (author.isEmpty()) {
            Matcher um = USERNAME_PAT.matcher(html);
            if (um.find()) {
                author = "@" + um.group(1);
            }
        }
        if (author.isEmpty()) {
            author = "Instagram Creator";
        }

        String title = "";
        if (!ogTitle.isEmpty()) {
            int colon = ogTitle.indexOf("on Instagram:");
            if (colon >= 0) {
                title = ogTitle.substring(colon + "on Instagram:".length()).trim();
                if (title.startsWith("\"") && title.endsWith("\"") && title.length() >= 2) {
                    title = title.substring(1, title.length() - 1).trim();
                }
            } else {
                title = ogTitle;
            }
        }
        if (title.isEmpty()) {
            title = ogDesc;
        }
        if (title.length() > 140) {
            title = title.substring(0, 137) + "...";
        }
        if (title.isEmpty()) {
            title = "Instagram Reel " + shortcode;
        }

        if (primary.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                shortcode,
                false,
                canonicalUrl,
                ogImage.isEmpty() ? null : ogImage,
                null
        );
        return new InstagramAudioTrack(info, primary, fallback, this);
    }

    private static long parseIsoDurationMs(String iso) {
        if (iso == null || iso.isEmpty()) return 0L;
        Matcher m = Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?", Pattern.CASE_INSENSITIVE).matcher(iso.trim());
        if (!m.matches()) return 0L;
        double sec = 0.0;
        if (m.group(1) != null) sec += Long.parseLong(m.group(1)) * 3600.0;
        if (m.group(2) != null) sec += Long.parseLong(m.group(2)) * 60.0;
        if (m.group(3) != null) sec += Double.parseDouble(m.group(3));
        return Math.round(sec * 1000.0);
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private String httpGetSsr(String startUrl) throws IOException {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(startUrl))
                    .timeout(Duration.ofSeconds(12))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Accept-Encoding", "gzip, deflate")
                    .header("Sec-Fetch-Dest", "document")
                    .header("Sec-Fetch-Mode", "navigate")
                    .header("Sec-Fetch-Site", "none")
                    .header("Upgrade-Insecure-Requests", "1")
                    .GET()
                    .build();
            HttpResponse<InputStream> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
            String enc = resp.headers().firstValue("Content-Encoding").orElse("").toLowerCase(Locale.ROOT);
            String body = readDecodedStream(resp.body(), enc);
            if (resp.statusCode() >= 400) {
                throw new IOException("HTTP " + resp.statusCode() + " on " + resp.uri());
            }
            return body;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted fetching " + startUrl, ie);
        }
    }

    private static String readDecodedStream(InputStream rawIn, String contentEncoding) throws IOException {
        if (rawIn == null) return "";
        InputStream in = rawIn;
        if (contentEncoding.contains("gzip")) {
            in = new GZIPInputStream(rawIn);
        } else if (contentEncoding.contains("deflate")) {
            in = new InflaterInputStream(rawIn);
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = stream.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String extractMeta(String html, String prop) {
        Matcher m1 = Pattern.compile("<meta[^>]+(?:property|name)\\s*=\\s*\"" + Pattern.quote(prop) + "\"[^>]+content\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m1.find()) return unescapeHtml(m1.group(1));
        Matcher m2 = Pattern.compile("<meta[^>]+content\\s*=\\s*\"([^\"]*)\"[^>]+(?:property|name)\\s*=\\s*\"" + Pattern.quote(prop) + "\"", Pattern.CASE_INSENSITIVE).matcher(html);
        if (m2.find()) return unescapeHtml(m2.group(1));
        return "";
    }

    private static String unescapeJsonString(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException ignored) {
                                sb.append("\\u");
                            }
                        }
                        break;
                    default: sb.append(n); break;
                }
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static String unescapeHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        String out = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#064;", "@").replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">");
        Matcher nm = Pattern.compile("&#(\\d+);").matcher(out);
        StringBuffer sb = new StringBuffer();
        while (nm.find()) {
            try {
                int cp = Integer.parseInt(nm.group(1));
                nm.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception ignored) {}
        }
        nm.appendTail(sb);
        Matcher xm = Pattern.compile("&#x([0-9a-fA-F]+);").matcher(sb.toString());
        StringBuffer sb2 = new StringBuffer();
        while (xm.find()) {
            try {
                int cp = Integer.parseInt(xm.group(1), 16);
                xm.appendReplacement(sb2, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception ignored) {}
        }
        xm.appendTail(sb2);
        return sb2.toString().trim();
    }

    @Override public boolean isTrackEncodable(AudioTrack track) { return true; }
    @Override public void encodeTrack(AudioTrack track, DataOutput output) throws IOException {
        InstagramAudioTrack t = (InstagramAudioTrack) track;
        output.writeUTF(t.getPrimaryUrl() + "\n" + t.getFallbackUrl());
    }
    @Override public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String s = input.readUTF();
        int sep = s.indexOf('\n');
        return new InstagramAudioTrack(trackInfo, sep >= 0 ? s.substring(0, sep) : s, sep >= 0 ? s.substring(sep + 1) : "", this);
    }
    @Override public void shutdown() {
        httpAudioSourceManager.shutdown();
    }
}
