package dev.lavalink.facebook;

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

public class FacebookAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(FacebookAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "fbsearch:";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern FB_URL_PATTERN = Pattern.compile(
            "^(?:https?://)?(?:(?:www|m|mbasic|web)\\.)?(?:facebook\\.com|fb\\.watch|fb\\.com)/.+$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern VIDEO_ID_PAT = Pattern.compile("(?:[?&]v=|/videos/|/reel/|\"id\":\")(\\d{6,})");
    private static final Pattern HD_URL_PAT = Pattern.compile("\"(?:browser_native_hd_url|playable_url_quality_hd)\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern SD_URL_PAT = Pattern.compile("\"(?:browser_native_sd_url|playable_url)\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern DURATION_MS_PAT = Pattern.compile("\"playable_duration_in_ms\":(\\d+)");
    private static final Pattern OWNER_NAME_PAT = Pattern.compile("\"owning_profile\":\\{[^}]*?\"name\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern THUMB_PAT = Pattern.compile("\"preferred_thumbnail\":\\{\"image\":\\{\"uri\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern TITLE_TAG_PAT = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final FacebookConfig config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public FacebookAudioSourceManager(FacebookConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new FacebookConfig();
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
                        request.addHeader("Referer", "https://www.facebook.com/");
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
        return "facebook";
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
            if (!FB_URL_PATTERN.matcher(id).matches()) {
                return null;
            }
            String fullUrl = id.startsWith("http") ? id : "https://" + id;
            return loadVideo(fullUrl);
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Facebook loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("Facebook lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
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

    public AudioItem loadVideo(String startUrl) throws IOException {
        String[] result = httpGetSsrWithFinalUrl(startUrl);
        String finalUrl = result[0];
        String html = result[1];
        if (html == null || html.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        String hdUrl = "";
        Matcher hm = HD_URL_PAT.matcher(html);
        if (hm.find()) {
            hdUrl = unescapeJsonString(hm.group(1)).trim();
        }
        String sdUrl = "";
        Matcher sm = SD_URL_PAT.matcher(html);
        if (sm.find()) {
            sdUrl = unescapeJsonString(sm.group(1)).trim();
        }

        String primary = (config.isPreferHd() && !hdUrl.isEmpty()) ? hdUrl : (!sdUrl.isEmpty() ? sdUrl : hdUrl);
        String fallback = primary.equals(hdUrl) ? sdUrl : hdUrl;
        if (primary.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        long durationMs = 0L;
        Matcher dm = DURATION_MS_PAT.matcher(html);
        if (dm.find()) {
            durationMs = Long.parseLong(dm.group(1));
        }

        String author = "";
        Matcher om = OWNER_NAME_PAT.matcher(html);
        if (om.find()) {
            author = unescapeJsonString(om.group(1)).trim();
        }
        String ogTitle = extractMeta(html, "og:title");
        String ogDesc = extractMeta(html, "og:description");
        String titleTag = "";
        Matcher tm = TITLE_TAG_PAT.matcher(html);
        if (tm.find()) {
            titleTag = unescapeHtml(tm.group(1)).replaceAll("\\s*\\|\\s*Facebook\\s*$", "").trim();
        }

        String title = "";
        if (!titleTag.isEmpty() && !"Facebook".equalsIgnoreCase(titleTag) && !"Watch".equalsIgnoreCase(titleTag)) {
            title = titleTag;
        }
        if (title.isEmpty()) {
            title = ogDesc;
        }
        if (title.isEmpty()) {
            title = ogTitle.replaceAll("\\s*\\|\\s*Facebook\\s*$", "").trim();
        }
        if (title.length() > 140) {
            title = title.substring(0, 137) + "...";
        }
        if (author.isEmpty()) {
            author = "Facebook Creator";
        }

        String artwork = "";
        Matcher thm = THUMB_PAT.matcher(html);
        if (thm.find()) {
            artwork = unescapeJsonString(thm.group(1)).trim();
        }
        if (artwork.isEmpty()) {
            artwork = extractMeta(html, "og:image");
        }

        String videoId = "";
        Matcher idm = VIDEO_ID_PAT.matcher(finalUrl);
        if (idm.find()) {
            videoId = idm.group(1);
        } else {
            Matcher idm2 = VIDEO_ID_PAT.matcher(html);
            if (idm2.find()) {
                videoId = idm2.group(1);
            }
        }
        if (title.isEmpty()) {
            title = videoId.isEmpty() ? "Facebook Video" : "Facebook Video #" + videoId;
        }
        if (videoId.isEmpty()) {
            videoId = String.valueOf(finalUrl.hashCode());
        }

        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                videoId,
                false,
                finalUrl,
                artwork.isEmpty() ? null : artwork,
                null
        );
        return new FacebookAudioTrack(info, primary, fallback, this);
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private String[] httpGetSsrWithFinalUrl(String startUrl) throws IOException {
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
            return new String[]{resp.uri().toString(), body};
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
        String out = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#064;", "@").replace("&#39;", "'").replace("&#x27;", "'").replace("&#xb7;", "·").replace("&lt;", "<").replace("&gt;", ">");
        Matcher xm = Pattern.compile("&#x([0-9a-fA-F]+);").matcher(out);
        StringBuffer sb = new StringBuffer();
        while (xm.find()) {
            try {
                int cp = Integer.parseInt(xm.group(1), 16);
                xm.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception ignored) {}
        }
        xm.appendTail(sb);
        return sb.toString().trim();
    }

    @Override public boolean isTrackEncodable(AudioTrack track) { return true; }
    @Override public void encodeTrack(AudioTrack track, DataOutput output) throws IOException {
        FacebookAudioTrack t = (FacebookAudioTrack) track;
        output.writeUTF(t.getPrimaryUrl() + "\n" + t.getFallbackUrl());
    }
    @Override public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String s = input.readUTF();
        int sep = s.indexOf('\n');
        return new FacebookAudioTrack(trackInfo, sep >= 0 ? s.substring(0, sep) : s, sep >= 0 ? s.substring(sep + 1) : "", this);
    }
    @Override public void shutdown() {
        httpAudioSourceManager.shutdown();
    }
}
