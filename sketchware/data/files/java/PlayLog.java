package com.my.dial;

import android.content.Context;
import android.net.Uri;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Remembers what was listened to, for the Stats page and the monthly recap. One line of JSON per stretch of
 * listening in files/plays.jsonl; nothing leaves the phone.
 *
 * PlayerHub says when a song begins ([begin]) and whether it is sounding ([onState]); the time between is
 * added up here, so a pause does not count and a song skipped after four seconds does not show up at all.
 * When the app goes to the background the open stretch is saved and a new one carries on ([checkpoint]),
 * so a process that gets killed while music plays in the background loses at most a few minutes.
 */
public final class PlayLog {
    private PlayLog() { }

    private static final String FILE = "plays.jsonl";
    private static final long MIN_KEEP_MS = 5000L;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final List<StatsEngine.Play> cache = new ArrayList<StatsEngine.Play>();
    private static boolean loaded;
    private static int version;

    // the stretch being listened to now
    private static Song cur;
    private static long curStart, curListened, curSince;
    private static boolean curCont;

    // ------------------------------------------------------------ recording

    /** A song started playing (local file, downloaded file, or its stream resolved). */
    public static synchronized void begin(Context c, Song s) {
        if (s == null) return;
        commit(c, false);
        cur = s;
        curStart = System.currentTimeMillis();
        curListened = 0;
        curSince = curStart;
        curCont = false;
    }

    /** Called whenever the player's state changes: [s] is the current song, [playing] whether it is sounding. */
    public static synchronized void onState(Context c, Song s, boolean playing) {
        if (cur == null) return;
        long now = System.currentTimeMillis();
        if (s == null || s.id != cur.id) {
            commit(c, false);
            return;
        }
        if (playing && curSince == 0) {
            curSince = now;
        } else if (!playing && curSince != 0) {
            curListened += now - curSince;
            curSince = 0;
        }
    }

    /** The app went to the background: save what has been listened to so far and carry on from here. */
    public static synchronized void checkpoint(Context c) {
        if (cur == null) return;
        commit(c, true);
    }

    private static void commit(Context c, boolean keepGoing) {
        if (cur == null) return;
        long now = System.currentTimeMillis();
        long total = curListened + (curSince != 0 ? now - curSince : 0);
        Song s = cur;
        if (total >= MIN_KEEP_MS) {
            StatsEngine.Play p = new StatsEngine.Play();
            p.t = curStart;
            p.ms = total;
            p.dur = s.duration;
            p.id = s.id;
            p.albumId = s.albumId;
            p.title = s.title == null ? "" : s.title;
            p.artist = s.artist == null ? "" : s.artist;
            p.album = s.album == null ? "" : s.album;
            p.remote = s.remote;
            p.videoId = s.videoId;
            p.thumb = s.thumbUrl;
            p.web = s.webUrl;
            p.uri = s.uri == null ? null : s.uri.toString();
            p.cont = curCont;
            ensureLoaded(c);
            cache.add(p);
            version++;
            write(c, p);
        }
        if (keepGoing) {
            boolean sounding = curSince != 0;
            curStart = now;
            curListened = 0;
            curSince = sounding ? now : 0;
            curCont = true;
        } else {
            cur = null;
            curListened = 0;
            curSince = 0;
            curCont = false;
        }
    }

    // ------------------------------------------------------------ reading

    /** Everything that has been logged (oldest first). A copy: the caller may keep it. */
    public static synchronized List<StatsEngine.Play> all(Context c) {
        ensureLoaded(c);
        // the stretch in progress counts too, so the page moves while the song plays
        List<StatsEngine.Play> out = new ArrayList<StatsEngine.Play>(cache);
        if (cur != null) {
            long now = System.currentTimeMillis();
            long total = curListened + (curSince != 0 ? now - curSince : 0);
            if (total >= MIN_KEEP_MS) {
                StatsEngine.Play p = new StatsEngine.Play();
                p.t = curStart;
                p.ms = total;
                p.dur = cur.duration;
                p.id = cur.id;
                p.albumId = cur.albumId;
                p.title = cur.title == null ? "" : cur.title;
                p.artist = cur.artist == null ? "" : cur.artist;
                p.album = cur.album == null ? "" : cur.album;
                p.remote = cur.remote;
                p.videoId = cur.videoId;
                p.thumb = cur.thumbUrl;
                p.web = cur.webUrl;
                p.uri = cur.uri == null ? null : cur.uri.toString();
                p.cont = curCont;
                out.add(p);
            }
        }
        return out;
    }

