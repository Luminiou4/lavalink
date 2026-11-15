package dev.lavalink.ncs;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

public class NcsAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(NcsAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "ncssearch:";
    public static final String ARTIST_PREFIX = "ncsartist:";
    public static final String CATALOG_PREFIX = "ncsmusic:";

    private static final String BASE_URL = "https://ncs.io";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern NCS_URL_PATTERN = Pattern.compile(
            "^https?://(?:www\\.)?ncs\\.io/([^?#]+)(?:[?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern TITLE_TAG_PATTERN = Pattern.compile(
            "<title>(.*?)</title>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private final NcsConfig config;
    private final HttpAudioSourceManager httpAudioSourceManager;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();

    public NcsAudioSourceManager(NcsConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new NcsConfig();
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
        return "ncs";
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
            if (lower.startsWith(ARTIST_PREFIX)) {
                String path = id.substring(ARTIST_PREFIX.length()).trim();
                if (path.isEmpty()) return AudioReference.NO_TRACK;
                String url = path.startsWith("http") ? path : (BASE_URL + "/artist/" + path);
                return loadPageTracks(url, "NCS Artist", Math.max(1, config.getPlaylistLoadLimit()), false);
            }
            if (lower.equals("ncsmusic") || lower.startsWith(CATALOG_PREFIX)) {
                return loadPageTracks(BASE_URL + "/music", "NCS Catalog", Math.max(1, config.getPlaylistLoadLimit()), false);
            }

            Matcher m = NCS_URL_PATTERN.matcher(id);
            if (!m.matches()) {
                return null;
            }
            String subPath = m.group(1).trim();
            if (subPath.toLowerCase(Locale.ROOT).startsWith("music-search")) {
                return loadPageTracks(id, "NCS Search", Math.max(1, config.getSearchLimit()), true);
            }
            boolean isCollection = subPath.equalsIgnoreCase("music")
                    || subPath.toLowerCase(Locale.ROOT).startsWith("artist/")
                    || subPath.toLowerCase(Locale.ROOT).startsWith("genre/")
                    || subPath.toLowerCase(Locale.ROOT).startsWith("mood/");
            int limit = isCollection ? Math.max(1, config.getPlaylistLoadLimit()) : 1;
            return loadPageTracks(id, "NCS Playlist", limit, false);
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("NCS loadItem failed for '{}': {}", id, e.getMessage());
            throw new FriendlyException("NCS lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
        }
    }

    public AudioItem searchTracks(String query) throws IOException {
        String url = BASE_URL + "/music-search?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8.name());
        return loadPageTracks(url, "NCS Search: " + query, Math.max(1, config.getSearchLimit()), true);
    }

    public AudioItem loadPageTracks(String pageUrl, String fallbackTitle, int limit, boolean isSearchResult) throws IOException {
        String html = httpGetString(pageUrl);
        if (html == null || html.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        List<AudioTrack> tracks = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();

        for (String tag : extractPlayerTags(html)) {
            if (tracks.size() >= limit) {
                break;
            }
            String streamUrl = unescapeHtml(extractDoubleAttr(tag, "data-url"));
            String title = unescapeHtml(extractDoubleAttr(tag, "data-track"));
            if (streamUrl.isEmpty() || title.isEmpty()) {
                continue;
            }

            String tid = unescapeHtml(extractDoubleAttr(tag, "data-tid"));
            String artistRaw = unescapeHtml(extractDoubleAttr(tag, "data-artistraw"));
            if (artistRaw.isEmpty()) {
                artistRaw = stripTags(unescapeHtml(extractDoubleAttr(tag, "data-artist"))).trim();
            }
            if (artistRaw.isEmpty()) {
                artistRaw = "NCS Artist";
            }
            String cover = unescapeHtml(extractDoubleAttr(tag, "data-cover"));
            String dedupKey = tid.isEmpty() ? streamUrl : tid;
            if (!seenIds.add(dedupKey)) {
                continue;
            }

            String trackId = tid.isEmpty() ? String.valueOf(streamUrl.hashCode()) : tid;
            AudioTrackInfo info = new AudioTrackInfo(
                    title,
                    artistRaw,
                    0L,
                    trackId,
                    false,
                    pageUrl,
                    cover.isEmpty() ? null : cover,
                    null
            );
            tracks.add(new NcsAudioTrack(info, streamUrl, this));
        }

        if (tracks.isEmpty()) {
            NcsAudioTrack single = parseSingleTrackPage(html, pageUrl);
            if (single != null) {
                return single;
            }
            return AudioReference.NO_TRACK;
        }
        if (!isSearchResult && limit == 1 && tracks.size() == 1) {
            return tracks.get(0);
        }

        String playlistTitle = fallbackTitle;
        if (!isSearchResult) {
            Matcher tm = TITLE_TAG_PATTERN.matcher(html);
            if (tm.find()) {
                String pageTitle = unescapeHtml(tm.group(1)).replaceAll("\\s*\\|\\s*NCS.*$", "").trim();
                if (!pageTitle.isEmpty()) {
                    playlistTitle = pageTitle + " - NCS";
                }
            }
        }
        return new BasicAudioPlaylist(playlistTitle, tracks, null, isSearchResult);
    }

    private NcsAudioTrack parseSingleTrackPage(String html, String pageUrl) {
        Matcher pm = Pattern.compile("<div\\b[^>]*id\\s*=\\s*\"player\"[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (!pm.find()) {
            return null;
        }
        String playerTag = pm.group();
        String streamUrl = unescapeHtml(extractDoubleAttr(playerTag, "data-url"));
        if (streamUrl.isEmpty()) {
            return null;
        }
        String tid = unescapeHtml(extractDoubleAttr(playerTag, "data-tid"));

        String title = "";
        String artist = "";
        Matcher dm = Pattern.compile("<a\\b[^>]*data-track\\s*=\\s*\"[^\"]+\"[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        if (dm.find()) {
            String dlTag = dm.group();
            title = unescapeHtml(extractDoubleAttr(dlTag, "data-track"));
            artist = unescapeHtml(extractDoubleAttr(dlTag, "data-artist"));
        }
        if (title.isEmpty()) {
            Matcher og = Pattern.compile("<meta\\s+property\\s*=\\s*\"og:title\"\\s+content\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
            if (og.find()) {
                String raw = unescapeHtml(og.group(1)).replaceAll("\\s+on\\s+NCS\\s*$", "").trim();
                int byIdx = raw.lastIndexOf(" by ");
                if (byIdx > 0) {
                    title = raw.substring(0, byIdx).trim();
                    if (artist.isEmpty()) {
                        artist = raw.substring(byIdx + 4).trim();
                    }
                } else {
                    title = raw;
                }
            }
        }
        if (title.isEmpty()) {
            title = "NCS Track";
        }
        if (artist.isEmpty()) {
            artist = "NCS Artist";
        }

        String cover = "";
        Matcher im = Pattern.compile("<meta\\s+property\\s*=\\s*\"og:image\"\\s+content\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE).matcher(html);
        if (im.find()) {
            cover = unescapeHtml(im.group(1)).trim();
        }

        String trackId = tid.isEmpty() ? String.valueOf(streamUrl.hashCode()) : tid;
        AudioTrackInfo info = new AudioTrackInfo(
                title,
                artist,
                0L,
                trackId,
                false,
                pageUrl,
                cover.isEmpty() ? null : cover,
                null
        );
        return new NcsAudioTrack(info, streamUrl, this);
    }

    private static List<String> extractPlayerTags(String html) {
        List<String> tags = new ArrayList<>();
        int n = html.length();
        int i = 0;
        while (i < n) {
            int open = html.indexOf('<', i);
            if (open < 0 || open + 2 >= n) {
                break;
            }
            char c1 = html.charAt(open + 1);
            char c2 = html.charAt(open + 2);
            if ((c1 != 'a' && c1 != 'A') || !Character.isWhitespace(c2)) {
                i = open + 1;
                continue;
            }
            char quote = 0;
            int j = open + 3;
            while (j < n) {
                char ch = html.charAt(j);
                if (quote != 0) {
                    if (ch == quote) {
                        quote = 0;
                    }
                } else if (ch == '"' || ch == '\'') {
                    quote = ch;
                } else if (ch == '>') {
                    break;
                }
                j++;
            }
            if (j >= n) {
                break;
            }
            String tag = html.substring(open, j + 1);
            String cls = extractDoubleAttr(tag, "class");
            if (cls.contains("player-play")) {
                tags.add(tag);
            }
            i = j + 1;
        }
        return tags;
    }

    private static String extractDoubleAttr(String tag, String attrName) {
        Pattern p = Pattern.compile("\\b" + Pattern.quote(attrName) + "\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
        Matcher m = p.matcher(tag);
        if (m.find()) {
            return m.group(1).trim();
        }
        return "";
    }

    private static String stripTags(String html) {
        return html == null ? "" : html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
    }

    private static String unescapeHtml(String s) {
        if (s == null || s.isEmpty()) return "";
        String out = s
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
        Pattern numPat = Pattern.compile("&#(\\d+);");
        Matcher nm = numPat.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (nm.find()) {
            try {
                int cp = Integer.parseInt(nm.group(1));
                nm.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception ignored) {
            }
        }
        nm.appendTail(sb);
        return sb.toString().trim();
    }

    private static String httpGetString(String urlStr) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept", "text/html,application/xhtml+xml");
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
        if (code >= 400) throw new IOException("NCS HTTP " + code + " for " + urlStr);
        return body;
    }

    @Override public boolean isTrackEncodable(AudioTrack track) { return true; }
    @Override public void encodeTrack(AudioTrack track, DataOutput output) throws IOException {
        NcsAudioTrack t = (NcsAudioTrack) track;
        output.writeUTF(t.getStreamUrl());
    }
    @Override public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String streamUrl = "";
        try { streamUrl = input.readUTF(); } catch (IOException ignored) {}
        return new NcsAudioTrack(trackInfo, streamUrl, this);
    }
    @Override public void shutdown() {
        httpAudioSourceManager.shutdown();
    }
}
