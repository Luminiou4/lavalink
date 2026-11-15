package dev.lavalink.tidal;

import com.sedmelluq.discord.lavaplayer.player.AudioPlayerManager;
import com.sedmelluq.discord.lavaplayer.source.AudioSourceManager;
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
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

public class TidalAudioSourceManager implements AudioSourceManager {
    private static final Logger log = LoggerFactory.getLogger(TidalAudioSourceManager.class);

    public static final String SEARCH_PREFIX = "tdsearch:";
    public static final String RECOMMENDATIONS_PREFIX = "tdrec:";
    public static final String TRACK_PREFIX = "tdtrack:";
    public static final String ALBUM_PREFIX = "tdalbum:";
    public static final String PLAYLIST_PREFIX = "tdplaylist:";
    public static final String ARTIST_PREFIX = "tdartist:";

    private static final String TOKEN_ENDPOINT = "https://auth.tidal.com/v1/oauth2/token";
    private static final String API_BASE = "https://openapi.tidal.com/v2";
    private static final String USER_AGENT = "Lavalink-Tidal-OpenAPIv2/1.0.0";

    private static final Pattern TIDAL_URL_PATTERN = Pattern.compile(
            "^https?://(?:listen\\.|www\\.)?tidal\\.com/(?:browse/)?(track|album|playlist|artist)/([a-zA-Z0-9-]+)(?:[/?#].*)?$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ISO_DURATION_PATTERN = Pattern.compile(
            "^PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?$",
            Pattern.CASE_INSENSITIVE
    );

    private final TidalConfig config;
    private final HttpClient httpClient;
    private final AtomicReference<AudioPlayerManager> audioPlayerManagerRef = new AtomicReference<>();
    private final Object tokenLock = new Object();

    private volatile String cachedAccessToken = "";
    private volatile long tokenExpiresAtMs = 0L;

    public TidalAudioSourceManager(TidalConfig config, AudioPlayerManager manager) {
        this.config = config != null ? config : new TidalConfig();
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        if (manager != null) {
            this.audioPlayerManagerRef.set(manager);
        }
    }

    public AudioPlayerManager getAudioPlayerManager() {
        return audioPlayerManagerRef.get();
    }

    public List<String> getProviders() {
        return config.getProviders();
    }

    public String getCountryCode() {
        String cc = config.getCountryCode();
        if (cc == null || cc.trim().isEmpty()) {
            return "US";
        }
        return cc.trim().toUpperCase(Locale.ROOT);
    }

    public boolean isConfigured() {
        return !getEffectiveClientId().isEmpty() && !getEffectiveClientSecret().isEmpty();
    }

    private String getEffectiveClientId() {
        String v = config.getClientId();
        if (v == null || v.trim().isEmpty()) {
            v = System.getenv("TIDAL_CLIENT_ID");
        }
        return v != null ? v.trim() : "";
    }

    private String getEffectiveClientSecret() {
        String v = config.getClientSecret();
        if (v == null || v.trim().isEmpty()) {
            v = System.getenv("TIDAL_CLIENT_SECRET");
        }
        return v != null ? v.trim() : "";
    }

    @Override
    public String getSourceName() {
        return "tidal";
    }

