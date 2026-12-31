package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Spotify's taste, played from YouTube Music (SpotifyRecommendations in the original).
 *
 * A song is found on Spotify, Spotify's own station for it is read with the web player's session
 * ({@link SpotifyAuth}), and each track the station names is matched back to a YouTube Music song. Spotify only
 * chooses; nothing is streamed from it. Every step is best effort: no session, no match for the seed, an empty
 * station or a failed request all answer with nothing, and the callers keep to what they had.
 *
 * Three places read it: Home's Top Picks and the speed dial's Spotify tiles (seeded from songs of the person's own
 * Spotify library, see {@link SpotifyTaste}, a few from each so no one song fills them) and Autoplay (what Spotify plays after the song that just ended).
 */
public final class SpotifyRecs {

    private SpotifyRecs() {}

    public static final String K_ON = "sp_algo";

    private static final String STATIONS = "https://spclient.wg.spotify.com/radio-apollo/v3/stations/";
    private static final String RECS = "https://api.spotify.com/v1/recommendations";
    private static final String TRACKS = "https://api.spotify.com/v1/tracks";
    private static final String SEARCH = "https://api.spotify.com/v1/search";

    private static final int DIAL_SEEDS = 6;
    private static final int DIAL_PER_SEED = 12;
    private static final int DIAL_MAX = 24;
    private static final long DIAL_FRESH_MS = 20L * 60L * 1000L;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newCachedThreadPool();
    private static final ExecutorService MATCH = Executors.newFixedThreadPool(4);

    private static List<Song> dial = new ArrayList<Song>();
    private static long dialAt;
    private static boolean dialBusy;

    private static final class Pick {
        String id, title, artist;
        boolean named() { return title != null && title.length() > 0 && artist != null && artist.length() > 0; }
    }

    /** Whether Spotify's taste should be used: an account is connected and the person has not turned it off. */
    public static boolean on(Context c) {
        return SpotifyAuth.signedIn(c) && !"0".equals(Prefs.getRaw(c, K_ON, "1"));
    }

    public static void setOn(Context c, boolean on) {
        Prefs.putRaw(c, K_ON, on ? "1" : "0");
        if (!on) invalidate();
    }

    public static synchronized void invalidate() {
        dial = new ArrayList<Song>();
        dialAt = 0;
    }

    public static synchronized List<Song> dialCached() {
        return new ArrayList<Song>(dial);
    }

    // ------------------------------------------------------------ the speed dial