    /** Bumps whenever a stretch is saved, so an open page knows to redraw. */
    public static synchronized int version() { return version; }

    public static synchronized boolean isEmpty(Context c) {
        ensureLoaded(c);
        return cache.isEmpty() && cur == null;
    }

    public static synchronized void clear(Context c) {
        ensureLoaded(c);
        cache.clear();
        cur = null;
        curListened = 0;
        curSince = 0;
        version++;
        final File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        IO.execute(new Runnable() {
            @Override public void run() {
                try { f.delete(); } catch (Throwable ignored) { }
            }
        });
    }

    /** The whole log as lines of JSON (what plays.jsonl holds), for a backup. Empty when nothing was played. */
    public static synchronized String exportRaw(Context c) {
        ensureLoaded(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cache.size(); i++) {
            StatsEngine.Play p = cache.get(i);
            try {
                JSONObject o = new JSONObject();
                o.put("t", p.t);
                o.put("l", p.ms);
                o.put("d", p.dur);
                o.put("i", p.id);
                if (p.albumId != 0) o.put("b", p.albumId);
                o.put("n", p.title);
                o.put("a", p.artist);
                if (p.album != null && p.album.length() > 0) o.put("m", p.album);
                if (p.remote) o.put("r", 1);
                if (p.cont) o.put("k", 1);
                if (p.videoId != null) o.put("v", p.videoId);
                if (p.thumb != null) o.put("u", p.thumb);
                if (p.web != null) o.put("w", p.web);
                if (p.uri != null) o.put("x", p.uri);
                sb.append(o.toString()).append('\n');
            } catch (Exception ignored) {
            }
        }
        return sb.toString();
    }