    @Override
    public AudioItem loadItem(AudioPlayerManager manager, AudioReference reference) {
        if (manager != null) {
            audioPlayerManagerRef.compareAndSet(null, manager);
        }
        if (reference == null || reference.identifier == null) {
            return null;
        }
        String identifier = reference.identifier.trim();
        if (identifier.isEmpty()) {
            return null;
        }

        try {
            String lower = identifier.toLowerCase(Locale.ROOT);
            if (lower.startsWith(SEARCH_PREFIX)) {
                String query = identifier.substring(SEARCH_PREFIX.length()).trim();
                return query.isEmpty() ? AudioReference.NO_TRACK : searchTracks(query);
            }
            if (lower.startsWith(RECOMMENDATIONS_PREFIX)) {
                String rawId = identifier.substring(RECOMMENDATIONS_PREFIX.length()).trim();
                String trackId = extractTrackId(rawId);
                return trackId.isEmpty() ? AudioReference.NO_TRACK : loadSimilarTracks(trackId);
            }
            if (lower.startsWith(TRACK_PREFIX)) {
                String id = identifier.substring(TRACK_PREFIX.length()).trim();
                return id.isEmpty() ? AudioReference.NO_TRACK : loadTrack(id);
            }
            if (lower.startsWith(ALBUM_PREFIX)) {
                String id = identifier.substring(ALBUM_PREFIX.length()).trim();
                return id.isEmpty() ? AudioReference.NO_TRACK : loadAlbum(id);
            }
            if (lower.startsWith(PLAYLIST_PREFIX)) {
                String id = identifier.substring(PLAYLIST_PREFIX.length()).trim();
                return id.isEmpty() ? AudioReference.NO_TRACK : loadPlaylist(id);
            }
            if (lower.startsWith(ARTIST_PREFIX)) {
                String id = identifier.substring(ARTIST_PREFIX.length()).trim();
                return id.isEmpty() ? AudioReference.NO_TRACK : loadArtist(id);
            }

            Matcher m = TIDAL_URL_PATTERN.matcher(identifier);
            if (!m.matches()) {
                return null;
            }
            String kind = m.group(1).toLowerCase(Locale.ROOT);
            String id = m.group(2);
            switch (kind) {
                case "track":
                    return loadTrack(id);
                case "album":
                    return loadAlbum(id);
                case "playlist":
                    return loadPlaylist(id);
                case "artist":
                    return loadArtist(id);
                default:
                    return null;
            }
        } catch (FriendlyException e) {
            throw e;
        } catch (Exception e) {
            log.error("Tidal loadItem failed for '{}': {}", identifier, e.getMessage());
            throw new FriendlyException("Tidal lookup failed: " + e.getMessage(), FriendlyException.Severity.SUSPICIOUS, e);
        }
    }

    private String extractTrackId(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        Matcher m = TIDAL_URL_PATTERN.matcher(raw);
        if (m.matches() && "track".equalsIgnoreCase(m.group(1))) {
            return m.group(2);
        }
        return raw;
    }