    /** Fills the dial's Spotify tiles in the background when there are none or they are old; [changed] runs after. */
    public static void ensureDial(final Context c, final Runnable changed) {
        if (!on(c)) return;
        synchronized (SpotifyRecs.class) {
            if (dialBusy) return;
            if (!dial.isEmpty() && System.currentTimeMillis() - dialAt < DIAL_FRESH_MS) return;
            dialBusy = true;
        }
        final Context app = c.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override public void run() {
                List<Song> out = new ArrayList<Song>();
                try {
                    out = dialPicks(app);
                } catch (Exception ignored) { }
                final boolean got = !out.isEmpty();
                synchronized (SpotifyRecs.class) {
                    if (got) { dial = out; dialAt = System.currentTimeMillis(); }
                    // nothing came back: try again in five minutes, not on every redraw of Home
                    else dialAt = System.currentTimeMillis() - DIAL_FRESH_MS + 5L * 60L * 1000L;
                    dialBusy = false;
                }
                if (got && changed != null) UI.post(changed);
            }
        });
    }

    /** Seeds from the account's top songs: two from each span, moved on once a day. */
    private static List<SpotifyTaste.Seed> topSeeds(Context c) {
        List<SpotifyTaste.Seed> out = new ArrayList<SpotifyTaste.Seed>();
        Set<String> ids = new HashSet<String>();
        String[] spans = {"SHORT_TERM", "MID_TERM", "LONG_TERM"};
        int day = (int) (System.currentTimeMillis() / (24L * 3600L * 1000L));
        for (int s = 0; s < spans.length; s++) {
            try {
                List<SpotifyApi.Track> top = SpotifyApi.topTracks(c, spans[s]);
                for (int k = 0; k < Math.min(2, top.size()); k++) {
                    SpotifyApi.Track t = top.get((day * 2 + k) % top.size());
                    if (ids.add(t.id)) out.add(new SpotifyTaste.Seed(t.title, t.artist, t.id));
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** What Spotify recommends after songs from the person's own library, a few from each, found on YouTube Music. */
    private static List<Song> dialPicks(final Context c) throws Exception {
        List<SpotifyTaste.Seed> seeds = "1".equals(Prefs.getRaw(c, HomeDialPanel.K_SEEDS, "0"))
                ? topSeeds(c) : new ArrayList<SpotifyTaste.Seed>();
        if (seeds.isEmpty()) seeds = SpotifyTaste.seeds(c, DIAL_SEEDS);   // the top lists can't be read
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < seeds.size(); i++) seen.add(SpotifyApi.normKey(seeds.get(i).title, seeds.get(i).artist));
        if (seeds.isEmpty()) return new ArrayList<Song>();

        final List<List<Pick>> stations = new ArrayList<List<Pick>>(Collections.<List<Pick>>nCopies(seeds.size(), null));
        final CountDownLatch got = new CountDownLatch(seeds.size());
        for (int i = 0; i < seeds.size(); i++) {
            final int at = i;
            final SpotifyTaste.Seed seed = seeds.get(i);
            POOL.execute(new Runnable() {
                @Override public void run() {
                    try {
                        List<Pick> p = seed.id != null && seed.id.length() > 0
                                ? picksForId(c, seed.id, DIAL_PER_SEED) : picksFor(c, seed.title, seed.artist, DIAL_PER_SEED);
                        synchronized (stations) { stations.set(at, p); }
                    } catch (Exception ignored) {
                    } finally {
                        got.countDown();
                    }
                }
            });
        }
        got.await(25, TimeUnit.SECONDS);

        // the first of each station, then the second of each, so no one seed fills the dial
        List<Pick> mixed = new ArrayList<Pick>();
        Set<String> ids2 = new HashSet<String>();
        Set<String> songs = new HashSet<String>(seen);
        int longest = 0;
        synchronized (stations) {
            for (int i = 0; i < stations.size(); i++) if (stations.get(i) != null) longest = Math.max(longest, stations.get(i).size());
            for (int row = 0; row < longest && mixed.size() < DIAL_MAX; row++) {
                for (int i = 0; i < stations.size() && mixed.size() < DIAL_MAX; i++) {
                    List<Pick> st = stations.get(i);
                    if (st == null || row >= st.size()) continue;
                    Pick p = st.get(row);
                    if (ids2.add(p.id) && songs.add(SpotifyApi.normKey(p.title, p.artist))) mixed.add(p);
                }
            }
        }
        return match(c, mixed);
    }

    // ------------------------------------------------------------ autoplay

    public interface Cb {
        void onSongs(List<Song> songs);
    }

    /** YouTube Music songs for what Spotify would play after [title] by [artist]; empty when it can't say. */
    public static void songsAsync(final Context c, final String title, final String artist, final int limit, final Cb cb) {
        final Context app = c.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override public void run() {
                List<Song> out = new ArrayList<Song>();
                try {
                    out = match(app, picksFor(app, title, artist, limit));
                } catch (Exception ignored) { }
                final List<Song> fin = out;
                UI.post(new Runnable() { @Override public void run() { cb.onSongs(fin); } });
            }
        });
    }

    // ------------------------------------------------------------ Spotify side

    private static List<Pick> picksFor(Context c, String title, String artist, int limit) throws Exception {
        List<Pick> none = new ArrayList<Pick>();
        if (title == null || artist == null || title.length() == 0 || artist.length() == 0) return none;
        SpotifyAuth.Tokens t = SpotifyAuth.tokens(c);
        String seed = findTrackId(t, title, artist);
        if (seed == null) return none;
        return picksForId(c, seed, limit);
    }

    /** Spotify's station for a track whose id is already known (every song of the library has one). */
    private static List<Pick> picksForId(Context c, String seed, int limit) throws Exception {
        SpotifyAuth.Tokens t = SpotifyAuth.tokens(c);
        int n = Math.max(1, Math.min(100, limit));
        List<Pick> picks = parse(get(STATIONS + "spotify:track:" + seed + "?count=" + n + "&autoplay=true", t));
        if (picks.isEmpty()) picks = parse(get(RECS + "?seed_tracks=" + seed + "&limit=" + n, t));
        List<Pick> out = new ArrayList<Pick>();
        for (int i = 0; i < picks.size(); i++) if (!seed.equals(picks.get(i).id)) out.add(picks.get(i));
        return named(out, t);
    }

    private static String findTrackId(SpotifyAuth.Tokens t, String title, String artist) throws Exception {
        String q = URLEncoder.encode(title + " " + artist, "UTF-8");
        String body = get(SEARCH + "?q=" + q + "&type=track&limit=10", t);
        if (body == null) return null;
        JSONObject root = new JSONObject(body);
        JSONObject tracks = root.optJSONObject("tracks");
        JSONArray items = tracks == null ? null : tracks.optJSONArray("items");
        if (items == null) return null;
        SpotifyApi.Track want = new SpotifyApi.Track();
        want.title = title;
        want.artist = artist;
        String bestId = null;
        int bs = 44;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String id = it.optString("id", "");
            if (id.length() == 0) continue;
            Song cand = new Song();
            cand.title = it.optString("name", "");
            cand.duration = it.optLong("duration_ms", 0);
            JSONArray arts = it.optJSONArray("artists");
            StringBuilder sb = new StringBuilder();
            for (int k = 0; arts != null && k < arts.length(); k++) {
                JSONObject a = arts.optJSONObject(k);
                if (a == null) continue;
                if (sb.length() > 0) sb.append(", ");
                sb.append(a.optString("name", ""));
            }
            cand.artist = sb.toString();
            int sc = SpotifyApi.score(cand, want);
            if (sc > bs) { bs = sc; bestId = id; }
        }
        return bestId;
    }

    /** A station answers `tracks` (or `items`); an entry is a full track, a flat one, or a uri with names under metadata. */
    private static List<Pick> parse(String body) {
        List<Pick> out = new ArrayList<Pick>();
        if (body == null) return out;
        try {
            JSONObject root = new JSONObject(body);
            JSONArray list = root.optJSONArray("tracks");
            if (list == null || list.length() == 0) list = root.optJSONArray("items");
            if (list == null) return out;
            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.optJSONObject(i);
                if (e == null) continue;
                String uri = e.optString("uri", "");
                String id = uri.length() > 0 ? uri.substring(uri.lastIndexOf(':') + 1) : e.optString("id", "");
                if (id.length() == 0 || !seen.add(id)) continue;
                JSONObject meta = e.optJSONObject("metadata");
                Pick p = new Pick();
                p.id = id;
                p.title = e.optString("name", "");
                if (p.title.length() == 0 && meta != null) p.title = meta.optString("title", "");
                StringBuilder sb = new StringBuilder();
                JSONArray arts = e.optJSONArray("artists");
                for (int k = 0; arts != null && k < arts.length(); k++) {
                    JSONObject a = arts.optJSONObject(k);
                    String n = a == null ? "" : a.optString("name", "");
                    if (n.length() == 0) continue;
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(n);
                }
                p.artist = sb.toString();
                if (p.artist.length() == 0) p.artist = e.optString("artistName", "");
                if (p.artist.length() == 0 && meta != null) p.artist = meta.optString("artist_name", "");
                out.add(p);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** A station may name its tracks by id alone: the names are asked for in one go, and what still has none is dropped. */
    private static List<Pick> named(List<Pick> picks, SpotifyAuth.Tokens t) {
        List<String> nameless = new ArrayList<String>();
        for (int i = 0; i < picks.size(); i++) if (!picks.get(i).named()) nameless.add(picks.get(i).id);
        List<Pick> names = new ArrayList<Pick>();
        for (int from = 0; from < nameless.size(); from += 50) {
            StringBuilder ids = new StringBuilder();
            for (int i = from; i < Math.min(nameless.size(), from + 50); i++) {
                if (ids.length() > 0) ids.append(',');
                ids.append(nameless.get(i));
            }
            try { names.addAll(parse(get(TRACKS + "?ids=" + ids, t))); } catch (Exception ignored) { }
        }
        List<Pick> out = new ArrayList<Pick>();
        for (int i = 0; i < picks.size(); i++) {
            Pick p = picks.get(i);
            if (p.named()) { out.add(p); continue; }
            for (int k = 0; k < names.size(); k++) {
                if (p.id.equals(names.get(k).id) && names.get(k).named()) { out.add(names.get(k)); break; }
            }
        }
        return out;
    }

    private static String get(String url, SpotifyAuth.Tokens t) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(12000);
        h.setReadTimeout(20000);
        h.setRequestProperty("Authorization", "Bearer " + t.bearer);
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("App-platform", "WebPlayer");
        h.setRequestProperty("Origin", "https://open.spotify.com");
        h.setRequestProperty("Referer", "https://open.spotify.com/");
        h.setRequestProperty("User-Agent", SpotifyAuth.UA);
        if (t.client != null) h.setRequestProperty("Client-Token", t.client);
        int code = h.getResponseCode();
        if (code / 100 != 2) return null;
        return SpotifyAuth.read(h.getInputStream());
    }

    // ------------------------------------------------------------ YouTube Music side

    /** Each pick's song on YouTube Music, in Spotify's order; what has no match is dropped. */
    private static List<Song> match(Context c, List<Pick> picks) throws Exception {
        SpotifyApi.init(c);
        final int n = Math.min(picks.size(), DIAL_MAX);
        final List<Song> found = new ArrayList<Song>(Collections.<Song>nCopies(n, null));
        final CountDownLatch left = new CountDownLatch(n);
        for (int i = 0; i < n; i++) {
            final int at = i;
            final Pick p = picks.get(i);
            MATCH.execute(new Runnable() {
                @Override public void run() {
                    try {
                        SpotifyApi.Track t = new SpotifyApi.Track();
                        t.id = p.id;
                        t.title = p.title;
                        t.artist = p.artist;
                        Song hit = SpotifyApi.match(t);
                        synchronized (found) { found.set(at, hit); }
                    } finally {
                        left.countDown();
                    }
                }
            });
        }
        left.await(30, TimeUnit.SECONDS);
        SpotifyApi.saveMatches();
        List<Song> out = new ArrayList<Song>();
        Set<String> seen = new HashSet<String>();
        synchronized (found) {
            for (int i = 0; i < found.size(); i++) {
                Song s = found.get(i);
                if (s != null && s.videoId != null && seen.add(s.videoId.toLowerCase(Locale.US))) out.add(s);
            }
        }
        return out;
    }
}