    /** Merges plays from a backup into the log (a play already there, same start time and song, is skipped). */
    public static synchronized int restoreRaw(Context c, String lines) {
        ensureLoaded(c);
        if (lines == null || lines.length() == 0) return 0;
        java.util.HashSet<String> have = new java.util.HashSet<String>();
        for (int i = 0; i < cache.size(); i++) have.add(cache.get(i).t + ":" + cache.get(i).id + ":" + cache.get(i).videoId);
        int added = 0;
        String[] parts = lines.split("\n");
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].length() < 8) continue;
            try {
                StatsEngine.Play p = parse(new JSONObject(parts[i]));
                if (have.add(p.t + ":" + p.id + ":" + p.videoId)) { cache.add(p); added++; }
            } catch (Exception ignored) {
            }
        }
        if (added == 0) return 0;
        java.util.Collections.sort(cache, new java.util.Comparator<StatsEngine.Play>() {
            @Override public int compare(StatsEngine.Play x, StatsEngine.Play y) { return x.t < y.t ? -1 : (x.t > y.t ? 1 : 0); }
        });
        version++;
        final String all = exportRaw(c);
        final File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        IO.execute(new Runnable() {
            @Override public void run() {
                FileOutputStream out = null;
                try {
                    out = new FileOutputStream(f, false);
                    out.write(all.getBytes("UTF-8"));
                } catch (Throwable ignored) {
                } finally {
                    try { if (out != null) out.close(); } catch (Throwable ignored) { }
                }
            }
        });
        return added;
    }

    /** A Song the player can play again, rebuilt from a log line. Null if a device file has no address any more. */
    public static Song songOf(StatsEngine.Play p) {
        Song s = new Song();
        s.id = p.id;
        s.title = p.title;
        s.artist = p.artist;
        s.album = p.album;
        s.albumId = p.albumId;
        s.duration = p.dur;
        s.remote = p.remote;
        s.videoId = p.videoId;
        s.webUrl = p.web;
        s.thumbUrl = p.thumb;
        if (!p.remote) {
            if (p.uri == null || p.uri.length() == 0) return null;
            s.uri = Uri.parse(p.uri);
        } else if (p.web == null || p.web.length() == 0) {
            return null;
        }
        return s;
    }

    // ------------------------------------------------------------ storage

    private static void ensureLoaded(Context c) {
        if (loaded) return;
        loaded = true;
        File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        if (!f.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() < 8) continue;
                try {
                    cache.add(parse(new JSONObject(line)));
                } catch (Exception ignored) {
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) { }
        }
    }

    private static StatsEngine.Play parse(JSONObject o) {
        StatsEngine.Play p = new StatsEngine.Play();
        p.t = o.optLong("t");
        p.ms = o.optLong("l");
        p.dur = o.optLong("d");
        p.id = o.optLong("i");
        p.albumId = o.optLong("b");
        p.title = o.optString("n", "");
        p.artist = o.optString("a", "");
        p.album = o.optString("m", "");
        p.remote = o.optInt("r", 0) == 1;
        p.cont = o.optInt("k", 0) == 1;
        p.videoId = o.has("v") ? o.optString("v") : null;
        p.thumb = o.has("u") ? o.optString("u") : null;
        p.web = o.has("w") ? o.optString("w") : null;
        p.uri = o.has("x") ? o.optString("x") : null;
        return p;
    }

    private static void write(Context c, StatsEngine.Play p) {
        final String line;
        try {
            JSONObject o = new JSONObject();
            o.put("t", p.t);
            o.put("l", p.ms);
            o.put("d", p.dur);
            o.put("i", p.id);
            if (p.albumId != 0) o.put("b", p.albumId);
            o.put("n", p.title);
            o.put("a", p.artist);
            if (p.album != null && p.album.length() > 0) o.put("m", p.album);
            if (p.remote) o.put("r", 1);
            if (p.cont) o.put("k", 1);
            if (p.videoId != null) o.put("v", p.videoId);
            if (p.thumb != null) o.put("u", p.thumb);
            if (p.web != null) o.put("w", p.web);
            if (p.uri != null) o.put("x", p.uri);
            line = o.toString() + "\n";
        } catch (Exception e) {
            return;
        }
        final File f = new File(c.getApplicationContext().getFilesDir(), FILE);
        IO.execute(new Runnable() {
            @Override public void run() {
                FileOutputStream out = null;
                try {
                    out = new FileOutputStream(f, true);
                    out.write(line.getBytes("UTF-8"));
                } catch (Throwable ignored) {
                } finally {
                    try { if (out != null) out.close(); } catch (Throwable ignored) { }
                }
            }
        });
    }

    // ------------------------------------------------------------ sample data

    private static final String[][] SAMPLE = {
            {"Midnight Drive", "Neon Coast"}, {"Glass Houses", "Neon Coast"}, {"Afterglow", "Aria Vale"},
            {"Paper Planes", "Aria Vale"}, {"Slow Burn", "Aria Vale"}, {"Cassette Summer", "Kito"},
            {"Violet Hour", "Kito"}, {"Tidal", "Hollow Pines"}, {"Northern Lights", "Hollow Pines"},
            {"Saffron Skies", "Mara Solis"}, {"Echo Park", "Mara Solis"}, {"Static Hearts", "The Lanterns"},
            {"Golden Ratio", "The Lanterns"}, {"Low Tide", "Juno Reyes"}, {"Moonwalk Home", "Juno Reyes"},
            {"Daylight", "Orbit Club"}, {"Coral", "Orbit Club"}, {"Blue Hour", "Sable"}
    };

    /** Made-up listening for the last ~100 days, only for looking at the design before there is anything real. */
    public static List<StatsEngine.Play> sample(long now) {
        List<StatsEngine.Play> out = new ArrayList<StatsEngine.Play>();
        Random r = new Random(42);
        long[] weight = new long[SAMPLE.length];
        for (int i = 0; i < weight.length; i++) weight[i] = 1 + (long) (Math.pow(r.nextDouble(), 2.2) * 14);
        long total = 0;
        for (int i = 0; i < weight.length; i++) total += weight[i];
        for (int d = 100; d >= 0; d--) {
            if (r.nextInt(9) == 0) continue;
            int n = 4 + r.nextInt(14) + (d < 31 ? 4 : 0);
            for (int k = 0; k < n; k++) {
                long pick = (long) (r.nextDouble() * total);
                int si = 0;
                while (si < weight.length - 1 && pick >= weight[si]) { pick -= weight[si]; si++; }
                StatsEngine.Play p = new StatsEngine.Play();
                int hour = r.nextInt(100) < 55 ? 21 + r.nextInt(5) : 8 + r.nextInt(12);
                long t = now - d * StatsEngine.DAY;
                t = StatsEngine.dayStart(java.util.TimeZone.getDefault(), t) + (hour % 24) * 3600000L + r.nextInt(3600000);
                if (t > now) continue;
                p.t = t;
                p.id = -1000 - si;
                p.dur = 170000 + (si * 9000L) % 90000;
                p.ms = r.nextInt(12) == 0 ? 15000 + r.nextInt(30000) : p.dur;
                p.title = SAMPLE[si][0];
                p.artist = SAMPLE[si][1];
                p.remote = true;
                out.add(p);
            }
        }
        return out;
    }
}
