package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spotify's library, read the way the original does (SpotifyLibrary + SpotifyImporter): the web player's own
 * GraphQL queries signed with the session of {@link SpotifyAuth}, and public playlists from the embed page.
 * Spotify only lists; every song is then found on YouTube Music, which is what plays.
 *
 * A song not yet found carries the prefix "sp:" on its video id, one with no YouTube Music version "sp-miss:".
 * Neither can be played (PlayerHub skips them) and the rows say so rather than failing on a tap.
 */
public final class SpotifyApi {

    private SpotifyApi() {}

    public static final String PENDING = "sp:";
    public static final String MISSING = "sp-miss:";
    public static final String LIKED_ID = "liked";
    private static final String LIKED_COVER = "https://misc.scdn.co/liked-songs/liked-songs-640.png";

    private static final String GQL = "https://api-partner.spotify.com/pathfinder/v2/query";
    private static final String LIBRARY = "973e511ca44261fda7eebac8b653155e7caee3675abb4fb110cc1b8c78b091c3";
    private static final String PLAYLIST = "346811f856fb0b7e4f6c59f8ebea78dd081c6e2fb01b77c954b26259d5fc6763";
    private static final String LIKED = "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240";
    private static final String FETCH_PLAYLIST_HASH = "19ff1327c29e99c208c86d7a9d8f1929cfdf3d3202a0ff4253c821f1901aa94d";
    private static final int EMBED_LIMIT = 100;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService IO = Executors.newCachedThreadPool();
    private static final ExecutorService MATCH = Executors.newFixedThreadPool(3);

    public static class Playlist {
        public String id;
        public String name;
        public String owner;
        public String image;
    }

    public static class Track {
        public String id;
        public String title;
        public String artist;
        public String album;
        public String image;
        public long durMs;

        String key() { return id != null ? id : "t:" + norm(title + " " + artist); }
    }

    public interface Cb<T> {
        void onResult(T v);
        void onError(Exception e);
    }

    public static boolean isUnresolved(Song s) {
        return s != null && s.videoId != null && (s.videoId.startsWith(PENDING) || s.videoId.startsWith(MISSING));
    }

    public static boolean isMissing(Song s) {
        return s != null && s.videoId != null && s.videoId.startsWith(MISSING);
    }

    // ------------------------------------------------------------ json helpers

    private static JSONObject o(JSONObject p, String k) { return p == null ? null : p.optJSONObject(k); }

    private static JSONArray a(JSONObject p, String k) { return p == null ? null : p.optJSONArray(k); }

    private static String s(JSONObject p, String k) {
        if (p == null || p.isNull(k)) return null;
        String v = p.optString(k, null);
        return v == null || v.length() == 0 ? null : v;
    }

    private static int len(JSONArray a) { return a == null ? 0 : a.length(); }

    /** Spotify lists a cover's sizes in no fixed order, so the widest is picked by width. */
    private static String largest(JSONObject images) {
        JSONArray items = a(images, "items");
        JSONObject first = items == null ? null : items.optJSONObject(0);
        JSONArray src = a(first, "sources");
        String best = null;
        int bw = -1;
        for (int i = 0; i < len(src); i++) {
            JSONObject x = src.optJSONObject(i);
            String u = s(x, "url");
            if (u == null) continue;
            int w = x.optInt("width", 0);
            if (w > bw) { bw = w; best = u; }
        }
        return best;
    }

    private static String lastUrl(JSONArray src) {
        String u = null;
        for (int i = 0; i < len(src); i++) {
            String v = s(src.optJSONObject(i), "url");
            if (v != null) u = v;
        }
        return u;
    }

    // ------------------------------------------------------------ transport

    private static String gql(Context c, String op, String hash, String variables) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            SpotifyAuth.Tokens t = SpotifyAuth.tokens(c);
            JSONObject body = new JSONObject();
            body.put("variables", new JSONObject(variables));
            body.put("operationName", op);
            JSONObject pq = new JSONObject();
            pq.put("version", 1);
            pq.put("sha256Hash", hash);
            JSONObject ext = new JSONObject();
            ext.put("persistedQuery", pq);
            body.put("extensions", ext);

