package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The person's own Spotify taste, read from their library: Liked Songs (newest first) and their first playlists.
 * Their artists are counted, the favourites are handed to {@link Taste} (which Home's shelves, its ordering and the
 * speed dial already follow), and a handful of their songs are kept as seeds for Spotify's stations. Nothing is
 * taken from what was played inside Dial: the library is the taste.
 *
 * Read in the background and kept for half a day; a failed read leaves what was there.
 */
public final class SpotifyTaste {

    private SpotifyTaste() {}

    private static final String KEY = "sp_taste";
    private static final long FRESH_MS = 12L * 3600L * 1000L;
    private static final int LIKED_MAX = 400, LIST_MAX = 100, LISTS = 5, ARTISTS = 40, SEEDS = 48;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static boolean busy;

    public static final class Seed {
        public final String title, artist, id;
        Seed(String t, String a, String i) { title = t; artist = a; id = i; }
    }

    private static JSONObject read(Context c) {
        try { return new JSONObject(Prefs.getRaw(c, KEY, "{}")); } catch (Exception e) { return new JSONObject(); }
    }

    /** True once a library has been read: Home can lean on it. */
    public static boolean ready(Context c) {
        return SpotifyRecs.on(c) && read(c).optJSONArray("artists") != null;
    }

    public static void clear(Context c) {
        Prefs.putRaw(c, KEY, "{}");
        Prefs.putRaw(c, KEY + "_try", "0");
    }

