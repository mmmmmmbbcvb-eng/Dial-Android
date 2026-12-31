package com.my.dial;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * What the person likes, learned on the device from what they search for, open and play.
 * Nothing leaves the phone. Every signal fades with a half-life of three weeks, so the profile
 * follows the person's current mood instead of freezing on whatever they played in the first week.
 */
public class Taste {

    private static final String KEY = "taste_v1";
    private static final double HALF_LIFE_MS = 21d * 24 * 3600 * 1000;
    private static final int MAX_ARTISTS = 120, MAX_TERMS = 80;

    private static final Set<String> STOP = new HashSet<String>(Arrays.asList(
            "the", "a", "an", "of", "and", "for", "with", "music", "song", "songs", "best", "top", "new",
            "playlist", "mix", "hits", "to", "in", "on", "by", "feat", "ft", "official", "video", "audio",
            "lyrics", "like", "similar", "artists", "artist", "bands", "band", "essentials", "greatest"));

    /** A genre keyword followed by the styles that live under it (first one is the genre itself). */
    private static final String[][] RELATED = {
            {"metal", "heavy metal", "thrash metal", "death metal", "black metal", "metalcore", "power metal", "doom metal", "progressive metal"},
            {"rock", "classic rock", "alternative rock", "hard rock", "indie rock", "punk rock", "grunge", "psychedelic rock"},
            {"punk", "pop punk", "hardcore punk", "post punk", "skate punk"},
            {"hip hop", "old school hip hop", "boom bap", "trap", "underground hip hop", "conscious rap"},
            {"rap", "trap", "drill", "old school rap", "underground rap", "melodic rap"},
            {"pop", "indie pop", "synth pop", "dance pop", "electropop", "dream pop"},
            {"jazz", "smooth jazz", "jazz fusion", "bebop", "cool jazz", "modern jazz"},
            {"electronic", "house", "techno", "trance", "drum and bass", "synthwave", "ambient electronic"},
            {"edm", "big room house", "future bass", "dubstep", "progressive house"},
            {"classical", "piano classical", "baroque", "orchestral", "romantic classical", "chamber music"},
            {"arabic", "arabic pop", "khaleeji", "iraqi songs", "egyptian songs", "lebanese songs", "arabic rap"},
            {"lofi", "lofi hip hop", "chillhop", "ambient", "study beats", "jazzhop"},
            {"country", "classic country", "modern country", "country rock", "bluegrass"},
            {"r&b", "neo soul", "classic r&b", "alternative r&b", "soul"},
            {"reggae", "roots reggae", "dub", "dancehall", "ska"},
            {"blues", "delta blues", "electric blues", "blues rock"},
            {"latin", "reggaeton", "salsa", "bachata", "latin pop"},
            {"indie", "indie rock", "indie folk", "bedroom pop", "indie electronic"},
            {"folk", "indie folk", "acoustic folk", "folk rock", "americana"},
            {"k-pop", "k-pop girl group", "k-pop boy group", "korean r&b", "korean indie"},
            {"soundtrack", "movie score", "video game music", "anime soundtrack", "epic orchestral"}
    };

    // ------------------------------------------------------------ model

    public static class Entry {
        public String name, url, thumb, ctx;
        public double w;
        public long t;
    }

    // ------------------------------------------------------------ signals

    /** The person searched for [q]: each word of it becomes a bit more of their taste. */
    public static void noteQuery(Context c, String q) {
        if (q == null) return;
        List<String> toks = tokens(q);
        if (toks.isEmpty()) return;
        JSONObject root = read(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < toks.size(); i++) bump(root.optJSONArray("terms"), toks.get(i), 3, now);
        write(c, root);
    }

