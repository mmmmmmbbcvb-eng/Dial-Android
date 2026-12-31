package com.my.dial;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * "Blend with a friend", without a server. Each person's Dial makes a taste code: their favourite artists and
 * songs, weighted by what they listen to (the listening log, plus the Spotify import when there is one), packed
 * into one line of text. The two people swap codes through any messenger; Dial compares them, shows how well
 * the tastes match, and makes a playlist that interleaves both.
 */
public final class BlendCode {
    private BlendCode() { }

    public static final String PREFIX = "DIALBLEND1:";
    private static final int MAX_ARTISTS = 40, MAX_TRACKS = 30;

    public static final class Track {
        public String title = "", artist = "", videoId = "", thumb = "";
        public double w;
        String key() { return norm(StatsEngine.primaryArtist(artist)) + "|" + norm(title); }
    }

    /** Someone's taste: artist weights (0..1) and their songs, strongest first. */
    public static final class Taste {
        public final LinkedHashMap<String, Double> artists = new LinkedHashMap<String, Double>();   // normalised name -> weight
        public final Map<String, String> names = new HashMap<String, String>();                    // normalised name -> as written
        public final List<Track> tracks = new ArrayList<Track>();
        public boolean isEmpty() { return artists.isEmpty() && tracks.isEmpty(); }
    }

    public static final class Result {
        public int percent;
        public final List<String> shared = new ArrayList<String>();       // artists both of you listen to
        public final List<Track> list = new ArrayList<Track>();           // the blend, in play order
    }

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    // ------------------------------------------------------------ my taste

    public static Taste mine(Context c) {
        Taste t = new Taste();
        Map<String, Double> art = new HashMap<String, Double>();
        Map<String, Track> trk = new HashMap<String, Track>();
        List<StatsEngine.Play> plays = PlayLog.all(c);
        for (int i = 0; i < plays.size(); i++) {
            StatsEngine.Play p = plays.get(i);
            if (p.title == null || p.title.length() == 0) continue;
            double min = Math.max(0.25, p.ms / 60000.0);
            String a = StatsEngine.primaryArtist(p.artist);
            String ak = norm(a);
            Double old = art.get(ak);
            art.put(ak, (old == null ? 0 : old.doubleValue()) + min);
            if (!t.names.containsKey(ak)) t.names.put(ak, a);
            Track tr = new Track();
            tr.title = p.title;
            tr.artist = p.artist == null ? "" : p.artist;
            String k = tr.key();
            Track have = trk.get(k);
            if (have == null) {
                tr.videoId = p.remote && p.videoId != null ? p.videoId : "";
                tr.thumb = p.remote && p.thumb != null ? p.thumb : "";
                tr.w = min;
                trk.put(k, tr);
            } else {
                have.w += min;
                if (have.videoId.length() == 0 && p.remote && p.videoId != null) {
                    have.videoId = p.videoId;
                    if (p.thumb != null) have.thumb = p.thumb;
                }
            }
        }
        double top = 0;
        for (double v : art.values()) top = Math.max(top, v);
        if (top > 0) for (Map.Entry<String, Double> e : art.entrySet()) e.setValue(Double.valueOf(e.getValue().doubleValue() / top));

        // the Spotify import adds its favourites (rank, not minutes)
        try {
            if (SpotifyTaste.ready(c)) {
                List<String> sa = SpotifyTaste.artists(c, MAX_ARTISTS);
                for (int i = 0; i < sa.size(); i++) {
                    String a = StatsEngine.primaryArtist(sa.get(i));
                    String ak = norm(a);
                    double rank = 1.0 - (i / (double) Math.max(1, sa.size())) * 0.9;
                    Double old = art.get(ak);
                    art.put(ak, Double.valueOf(Math.min(1.0, (old == null ? 0 : old.doubleValue()) * 0.6 + rank * 0.6)));
                    if (!t.names.containsKey(ak)) t.names.put(ak, a);
                }
                List<SpotifyTaste.Seed> seeds = SpotifyTaste.seeds(c, 20);
                for (int i = 0; i < seeds.size(); i++) {
                    Track tr = new Track();
                    tr.title = seeds.get(i).title == null ? "" : seeds.get(i).title;
                    tr.artist = seeds.get(i).artist == null ? "" : seeds.get(i).artist;
                    if (tr.title.length() == 0 || trk.containsKey(tr.key())) continue;
                    tr.w = 0.5;
                    trk.put(tr.key(), tr);
                }
            }
        } catch (Throwable ignored) {
        }

        List<Map.Entry<String, Double>> ae = new ArrayList<Map.Entry<String, Double>>(art.entrySet());
        Collections.sort(ae, new Comparator<Map.Entry<String, Double>>() {
            @Override public int compare(Map.Entry<String, Double> x, Map.Entry<String, Double> y) { return y.getValue().compareTo(x.getValue()); }
        });
        for (int i = 0; i < ae.size() && i < MAX_ARTISTS; i++) t.artists.put(ae.get(i).getKey(), ae.get(i).getValue());

        List<Track> tl = new ArrayList<Track>(trk.values());
        Collections.sort(tl, new Comparator<Track>() {
            @Override public int compare(Track x, Track y) { return Double.compare(y.w, x.w); }
        });
        double tt = tl.isEmpty() ? 1 : Math.max(0.0001, tl.get(0).w);
        for (int i = 0; i < tl.size() && i < MAX_TRACKS; i++) {
            tl.get(i).w = tl.get(i).w / tt;
            t.tracks.add(tl.get(i));
        }
        return t;
    }

