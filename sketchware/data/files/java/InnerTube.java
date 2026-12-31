package com.my.dial;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small client for YouTube Music's own browse endpoint: the "For You" home, mood pages and artist
 * pages come back as shelves (carousels and lists) of cards. Everything is parsed defensively: a card or
 * shelf it doesn't understand is skipped rather than failing the page.
 */
public class InnerTube {
    public static final int SONG = 0, VIDEO = 1, ALBUM = 2, ARTIST = 3, PLAYLIST = 4, MOOD = 5, PODCAST = 6;
    public static final int STYLE_CAROUSEL = 0, STYLE_LIST = 1, STYLE_MOODS = 2, STYLE_ABOUT = 3;

    public static class Card {
        public int kind;
        public String title, sub, thumb, videoId, browseId, playlistId, params, duration;
        public int color;
        /** A podcast episode (a multi-row item, or a watch endpoint typed as one): rendered as an episode row. */
        public boolean episode;
        /** A podcast episode's own blurb (the Podcast page shows it under the row). */
        public String desc;
        /** Set on cards the recommender made: the artist or album, or the song, that tapping the card opens. */
        public YtMusic.Entity entity;
        public Song song;
    }

    public static class Shelf {
        public String title, strap;
        public int style = STYLE_CAROUSEL;
        public final List<Card> cards = new ArrayList<Card>();
        public String body;                       // STYLE_ABOUT
    }

    public static class Page {
        public final List<Shelf> shelves = new ArrayList<Shelf>();
        public final List<Card> chips = new ArrayList<Card>();     // the mood chips under the title
        public String raw;
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final String URL_BROWSE = "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false";
    private static final String URL_SUGGEST = "https://music.youtube.com/youtubei/v1/music/get_search_suggestions?prettyPrint=false";
    private static final Pattern ALBUM_ID = Pattern.compile("OLAK5uy_[A-Za-z0-9_-]+");

