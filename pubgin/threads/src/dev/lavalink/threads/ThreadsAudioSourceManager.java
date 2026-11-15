package dev.lavalink.threads;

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
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public class ThreadsAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(ThreadsAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "thsearch:";
    public static final String ALT_SEARCH_PREFIX = "threadssearch:";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern THREADS_URL_PATTERN = Pattern.compile(
            "^(?:https?://)?(?:www\\.)?threads\\.(?:net|com)/(?:@([^/]+)/)?post/([A-Za-z0-9_-]+)(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern AUDIO_SRC_PAT = Pattern.compile("\"(?:audio_src|audio_url)\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern VIDEO_VERSIONS_PAT = Pattern.compile("\"video_versions\":\\[\\{[^\\]]*?\"url\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern MPD_FIELD_PAT = Pattern.compile("\"video_dash_manifest\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern MPD_AUDIO_PAT = Pattern.compile("contentType=\"audio\".*?<BaseURL>(.*?)</BaseURL>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern MPD_DURATION_PAT = Pattern.compile("mediaPresentationDuration=\"([^\"]+)\"");
    private static final Pattern VIDEO_DUR_PAT = Pattern.compile("\"video_duration\":(\\d+(?:\\.\\d+)?)");
    private static final Pattern DURATION_MS_PAT = Pattern.compile("\"(?:duration_ms|audio_duration)\":(\\d+)");
    private static final Pattern CAPTION_TEXT_PAT = Pattern.compile("\"caption\":\\{\"text\":\"(.*?)(?<!\\\\)\"");
    private static final Pattern USERNAME_PAT = Pattern.compile("\"username\":\"([^\"]+)\"");
    private static final Pattern EFG_PAT = Pattern.compile("[?&]efg=([^&#]+)");
    private static final Pattern EFG_DUR_PAT = Pattern.compile("\"duration_s\":(\\d+)");

    private final ThreadsConfig config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public ThreadsAudioSourceManager(ThreadsConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new ThreadsConfig();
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
                        request.addHeader("Referer", "https://www.threads.com/");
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
        return "threads";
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
            if (lower.startsWith(ALT_SEARCH_PREFIX)) {
                String q = id.substring(ALT_SEARCH_PREFIX.length()).trim();
                return q.isEmpty() ? AudioReference.NO_TRACK : delegateSearch(manager, q);
            }

            Matcher m = THREADS_URL_PATTERN.matcher(id);
            if (!m.matches()) {
                return null;
            }
            String user = m.group(1) != null ? m.group(1) : "";
            String postCode = m.group(2);
            String fullUrl = id.startsWith("http") ? id : ("https://www.threads.com/" + (user.isEmpty() ? "" : "@" + user + "/") + "post/" + postCode);
            return loadPost(user, postCode, fullUrl);
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Threads loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("Threads lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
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

    public AudioItem loadPost(String urlUser, String postCode, String canonicalUrl) throws IOException {
        String html = httpGetSsr(canonicalUrl);
        if (html == null || html.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        String audioSrc = "";
        Matcher am = AUDIO_SRC_PAT.matcher(html);
        if (am.find()) {
            audioSrc = unescapeJsonString(am.group(1)).trim();
        }

        String dashAudio = "";
        long durationMs = 0L;
        Matcher mpdM = MPD_FIELD_PAT.matcher(html);
        if (mpdM.find()) {
            String mpd = unescapeJsonString(mpdM.group(1));
            Matcher dm = MPD_DURATION_PAT.matcher(mpd);
            if (dm.find()) {
                durationMs = parseIsoDurationMs(dm.group(1));
            }
            Matcher ma = MPD_AUDIO_PAT.matcher(mpd);
            if (ma.find()) {
                dashAudio = ma.group(1).replace("&amp;", "&").trim();
            }
        }

        String videoUrl = "";
        Matcher vm = VIDEO_VERSIONS_PAT.matcher(html);
        if (vm.find()) {
            videoUrl = unescapeJsonString(vm.group(1)).trim();
        }

        String primary = !audioSrc.isEmpty() ? audioSrc : (!dashAudio.isEmpty() ? dashAudio : videoUrl);
        String fallback = primary.equals(videoUrl) ? dashAudio : videoUrl;
        if (primary.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        if (durationMs <= 0) {
            Matcher vd = VIDEO_DUR_PAT.matcher(html);
            if (vd.find()) {
                durationMs = Math.round(Double.parseDouble(vd.group(1)) * 1000.0);
            }
        }
        if (durationMs <= 0) {
            Matcher dm = DURATION_MS_PAT.matcher(html);
            if (dm.find()) {
                long v = Long.parseLong(dm.group(1));
                durationMs = v < 1000 ? v * 1000L : v;
            }
        }
        if (durationMs <= 0) {
            durationMs = extractDurationFromEfg(videoUrl);
        }

        String ogTitle = extractMeta(html, "og:title");
        String ogDesc = extractMeta(html, "og:description");
        String ogImage = extractMeta(html, "og:image");

        String author = "";
        if (!ogTitle.isEmpty()) {
            int onTh = ogTitle.indexOf(" on Threads");
            if (onTh > 0) {
                author = ogTitle.substring(0, onTh).trim();
            }
        }
        if (author.isEmpty() && !urlUser.isEmpty()) {
            author = "@" + urlUser;
        }
        if (author.isEmpty()) {
            Matcher um = USERNAME_PAT.matcher(html);
            if (um.find()) {
                author = "@" + um.group(1);
            }
        }
        if (author.isEmpty()) {
            author = "Threads Creator";
        }

        String title = "";
        Matcher cm = CAPTION_TEXT_PAT.matcher(html);
        if (cm.find()) {
            title = unescapeJsonString(cm.group(1)).trim();
        }
        if (title.isEmpty()) {
            title = ogDesc;
        }
        if (title.length() > 140) {
            title = title.substring(0, 137) + "...";
        }
        if (title.isEmpty()) {
            title = "Threads Post " + postCode;
        }

        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                postCode,
                false,
                canonicalUrl,
                ogImage.isEmpty() ? null : ogImage,
                null
        );
        return new ThreadsAudioTrack(info, primary, fallback, this);
    }

    private static long extractDurationFromEfg(String url) {
        if (url == null || url.isEmpty()) return 0L;
        try {
            Matcher m = EFG_PAT.matcher(url);
            if (!m.find()) return 0L;
            String raw = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8.name());
            int mod = raw.length() % 4;
            if (mod != 0) raw += "====".substring(mod);
            String json = new String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8);
            Matcher dm = EFG_DUR_PAT.matcher(json);
            if (dm.find()) {
                return Long.parseLong(dm.group(1)) * 1000L;
            }
        } catch (Exception ignored) {}
        return 0L;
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
        ThreadsAudioTrack t = (ThreadsAudioTrack) track;
        output.writeUTF(t.getPrimaryUrl() + "\n" + t.getFallbackUrl());
    }
    @Override public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String s = input.readUTF();
        int sep = s.indexOf('\n');
        return new ThreadsAudioTrack(trackInfo, sep >= 0 ? s.substring(0, sep) : s, sep >= 0 ? s.substring(sep + 1) : "", this);
    }
    @Override public void shutdown() {
        httpAudioSourceManager.shutdown();
    }
}