    /** The favourite artists, strongest first. */
    public static List<String> artists(Context c, int n) {
        List<String> out = new ArrayList<String>();
        JSONArray a = read(c).optJSONArray("artists");
        for (int i = 0; a != null && i < a.length() && out.size() < n; i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optString("n").length() > 0) out.add(o.optString("n"));
        }
        return out;
    }

    /**
     * An artist of the library for Home to lean on right now: the top ones take turns every few hours, so the
     * shelves follow the whole taste, not only the number one.
     */
    public static String homeArtist(Context c) {
        List<String> top = artists(c, 8);
        if (top.isEmpty()) return "";
        int turn = (int) ((System.currentTimeMillis() / (6L * 3600L * 1000L)) % top.size());
        return top.get(turn);
    }

    /** Songs of the library to start stations from; [n] of them, spread over what was saved and moving each day. */
    public static List<Seed> seeds(Context c, int n) {
        List<Seed> all = new ArrayList<Seed>();
        JSONArray a = read(c).optJSONArray("seeds");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) all.add(new Seed(o.optString("t"), o.optString("a"), o.optString("i")));
        }
        List<Seed> out = new ArrayList<Seed>();
        if (all.isEmpty()) return out;
        int day = (int) (System.currentTimeMillis() / (24L * 3600L * 1000L));
        int step = Math.max(1, all.size() / Math.max(1, n));
        for (int i = 0; i < n && out.size() < all.size(); i++) {
            Seed s = all.get(((day * 5) + i * step + i) % all.size());
            boolean dup = false;
            for (int k = 0; k < out.size(); k++) if (out.get(k) == s) dup = true;
            if (!dup) out.add(s);
        }
        return out;
    }

    /** Reads the library when it was never read or is old; [changed] runs on the main thread when new taste is in. */
    public static void refresh(final Context c, final boolean force, final Runnable changed) {
        if (!SpotifyRecs.on(c)) return;
        synchronized (SpotifyTaste.class) {
            if (busy) return;
            long at = read(c).optLong("at", 0);
            if (!force && at > 0 && System.currentTimeMillis() - at < FRESH_MS) return;
            // a failed read is tried again in 10 minutes, not on every redraw of Home
            long tried = parse(Prefs.getRaw(c, KEY + "_try", "0"));
            if (!force && System.currentTimeMillis() - tried < 10L * 60L * 1000L) return;
            busy = true;
        }
        final Context app = c.getApplicationContext();
        Prefs.putRaw(app, KEY + "_try", String.valueOf(System.currentTimeMillis()));
        POOL.execute(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                try { ok = load(app); } catch (Throwable ignored) { }
                synchronized (SpotifyTaste.class) { busy = false; }
                if (ok && changed != null) UI.post(changed);
            }
        });
    }

    private static long parse(String s) {
        try { return Long.parseLong(s); } catch (Exception e) { return 0; }
    }

    private static boolean load(Context c) throws Exception {
        final Map<String, double[]> count = new HashMap<String, double[]>();
        List<Seed> seeds = new ArrayList<Seed>();

        List<SpotifyApi.Track> liked = SpotifyApi.sample(c, SpotifyApi.LIKED_ID, LIKED_MAX);
        for (int i = 0; i < liked.size(); i++) {
            // what was saved lately says most about now
            tally(count, liked.get(i).artist, i < 100 ? 1.5 : 1.0);
            if (seeds.size() < 32 && i < 120 && i % 3 == 0) seeds.add(new Seed(liked.get(i).title, firstArtist(liked.get(i).artist), liked.get(i).id));
        }
        int lists = 0;
        List<SpotifyApi.Playlist> mine = SpotifyApi.playlists(c);
        for (int i = 0; i < mine.size() && lists < LISTS; i++) {
            SpotifyApi.Playlist p = mine.get(i);
            if (SpotifyApi.LIKED_ID.equals(p.id)) continue;
            lists++;
            try {
                List<SpotifyApi.Track> t = SpotifyApi.sample(c, p.id, LIST_MAX);
                for (int k = 0; k < t.size(); k++) {
                    tally(count, t.get(k).artist, 0.7);
                    if (seeds.size() < SEEDS && k % 9 == 0) seeds.add(new Seed(t.get(k).title, firstArtist(t.get(k).artist), t.get(k).id));
                }
            } catch (Exception ignored) { }
        }
        if (count.isEmpty()) return false;

        List<Map.Entry<String, double[]>> sorted = new ArrayList<Map.Entry<String, double[]>>(count.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, double[]>>() {
            @Override public int compare(Map.Entry<String, double[]> a, Map.Entry<String, double[]> b) {
                return Double.compare(b.getValue()[0], a.getValue()[0]);
            }
        });
        double max = sorted.get(0).getValue()[0];
        JSONArray arts = new JSONArray();
        Map<String, Double> weights = new LinkedHashMap<String, Double>();
        for (int i = 0; i < sorted.size() && i < ARTISTS; i++) {
            double w = 1d + 9d * Math.sqrt(sorted.get(i).getValue()[0] / max);
            JSONObject o = new JSONObject();
            o.put("n", sorted.get(i).getKey());
            o.put("w", w);
            arts.put(o);
            weights.put(sorted.get(i).getKey(), Double.valueOf(w));
        }
        JSONArray sd = new JSONArray();
        for (int i = 0; i < seeds.size(); i++) {
            JSONObject o = new JSONObject();
            o.put("t", seeds.get(i).title);
            o.put("a", seeds.get(i).artist);
            o.put("i", seeds.get(i).id);
            sd.put(o);
        }
        JSONObject root = new JSONObject();
        root.put("at", System.currentTimeMillis());
        root.put("artists", arts);
        root.put("seeds", sd);
        Prefs.putRaw(c, KEY, root.toString());
        Taste.seedExternal(c, weights);
        return true;
    }

    private static String firstArtist(String a) {
        if (a == null) return "";
        int i = a.indexOf(", ");
        return i > 0 ? a.substring(0, i) : a;
    }

    /** The first artist of a track is its artist; the others are featured and count less. */
    private static void tally(Map<String, double[]> m, String artists, double w) {
        if (artists == null || artists.length() == 0) return;
        String[] parts = artists.split(", ");
        for (int i = 0; i < parts.length; i++) {
            String n = parts[i].trim();
            if (n.length() == 0) continue;
            double[] v = m.get(n);
            if (v == null) { v = new double[1]; m.put(n, v); }
            v[0] += i == 0 ? w : w * 0.4;
        }
    }
}