    /** The person opened an artist (from a result or a recommendation) while looking for [q]. */
    public static void noteArtist(Context c, YtMusic.Entity e, String q) {
        if (e == null || e.name == null) return;
        JSONObject root = read(c);
        long now = System.currentTimeMillis();
        JSONObject a = bumpArtist(root.optJSONArray("artists"), e.name, 3, now, q);
        try {
            if (e.url != null && e.url.length() > 0) a.put("u", e.url);
            if (e.thumb != null && e.thumb.length() > 0) a.put("i", e.thumb);
        } catch (Exception ignored) { }
        List<String> toks = tokens(q);
        for (int i = 0; i < toks.size(); i++) bump(root.optJSONArray("terms"), toks.get(i), 1, now);
        write(c, root);
    }

    /** The person played a song: its artist counts, and so do the words of the search that led to it. */
    public static void noteSong(Context c, Song s, String q) {
        if (s == null || s.artist == null || s.artist.length() == 0 || "Unknown artist".equals(s.artist)) return;
        JSONObject root = read(c);
        long now = System.currentTimeMillis();
        bumpArtist(root.optJSONArray("artists"), s.artist, 2, now, q);
        List<String> toks = tokens(q);
        for (int i = 0; i < toks.size(); i++) bump(root.optJSONArray("terms"), toks.get(i), 1, now);
        write(c, root);
    }

    /**
     * Artists from outside the app (the Spotify library) with how much each counts, strongest 10. Setting, not
     * adding: reading the same library again leaves the profile as it was, and what the person plays here still
     * comes on top.
     */
    public static void seedExternal(Context c, java.util.Map<String, Double> weights) {
        if (weights == null || weights.isEmpty()) return;
        JSONObject root = read(c);
        long now = System.currentTimeMillis();
        JSONArray arr = root.optJSONArray("artists");
        for (java.util.Map.Entry<String, Double> e : weights.entrySet()) {
            JSONObject a = bumpArtist(arr, e.getKey(), 0, now, null);
            try {
                double have = decayed(a);
                double want = e.getValue().doubleValue();
                a.put("w", Math.max(have, want));
                a.put("ts", now);
                a.put("sp", 1);
            } catch (Exception ignored) { }
        }
        write(c, root);
    }