    public static <T> void async(final Callable<T> job, final YtMusic.Cb<T> cb) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    final T v = job.call();
                    UI.post(new Runnable() { @Override public void run() { cb.onResult(v); } });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { cb.onError(e); } });
                }
            }
        });
    }

    public static void browseAsync(final String browseId, final String params, YtMusic.Cb<Page> cb) {
        async(new Callable<Page>() { @Override public Page call() throws Exception { return browse(browseId, params); } }, cb);
    }

    /** Resolves an album's browse id (MPREb...) to the playlist id the extractor can list. */
    public static void albumPlaylistAsync(final String browseId, YtMusic.Cb<String> cb) {
        async(new Callable<String>() {
            @Override public String call() throws Exception {
                String raw = post(body(browseId, null, null));
                Matcher m = ALBUM_ID.matcher(raw);
                if (m.find()) return "https://music.youtube.com/playlist?list=" + m.group();
                throw new Exception("no playlist id");
            }
        }, cb);
    }

    // ------------------------------------------------------------ search suggestions

    /**
     * What YouTube Music would complete [input] to, for the search field's typeahead. Query strings
     * only: a few hundred bytes of text, so it is cheap enough to ask per (debounced) keystroke.
     */
    public static void suggestAsync(final String input, YtMusic.Cb<List<String>> cb) {
        async(new Callable<List<String>>() { @Override public List<String> call() throws Exception { return suggest(input); } }, cb);
    }

    public static List<String> suggest(String input) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", "1.20250310.01.00");
        client.put("hl", "en");
        String gl = AppSettings.gl();
        client.put("gl", gl);
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        JSONObject b = new JSONObject();
        b.put("context", ctx);
        b.put("input", input);
        List<String> out = new ArrayList<String>();
        collectSuggestions(new JSONObject(post(URL_SUGGEST, b.toString())), out);
        return out;
    }

    /**
     * Depth-first walk collecting every searchSuggestionRenderer in document order. The query is
     * read from searchEndpoint.query when present: the display text comes split into runs only so
     * the typed prefix can be bold-faced, with nothing to rejoin them on.
     * The response's second section (song and artist rows) is deliberately ignored.
     */
    private static void collectSuggestions(Object node, List<String> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject r = o.optJSONObject("searchSuggestionRenderer");
            if (r != null) {
                String q = null;
                JSONObject nav = r.optJSONObject("navigationEndpoint");
                JSONObject se = nav == null ? null : nav.optJSONObject("searchEndpoint");
                if (se != null) q = se.optString("query", null);
                if (q == null || q.trim().length() == 0) q = text(r.optJSONObject("suggestion"));
                if (q != null && q.trim().length() > 0 && !out.contains(q)) out.add(q);
            }
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) collectSuggestions(o.opt(keys.next()), out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectSuggestions(a.opt(i), out);
        }
    }

    // ------------------------------------------------------------ music videos

    /** YouTube Music's own search, with its "Videos" filter. */
    public static List<Song> searchVideos(String query) throws Exception {
        JSONObject b = new JSONObject(body(null, null, "search"));
        b.put("query", query);
        b.put("params", "EgWKAQIQAWoKEAkQChAFEAMQBA%3D%3D");
        List<Song> out = new ArrayList<Song>();
        collectVideos(new JSONObject(post("https://music.youtube.com/youtubei/v1/search?prettyPrint=false", b.toString())), out);
        return out;
    }

    private static void collectVideos(Object node, List<Song> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("musicResponsiveListItemRenderer")) {
                Card c = card(o);
                if (c != null && c.videoId != null) {
                    Song s = new Song();
                    s.remote = true;
                    s.videoId = c.videoId;
                    s.id = Song.idFor(c.videoId);
                    s.webUrl = "https://www.youtube.com/watch?v=" + c.videoId;
                    s.title = c.title;
                    s.thumbUrl = c.thumb;
                    s.album = "YouTube Music";
                    String sub = c.sub == null ? "" : c.sub;
                    String[] parts = sub.split(" \u2022 ");
                    s.artist = parts.length > 1 && parts[0].equals("Video") ? parts[1] : parts[0];
                    Matcher m = Pattern.compile("(?:(\\d+):)?(\\d{1,2}):(\\d{2})\\s*$").matcher(sub);
                    if (m.find()) {
                        long h = m.group(1) == null ? 0 : Long.parseLong(m.group(1));
                        s.duration = (h * 3600 + Long.parseLong(m.group(2)) * 60 + Long.parseLong(m.group(3))) * 1000L;
                    }
                    out.add(s);
                }
                return;
            }
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) collectVideos(o.opt(keys.next()), out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectVideos(a.opt(i), out);
        }
    }

    // ------------------------------------------------------------ explicit marks

    private static final String URL_SEARCH = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final java.util.Map<String, Boolean> EXPLICIT = new java.util.concurrent.ConcurrentHashMap<String, Boolean>();

    /** True for a video id that YouTube Music's search marked with the outlined E. */
    public static boolean isExplicit(String videoId) {
        return videoId != null && Boolean.TRUE.equals(EXPLICIT.get(videoId));
    }

    /**
     * Asks YouTube Music's own search for [query] which of its songs and videos carry the explicit badge, and
     * remembers them for {@link #isExplicit}. [done] runs on the main thread when at least one was found.
     * A failure is silent: the rows simply stay without the mark.
     */
    public static void explicitAsync(final String query, final Runnable done) {
        async(new Callable<Boolean>() {
            @Override public Boolean call() throws Exception { return Boolean.valueOf(loadExplicit(query)); }
        }, new YtMusic.Cb<Boolean>() {
            @Override public void onResult(Boolean found) { if (found.booleanValue() && done != null) done.run(); }
            @Override public void onError(Exception e) { }
        });
    }

    private static boolean loadExplicit(String query) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", "1.20250310.01.00");
        client.put("hl", "en");
        client.put("gl", AppSettings.gl());
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        JSONObject b = new JSONObject();
        b.put("context", ctx);
        b.put("query", query);
        return markExplicit(new JSONObject(post(URL_SEARCH, b.toString())));
    }

    private static boolean markExplicit(Object node) {
        boolean any = false;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject r = o.optJSONObject("musicResponsiveListItemRenderer");
            if (r != null) {
                JSONObject pid = r.optJSONObject("playlistItemData");
                String id = pid == null ? null : pid.optString("videoId", null);
                if (id != null && id.length() > 0 && r.toString().contains("MUSIC_EXPLICIT_BADGE")) {
                    EXPLICIT.put(id, Boolean.TRUE);
                    any = true;
                }
            }
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) any |= markExplicit(o.opt(keys.next()));
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) any |= markExplicit(a.opt(i));
        }
        return any;
    }

    // ------------------------------------------------------------ http

    private static String body(String browseId, String params, String continuation) throws Exception {
        return body(browseId, params, continuation, "en");
    }

    private static String body(String browseId, String params, String continuation, String hl) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        String live = YtAuth.signedIn() ? YtAuth.clientVersion() : null;
        client.put("clientVersion", live != null ? live : "1.20250310.01.00");
        client.put("hl", hl);
        String gl = AppSettings.gl();
        client.put("gl", gl);
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        // A brand account acts through its own channel.
        if (YtAuth.signedIn() && YtAuth.onBehalfOf() != null) {
            JSONObject user = new JSONObject();
            user.put("onBehalfOfUser", YtAuth.onBehalfOf());
            ctx.put("user", user);
        }
        JSONObject b = new JSONObject();
        b.put("context", ctx);
        if (continuation == null) {
            b.put("browseId", browseId);
            if (params != null && params.length() > 0) b.put("params", params);
        }
        return b.toString();
    }

    private static String post(String json) throws Exception {
        return post(URL_BROWSE, json);
    }

    /** Every page request: the live answer is saved, and the saved one stands in when there is no connection. */
    private static String post(String url, String json) throws Exception {
        String key = PageCache.key(url, json);
        try {
            String live = fetch(url, json);
            if (live.startsWith("{")) PageCache.put(key, live);
            return live;
        } catch (java.io.IOException e) {
            String saved = PageCache.get(key);
            if (saved != null) return saved;
            throw e;
        }
    }

    private static String fetch(String url, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Origin", "https://music.youtube.com");
        c.setRequestProperty("Referer", "https://music.youtube.com/");
        c.setRequestProperty("User-Agent", YtMusic.UA);
        YtAuth.sign(c);
        OutputStream os = c.getOutputStream();
        os.write(json.getBytes("UTF-8"));
        os.close();
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        r.close();
        return sb.toString();
    }

    /** The raw "Song credits" dialog of a track (browse id MPTC + video id). */
    public static String creditsRaw(String videoId) throws Exception {
        return post(body("MPTC" + videoId, null, null));
    }

    /** Home's "From the community" shelf. It sits far down, so the feed is read page by page until it turns up. */
    public static Shelf communityShelf() throws Exception {
        JSONObject root = new JSONObject(post(body("FEmusic_home", null, null, "en")));
        Page page = parse(root);
        String token = continuation(root);
        for (int i = 0; ; i++) {
            for (Shelf s : page.shelves) {
                if (s.title != null && CommunityShelf.TITLE.equalsIgnoreCase(s.title.trim())) return s;
            }
            if (token == null || i >= 8) return null;
            String url = URL_BROWSE + "&ctoken=" + token + "&continuation=" + token + "&type=next";
            JSONObject more = new JSONObject(post(url, body(null, null, token, "en")));
            JSONObject list = more.optJSONObject("continuationContents");
            list = list == null ? null : list.optJSONObject("sectionListContinuation");
            if (list == null) return null;
            page.shelves.clear();
            addShelves(page, list.optJSONArray("contents"));
            token = null;
            JSONArray c = list.optJSONArray("continuations");
            if (c != null && c.length() > 0) {
                JSONObject n = c.getJSONObject(0).optJSONObject("nextContinuationData");
                if (n != null) token = n.optString("continuation", null);
            }
        }
    }

    public static Page browse(String browseId, String params) throws Exception {
        return browse(browseId, params, "en");
    }

    public static Page browse(String browseId, String params, String hl) throws Exception {
        String raw = post(body(browseId, params, null, hl));
        Page page = parse(new JSONObject(raw));
        page.raw = raw;
        // The first response holds a handful of shelves; the continuation brings the rest.
        try {
            String token = continuation(new JSONObject(raw));
            for (int i = 0; token != null && i < 2; i++) {
                String url = URL_BROWSE + "&ctoken=" + token + "&continuation=" + token + "&type=next";
                JSONObject more = new JSONObject(post(url, body(null, null, token, hl)));
                JSONObject list = more.optJSONObject("continuationContents");
                list = list == null ? null : list.optJSONObject("sectionListContinuation");
                if (list == null) break;
                addShelves(page, list.optJSONArray("contents"));
                token = null;
                JSONArray c = list.optJSONArray("continuations");
                if (c != null && c.length() > 0) {
                    JSONObject n = c.getJSONObject(0).optJSONObject("nextContinuationData");
                    if (n != null) token = n.optString("continuation", null);
                }
            }
        } catch (Exception ignored) { }
        return page;
    }

    // ------------------------------------------------------------ the signed-in account

    private static final String URL_ACCOUNT = "https://music.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false";

    /** Name, handle and picture of the signed-in account, read from the avatar menu; throws when signed out. */
    public static String[] accountInfo() throws Exception {
        JSONObject root = new JSONObject(post(URL_ACCOUNT, body(null, null, "account")));
        JSONObject h = findKey(root, "activeAccountHeaderRenderer");
        if (h == null) throw new Exception("Not signed in");
        String name = text(h.optJSONObject("accountName"));
        String handle = text(h.optJSONObject("channelHandle"));
        JSONArray ph = path(h, "accountPhoto") == null ? null : path(h, "accountPhoto").optJSONArray("thumbnails");
        String avatar = ph == null || ph.length() == 0 ? null : ph.optJSONObject(ph.length() - 1).optString("url", null);
        return new String[]{name, handle, avatar, hasPremium(root) ? "1" : "0"};
    }

    /**
     * Whether the account pays for YouTube Premium, read from its avatar menu: a subscriber's menu offers the
     * membership's benefits or its management, a free account's offers to get Music Premium.
     */
    static boolean hasPremium(JSONObject menu) {
        StringBuilder all = new StringBuilder();
        collectText(menu, all);
        String t = all.toString().toLowerCase(java.util.Locale.ROOT);
        boolean offers = t.contains("get music premium") || t.contains("get youtube premium")
                || t.contains("try youtube premium") || t.contains("try music premium");
        boolean has = t.contains("premium benefits") || t.contains("manage membership") || t.contains("your premium");
        return has && !offers;
    }

    private static void collectText(Object node, StringBuilder out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                if ("text".equals(k) && v instanceof String) out.append(v).append('\n');
                else collectText(v, out);
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectText(a.opt(i), out);
        }
    }

    /** The account's own playlists and albums (Library, Playlists): one card each, opened by its browse id. */
    public static List<Card> libraryPlaylists() throws Exception {
        Page p = browse("FEmusic_liked_playlists", null);
        List<Card> out = new ArrayList<Card>();
        for (int i = 0; i < p.shelves.size(); i++) {
            List<Card> cards = p.shelves.get(i).cards;
            for (int k = 0; k < cards.size(); k++) {
                Card c = cards.get(k);
                if (c.browseId == null || c.title == null) continue;
                if (c.kind != PLAYLIST && c.kind != ALBUM) continue;
                if ("VLLM".equals(c.browseId) || c.browseId.startsWith("VLSE")) continue;
                out.add(c);
            }
        }
        return out;
    }

    /** Every song of an account list (liked songs "VLLM", a playlist "VL...") across its pages. */
    public static List<Song> accountSongs(String browseId) throws Exception {
        List<Song> out = new ArrayList<Song>();
        JSONObject root = new JSONObject(post(body(browseId, null, null)));
        JSONObject shelf = findKey(root, "musicPlaylistShelfRenderer");
        if (shelf == null) shelf = findKey(root, "musicShelfRenderer");
        if (shelf == null) return out;
        String token = addSongs(shelf.optJSONArray("contents"), out);
        if (token == null) token = shelfToken(shelf);
        for (int page = 0; token != null && page < 15; page++) {
            String url = URL_BROWSE + "&ctoken=" + token + "&continuation=" + token + "&type=next";
            JSONObject more = new JSONObject(post(url, body(null, null, token)));
            JSONArray items = null;
            JSONObject cc = more.optJSONObject("continuationContents");
            JSONObject sc = cc == null ? null : cc.optJSONObject("musicPlaylistShelfContinuation");
            if (sc == null && cc != null) sc = cc.optJSONObject("musicShelfContinuation");
            String next = null;
            if (sc != null) {
                items = sc.optJSONArray("contents");
                next = shelfToken(sc);
            } else {
                JSONArray acts = more.optJSONArray("onResponseReceivedActions");
                JSONObject act = acts == null || acts.length() == 0 ? null : acts.optJSONObject(0);
                JSONObject app = act == null ? null : act.optJSONObject("appendContinuationItemsAction");
                items = app == null ? null : app.optJSONArray("continuationItems");
            }
            String fromItems = addSongs(items, out);
            token = fromItems != null ? fromItems : next;
        }
        return out;
    }

    /** Adds the songs among [items]; returns a continuation token if one of the items is the "more" marker. */
    private static String addSongs(JSONArray items, List<Song> out) {
        if (items == null) return null;
        String token = null;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            JSONObject cont = it.optJSONObject("continuationItemRenderer");
            if (cont != null) {
                JSONObject cmd = path(cont, "continuationEndpoint", "continuationCommand");
                if (cmd != null) token = cmd.optString("token", null);
                continue;
            }
            Card c = card(it);
            if (c == null || c.videoId == null) continue;
            Song s = YtStore.songOfCard(c);
            if (s.title == null || s.title.length() == 0) continue;
            YtStore.remember(s);
            out.add(s);
        }
        return token;
    }

    private static String shelfToken(JSONObject shelf) {
        JSONArray c = shelf.optJSONArray("continuations");
        if (c == null || c.length() == 0) return null;
        JSONObject n = c.optJSONObject(0) == null ? null : c.optJSONObject(0).optJSONObject("nextContinuationData");
        return n == null ? null : n.optString("continuation", null);
    }

    /** The first object stored under [key] anywhere in the tree. */
    private static JSONObject findKey(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) return hit;
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                JSONObject r = findKey(o.opt(keys.next()), key);
                if (r != null) return r;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject r = findKey(a.opt(i), key);
                if (r != null) return r;
            }
        }
        return null;
    }

    public static void accountInfoAsync(YtMusic.Cb<String[]> cb) {
        async(new Callable<String[]>() { @Override public String[] call() throws Exception { return accountInfo(); } }, cb);
    }

    public static void libraryPlaylistsAsync(YtMusic.Cb<List<Card>> cb) {
        async(new Callable<List<Card>>() { @Override public List<Card> call() throws Exception { return libraryPlaylists(); } }, cb);
    }

    public static void accountSongsAsync(final String browseId, YtMusic.Cb<List<Song>> cb) {
        async(new Callable<List<Song>>() { @Override public List<Song> call() throws Exception { return accountSongs(browseId); } }, cb);
    }

    // ------------------------------------------------------------ home supplements

    /** FEmusic_home's Podcasts chip, as the original asks for it. */
    public static final String PODCASTS_CHIP_PARAMS = "ggMGSgQIDBAD";
    /** Browses whose shelves go under Home's own feed (new releases, explore). */
    public static final String[] HOME_SUPPLEMENTS = {"FEmusic_new_releases", "FEmusic_explore"};

    /** A shelf made only of music videos (the original's VIDEO layout). */
    public static boolean isVideoShelf(Shelf s) {
        if (s == null || s.style != STYLE_CAROUSEL || s.cards == null || s.cards.isEmpty()) return false;
        for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).kind != VIDEO) return false;
        return true;
    }

    /** One supplement browse. Explore's video shelf is dropped: new_releases carries the same videos. */
    public static void supplementAsync(final String browseId, YtMusic.Cb<List<Shelf>> cb) {
        async(new Callable<List<Shelf>>() {
            @Override public List<Shelf> call() throws Exception {
                Page page = browse(browseId, null);
                List<Shelf> out = new ArrayList<Shelf>();
                for (int i = 0; i < page.shelves.size(); i++) {
                    Shelf s = page.shelves.get(i);
                    if (s.style == STYLE_ABOUT || s.style == STYLE_MOODS || s.cards == null || s.cards.isEmpty()) continue;
                    if ("FEmusic_explore".equals(browseId) && isVideoShelf(s)) continue;
                    out.add(s);
                }
                return out;
            }
        }, cb);
    }

    private static java.util.Set<String> browseKeys(Shelf s) {
        java.util.Set<String> keys = new java.util.HashSet<String>();
        if (s.cards != null) for (int i = 0; i < s.cards.size(); i++) {
            String b = s.cards.get(i).browseId;
            if (b != null) keys.add(b);
        }
        return keys;
    }

    /** The shelves minus any that mostly repeat one already shown (60% of the smaller shelf's items). */
    public static List<Shelf> withoutRepeatsOf(List<Shelf> candidates, List<Shelf> existing) {
        List<Shelf> shown = new ArrayList<Shelf>(existing);
        List<Shelf> out = new ArrayList<Shelf>();
        for (int i = 0; i < candidates.size(); i++) {
            Shelf shelf = candidates.get(i);
            java.util.Set<String> keys = browseKeys(shelf);
            boolean repeat = false;
            if (!keys.isEmpty()) {
                for (int j = 0; j < shown.size() && !repeat; j++) {
                    Shelf other = shown.get(j);
                    int shared = 0;
                    for (String k : browseKeys(other)) if (keys.contains(k)) shared++;
                    int smaller = Math.min(shelf.cards.size(), other.cards == null ? 0 : other.cards.size());
                    if (shared > 0 && shared >= 0.6 * smaller) repeat = true;
                }
            }
            if (!repeat) { shown.add(shelf); out.add(shelf); }
        }
        return out;
    }

    // ------------------------------------------------------------ a podcast show's own page
    /** A podcast show: its header and its episodes, newest first as YouTube Music lists them. */
    public static class Show {
        public String title, author, thumb, description;
        public final List<Card> episodes = new ArrayList<Card>();
    }
    public static void podcastAsync(final String browseId, YtMusic.Cb<Show> cb) {
        async(new Callable<Show>() { @Override public Show call() throws Exception { return podcast(browseId); } }, cb);
    }
    public static Show podcast(String browseId) throws Exception {
        String raw = post(body(browseId, null, null));
        JSONObject root = new JSONObject(raw);
        Show show = new Show();
        String[] headers = {"musicResponsiveHeaderRenderer", "musicImmersiveHeaderRenderer", "musicDetailHeaderRenderer",
                "musicVisualHeaderRenderer", "musicHeaderRenderer"};
        JSONObject h = null;
        for (int i = 0; i < headers.length && h == null; i++) h = findKey(root, headers[i]);
        if (h != null) {
            show.title = text(h.optJSONObject("title"));
            show.author = text(h.optJSONObject("straplineTextOne"));
            if (show.author == null) show.author = text(h.optJSONObject("subtitle"));
            JSONObject th = path(h, "thumbnail", "musicThumbnailRenderer", "thumbnail");
            if (th == null) th = path(h, "thumbnail", "croppedSquareThumbnailRenderer", "thumbnail");
            if (th == null) th = path(h, "foregroundThumbnail", "musicThumbnailRenderer", "thumbnail");
            show.thumb = thumb(th);
            JSONObject d = path(h, "description", "musicDescriptionShelfRenderer", "description");
            if (d == null) d = h.optJSONObject("description");
            show.description = text(d);
        }
        List<JSONObject> rows = new ArrayList<JSONObject>();
        collectAll(root, "musicMultiRowListItemRenderer", rows);
        addEpisodes(show, rows);
        // The first response holds the newest few; the continuations bring the rest.
        String token = firstContinuation(raw);
        for (int i = 0; token != null && i < 6; i++) {
            JSONObject more = new JSONObject(post(URL_BROWSE + "&ctoken=" + token + "&continuation=" + token + "&type=next",
                    body(null, null, token)));
            int before = show.episodes.size();
            List<JSONObject> r2 = new ArrayList<JSONObject>();
            collectAll(more, "musicMultiRowListItemRenderer", r2);
            addEpisodes(show, r2);
            if (show.episodes.size() == before) break;
            token = firstContinuation(more.toString());
        }
        return show;
    }
    private static void collectAll(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject hit = o.optJSONObject(key);
            if (hit != null) { out.add(hit); return; }
            Iterator<String> it = o.keys();
            while (it.hasNext()) collectAll(o.opt(it.next()), key, out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectAll(a.opt(i), key, out);
        }
    }
    private static final Pattern CONT = Pattern.compile("\"(?:nextContinuationData|continuationCommand)\":\\{\"(?:continuation|token)\":\"([^\"]+)\"");
    private static String firstContinuation(String raw) {
        Matcher m = CONT.matcher(raw);
        return m.find() ? m.group(1) : null;
    }
    private static void addEpisodes(Show show, List<JSONObject> rows) {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (int i = 0; i < show.episodes.size(); i++) seen.add(show.episodes.get(i).videoId);
        for (int i = 0; i < rows.size(); i++) {
            JSONObject multi = rows.get(i);
            Card c = new Card();
            c.title = text(multi.optJSONObject("title"));
            c.thumb = thumb(path(multi, "thumbnail", "musicThumbnailRenderer", "thumbnail"));
            JSONObject we = path(multi, "onTap", "watchEndpoint");
            if (we == null) we = path(multi, "playNavigationEndpoint", "watchEndpoint");
            if (we == null) we = path(multi, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint");
            if (we == null) continue;
            c.kind = SONG;
            c.videoId = we.optString("videoId", null);
            c.playlistId = we.optString("playlistId", null);
            if (c.videoId == null || c.title == null || !seen.add(c.videoId)) continue;
            c.episode = true;
            c.desc = text(multi.optJSONObject("description"));
            String a = text(multi.optJSONObject("subtitle"));
            String b = text(multi.optJSONObject("secondTitle"));
            String len = text(multi.optJSONObject("durationText"));
            if (len == null) len = findDuration(multi);
            c.duration = len;
            StringBuilder sb = new StringBuilder();
            if (a != null) sb.append(a);
            if (b != null && !b.equals(show.title) && !(a != null && a.contains(b))) { if (sb.length() > 0) sb.append(" \u2022 "); sb.append(b); }
            if (len != null && sb.indexOf(len) < 0) { if (sb.length() > 0) sb.append(" \u2022 "); sb.append(len); }
            c.sub = sb.toString();
            show.episodes.add(c);
        }
    }
    // ------------------------------------------------------------ parsing

    private static JSONObject sectionList(JSONObject root) {
        JSONObject c = root.optJSONObject("contents");
        if (c == null) return null;
        JSONObject sc = c.optJSONObject("singleColumnBrowseResultsRenderer");
        if (sc != null) {
            JSONArray tabs = sc.optJSONArray("tabs");
            if (tabs != null && tabs.length() > 0) {
                JSONObject tab = tabs.optJSONObject(0);
                JSONObject tr = tab == null ? null : tab.optJSONObject("tabRenderer");
                JSONObject content = tr == null ? null : tr.optJSONObject("content");
                return content == null ? null : content.optJSONObject("sectionListRenderer");
            }
        }
        JSONObject tc = c.optJSONObject("twoColumnBrowseResultsRenderer");
        if (tc != null) {
            JSONObject sec = tc.optJSONObject("secondaryContents");
            return sec == null ? null : sec.optJSONObject("sectionListRenderer");
        }
        return null;
    }

    private static String continuation(JSONObject root) {
        JSONObject sl = sectionList(root);
        JSONArray c = sl == null ? null : sl.optJSONArray("continuations");
        if (c == null || c.length() == 0) return null;
        JSONObject n = c.optJSONObject(0) == null ? null : c.optJSONObject(0).optJSONObject("nextContinuationData");
        return n == null ? null : n.optString("continuation", null);
    }

    static Page parse(JSONObject root) {
        Page page = new Page();
        JSONObject sl = sectionList(root);
        if (sl == null) return page;
        JSONObject header = sl.optJSONObject("header");
        JSONObject chipCloud = header == null ? null : header.optJSONObject("chipCloudRenderer");
        JSONArray chips = chipCloud == null ? null : chipCloud.optJSONArray("chips");
        if (chips != null) {
            for (int i = 0; i < chips.length(); i++) {
                JSONObject ch = chips.optJSONObject(i) == null ? null : chips.optJSONObject(i).optJSONObject("chipCloudChipRenderer");
                if (ch == null) continue;
                Card c = new Card();
                c.kind = MOOD;
                c.title = text(ch.optJSONObject("text"));
                JSONObject be = path(ch, "navigationEndpoint", "browseEndpoint");
                if (be != null) { c.browseId = be.optString("browseId", null); c.params = be.optString("params", null); }
                if (c.title != null && c.browseId != null) page.chips.add(c);
            }
        }
        addShelves(page, sl.optJSONArray("contents"));
        AiMusicFilter.page(page);
        return page;
    }

    private static void addShelves(Page page, JSONArray contents) {
        if (contents == null) return;
        for (int i = 0; i < contents.length(); i++) {
            JSONObject c = contents.optJSONObject(i);
            if (c == null) continue;
            try {
                Shelf s = shelf(c);
                if (s != null && (!s.cards.isEmpty() || s.body != null)) page.shelves.add(s);
            } catch (Exception ignored) { }
        }
    }

    private static Shelf shelf(JSONObject c) {
        JSONObject carousel = c.optJSONObject("musicCarouselShelfRenderer");
        if (carousel == null) carousel = c.optJSONObject("musicImmersiveCarouselShelfRenderer");
        if (carousel != null) {
            Shelf s = new Shelf();
            JSONObject h = carousel.optJSONObject("header");
            JSONObject hb = h == null ? null : h.optJSONObject("musicCarouselShelfBasicHeaderRenderer");
            if (hb == null && h != null) hb = h.optJSONObject("musicImmersiveCarouselShelfBasicHeaderRenderer");
            if (hb != null) { s.title = text(hb.optJSONObject("title")); s.strap = text(hb.optJSONObject("strapline")); }
            JSONArray items = carousel.optJSONArray("contents");
            boolean allMoods = items != null && items.length() > 0;
            boolean anyList = false;
            if (items != null) for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                if (it == null) continue;
                Card card = card(it);
                if (card == null) continue;
                s.cards.add(card);
                if (card.kind != MOOD) allMoods = false;
                if (it.has("musicResponsiveListItemRenderer") || it.has("musicMultiRowListItemRenderer")) anyList = true;
            }
            s.style = allMoods ? STYLE_MOODS : (anyList ? STYLE_LIST : STYLE_CAROUSEL);
            return s;
        }
        JSONObject shelf = c.optJSONObject("musicShelfRenderer");
        if (shelf != null) {
            Shelf s = new Shelf();
            s.title = text(shelf.optJSONObject("title"));
            s.style = STYLE_LIST;
            JSONArray items = shelf.optJSONArray("contents");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                Card card = card(items.optJSONObject(i));
                if (card != null) s.cards.add(card);
            }
            return s;
        }
        JSONObject grid = c.optJSONObject("gridRenderer");
        if (grid != null) {
            Shelf s = new Shelf();
            JSONObject h = grid.optJSONObject("header");
            JSONObject hb = h == null ? null : h.optJSONObject("gridHeaderRenderer");
            if (hb != null) s.title = text(hb.optJSONObject("title"));
            s.style = STYLE_MOODS;
            JSONArray items = grid.optJSONArray("items");
            if (items != null) for (int i = 0; i < items.length(); i++) {
                Card card = card(items.optJSONObject(i));
                if (card != null) s.cards.add(card);
            }
            return s;
        }
        JSONObject about = c.optJSONObject("musicDescriptionShelfRenderer");
        if (about != null) {
            Shelf s = new Shelf();
            s.style = STYLE_ABOUT;
            s.title = text(about.optJSONObject("header"));
            if (s.title == null) s.title = "About";
            s.body = text(about.optJSONObject("description"));
            return s;
        }
        return null;
    }

    private static Card card(JSONObject it) {
        if (it == null) return null;
        JSONObject two = it.optJSONObject("musicTwoRowItemRenderer");
        if (two != null) {
            Card c = new Card();
            c.title = text(two.optJSONObject("title"));
            c.sub = text(two.optJSONObject("subtitle"));
            c.thumb = thumb(path(two, "thumbnailRenderer", "musicThumbnailRenderer", "thumbnail"));
            endpoint(c, two.optJSONObject("navigationEndpoint"));
            return c.title == null || c.kind < 0 ? null : c;
        }
        JSONObject list = it.optJSONObject("musicResponsiveListItemRenderer");
        if (list != null) {
            Card c = new Card();
            JSONArray cols = list.optJSONArray("flexColumns");
            if (cols != null && cols.length() > 0) {
                c.title = flexText(cols.optJSONObject(0));
                StringBuilder sub = new StringBuilder();
                for (int i = 1; i < cols.length() && i < 3; i++) {
                    String t = flexText(cols.optJSONObject(i));
                    if (t == null || t.length() == 0) continue;
                    if (sub.length() > 0) sub.append(" • ");
                    sub.append(t);
                }
                c.sub = sub.toString();
            }
            c.thumb = thumb(path(list, "thumbnail", "musicThumbnailRenderer", "thumbnail"));
            JSONObject pid = list.optJSONObject("playlistItemData");
            if (pid != null && pid.optString("videoId", "").length() > 0) {
                c.kind = SONG;
                c.videoId = pid.optString("videoId");
            }
            if (c.videoId == null) {
                JSONObject we = path(list, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint");
                if (we != null) { c.kind = SONG; c.videoId = we.optString("videoId", null); c.playlistId = we.optString("playlistId", null); }
            }
            if (c.videoId == null) endpoint(c, list.optJSONObject("navigationEndpoint"));
            return c.title == null || (c.videoId == null && c.browseId == null) ? null : c;
        }
        JSONObject multi = it.optJSONObject("musicMultiRowListItemRenderer");
        if (multi != null) {
            Card c = new Card();
            c.title = text(multi.optJSONObject("title"));
            String show = text(multi.optJSONObject("secondTitle"));
            if (show == null) show = text(multi.optJSONObject("subtitle"));
            c.thumb = thumb(path(multi, "thumbnail", "musicThumbnailRenderer", "thumbnail"));
            JSONObject we = path(multi, "onTap", "watchEndpoint");
            if (we == null) we = path(multi, "playNavigationEndpoint", "watchEndpoint");
            if (we == null) we = path(multi, "overlay", "musicItemThumbnailOverlayRenderer", "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "watchEndpoint");
            if (we != null) {
                c.kind = SONG;
                c.videoId = we.optString("videoId", null);
                c.playlistId = we.optString("playlistId", null);
            }
            String len = text(multi.optJSONObject("durationText"));
            if (len == null) len = findDuration(multi);
            c.duration = len;
            StringBuilder sb = new StringBuilder();
            if (show != null) sb.append(show);
            if (len != null) { if (sb.length() > 0) sb.append(" \u2022 "); sb.append(len); }
            c.sub = sb.toString();
            if (c.videoId == null) return null;
            c.episode = true;
            return c.title == null ? null : c;
        }
        JSONObject nav = it.optJSONObject("musicNavigationButtonRenderer");
        if (nav != null) {
            Card c = new Card();
            c.kind = MOOD;
            c.title = text(nav.optJSONObject("buttonText"));
            JSONObject be = path(nav, "clickCommand", "browseEndpoint");
            if (be != null) { c.browseId = be.optString("browseId", null); c.params = be.optString("params", null); }
            JSONObject solid = nav.optJSONObject("solid");
            if (solid != null) c.color = (int) solid.optLong("leftStripeColor", 0xFF3A3A3AL) | 0xFF000000;
            return c.title == null || c.browseId == null ? null : c;
        }
        return null;
    }

    /** The "12:34" / "1 hr 5 min" label an episode row carries somewhere in its overlay, or null. */
    private static String findDuration(JSONObject row) {
        String raw = row.toString();
        Matcher m = Pattern.compile("\"text\":\"(\\d{1,2}:\\d{2}(?::\\d{2})?|\\d+ (?:hr|min)[^\"]{0,12})\"").matcher(raw);
        return m.find() ? m.group(1) : null;
    }

    private static void endpoint(Card c, JSONObject nav) {
        c.kind = -1;
        if (nav == null) return;
        JSONObject we = nav.optJSONObject("watchEndpoint");
        if (we != null) {
            c.videoId = we.optString("videoId", null);
            c.playlistId = we.optString("playlistId", null);
            String type = path(we, "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig") == null ? "" :
                    path(we, "watchEndpointMusicSupportedConfigs", "watchEndpointMusicConfig").optString("musicVideoType", "");
            c.kind = type.contains("OMV") || type.contains("UGC") ? VIDEO : SONG;
            if (c.videoId == null) c.kind = -1;
            return;
        }
        JSONObject be = nav.optJSONObject("browseEndpoint");
        if (be != null) {
            c.browseId = be.optString("browseId", null);
            String type = path(be, "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig") == null ? "" :
                    path(be, "browseEndpointContextSupportedConfigs", "browseEndpointContextMusicConfig").optString("pageType", "");
            if (type.contains("PODCAST") || (c.browseId != null && c.browseId.startsWith("MPSP"))) c.kind = PODCAST;
            else if (type.contains("ARTIST") || type.contains("CHANNEL")) c.kind = ARTIST;
            else if (type.contains("ALBUM") || type.contains("AUDIOBOOK")) c.kind = ALBUM;
            else if (type.contains("PLAYLIST")) c.kind = PLAYLIST;
            else if (c.browseId != null && c.browseId.startsWith("UC")) c.kind = ARTIST;
            else if (c.browseId != null && c.browseId.startsWith("MPRE")) c.kind = ALBUM;
            else if (c.browseId != null && c.browseId.startsWith("VL")) c.kind = PLAYLIST;
            if (c.browseId == null) c.kind = -1;
            return;
        }
        JSONObject ve = nav.optJSONObject("watchPlaylistEndpoint");
        if (ve != null) { c.playlistId = ve.optString("playlistId", null); c.kind = c.playlistId == null ? -1 : PLAYLIST; }
    }

    // ------------------------------------------------------------ json helpers

    private static JSONObject path(JSONObject o, String... keys) {
        JSONObject cur = o;
        for (int i = 0; cur != null && i < keys.length; i++) cur = cur.optJSONObject(keys[i]);
        return cur;
    }

    private static String text(JSONObject t) {
        if (t == null) return null;
        JSONArray runs = t.optJSONArray("runs");
        if (runs == null) {
            String simple = ColorUtil.clean(t.optString("simpleText", null));
            return simple == null || simple.length() == 0 ? null : simple;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        String out = ColorUtil.clean(sb.toString());
        return out == null || out.length() == 0 ? null : out;
    }

    private static String flexText(JSONObject col) {
        JSONObject r = col == null ? null : col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return r == null ? null : text(r.optJSONObject("text"));
    }

    private static String thumb(JSONObject thumbnail) {
        JSONArray a = thumbnail == null ? null : thumbnail.optJSONArray("thumbnails");
        if (a == null || a.length() == 0) return null;
        JSONObject best = a.optJSONObject(a.length() - 1);
        String url = best == null ? null : best.optString("url", null);
        if (url != null && url.contains("=w") && url.contains("-h")) url = url.replaceAll("=w\\d+-h\\d+", "=w544-h544");
        return url;
    }

    // ------------------------------------------------------------ album of a song

    private static final String URL_NEXT = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false";

    /** {browseId, name} of the album a YouTube Music song belongs to, or null. */
    public static String[] albumOf(String videoId) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", "1.20250310.01.00");
        client.put("hl", "en");
        JSONObject ctx = new JSONObject();
        ctx.put("client", client);
        JSONObject b = new JSONObject();
        b.put("context", ctx);
        b.put("videoId", videoId);
        b.put("isAudioOnly", true);
        return findAlbum(new JSONObject(post(URL_NEXT, b.toString())));
    }

    public static void albumOfAsync(final String videoId, YtMusic.Cb<String[]> cb) {
        async(new Callable<String[]>() {
            @Override public String[] call() throws Exception {
                String[] r = albumOf(videoId);
                if (r == null) throw new Exception("no album");
                return r;
            }
        }, cb);
    }

    private static String[] findAlbum(Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject nav = o.optJSONObject("navigationEndpoint");
            JSONObject be = nav == null ? null : nav.optJSONObject("browseEndpoint");
            if (be != null && o.has("text")) {
                JSONObject cfg = be.optJSONObject("browseEndpointContextSupportedConfigs");
                cfg = cfg == null ? null : cfg.optJSONObject("browseEndpointContextMusicConfig");
                if (cfg != null && "MUSIC_PAGE_TYPE_ALBUM".equals(cfg.optString("pageType"))) {
                    return new String[]{be.optString("browseId"), o.optString("text")};
                }
            }
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                String[] r = findAlbum(o.opt(keys.next()));
                if (r != null) return r;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String[] r = findAlbum(a.opt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    /** The widest picture in an artist page's immersive header, or null. */
    public static String headerImage(String raw) {
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject h = root.optJSONObject("header");
            JSONObject im = h == null ? null : h.optJSONObject("musicImmersiveHeaderRenderer");
            if (im == null) return null;
            JSONObject t = im.optJSONObject("thumbnail");
            t = t == null ? null : t.optJSONObject("musicThumbnailRenderer");
            t = t == null ? null : t.optJSONObject("thumbnail");
            JSONArray a = t == null ? null : t.optJSONArray("thumbnails");
            if (a == null || a.length() == 0) return null;
            String best = null; int bw = -1;
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null && x.optInt("width") > bw) { bw = x.optInt("width"); best = x.optString("url", null); }
            }
            return best;
        } catch (Throwable e) { return null; }
    }

    /** "6.1M" of the artist header's "6.1M monthly listeners", or null. */
    public static String monthlyListeners(String raw) {
        try {
            JSONObject h = new JSONObject(raw).optJSONObject("header");
            JSONObject im = h == null ? null : h.optJSONObject("musicImmersiveHeaderRenderer");
            JSONObject m = im == null ? null : im.optJSONObject("monthlyListenerCount");
            JSONArray runs = m == null ? null : m.optJSONArray("runs");
            if (runs == null || runs.length() == 0) return null;
            String t = runs.getJSONObject(0).optString("text", "").trim();
            int sp = t.indexOf(' ');
            String n = sp > 0 ? t.substring(0, sp) : t;
            return n.length() == 0 ? null : n;
        } catch (Throwable e) { return null; }
    }

    /** "180K" of the artist header's "180K subscribers", or null. */
    public static String subscriberCount(String raw) {
        try {
            JSONObject t = findKey(new JSONObject(raw), "subscriberCountText");
            if (t == null) return null;
            JSONArray runs = t.optJSONArray("runs");
            String s = runs != null && runs.length() > 0 ? runs.getJSONObject(0).optString("text", "") : t.optString("simpleText", "");
            s = s.trim();
            int sp = s.indexOf(' ');
            String n = sp > 0 ? s.substring(0, sp) : s;
            return n.length() == 0 ? null : n;
        } catch (Throwable e) { return null; }
    }

    // ------------------------------------------------------------ an album's own header

    /** What an album page's header says: {title, artist, year, thumb, description}; any entry may be null. */
    public static String[] albumHeader(String playlistUrl) throws Exception {
        Matcher m = Pattern.compile("list=([A-Za-z0-9_-]+)").matcher(playlistUrl == null ? "" : playlistUrl);
        if (!m.find()) throw new Exception("no playlist id");
        String id = m.group(1);
        JSONObject root = new JSONObject(post(body(id.startsWith("VL") ? id : "VL" + id, null, null)));
        JSONObject h = findKey(root, "musicResponsiveHeaderRenderer");
        if (h == null) h = findKey(root, "musicDetailHeaderRenderer");
        if (h == null) h = findKey(root, "musicEditablePlaylistDetailHeaderRenderer");
        if (h != null && h.optJSONObject("header") != null) h = h.optJSONObject("header");
        if (h == null) throw new Exception("no header");
        String title = text(h.optJSONObject("title"));
        String artist = text(h.optJSONObject("straplineTextOne"));
        String sub = text(h.optJSONObject("subtitle"));
        String year = null;
        if (sub != null) {
            Matcher y = Pattern.compile("\\b(19|20)\\d\\d\\b").matcher(sub);
            if (y.find()) year = y.group();
            if (artist == null) {
                String[] parts = sub.split("\\s*[\u2022\u00b7]\\s*");
                for (int i = 0; i < parts.length; i++) {
                    String q = parts[i].trim();
                    String lo = q.toLowerCase();
                    if (q.length() == 0 || lo.equals("album") || lo.equals("single") || lo.equals("ep") || lo.equals("playlist") || q.matches("(19|20)\\d\\d")) continue;
                    artist = q;
                    break;
                }
            }
        }
        String thumb = null;
        JSONObject t = path(h, "thumbnail", "musicThumbnailRenderer", "thumbnail");
        if (t == null) t = path(h, "thumbnail", "croppedSquareThumbnailRenderer", "thumbnail");
        if (t != null) thumb = thumb(t);
        String desc = null;
        JSONObject ds = findKey(root, "musicDescriptionShelfRenderer");
        if (ds != null) desc = text(ds.optJSONObject("description"));
        if (desc == null) desc = text(h.optJSONObject("description"));
        return new String[]{title, artist, year, thumb, desc};
    }
}