            HttpURLConnection h = (HttpURLConnection) new URL(GQL).openConnection();
            h.setRequestMethod("POST");
            h.setConnectTimeout(12000);
            h.setReadTimeout(20000);
            h.setDoOutput(true);
            h.setRequestProperty("Authorization", "Bearer " + t.bearer);
            h.setRequestProperty("Accept", "application/json");
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            h.setRequestProperty("app-platform", "WebPlayer");
            h.setRequestProperty("Origin", "https://open.spotify.com");
            h.setRequestProperty("Referer", "https://open.spotify.com/");
            h.setRequestProperty("User-Agent", SpotifyAuth.UA);
            if (t.client != null) h.setRequestProperty("Client-Token", t.client);
            OutputStream os = h.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            int code = h.getResponseCode();
            if ((code == 401 || code == 403) && attempt == 0) {
                SpotifyAuth.invalidate();
                continue;
            }
            if (code / 100 != 2) throw new Exception("Spotify " + op + " failed (" + code + ")");
            String text = SpotifyAuth.read(h.getInputStream());
            JSONObject root = new JSONObject(text);
            JSONArray errs = root.optJSONArray("errors");
            if (errs != null && errs.length() > 0) {
                String m = s(errs.optJSONObject(0), "message");
                if (m != null) throw new Exception(m);
            }
            return text;
        }
        throw new Exception("Spotify sign-in expired");
    }

    // ------------------------------------------------------------ the library

    private static final String[] TOP_CONTENT = {
            "61b7353d3625780022dbc63d459eb64cd609e7e5e2a820f9160d65030efe2e15",
            "49ee15704de4a7fdeac65a02db20604aa11e46f02e809c55d9a89f6db9754356"};

    /** The account's top songs over [range] (SHORT_TERM, MID_TERM or LONG_TERM), most played first. */
    public static List<Track> topTracks(Context c, String range) throws Exception {
        JSONObject in = new JSONObject();
        in.put("offset", 0).put("limit", 20).put("sortBy", "AFFINITY").put("timeRange", range);
        JSONObject v = new JSONObject();
        v.put("includeTopArtists", true).put("topArtistsInput", in).put("includeTopTracks", true).put("topTracksInput", in);
        Exception failure = null;
        for (int h = 0; h < TOP_CONTENT.length; h++) {
            try {
                JSONObject node = new JSONObject(gql(c, "userTopContent", TOP_CONTENT[h], v.toString()));
                String[] path = {"data", "me", "profile", "topTracks"};
                for (int i = 0; i < path.length && node != null; i++) node = node.optJSONObject(path[i]);
                JSONArray items = node == null ? null : node.optJSONArray("items");
                if (items == null) continue;
                List<Track> out = new ArrayList<Track>();
                for (int i = 0; i < items.length(); i++) {
                    JSONObject data = items.optJSONObject(i) == null ? null : items.optJSONObject(i).optJSONObject("data");
                    if (data == null) continue;
                    String uri = data.optString("uri");
                    JSONObject artists = data.optJSONObject("artists");
                    JSONArray who = artists == null ? null : artists.optJSONArray("items");
                    JSONObject first = who == null ? null : who.optJSONObject(0);
                    JSONObject profile = first == null ? null : first.optJSONObject("profile");
                    if (!uri.startsWith("spotify:track:") || profile == null) continue;
                    Track t = new Track();
                    t.id = uri.substring(uri.lastIndexOf(':') + 1);
                    t.title = data.optString("name");
                    t.artist = profile.optString("name");
                    out.add(t);
                }
                return out;
            } catch (Exception e) {
                failure = e;
            }
        }
        if (failure != null) throw failure;
        return new ArrayList<Track>();
    }

    /** Liked Songs first (Spotify's library query does not list it), then every playlist, however many pages. */
    public static List<Playlist> playlists(Context c) throws Exception {
        List<Playlist> out = new ArrayList<Playlist>();
        Playlist liked = new Playlist();
        liked.id = LIKED_ID;
        liked.name = "Liked Songs";
        liked.image = LIKED_COVER;
        out.add(liked);
        int offset = 0;
        while (true) {
            String vars = "{\"filters\":[\"Playlists\"],\"order\":null,\"textFilter\":\"\",\"features\":[\"LIKED_SONGS\","
                    + "\"YOUR_EPISODES_V2\",\"PRERELEASES\",\"EVENTS\"],\"limit\":50,\"offset\":" + offset
                    + ",\"flatten\":true,\"expandedFolders\":[],\"folderUri\":null,\"includeFoldersWhenFlattening\":false}";
            JSONObject root = new JSONObject(gql(c, "libraryV3", LIBRARY, vars));
            JSONObject lib = o(o(o(root, "data"), "me"), "libraryV3");
            if (lib == null) throw new Exception("Spotify library response was empty");
            JSONArray items = a(lib, "items");
            int raw = len(items);
            for (int i = 0; i < raw; i++) {
                JSONObject wrapper = o(items.optJSONObject(i), "item");
                if (wrapper == null) continue;
                String type = s(wrapper, "__typename");
                if (type == null || !type.toLowerCase(Locale.US).contains("playlist")) continue;
                JSONObject data = o(wrapper, "data");
                if (data == null || !"Playlist".equals(s(data, "__typename"))) continue;
                String uri = s(wrapper, "_uri");
                String name = s(data, "name");
                if (uri == null || name == null) continue;
                Playlist p = new Playlist();
                p.id = uri.substring(uri.lastIndexOf(':') + 1);
                p.name = name;
                p.owner = s(o(o(data, "ownerV2"), "data"), "name");
                p.image = largest(o(data, "images"));
                out.add(p);
            }
            offset += raw;
            int total = lib.optInt("totalCount", raw);
            if (raw == 0 || offset >= total) break;
        }
        return out;
    }

    // ------------------------------------------------------------ Home's "Your top mixes"

    /** The web player's home query, newest first: Spotify retires these now and then, so the older is tried when the newest is refused. */
    private static final String[] HOME_HASHES = {
            "5fb7da7a03ee2776c0670856609cb85a189a3cecc36cc160b91cde79063b9cf1",
            "23e37f2e58d82d567f27080101d36609009d8c3676457b1086cb0acc55b72a5d"};
    /** One shelf of Home on its own, for when the whole page can't be read. */
    private static final String HOME_SECTION_HASH = "eb3fba2d388cf4fc4d696b1757a58584e9538a3b515ea742e9cc9465807340be";
    /** Home's "Your top mixes" shelf: the same uri for every account. */
    private static final String TOP_MIXES_SECTION = "spotify:section:0JQ5DAnM3wGh0gz1MXnu89";
    private static final String DJ_URI = "spotify:playlist:37i9dQZF1EYkqdzj48dyYq";

    /** The playlists on Home's "Your top mixes" shelf (the genre, mood, decade and artist mixes made for this account), saved or not. */
    public static List<Playlist> topMixes(Context c) throws Exception {
        String tz = java.util.TimeZone.getDefault().getID();
        JSONObject v = new JSONObject();
        v.put("homeEndUserIntegration", "INTEGRATION_WEB_PLAYER");
        v.put("timeZone", tz);
        v.put("sp_t", "");
        v.put("facet", "");
        v.put("sectionItemsLimit", 20);
        v.put("includeEpisodeContentRatingsV2", false);
        for (int i = 0; i < HOME_HASHES.length; i++) {
            try {
                List<Playlist> got = parseHomeTopMixes(new JSONObject(gql(c, "home", HOME_HASHES[i], v.toString())));
                if (!got.isEmpty()) return got;
            } catch (Exception ignored) { }
        }
        JSONObject w = new JSONObject();
        w.put("uri", TOP_MIXES_SECTION);
        w.put("country", Locale.getDefault().getCountry());
        w.put("timeZone", tz);
        w.put("sp_t", "");
        w.put("sectionItemsLimit", 20);
        w.put("sectionItemsOffset", 0);
        JSONObject root = new JSONObject(gql(c, "homeSection", HOME_SECTION_HASH, w.toString()));
        List<Playlist> out = new ArrayList<Playlist>();
        JSONArray secs = a(o(root, "data") == null ? null : o(o(root, "data"), "homeSections"), "sections");
        for (int i = 0; i < len(secs); i++) sectionPlaylists(secs.optJSONObject(i), out);
        return out;
    }

    private static List<Playlist> parseHomeTopMixes(JSONObject root) {
        List<Playlist> out = new ArrayList<Playlist>();
        JSONObject home = o(o(root, "data"), "home");
        JSONArray items = a(o(o(home, "sectionContainer"), "sections"), "items");
        JSONObject shelf = null;
        for (int i = 0; i < len(items) && shelf == null; i++) {
            JSONObject sec = items.optJSONObject(i);
            if (sec != null && TOP_MIXES_SECTION.equals(s(sec, "uri"))) shelf = sec;
        }
        for (int i = 0; i < len(items) && shelf == null; i++) {
            JSONObject sec = items.optJSONObject(i);
            JSONObject title = o(o(sec, "data"), "title");
            String text = s(title, "transformedLabel");
            if (text == null) text = s(title, "translatedBaseText");
            if (text == null) text = s(title, "text");
            if (text != null && "Your top mixes".equalsIgnoreCase(text.trim())) shelf = sec;
        }
        if (shelf != null) sectionPlaylists(shelf, out);
        return out;
    }

    /** A home shelf's playlist cards; albums, artists and the DJ are passed over. */
    private static void sectionPlaylists(JSONObject section, List<Playlist> out) {
        JSONArray items = a(o(section, "sectionItems"), "items");
        for (int i = 0; i < len(items); i++) {
            JSONObject data = o(o(items.optJSONObject(i), "content"), "data");
            if (data == null || !"Playlist".equals(s(data, "__typename"))) continue;
            String uri = s(data, "uri");
            if (uri == null || uri.equals(DJ_URI) || !uri.startsWith("spotify:playlist:")) continue;
            String name = s(data, "name");
            if (name == null || name.trim().length() == 0) continue;
            String id = uri.substring(uri.lastIndexOf(':') + 1);
            boolean dup = false;
            for (int k = 0; k < out.size(); k++) if (id.equals(out.get(k).id)) dup = true;
            if (dup) continue;
            Playlist p = new Playlist();
            p.id = id;
            p.name = name;
            p.owner = s(o(o(data, "ownerV2"), "data"), "name");
            p.image = largest(o(data, "images"));
            out.add(p);
        }
    }

    /** The playlist's cover at its largest: the library list only carries a thumbnail, soft once it fills a header. */
    public static String cover(Context c, String id) {
        if (LIKED_ID.equals(id)) return LIKED_COVER;
        try {
            String vars = "{\"uri\":\"spotify:playlist:" + id + "\",\"offset\":0,\"limit\":1,\"enableWatchFeedEntrypoint\":false}";
            JSONObject root = new JSONObject(gql(c, "fetchPlaylist", PLAYLIST, vars));
            return largest(o(o(root, "data"), "playlistV2") == null ? null : o(o(o(root, "data"), "playlistV2"), "images"));
        } catch (Exception e) {
            return null;
        }
    }

    private interface Page { void onPage(List<Track> soFar); }

    /** Every track of a playlist, a page at a time; [page] gets the running list so a long one fills in as it loads. */
    private static List<Track> tracks(Context c, String id, Page page) throws Exception {
        return tracks(c, id, page, Integer.MAX_VALUE);
    }

    /** The first [max] or so tracks of a playlist (Liked Songs: the newest first), for reading a taste off it. */
    public static List<Track> sample(Context c, String id, int max) throws Exception {
        return tracks(c, id, null, max);
    }

    private static List<Track> tracks(Context c, String id, Page page, int max) throws Exception {
        List<Track> all = new ArrayList<Track>();
        int offset = 0;
        while (true) {
            int raw;
            int total;
            if (LIKED_ID.equals(id)) {
                String vars = "{\"offset\":" + offset + ",\"limit\":100}";
                JSONObject root = new JSONObject(gql(c, "fetchLibraryTracks", LIKED, vars));
                JSONObject tr = o(o(o(root, "data"), "me"), "library");
                tr = o(tr, "tracks");
                if (tr == null) throw new Exception("Spotify liked songs response was empty");
                JSONArray items = a(tr, "items");
                raw = len(items);
                for (int i = 0; i < raw; i++) {
                    JSONObject wrap = o(items.optJSONObject(i), "track");
                    JSONObject data = o(wrap, "data");
                    if (data == null) continue;
                    String uri = s(wrap, "_uri");
                    if (uri == null) uri = s(data, "uri");
                    JSONObject dur = o(data, "trackDuration") != null ? o(data, "trackDuration") : o(data, "duration");
                    Track t = track(data, uri, dur);
                    if (t != null) all.add(t);
                }
                total = tr.optInt("totalCount", raw);
            } else {
                String vars = "{\"uri\":\"spotify:playlist:" + id + "\",\"offset\":" + offset
                        + ",\"limit\":100,\"enableWatchFeedEntrypoint\":false}";
                JSONObject root = new JSONObject(gql(c, "fetchPlaylist", PLAYLIST, vars));
                JSONObject content = o(o(o(root, "data"), "playlistV2"), "content");
                if (content == null) throw new Exception("Spotify playlist response was empty");
                JSONArray items = a(content, "items");
                raw = len(items);
                for (int i = 0; i < raw; i++) {
                    JSONObject data = o(o(items.optJSONObject(i), "itemV2"), "data");
                    if (data == null) continue;
                    String uri = s(data, "uri");
                    if (uri == null) uri = s(data, "_uri");
                    Track t = track(data, uri, o(data, "duration"));
                    if (t != null) all.add(t);
                }
                total = content.optInt("totalCount", raw);
            }
            offset += raw;
            if (page != null) page.onPage(new ArrayList<Track>(all));
            if (raw == 0 || offset >= total || all.size() >= max) break;
        }
        return all;
    }

    private static Track track(JSONObject data, String uri, JSONObject dur) {
        String title = s(data, "name");
        if (title == null || uri == null) return null;
        Track t = new Track();
        t.id = uri.substring(uri.lastIndexOf(':') + 1);
        t.title = title;
        StringBuilder sb = new StringBuilder();
        JSONArray artists = a(o(data, "artists"), "items");
        for (int i = 0; i < len(artists); i++) {
            String n = s(o(artists.optJSONObject(i), "profile"), "name");
            if (n == null) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(n);
        }
        t.artist = sb.toString();
        JSONObject album = o(data, "albumOfTrack");
        t.album = s(album, "name");
        t.image = lastUrl(a(o(album, "coverArt"), "sources"));
        t.durMs = dur == null ? 0 : dur.optLong("totalMilliseconds", 0);
        return t;
    }

    // ------------------------------------------------------------ matching on YouTube Music

    private static String norm(String x) {
        if (x == null) return "";
        String l = x.toLowerCase(Locale.US).replaceAll("\\(.*?\\)|\\[.*?\\]", " ");
        return l.replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static int overlap(String x, String y) {
        if (x.length() == 0 || y.length() == 0) return 0;
        List<String> xs = new ArrayList<String>();
        Collections.addAll(xs, x.split(" "));
        String[] ys = y.split(" ");
        int common = 0;
        for (int i = 0; i < ys.length; i++) if (xs.contains(ys[i])) common++;
        int union = xs.size() + ys.length - common;
        return union == 0 ? 0 : common * 100 / union;
    }

    private static boolean has(String hay, String word) { return hay.toLowerCase(Locale.US).contains(word); }

    /** The best candidate by title, artist and length, penalising live/cover/remix versions the track is not. */
    static int score(Song cand, Track t) {
        String ct = norm(cand.title), tt = norm(t.title);
        int sc;
        if (ct.equals(tt)) sc = 60;
        else if (ct.length() > 0 && tt.length() > 0 && (ct.contains(tt) || tt.contains(ct))) sc = 38;
        else sc = overlap(ct, tt) * 40 / 100;
        String first = t.artist == null ? "" : t.artist.split(",")[0];
        String ta = norm(first), ca = norm(cand.artist);
        if (ta.length() > 0 && ca.length() > 0 && (ca.contains(ta) || ta.contains(ca))) sc += 25;
        if (t.durMs > 0 && cand.duration > 0) {
            long diff = Math.abs(t.durMs - cand.duration);
            if (diff < 3000) sc += 25;
            else if (diff < 8000) sc += 12;
            else if (diff > 30000) sc -= 20;
        }
        String[] bad = {"live", "cover", "karaoke", "remix", "instrumental", "sped up", "slowed", "8d"};
        for (int i = 0; i < bad.length; i++) {
            if (has(cand.title, bad[i]) && !has(t.title, bad[i])) sc -= 15;
        }
        return sc;
    }

    private static Song best(List<Song> cands, Track t) {
        Song best = null;
        int bs = Integer.MIN_VALUE;
        for (int i = 0; i < cands.size(); i++) {
            int sc = score(cands.get(i), t);
            if (sc > bs) { bs = sc; best = cands.get(i); }
        }
        return best != null ? best : (cands.isEmpty() ? null : cands.get(0));
    }

    /** The YouTube Music song that is [t], or null when there is none (or the search failed). */
    static Song match(Track t) {
        Song cached = cacheGet(t.key());
        if (cached != null) return cached;
        String q = (t.title + " " + (t.artist == null ? "" : t.artist)).trim();
        try {
            List<Song> cands = YtMusic.searchBlocking(q);
            Song hit = best(cands, t);
            if (hit != null) cachePut(t.key(), hit);
            return hit;
        } catch (Exception e) {
            return null;
        }
    }

    private static final String[] LANGS = {"Tamil", "Telugu", "Kannada", "Malayalam", "Hindi", "English",
            "Punjabi", "Marathi", "Bengali", "Bhojpuri", "Gujarati"};

    /** As the original's import with a language preference: the language is added to the search, and versions marked as another one are passed over. */
    static Song matchIn(Track t, String lang) {
        String q = (t.title + " " + (t.artist == null ? "" : t.artist) + " " + lang).trim();
        try {
            List<Song> cands = YtMusic.searchBlocking(q);
            if (cands == null || cands.isEmpty()) return null;
            List<Song> keep = new ArrayList<Song>();
            for (int i = 0; i < cands.size(); i++) {
                Song c = cands.get(i);
                String meta = ((c.title == null ? "" : c.title) + " " + (c.artist == null ? "" : c.artist)).toLowerCase(Locale.US);
                boolean clash = false;
                for (int k = 0; k < LANGS.length; k++) {
                    if (LANGS[k].equalsIgnoreCase(lang)) continue;
                    String n = LANGS[k].toLowerCase(Locale.US);
                    if (meta.contains("(" + n + ")") || meta.contains(n + " version") || meta.contains(n + " song")) clash = true;
                }
                if (!clash) keep.add(c);
            }
            Song hit = best(keep, t);
            if (hit == null && !keep.isEmpty()) hit = keep.get(0);
            if (hit == null) hit = best(cands, t);
            return hit;
        } catch (Exception e) {
            return null;
        }
    }

    // matches are remembered, so a playlist opened again does not look every song up again
    private static Map<String, Song> cache;
    private static Context cacheCtx;

    private static synchronized Song cacheGet(String key) {
        loadCache();
        return cache.get(key);
    }

    private static synchronized void cachePut(String key, Song s) {
        loadCache();
        cache.put(key, s);
    }

    private static synchronized void loadCache() {
        if (cache != null) return;
        cache = new HashMap<String, Song>();
        if (cacheCtx == null) return;
        try {
            JSONObject all = new JSONObject(Prefs.getRaw(cacheCtx, "sp_match", "{}"));
            java.util.Iterator<String> it = all.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject m = all.optJSONObject(k);
                if (m == null || m.optString("v").length() == 0) continue;
                Song s = new Song();
                s.remote = true;
                s.videoId = m.optString("v");
                s.id = Song.idFor(s.videoId);
                s.title = m.optString("n");
                s.artist = m.optString("s");
                s.album = m.optString("a", "YouTube Music");
                s.duration = m.optLong("d");
                s.thumbUrl = m.optString("t", null);
                s.webUrl = "https://www.youtube.com/watch?v=" + s.videoId;
                cache.put(k, s);
            }
        } catch (Exception ignored) { }
    }

    private static synchronized void saveCache() {
        if (cache == null || cacheCtx == null) return;
        try {
            if (cache.size() > 4000) cache.clear();
            JSONObject all = new JSONObject();
            for (Map.Entry<String, Song> e : cache.entrySet()) {
                Song s = e.getValue();
                JSONObject m = new JSONObject();
                m.put("v", s.videoId);
                m.put("n", s.title == null ? "" : s.title);
                m.put("s", s.artist == null ? "" : s.artist);
                m.put("a", s.album == null ? "" : s.album);
                m.put("d", s.duration);
                if (s.thumbUrl != null) m.put("t", s.thumbUrl);
                all.put(e.getKey(), m);
            }
            Prefs.putRaw(cacheCtx, "sp_match", all.toString());
        } catch (Exception ignored) { }
    }

    public static void init(Context c) { cacheCtx = c.getApplicationContext(); }

    static void saveMatches() { saveCache(); }

    /** What makes two entries the same song: its title and lead artist, folded. */
    static String normKey(String title, String artist) {
        String lead = artist == null ? "" : artist.split(",")[0];
        return norm(title) + "|" + norm(lead);
    }

    /** A Spotify track as a row that waits for its match: Spotify's own title, artist and album picture. */
    static Song pending(Track t) {
        Song s = new Song();
        s.remote = true;
        s.videoId = PENDING + t.key();
        s.id = Song.idFor(s.videoId);
        s.title = t.title;
        s.artist = t.artist == null || t.artist.length() == 0 ? "Spotify" : t.artist;
        s.album = t.album == null ? "Spotify" : t.album;
        s.duration = t.durMs;
        s.thumbUrl = t.image;
        return s;
    }

    private static Song missing(Track t) {
        Song s = pending(t);
        s.videoId = MISSING + t.key();
        s.id = Song.idFor(s.videoId);
        return s;
    }

    // ------------------------------------------------------------ a playlist page

    public interface Listener {
        /** The rows as they stand; [done] once every song has been looked up. Always on the main thread. */
        void onSongs(List<Song> snapshot, boolean done);
        void onError(Exception e);
    }

    public static final class Job {
        private volatile boolean cancelled;
        public void cancel() { cancelled = true; }
        public boolean isCancelled() { return cancelled; }
    }

    /** Lists a playlist at once (rows waiting), then swaps each row for its YouTube Music song as the matches arrive. */
    public static Job load(final Context ctx, final String playlistId, final Listener l) {
        final Job job = new Job();
        init(ctx);
        IO.execute(new Runnable() {
            @Override public void run() {
                final List<Song> songs = Collections.synchronizedList(new ArrayList<Song>());
                final AtomicBoolean scheduled = new AtomicBoolean(false);
                final Runnable emit = new Runnable() {
                    @Override public void run() {
                        scheduled.set(false);
                        if (job.cancelled) return;
                        List<Song> snap;
                        synchronized (songs) { snap = new ArrayList<Song>(songs); }
                        l.onSongs(snap, false);
                    }
                };
                try {
                    final List<Track> all = tracks(ctx, playlistId, new Page() {
                        @Override public void onPage(List<Track> soFar) {
                            if (job.cancelled) return;
                            List<Song> rows = new ArrayList<Song>();
                            for (int i = 0; i < soFar.size(); i++) {
                                Song hit = cacheGet(soFar.get(i).key());
                                rows.add(hit != null ? hit : pending(soFar.get(i)));
                            }
                            synchronized (songs) { songs.clear(); songs.addAll(rows); }
                            UI.post(emit);
                        }
                    });
                    if (job.cancelled) return;
                    final CountDownLatch left = new CountDownLatch(all.size());
                    for (int i = 0; i < all.size(); i++) {
                        final int at = i;
                        final Track t = all.get(i);
                        MATCH.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    if (job.cancelled) return;
                                    Song cur = at < songs.size() ? songs.get(at) : null;
                                    if (cur != null && !isUnresolved(cur)) return;
                                    Song hit = match(t);
                                    Song put = hit != null ? hit : missing(t);
                                    synchronized (songs) { if (at < songs.size()) songs.set(at, put); }
                                    if (scheduled.compareAndSet(false, true)) UI.postDelayed(emit, 450);
                                } finally {
                                    left.countDown();
                                }
                            }
                        });
                    }
                    left.await();
                    saveCache();
                    if (job.cancelled) return;
                    final List<Song> fin;
                    synchronized (songs) { fin = new ArrayList<Song>(songs); }
                    UI.post(new Runnable() {
                        @Override public void run() { if (!job.cancelled) l.onSongs(fin, true); }
                    });
                } catch (final Exception e) {
                    UI.post(new Runnable() {
                        @Override public void run() { if (!job.cancelled) l.onError(e); }
                    });
                }
            }
        });
        return job;
    }

    public static void playlistsAsync(final Context ctx, final Cb<List<Playlist>> cb) {
        IO.execute(new Runnable() {
            @Override public void run() {
                try {
                    final List<Playlist> list = playlists(ctx);
                    UI.post(new Runnable() { @Override public void run() { cb.onResult(list); } });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { cb.onError(e); } });
                }
            }
        });
    }

    // ------------------------------------------------------------ import from a link

    private static final Pattern PLAYLIST_ID = Pattern.compile("[A-Za-z0-9]{22}");

    /** A pasted link, spotify: uri or bare id as a playlist id, or null. */
    public static String extractPlaylistId(String input) {
        if (input == null) return null;
        String t = input.trim();
        if (t.length() == 0) return null;
        if (t.startsWith("spotify:playlist:")) {
            String id = t.substring("spotify:playlist:".length());
            int cut = id.indexOf('?');
            if (cut >= 0) id = id.substring(0, cut);
            cut = id.indexOf('/');
            if (cut >= 0) id = id.substring(0, cut);
            return PLAYLIST_ID.matcher(id).matches() ? id : null;
        }
        try {
            java.net.URI u = new java.net.URI(t);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.US);
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.US);
            if (!(scheme.equals("http") || scheme.equals("https"))) return null;
            if (!(host.equals("spotify.com") || host.endsWith(".spotify.com"))) return null;
            String[] seg = (u.getPath() == null ? "" : u.getPath()).split("/");
            for (int i = 0; i < seg.length - 1; i++) {
                if (seg[i].equals("playlist")) return PLAYLIST_ID.matcher(seg[i + 1]).matches() ? seg[i + 1] : null;
            }
        } catch (Exception ignored) { }
        return null;
    }

    public interface ImportListener {
        void onStatus(String text);
        /** [missed] are the tracks that matched nothing. */
        void onDone(String title, List<Song> songs, List<Track> missed);
        void onError(Exception e);
    }

    /** A public playlist read from the embed page (and the web player's query past its first 100), then matched. */
    public static void importPublic(final Context ctx, final String id, final ImportListener l) {
        importPublic(ctx, id, null, l);
    }

    /** [language] (a name such as "Tamil") nudges the search and drops versions in another language; null for none. */
    public static void importPublic(final Context ctx, final String id, final String language, final ImportListener l) {
        init(ctx);
        IO.execute(new Runnable() {
            @Override public void run() {
                try {
                    post(l, "Reading the Spotify playlist…");
                    final String[] title = new String[1];
                    final List<Track> list = fetchPublic(id, title);
                    final int total = list.size();
                    final List<Song> found = new ArrayList<Song>(Collections.<Song>nCopies(total, null));
                    final AtomicInteger doneCount = new AtomicInteger();
                    final CountDownLatch left = new CountDownLatch(total);
                    for (int i = 0; i < total; i++) {
                        final int at = i;
                        final Track t = list.get(i);
                        MATCH.execute(new Runnable() {
                            @Override public void run() {
                                try {
                                    Song hit = language == null ? match(t) : matchIn(t, language);
                                    synchronized (found) { found.set(at, hit); }
                                    int d = doneCount.incrementAndGet();
                                    if (d % 3 == 0 || d == total) post(l, "Matching songs " + d + " of " + total);
                                } finally {
                                    left.countDown();
                                }
                            }
                        });
                    }
                    left.await();
                    saveCache();
                    final List<Song> songs = new ArrayList<Song>();
                    final List<Track> missed = new ArrayList<Track>();
                    for (int i = 0; i < total; i++) {
                        if (found.get(i) != null) songs.add(found.get(i)); else missed.add(list.get(i));
                    }
                    UI.post(new Runnable() {
                        @Override public void run() {
                            if (songs.isEmpty()) l.onError(new Exception("None of these songs were found on YouTube Music"));
                            else l.onDone(title[0], songs, missed);
                        }
                    });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { l.onError(e); } });
                }
            }
        });
    }

    private static void post(final ImportListener l, final String text) {
        UI.post(new Runnable() { @Override public void run() { l.onStatus(text); } });
    }

    private static String httpGet(String url, String bearer) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(12000);
        h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", SpotifyAuth.UA);
        if (bearer != null) {
            h.setRequestProperty("Authorization", "Bearer " + bearer);
            h.setRequestProperty("App-platform", "WebPlayer");
            h.setRequestProperty("Accept", "application/json");
        }
        int code = h.getResponseCode();
        if (code / 100 != 2) throw new Exception("Failed to load Spotify playlist (HTTP " + code + ")");
        InputStream in = h.getInputStream();
        return SpotifyAuth.read(in);
    }

    private static List<Track> fetchPublic(String id, String[] titleOut) throws Exception {
        String html = httpGet("https://open.spotify.com/embed/playlist/" + id, null);
        Matcher m = Pattern.compile("<script id=\"__NEXT_DATA__\" type=\"application/json\">(.*?)</script>", Pattern.DOTALL).matcher(html);
        if (!m.find()) throw new Exception("Could not read this playlist. Make sure it is public.");
        JSONObject root = new JSONObject(m.group(1));
        JSONObject props = o(o(root, "props"), "pageProps");
        JSONObject entity = o(o(o(props, "state"), "data"), "entity");
        if (entity == null) entity = o(props, "entity");
        if (entity == null) throw new Exception("Spotify playlist entity missing or private");
        String name = s(entity, "name");
        if (name == null) name = s(entity, "title");
        titleOut[0] = name == null ? "Imported Spotify Playlist" : name;
        JSONArray list = a(entity, "trackList");
        if (list == null) list = a(entity, "tracks");
        List<Track> out = new ArrayList<Track>();
        for (int i = 0; i < len(list); i++) {
            JSONObject e = list.optJSONObject(i);
            if (e == null) continue;
            String title = s(e, "title");
            if (title == null) title = s(e, "name");
            if (title == null) continue;
            String artist = s(e, "subtitle");
            if (artist == null) {
                JSONArray arts = a(e, "artists");
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k < len(arts); k++) {
                    String n = s(arts.optJSONObject(k), "name");
                    if (n == null) continue;
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(n);
                }
                artist = sb.toString();
            }
            Track t = new Track();
            t.title = title.trim();
            t.artist = artist == null ? "" : artist.trim();
            out.add(t);
        }
        if (out.isEmpty()) throw new Exception("No tracks found in this playlist. Make sure it is public.");
        // The embed page stops at its first 100; the web player's own query, with the anonymous token the embed
        // hands out, reads the rest. If it refuses, the hundred already read stand.
        if (out.size() >= EMBED_LIMIT) {
            String token = s(o(o(o(props, "state"), "settings"), "session"), "accessToken");
            if (token != null) {
                try { out.addAll(fetchRemaining(id, token, out.size())); } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static List<Track> fetchRemaining(String id, String token, int start) throws Exception {
        List<Track> out = new ArrayList<Track>();
        int offset = start;
        while (true) {
            String vars = "{\"uri\":\"spotify:playlist:" + id + "\",\"offset\":" + offset + ",\"limit\":100,\"enableWatchFeedEntrypoint\":false}";
            String ext = "{\"persistedQuery\":{\"version\":1,\"sha256Hash\":\"" + FETCH_PLAYLIST_HASH + "\"}}";
            String url = "https://api-partner.spotify.com/pathfinder/v1/query?operationName=fetchPlaylist&variables="
                    + URLEncoder.encode(vars, "UTF-8") + "&extensions=" + URLEncoder.encode(ext, "UTF-8");
            JSONObject root = new JSONObject(httpGet(url, token));
            JSONObject content = o(o(o(root, "data"), "playlistV2"), "content");
            if (content == null) break;
            JSONArray items = a(content, "items");
            if (items == null) break;
            for (int i = 0; i < items.length(); i++) {
                JSONObject data = o(o(items.optJSONObject(i), "itemV2"), "data");
                String title = s(data, "name");
                if (title == null) continue;
                StringBuilder sb = new StringBuilder();
                JSONArray arts = a(o(data, "artists"), "items");
                for (int k = 0; k < len(arts); k++) {
                    String n = s(o(arts.optJSONObject(k), "profile"), "name");
                    if (n == null) continue;
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(n);
                }
                Track t = new Track();
                t.title = title.trim();
                t.artist = sb.toString();
                out.add(t);
            }
            int total = content.optInt("totalCount", -1);
            offset += items.length();
            if (total < 0 || items.length() == 0 || offset >= total) break;
        }
        return out;
    }
}