    // ------------------------------------------------------------ the code

    public static String encode(Taste t) throws Exception {
        JSONObject root = new JSONObject();
        root.put("v", 1);
        JSONArray a = new JSONArray();
        for (Map.Entry<String, Double> e : t.artists.entrySet()) {
            JSONArray row = new JSONArray();
            row.put(t.names.containsKey(e.getKey()) ? t.names.get(e.getKey()) : e.getKey());
            row.put(Math.round(e.getValue().doubleValue() * 100) / 100.0);
            a.put(row);
        }
        root.put("a", a);
        JSONArray tr = new JSONArray();
        for (int i = 0; i < t.tracks.size(); i++) {
            Track k = t.tracks.get(i);
            JSONArray row = new JSONArray();
            row.put(k.title);
            row.put(k.artist);
            row.put(k.videoId);
            row.put(k.thumb);
            row.put(Math.round(k.w * 100) / 100.0);
            tr.put(row);
        }
        root.put("t", tr);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(bo);
        gz.write(root.toString().getBytes("UTF-8"));
        gz.close();
        return PREFIX + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP | Base64.URL_SAFE | Base64.NO_PADDING);
    }

    /** Finds a code anywhere in pasted text (a friend's message around it is fine). Null when there is none. */
    public static Taste decode(String text) {
        try {
            if (text == null) return null;
            Matcher m = Pattern.compile(Pattern.quote(PREFIX) + "([A-Za-z0-9_\\-]+)").matcher(text);
            if (!m.find()) return null;
            byte[] zip = Base64.decode(m.group(1), Base64.URL_SAFE);
            GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(zip));
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = gz.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 1024 * 1024) return null;
            }
            JSONObject root = new JSONObject(bo.toString("UTF-8"));
            Taste t = new Taste();
            JSONArray a = root.optJSONArray("a");
            for (int i = 0; a != null && i < a.length() && i < MAX_ARTISTS; i++) {
                JSONArray row = a.optJSONArray(i);
                if (row == null) continue;
                String name = row.optString(0);
                String k = norm(StatsEngine.primaryArtist(name));
                if (k.length() == 0) continue;
                t.artists.put(k, Double.valueOf(Math.max(0, Math.min(1, row.optDouble(1, 0)))));
                t.names.put(k, name);
            }
            JSONArray tr = root.optJSONArray("t");
            for (int i = 0; tr != null && i < tr.length() && i < MAX_TRACKS; i++) {
                JSONArray row = tr.optJSONArray(i);
                if (row == null) continue;
                Track k = new Track();
                k.title = row.optString(0);
                k.artist = row.optString(1);
                k.videoId = row.optString(2);
                k.thumb = row.optString(3);
                k.w = Math.max(0, Math.min(1, row.optDouble(4, 0)));
                if (k.title.length() > 0) t.tracks.add(k);
            }
            return t.isEmpty() ? null : t;
        } catch (Throwable e) {
            return null;
        }
    }

    // ------------------------------------------------------------ the blend

    public static Result blend(Taste me, Taste friend) {
        Result r = new Result();
        double dot = 0, na = 0, nb = 0;
        List<String[]> both = new ArrayList<String[]>();
        for (Map.Entry<String, Double> e : me.artists.entrySet()) {
            double x = e.getValue().doubleValue();
            na += x * x;
            Double y = friend.artists.get(e.getKey());
            if (y != null) {
                dot += x * y.doubleValue();
                both.add(new String[]{e.getKey(), String.valueOf(Math.min(x, y.doubleValue()))});
            }
        }
        for (double y : friend.artists.values()) nb += y * y;
        double cos = na > 0 && nb > 0 ? dot / Math.sqrt(na * nb) : 0;
        r.percent = (int) Math.round(Math.sqrt(Math.max(0, Math.min(1, cos))) * 100);
        Collections.sort(both, new Comparator<String[]>() {
            @Override public int compare(String[] x, String[] y) { return Double.compare(Double.parseDouble(y[1]), Double.parseDouble(x[1])); }
        });
        Set<String> sharedKeys = new HashSet<String>();
        for (int i = 0; i < both.size(); i++) {
            sharedKeys.add(both.get(i)[0]);
            if (r.shared.size() < 8) r.shared.add(me.names.containsKey(both.get(i)[0]) ? me.names.get(both.get(i)[0]) : both.get(i)[0]);
        }

        Set<String> seen = new HashSet<String>();
        // 1. songs you both have
        Map<String, Track> fk = new HashMap<String, Track>();
        for (int i = 0; i < friend.tracks.size(); i++) fk.put(friend.tracks.get(i).key(), friend.tracks.get(i));
        for (int i = 0; i < me.tracks.size(); i++) {
            Track m = me.tracks.get(i);
            if (fk.containsKey(m.key()) && seen.add(m.key())) {
                if (m.videoId.length() == 0 && fk.get(m.key()).videoId.length() > 0) m = fk.get(m.key());
                r.list.add(m);
            }
        }
        // 2. then take turns, songs by a shared artist first
        List<Track> a = rest(me.tracks, sharedKeys);
        List<Track> b = rest(friend.tracks, sharedKeys);
        int ia = 0, ib = 0;
        while (r.list.size() < 40 && (ia < a.size() || ib < b.size())) {
            if (ia < a.size()) { Track k = a.get(ia++); if (seen.add(k.key())) r.list.add(k); }
            if (r.list.size() < 40 && ib < b.size()) { Track k = b.get(ib++); if (seen.add(k.key())) r.list.add(k); }
        }
        return r;
    }

    private static List<Track> rest(List<Track> all, final Set<String> shared) {
        List<Track> out = new ArrayList<Track>(all);
        Collections.sort(out, new Comparator<Track>() {
            @Override public int compare(Track x, Track y) {
                boolean sx = shared.contains(norm(StatsEngine.primaryArtist(x.artist)));
                boolean sy = shared.contains(norm(StatsEngine.primaryArtist(y.artist)));
                if (sx != sy) return sx ? -1 : 1;
                return Double.compare(y.w, x.w);
            }
        });
        return out;
    }

    // ------------------------------------------------------------ making the playlist

    public interface Done { void onDone(int added, String playlistId); }

    /**
     * Creates the playlist and fills it. A song with a YouTube id goes straight in; the others are looked up by
     * name, one after another (at most [LOOKUPS]), so it takes a few seconds. [done] runs on the main thread.
     */
    public static void makePlaylist(final Context c, final String name, final List<Track> list, final Done done) {
        final LocalPlaylists.Playlist pl = LocalPlaylists.create(c, name);
        if (pl == null) { done.onDone(0, null); return; }
        final List<Song> songs = new ArrayList<Song>();
        final List<Track> todo = new ArrayList<Track>();
        for (int i = 0; i < list.size(); i++) {
            Track t = list.get(i);
            if (t.videoId.length() > 0) songs.add(remote(t));
            else todo.add(t);
        }
        final int[] at = {0};
        final int LOOKUPS = 24;
        final Runnable[] step = new Runnable[1];
        step[0] = new Runnable() {
            @Override public void run() {
                if (at[0] >= todo.size() || at[0] >= LOOKUPS) {
                    int n = LocalPlaylists.add(c, pl.id, songs);
                    done.onDone(n, pl.id);
                    return;
                }
                final Track t = todo.get(at[0]++);
                YtMusic.searchAsync(t.artist + " " + t.title, new YtMusic.SearchCb() {
                    @Override public void onResult(List<Song> res) {
                        for (int i = 0; res != null && i < res.size(); i++) {
                            Song s = res.get(i);
                            if (s != null && s.remote && s.videoId != null) { songs.add(s); break; }
                        }
                        step[0].run();
                    }
                    @Override public void onError(Exception e) { step[0].run(); }
                });
            }
        };
        step[0].run();
    }

    private static Song remote(Track t) {
        Song s = new Song();
        s.remote = true;
        s.videoId = t.videoId;
        s.id = Song.idFor(t.videoId);
        s.title = t.title;
        s.artist = t.artist;
        s.album = "YouTube Music";
        s.thumbUrl = t.thumb.length() > 0 ? t.thumb : null;
        s.webUrl = "https://www.youtube.com/watch?v=" + t.videoId;
        return s;
    }
}