    public AudioItem loadTrack(String id) throws IOException {
        String cc = urlEncode(getCountryCode());
        String path = "/tracks/" + urlEncode(id) + "?countryCode=" + cc + "&include=artists,albums,albums.coverArt";
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }
        Map<String, Object> data = asMap(root.get("data"));
        if (data == null) {
            return AudioReference.NO_TRACK;
        }
        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        AudioTrack track = buildTrack(data, included, "", "", "", "");
        return track != null ? track : AudioReference.NO_TRACK;
    }

    public AudioItem loadAlbum(String id) throws IOException {
        String cc = urlEncode(getCountryCode());
        String include = "items,items.artists,artists,coverArt";
        String path = "/albums/" + urlEncode(id) + "?countryCode=" + cc + "&include=" + include;
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }
        Map<String, Object> data = asMap(root.get("data"));
        if (data == null) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        Map<String, Object> attrs = asMap(data.get("attributes"));
        Map<String, Object> rels = asMap(data.get("relationships"));

        String albumTitle = firstNonBlank(asString(attrs != null ? attrs.get("title") : null), "Tidal Album");
        String albumUrl = "https://tidal.com/browse/album/" + id;
        String fallbackArt = extractArtworkFromRelationships(rels, included);
        String fallbackArtist = extractArtistsNames(rels, included);
        String fallbackArtistUrl = extractFirstArtistUrl(rels);

        List<AudioTrack> tracks = collectPaginatedTracks(
                rels != null ? asMap(rels.get("items")) : null,
                included,
                albumTitle,
                albumUrl,
                fallbackArt,
                fallbackArtist,
                fallbackArtistUrl,
                "items,items.artists,items.albums,items.albums.coverArt",
                "tracks",
                Math.max(1, config.getAlbumLoadLimit())
        );

        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist(albumTitle, tracks, null, false);
    }

    public AudioItem loadPlaylist(String id) throws IOException {
        String cc = urlEncode(getCountryCode());
        String include = "items,items.artists,items.albums,items.albums.coverArt,coverArt";
        String path = "/playlists/" + urlEncode(id) + "?countryCode=" + cc + "&include=" + include;
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }
        Map<String, Object> data = asMap(root.get("data"));
        if (data == null) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        Map<String, Object> attrs = asMap(data.get("attributes"));
        Map<String, Object> rels = asMap(data.get("relationships"));

        String playlistName = firstNonBlank(
                asString(attrs != null ? attrs.get("name") : null),
                asString(attrs != null ? attrs.get("title") : null),
                "Tidal Playlist"
        );
        String fallbackArt = extractArtworkFromRelationships(rels, included);

        List<AudioTrack> tracks = collectPaginatedTracks(
                rels != null ? asMap(rels.get("items")) : null,
                included,
                "",
                "",
                fallbackArt,
                "",
                "",
                "items,items.artists,items.albums,items.albums.coverArt",
                "tracks",
                Math.max(1, config.getPlaylistLoadLimit())
        );

        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist(playlistName, tracks, null, false);
    }

    public AudioItem loadArtist(String id) throws IOException {
        String cc = urlEncode(getCountryCode());
        String include = "tracks,tracks.artists,tracks.albums,tracks.albums.coverArt,profileArt";
        String path = "/artists/" + urlEncode(id) + "?countryCode=" + cc + "&collapseBy=FINGERPRINT&include=" + include;
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }
        Map<String, Object> data = asMap(root.get("data"));
        if (data == null) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        Map<String, Object> attrs = asMap(data.get("attributes"));
        Map<String, Object> rels = asMap(data.get("relationships"));

        String artistName = firstNonBlank(asString(attrs != null ? attrs.get("name") : null), "Tidal Artist");
        String artistUrl = "https://tidal.com/browse/artist/" + id;
        String fallbackArt = extractArtworkFromRelationshipKey(rels, "profileArt", included);

        List<AudioTrack> tracks = collectPaginatedTracks(
                rels != null ? asMap(rels.get("tracks")) : null,
                included,
                "",
                "",
                fallbackArt,
                artistName,
                artistUrl,
                "tracks,tracks.artists,tracks.albums,tracks.albums.coverArt",
                "tracks",
                Math.max(1, config.getArtistLoadLimit())
        );

        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist(artistName + " - Top Tracks", tracks, null, false);
    }

    public AudioItem searchTracks(String query) throws IOException {
        String cc = urlEncode(getCountryCode());
        String path = "/searchResults?filter%5Bquery%5D=" + urlEncode(query)
                + "&countryCode=" + cc
                + "&include=tracks,tracks.artists,tracks.albums,tracks.albums.coverArt";
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Object> searchEntry = null;
        Object rawData = root.get("data");
        if (rawData instanceof List) {
            List<Object> dataList = asList(rawData);
            if (dataList != null && !dataList.isEmpty()) {
                searchEntry = asMap(dataList.get(0));
            }
        } else {
            searchEntry = asMap(rawData);
        }
        if (searchEntry == null) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        Map<String, Object> rels = asMap(searchEntry.get("relationships"));
        Map<String, Object> tracksRel = rels != null ? asMap(rels.get("tracks")) : null;
        List<Object> refs = tracksRel != null ? asList(tracksRel.get("data")) : null;
        if (refs == null || refs.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        int limit = Math.max(1, config.getSearchLimit());
        List<AudioTrack> tracks = new ArrayList<>();
        for (Object refObj : refs) {
            Map<String, Object> ref = asMap(refObj);
            if (ref == null) {
                continue;
            }
            Map<String, Object> trackRes = included.get(resourceKey(asString(ref.get("type")), asString(ref.get("id"))));
            if (trackRes != null) {
                AudioTrack track = buildTrack(trackRes, included, "", "", "", "");
                if (track != null) {
                    tracks.add(track);
                    if (tracks.size() >= limit) {
                        break;
                    }
                }
            }
        }

        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist("Tidal Search: " + query, tracks, null, true);
    }

    public AudioItem loadSimilarTracks(String trackId) throws IOException {
        String cc = urlEncode(getCountryCode());
        String path = "/tracks/" + urlEncode(trackId)
                + "/relationships/similarTracks?countryCode=" + cc
                + "&include=similarTracks,similarTracks.artists,similarTracks.albums,similarTracks.albums.coverArt";
        Map<String, Object> root = apiGet(path);
        if (root == null) {
            return AudioReference.NO_TRACK;
        }

        List<Object> refs = asList(root.get("data"));
        if (refs == null || refs.isEmpty()) {
            return AudioReference.NO_TRACK;
        }

        Map<String, Map<String, Object>> included = indexIncluded(asList(root.get("included")));
        int limit = Math.max(1, config.getRecommendationsLimit());
        List<AudioTrack> tracks = new ArrayList<>();
        for (Object refObj : refs) {
            Map<String, Object> ref = asMap(refObj);
            if (ref == null) {
                continue;
            }
            Map<String, Object> trackRes = included.get(resourceKey(asString(ref.get("type")), asString(ref.get("id"))));
            if (trackRes != null) {
                AudioTrack track = buildTrack(trackRes, included, "", "", "", "");
                if (track != null) {
                    tracks.add(track);
                    if (tracks.size() >= limit) {
                        break;
                    }
                }
            }
        }

        if (tracks.isEmpty()) {
            return AudioReference.NO_TRACK;
        }
        return new BasicAudioPlaylist("Tidal Recommendations", tracks, null, false);
    }

    private List<AudioTrack> collectPaginatedTracks(
            Map<String, Object> firstRel,
            Map<String, Map<String, Object>> initialIncluded,
            String defaultAlbumName,
            String defaultAlbumUrl,
            String fallbackArt,
            String fallbackArtist,
            String fallbackArtistUrl,
            String pageIncludeParam,
            String expectedType,
            int limit
    ) throws IOException {
        List<AudioTrack> tracks = new ArrayList<>();
        if (firstRel == null) {
            return tracks;
        }

        appendTrackRefs(
                asList(firstRel.get("data")),
                initialIncluded,
                defaultAlbumName,
                defaultAlbumUrl,
                fallbackArt,
                fallbackArtist,
                fallbackArtistUrl,
                expectedType,
                limit,
                tracks
        );

        String nextLink = extractNextLink(asMap(firstRel.get("links")));
        int pagesFetched = 0;
        while (nextLink != null && !nextLink.isEmpty() && tracks.size() < limit && pagesFetched < 15) {
            pagesFetched++;
            String nextPath = ensureIncludeParam(nextLink, pageIncludeParam);
            Map<String, Object> pageRoot = apiGet(nextPath);
            if (pageRoot == null) {
                break;
            }
            Map<String, Map<String, Object>> pageIncluded = indexIncluded(asList(pageRoot.get("included")));
            appendTrackRefs(
                    asList(pageRoot.get("data")),
                    pageIncluded,
                    defaultAlbumName,
                    defaultAlbumUrl,
                    fallbackArt,
                    fallbackArtist,
                    fallbackArtistUrl,
                    expectedType,
                    limit,
                    tracks
            );
            nextLink = extractNextLink(asMap(pageRoot.get("links")));
        }

        return tracks;
    }

    private void appendTrackRefs(
            List<Object> refs,
            Map<String, Map<String, Object>> included,
            String defaultAlbumName,
            String defaultAlbumUrl,
            String fallbackArt,
            String fallbackArtist,
            String fallbackArtistUrl,
            String expectedType,
            int limit,
            List<AudioTrack> out
    ) {
        if (refs == null) {
            return;
        }
        for (Object refObj : refs) {
            if (out.size() >= limit) {
                break;
            }
            Map<String, Object> ref = asMap(refObj);
            if (ref == null) {
                continue;
            }
            String type = asString(ref.get("type"));
            String id = asString(ref.get("id"));
            if (!expectedType.equalsIgnoreCase(type) || id.isEmpty()) {
                continue;
            }
            Map<String, Object> trackRes = included.get(resourceKey(type, id));
            if (trackRes == null) {
                continue;
            }
            AudioTrack track = buildTrack(
                    trackRes,
                    included,
                    defaultAlbumName,
                    defaultAlbumUrl,
                    fallbackArt,
                    fallbackArtist,
                    fallbackArtistUrl
            );
            if (track != null) {
                out.add(track);
            }
        }
    }

    private AudioTrack buildTrack(
            Map<String, Object> trackRes,
            Map<String, Map<String, Object>> included,
            String defaultAlbumName,
            String defaultAlbumUrl,
            String fallbackArt,
            String fallbackArtist
    ) {
        return buildTrack(trackRes, included, defaultAlbumName, defaultAlbumUrl, fallbackArt, fallbackArtist, "");
    }

    private AudioTrack buildTrack(
            Map<String, Object> trackRes,
            Map<String, Map<String, Object>> included,
            String defaultAlbumName,
            String defaultAlbumUrl,
            String fallbackArt,
            String fallbackArtist,
            String fallbackArtistUrl
    ) {
        String id = asString(trackRes.get("id"));
        Map<String, Object> attrs = asMap(trackRes.get("attributes"));
        if (id.isEmpty() || attrs == null) {
            return null;
        }

        String title = firstNonBlank(asString(attrs.get("title")), "Tidal Track " + id);
        String isrc = asString(attrs.get("isrc"));
        long durationMs = parseIsoDurationMs(asString(attrs.get("duration")));

        Map<String, Object> rels = asMap(trackRes.get("relationships"));
        String author = extractArtistsNames(rels, included);
        if (author.isEmpty()) {
            author = firstNonBlank(fallbackArtist, "Unknown Artist");
        }
        String artistUrl = extractFirstArtistUrl(rels);
        if (artistUrl.isEmpty()) {
            artistUrl = fallbackArtistUrl != null ? fallbackArtistUrl : "";
        }

        String albumName = defaultAlbumName != null ? defaultAlbumName : "";
        String albumUrl = defaultAlbumUrl != null ? defaultAlbumUrl : "";
        String artworkUrl = "";

        if (rels != null) {
            Map<String, Object> albumsRel = asMap(rels.get("albums"));
            List<Object> albumRefs = albumsRel != null ? asList(albumsRel.get("data")) : null;
            if (albumRefs != null && !albumRefs.isEmpty()) {
                Map<String, Object> firstAlbumRef = asMap(albumRefs.get(0));
                if (firstAlbumRef != null) {
                    String albId = asString(firstAlbumRef.get("id"));
                    if (!albId.isEmpty() && albumUrl.isEmpty()) {
                        albumUrl = "https://tidal.com/browse/album/" + albId;
                    }
                    Map<String, Object> albRes = included.get(resourceKey("albums", albId));
                    if (albRes != null) {
                        Map<String, Object> albAttrs = asMap(albRes.get("attributes"));
                        if (albumName.isEmpty() && albAttrs != null) {
                            albumName = asString(albAttrs.get("title"));
                        }
                        Map<String, Object> albRels = asMap(albRes.get("relationships"));
                        artworkUrl = extractArtworkFromRelationships(albRels, included);
                    }
                }
            }
        }
        if (artworkUrl.isEmpty() && fallbackArt != null) {
            artworkUrl = fallbackArt;
        }

        String canonicalUri = "https://tidal.com/browse/track/" + id;
        AudioTrackInfo info = new AudioTrackInfo(
                title,
                author,
                durationMs,
                id,
                false,
                canonicalUri,
                artworkUrl.isEmpty() ? null : artworkUrl,
                isrc.isEmpty() ? null : isrc
        );
        return new TidalAudioTrack(info, albumName, albumUrl, artistUrl, this);
    }

    private static Map<String, Map<String, Object>> indexIncluded(List<Object> included) {
        Map<String, Map<String, Object>> map = new LinkedHashMap<>();
        if (included == null) {
            return map;
        }
        for (Object itemObj : included) {
            Map<String, Object> item = asMap(itemObj);
            if (item == null) {
                continue;
            }
            String key = resourceKey(asString(item.get("type")), asString(item.get("id")));
            if (!key.equals(":")) {
                map.put(key, item);
            }
        }
        return map;
    }

    private static String resourceKey(String type, String id) {
        return type.toLowerCase(Locale.ROOT) + ":" + id;
    }

    private static String extractArtistsNames(Map<String, Object> rels, Map<String, Map<String, Object>> included) {
        if (rels == null) {
            return "";
        }
        Map<String, Object> artistsRel = asMap(rels.get("artists"));
        List<Object> refs = artistsRel != null ? asList(artistsRel.get("data")) : null;
        if (refs == null || refs.isEmpty()) {
            return "";
        }
        List<String> names = new ArrayList<>();
        for (Object refObj : refs) {
            Map<String, Object> ref = asMap(refObj);
            if (ref == null) {
                continue;
            }
            Map<String, Object> artistRes = included.get(resourceKey("artists", asString(ref.get("id"))));
            if (artistRes != null) {
                Map<String, Object> attrs = asMap(artistRes.get("attributes"));
                String name = attrs != null ? asString(attrs.get("name")) : "";
                if (!name.isEmpty() && !names.contains(name)) {
                    names.add(name);
                }
            }
        }
        return String.join(", ", names);
    }

    private static String extractFirstArtistUrl(Map<String, Object> rels) {
        if (rels == null) {
            return "";
        }
        Map<String, Object> artistsRel = asMap(rels.get("artists"));
        List<Object> refs = artistsRel != null ? asList(artistsRel.get("data")) : null;
        if (refs == null || refs.isEmpty()) {
            return "";
        }
        Map<String, Object> first = asMap(refs.get(0));
        if (first == null) {
            return "";
        }
        String id = asString(first.get("id"));
        return id.isEmpty() ? "" : ("https://tidal.com/browse/artist/" + id);
    }

    private static String extractArtworkFromRelationships(Map<String, Object> rels, Map<String, Map<String, Object>> included) {
        return extractArtworkFromRelationshipKey(rels, "coverArt", included);
    }

    private static String extractArtworkFromRelationshipKey(
            Map<String, Object> rels,
            String key,
            Map<String, Map<String, Object>> included
    ) {
        if (rels == null) {
            return "";
        }
        Map<String, Object> artRel = asMap(rels.get(key));
        List<Object> refs = artRel != null ? asList(artRel.get("data")) : null;
        if (refs == null || refs.isEmpty()) {
            return "";
        }
        for (Object refObj : refs) {
            Map<String, Object> ref = asMap(refObj);
            if (ref == null) {
                continue;
            }
            Map<String, Object> artRes = included.get(resourceKey("artworks", asString(ref.get("id"))));
            if (artRes == null) {
                continue;
            }
            Map<String, Object> attrs = asMap(artRes.get("attributes"));
            List<Object> files = attrs != null ? asList(attrs.get("files")) : null;
            if (files == null || files.isEmpty()) {
                continue;
            }
            String bestHref = "";
            long bestWidth = -1;
            for (Object fileObj : files) {
                Map<String, Object> file = asMap(fileObj);
                if (file == null) {
                    continue;
                }
                String href = asString(file.get("href"));
                if (href.isEmpty()) {
                    continue;
                }
                Map<String, Object> meta = asMap(file.get("meta"));
                long width = meta != null ? asLong(meta.get("width"), 0L) : 0L;
                if (bestHref.isEmpty() || width > bestWidth) {
                    bestHref = href;
                    bestWidth = width;
                }
            }
            if (!bestHref.isEmpty()) {
                return bestHref;
            }
        }
        return "";
    }

    private static String extractNextLink(Map<String, Object> links) {
        if (links == null) {
            return "";
        }
        return asString(links.get("next"));
    }

    private static String ensureIncludeParam(String pathOrUrl, String includeValue) {
        if (includeValue == null || includeValue.isEmpty() || pathOrUrl.contains("include=")) {
            return pathOrUrl;
        }
        return pathOrUrl + (pathOrUrl.contains("?") ? "&" : "?") + "include=" + urlEncode(includeValue);
    }

    private Map<String, Object> apiGet(String pathOrUrl) throws IOException {
        String fullUrl;
        if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            fullUrl = pathOrUrl;
        } else if (pathOrUrl.startsWith("/v2/")) {
            fullUrl = "https://openapi.tidal.com" + pathOrUrl;
        } else if (pathOrUrl.startsWith("/")) {
            fullUrl = API_BASE + pathOrUrl;
        } else {
            fullUrl = API_BASE + "/" + pathOrUrl;
        }

        String token = ensureAccessToken(false);
        HttpResponse resp = httpRequest("GET", fullUrl, token, null);
        if (resp.status == 401) {
            token = ensureAccessToken(true);
            resp = httpRequest("GET", fullUrl, token, null);
        }
        if (resp.status == 429) {
            try {
                Thread.sleep(Math.min(resp.retryAfterMs, 2500L));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
            }
            resp = httpRequest("GET", fullUrl, token, null);
        }
        if (resp.status == 404) {
            return null;
        }
        if (resp.status >= 400) {
            throw new IOException("Tidal API HTTP " + resp.status + " for " + fullUrl);
        }
        return asMap(SimpleJson.parse(resp.body));
    }

    private String ensureAccessToken(boolean forceRefresh) throws IOException {
        long now = System.currentTimeMillis();
        if (!forceRefresh && !cachedAccessToken.isEmpty() && now < tokenExpiresAtMs) {
            return cachedAccessToken;
        }
        synchronized (tokenLock) {
            now = System.currentTimeMillis();
            if (!forceRefresh && !cachedAccessToken.isEmpty() && now < tokenExpiresAtMs) {
                return cachedAccessToken;
            }
            String clientId = getEffectiveClientId();
            String clientSecret = getEffectiveClientSecret();
            if (clientId.isEmpty() || clientSecret.isEmpty()) {
                throw new IOException("Missing Tidal clientId/clientSecret");
            }

            String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
            HttpResponse tokenResp = executeClientRequest(
                    "POST",
                    TOKEN_ENDPOINT,
                    "Basic " + basic,
                    "application/x-www-form-urlencoded",
                    "application/json",
                    "grant_type=client_credentials"
            );
            if (tokenResp.status >= 400) {
                throw new IOException("Tidal OAuth2 HTTP " + tokenResp.status + ": " + tokenResp.body);
            }

            Map<String, Object> json = asMap(SimpleJson.parse(tokenResp.body));
            String token = json != null ? asString(json.get("access_token")) : "";
            long expiresIn = json != null ? asLong(json.get("expires_in"), 3600L) : 3600L;
            if (token.isEmpty()) {
                throw new IOException("Tidal OAuth2 returned empty access_token");
            }
            long ttlSec = Math.max(60L, expiresIn - 60L);
            this.cachedAccessToken = token;
            this.tokenExpiresAtMs = System.currentTimeMillis() + ttlSec * 1000L;
            return token;
        }
    }

    private static final class HttpResponse {
        final int status;
        final String body;
        final long retryAfterMs;

        HttpResponse(int status, String body, long retryAfterMs) {
            this.status = status;
            this.body = body;
            this.retryAfterMs = retryAfterMs;
        }
    }

    private HttpResponse httpRequest(String method, String endpoint, String bearerToken, String bodyPayload) throws IOException {
        String auth = (bearerToken != null && !bearerToken.isEmpty()) ? ("Bearer " + bearerToken) : null;
        return executeClientRequest(method, endpoint, auth, null, "application/vnd.api+json, application/json", bodyPayload);
    }

    private HttpResponse executeClientRequest(
            String method,
            String endpoint,
            String authHeader,
            String contentType,
            String acceptHeader,
            String bodyPayload
    ) throws IOException {
        try {
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", acceptHeader)
                    .header("Accept-Encoding", "gzip, deflate");
            if (authHeader != null && !authHeader.isEmpty()) {
                reqBuilder.header("Authorization", authHeader);
            }
            if (contentType != null && !contentType.isEmpty()) {
                reqBuilder.header("Content-Type", contentType);
            }
            HttpRequest.BodyPublisher publisher = (bodyPayload != null)
                    ? HttpRequest.BodyPublishers.ofString(bodyPayload, StandardCharsets.UTF_8)
                    : HttpRequest.BodyPublishers.noBody();
            reqBuilder.method(method, publisher);

            java.net.http.HttpResponse<InputStream> resp = httpClient.send(reqBuilder.build(), BodyHandlers.ofInputStream());
            long retryAfterMs = 1500L;
            String retryHeader = resp.headers().firstValue("Retry-After").orElse(null);
            if (retryHeader != null) {
                try {
                    retryAfterMs = Math.max(500L, Long.parseLong(retryHeader.trim()) * 1000L);
                } catch (NumberFormatException ignored) {
                }
            }
            String enc = resp.headers().firstValue("Content-Encoding").orElse("").toLowerCase(Locale.ROOT);
            String body = readStream(resp.body(), enc);
            return new HttpResponse(resp.statusCode(), body, retryAfterMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted calling " + endpoint, ie);
        }
    }

    private static String readStream(InputStream rawStream, String contentEncoding) throws IOException {
        if (rawStream == null) {
            return "";
        }
        InputStream stream = rawStream;
        if (contentEncoding.contains("gzip")) {
            stream = new GZIPInputStream(rawStream);
        } else if (contentEncoding.contains("deflate")) {
            stream = new InflaterInputStream(rawStream);
        }
        try (InputStream in = stream) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static long parseIsoDurationMs(String iso) {
        if (iso == null || iso.isEmpty()) {
            return 0L;
        }
        Matcher m = ISO_DURATION_PATTERN.matcher(iso.trim());
        if (!m.matches()) {
            return 0L;
        }
        double totalSeconds = 0.0;
        if (m.group(1) != null) {
            totalSeconds += Double.parseDouble(m.group(1)) * 3600.0;
        }
        if (m.group(2) != null) {
            totalSeconds += Double.parseDouble(m.group(2)) * 60.0;
        }
        if (m.group(3) != null) {
            totalSeconds += Double.parseDouble(m.group(3));
        }
        return Math.round(totalSeconds * 1000.0);
    }

    private static String urlEncode(String val) {
        try {
            return URLEncoder.encode(val, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception e) {
            return val;
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String c : candidates) {
            if (c != null) {
                String t = c.trim();
                if (!t.isEmpty() && !"null".equalsIgnoreCase(t)) {
                    return t;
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
        return obj == null ? "" : String.valueOf(obj).trim();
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
        TidalAudioTrack t = (TidalAudioTrack) track;
        output.writeUTF(t.getAlbumName());
        output.writeUTF(t.getAlbumUrl());
        output.writeUTF(t.getArtistUrl());
    }

    @Override
    public AudioTrack decodeTrack(AudioTrackInfo trackInfo, DataInput input) throws IOException {
        String albumName = "";
        String albumUrl = "";
        String artistUrl = "";
        try {
            albumName = input.readUTF();
            albumUrl = input.readUTF();
            artistUrl = input.readUTF();
        } catch (IOException ignored) {
        }
        return new TidalAudioTrack(trackInfo, albumName, albumUrl, artistUrl, this);
    }

    @Override
    public void shutdown() {
        cachedAccessToken = "";
        tokenExpiresAtMs = 0L;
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
            return new SimpleJson(json).readValue();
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
            pos++;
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
            pos++;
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
            pos++;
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