    /** Takes the artists that came from Spotify out of the profile (on sign out). */
    public static void dropExternal(Context c) {
        JSONObject root = read(c);
        JSONArray arr = root.optJSONArray("artists");
        JSONArray keep = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optInt("sp", 0) == 0) keep.put(o);
        }
        try { root.put("artists", keep); } catch (Exception ignored) { }
        write(c, root);
    }

    public static void clear(Context c) {
        Prefs.putRaw(c, KEY, "{}");
    }

    // ------------------------------------------------------------ reading the profile

    public static boolean isEmpty(Context c) {
        JSONObject root = read(c);
        return root.optJSONArray("terms").length() == 0 && root.optJSONArray("artists").length() == 0;
    }

    /** True if the person already searched for, opened or played this artist. */
    public static boolean knows(Context c, String artistName) {
        if (artistName == null) return false;
        JSONArray a = read(c).optJSONArray("artists");
        for (int i = 0; i < a.length(); i++) {
            if (a.optJSONObject(i).optString("n").equalsIgnoreCase(artistName)) return true;
        }
        return false;
    }

    /** The words the person likes most right now, strongest first. */
    public static List<String> topTerms(Context c, int n) {
        JSONArray a = read(c).optJSONArray("terms");
        List<Entry> l = new ArrayList<Entry>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            Entry e = new Entry();
            e.name = o.optString("n");
            e.w = decayed(o);
            l.add(e);
        }
        sort(l);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < l.size() && out.size() < n; i++) out.add(l.get(i).name);
        return out;
    }

    /** How much the person likes this one word (0 if never seen). */
    public static double termWeight(Context c, String term) {
        JSONArray a = read(c).optJSONArray("terms");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o.optString("n").equals(term)) return decayed(o);
        }
        return 0;
    }

    /**
     * The artists the person likes that fit the search [q] (the ones found through words of it),
     * strongest first. With an empty [q] it is simply their favourites.
     */
    public static List<Entry> artistsFor(Context c, String q, int n) {
        List<String> toks = tokens(q);
        JSONArray a = read(c).optJSONArray("artists");
        List<Entry> l = new ArrayList<Entry>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            Entry e = new Entry();
            e.name = o.optString("n");
            e.url = o.optString("u", null);
            e.thumb = o.optString("i", null);
            e.ctx = o.optString("c");
            e.w = decayed(o);
            if (!toks.isEmpty()) {
                boolean fits = false;
                String hay = (e.name + " " + e.ctx).toLowerCase(Locale.US);
                for (int k = 0; k < toks.size() && !fits; k++) if (hay.contains(toks.get(k))) fits = true;
                if (!fits) continue;
            }
            l.add(e);
        }
        sort(l);
        return l.size() > n ? new ArrayList<Entry>(l.subList(0, n)) : l;
    }

    /**
     * Styles under the genre named in [q] ("metal" gives thrash metal, death metal, ...), the ones the
     * person's own history leans towards first. Empty when [q] names no genre (an artist, a song).
     */
    public static List<String> relatedStyles(Context c, String q) {
        List<String> out = new ArrayList<String>();
        if (q == null) return out;
        final String low = " " + q.toLowerCase(Locale.US).trim() + " ";
        String[] best = null;
        int bestLen = 0;
        for (int i = 0; i < RELATED.length; i++) {
            String key = RELATED[i][0];
            if (low.contains(" " + key + " ") && key.length() > bestLen) { best = RELATED[i]; bestLen = key.length(); }
        }
        if (best == null) return out;
        final String asked = q.toLowerCase(Locale.US).trim();
        for (int i = 1; i < best.length; i++) if (!best[i].equals(asked)) out.add(best[i]);
        final Context ctx = c;
        Collections.sort(out, new Comparator<String>() {
            @Override public int compare(String x, String y) {
                return Double.compare(affinity(ctx, y), affinity(ctx, x));
            }
        });
        return out;
    }

    private static double affinity(Context c, String style) {
        double s = 0;
        List<String> toks = tokens(style);
        for (int i = 0; i < toks.size(); i++) s += termWeight(c, toks.get(i));
        return s;
    }

    // ------------------------------------------------------------ scoring text against the profile

    /**
     * The profile read once, so Home can score hundreds of cards without parsing the stored JSON for each
     * of them. [score] says how well a piece of text (a card's title and subtitle) fits what the person
     * likes right now: the words of their searches and the names of the artists they open and play.
     */
    public static final class Profile {
        private final java.util.Map<String, Double> terms = new java.util.HashMap<String, Double>();
        private final java.util.Map<String, Double> artists = new java.util.HashMap<String, Double>();

        public boolean isEmpty() { return terms.isEmpty() && artists.isEmpty(); }

        public double score(String text) {
            if (text == null || text.length() == 0 || isEmpty()) return 0;
            String low = text.toLowerCase(Locale.US);
            double s = 0;
            List<String> toks = tokens(low);
            for (int i = 0; i < toks.size(); i++) {
                Double w = terms.get(toks.get(i));
                if (w != null) s += Math.min(w.doubleValue(), 6d);
            }
            for (java.util.Map.Entry<String, Double> e : artists.entrySet()) {
                if (low.contains(e.getKey())) s += Math.min(e.getValue().doubleValue(), 8d) * 1.5d;
            }
            return s;
        }
    }

    public static Profile profile(Context c) {
        Profile p = new Profile();
        JSONObject root = read(c);
        JSONArray t = root.optJSONArray("terms");
        for (int i = 0; i < t.length(); i++) {
            JSONObject o = t.optJSONObject(i);
            if (o == null) continue;
            double w = decayed(o);
            if (w > 0.05d) p.terms.put(o.optString("n"), Double.valueOf(w));
        }
        JSONArray a = root.optJSONArray("artists");
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String n = o.optString("n").toLowerCase(Locale.US).trim();
            double w = decayed(o);
            if (n.length() >= 2 && w > 0.05d) p.artists.put(n, Double.valueOf(w));
        }
        return p;
    }

    // ------------------------------------------------------------ words

    public static List<String> tokens(String q) {
        List<String> out = new ArrayList<String>();
        if (q == null) return out;
        String[] parts = q.toLowerCase(Locale.US).split("[^\\p{L}\\p{N}&]+");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.length() < 2 || STOP.contains(p) || out.contains(p)) continue;
            out.add(p);
        }
        return out;
    }

    // ------------------------------------------------------------ storage

    private static double decayed(JSONObject o) {
        double age = Math.max(0, System.currentTimeMillis() - o.optLong("ts", 0));
        return o.optDouble("w", 0) * Math.pow(0.5, age / HALF_LIFE_MS);
    }

    private static void sort(List<Entry> l) {
        Collections.sort(l, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) { return Double.compare(b.w, a.w); }
        });
    }

    private static void bump(JSONArray arr, String name, double add, long now) {
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optString("n").equals(name)) {
                    o.put("w", decayed(o) + add);
                    o.put("ts", now);
                    return;
                }
            }
            JSONObject o = new JSONObject();
            o.put("n", name);
            o.put("w", add);
            o.put("ts", now);
            arr.put(o);
        } catch (Exception ignored) { }
    }

    private static JSONObject bumpArtist(JSONArray arr, String name, double add, long now, String ctx) {
        JSONObject hit = null;
        try {
            for (int i = 0; i < arr.length() && hit == null; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optString("n").equalsIgnoreCase(name)) hit = o;
            }
            if (hit == null) {
                hit = new JSONObject();
                hit.put("n", name);
                hit.put("w", 0);
                arr.put(hit);
            }
            hit.put("w", decayed(hit) + add);
            hit.put("ts", now);
            // The words of the searches this artist was found through, so "metal" later finds the metal ones.
            if (ctx != null && ctx.trim().length() > 0) {
                String old = hit.optString("c");
                String add2 = ctx.trim().toLowerCase(Locale.US);
                if (!old.contains(add2)) {
                    String merged = old.length() == 0 ? add2 : old + " | " + add2;
                    if (merged.length() > 160) merged = merged.substring(merged.length() - 160);
                    hit.put("c", merged);
                }
            }
        } catch (Exception ignored) { }
        return hit == null ? new JSONObject() : hit;
    }

    private static JSONObject read(Context c) {
        JSONObject root;
        try { root = new JSONObject(Prefs.getRaw(c, KEY, "{}")); } catch (Exception e) { root = new JSONObject(); }
        try {
            if (root.optJSONArray("terms") == null) root.put("terms", new JSONArray());
            if (root.optJSONArray("artists") == null) root.put("artists", new JSONArray());
        } catch (Exception ignored) { }
        return root;
    }

    private static void write(Context c, JSONObject root) {
        try {
            root.put("terms", trim(root.optJSONArray("terms"), MAX_TERMS));
            root.put("artists", trim(root.optJSONArray("artists"), MAX_ARTISTS));
        } catch (Exception ignored) { }
        Prefs.putRaw(c, KEY, root.toString());
    }

    /** Keeps the strongest [max] entries. */
    private static JSONArray trim(JSONArray a, int max) {
        if (a == null || a.length() <= max) return a == null ? new JSONArray() : a;
        List<JSONObject> l = new ArrayList<JSONObject>();
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) l.add(a.optJSONObject(i));
        Collections.sort(l, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject x, JSONObject y) { return Double.compare(decayed(y), decayed(x)); }
        });
        JSONArray out = new JSONArray();
        for (int i = 0; i < l.size() && i < max; i++) out.put(l.get(i));
        return out;
    }
}
