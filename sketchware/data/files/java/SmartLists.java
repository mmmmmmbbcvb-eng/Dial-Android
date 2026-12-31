package com.my.dial;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Playlists that fill themselves from rules. Nothing is saved: each one is worked out when it is asked for, from the
 * play log (PlayLog) and from when each file was added to the phone (MediaStore DATE_ADDED).
 *
 *  most   the songs played most (at least twice), top 50
 *  month  the files added to the phone since the 1st of this month, newest first
 *  stale  songs not played for a year: last heard over a year ago, or never heard and added over a year ago
 *  never  songs on the phone that have never been played
 *  day    what was playing on this day (a day either side) in earlier years
 *
 * Songs on Dial's "Don't recommend" list are left out of every one.
 */
public final class SmartLists {
    private SmartLists() { }

    public static final String MOST = "most", MONTH = "month", STALE = "stale", NEVER = "never", DAY = "day";
    public static final String[] IDS = {DAY, MOST, MONTH, STALE, NEVER};

    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    private static final long YEAR_MS = 365L * DAY_MS;
    private static final int CAP_MOST = 50, CAP_OTHER = 100;

    public static String title(String id) {
        if (MOST.equals(id)) return "Most played";
        if (MONTH.equals(id)) return "Added this month";
        if (STALE.equals(id)) return "Not played in a year";
        if (NEVER.equals(id)) return "Never played";
        return "On this day";
    }

    public static String empty(String id) {
        if (MOST.equals(id)) return "Songs you play more than once will gather here.";
        if (MONTH.equals(id)) return "Nothing new has been added to this phone this month.";
        if (STALE.equals(id)) return "Everything has been played within the year.";
        if (NEVER.equals(id)) return "Every song on this phone has been played.";
        return "Nothing was playing on this day in earlier years.";
    }

    /** The Item a card or a page for [id] opens, with its first song as the picture. */
    public static Item item(Context c, String id) {
        List<Song> l = songs(c, id);
        if (l.isEmpty()) return null;
        Item it = new Item();
        it.type = Item.SMART;
        it.key = id;
        it.title = title(id);
        it.sub = l.size() + (l.size() == 1 ? " song" : " songs");
        it.art = l.get(0);
        return it;
    }

    /** The cards for every list that has something in it. */
    public static List<Item> items(Context c) {
        List<Item> out = new ArrayList<Item>();
        for (int i = 0; i < IDS.length; i++) {
            Item it = item(c, IDS[i]);
            if (it != null) out.add(it);
        }
        return out;
    }

    public static List<Song> songs(Context c, String id) {
        List<Song> out;
        try {
            if (MONTH.equals(id)) out = added(c, true);
            else if (STALE.equals(id)) out = stale(c);
            else if (NEVER.equals(id)) out = never(c);
            else if (DAY.equals(id)) out = onThisDay(c);
            else out = most(c);
        } catch (Throwable e) {
            out = new ArrayList<Song>();
        }
        List<Song> clean = HideStore.songs(out);
        return clean == null ? new ArrayList<Song>() : clean;
    }

    // ------------------------------------------------------------ the log, by song

    private static final class Agg {
        Song song;
        int plays;       // counted plays
        int any;         // stretches of any length
        long last;       // when it was last heard
        long ms;
    }

    private static String keyOf(StatsEngine.Play p) {
        return p.remote && p.videoId != null ? "v:" + p.videoId : "i:" + p.id;
    }

    private static Song songFor(StatsEngine.Play p) {
        if (!p.remote) return MusicRepo.I.byId(p.id);       // a file that is gone is gone
        Song s = PlayLog.songOf(p);
        return s;
    }

    private static Map<String, Agg> aggregate(Context c, long since, long until) {
        Map<String, Agg> map = new HashMap<String, Agg>();
        List<StatsEngine.Play> all = PlayLog.all(c);
        for (int i = 0; i < all.size(); i++) {
            StatsEngine.Play p = all.get(i);
            if (p.t < since || p.t >= until) continue;
            String k = keyOf(p);
            Agg a = map.get(k);
            if (a == null) {
                a = new Agg();
                map.put(k, a);
            }
            a.any++;
            if (p.counted()) a.plays++;
            a.ms += p.ms;
            if (p.t > a.last) a.last = p.t;
            if (a.song == null) a.song = songFor(p);
        }
        return map;
    }

    private static List<Song> sorted(Map<String, Agg> map, int min, final int mode, int cap) {
        List<Agg> l = new ArrayList<Agg>();
        for (Agg a : map.values()) if (a.song != null && a.plays >= min) l.add(a);
        final int m = mode;
        Collections.sort(l, new Comparator<Agg>() {
            @Override public int compare(Agg x, Agg y) {
                if (m == 0) {
                    if (x.plays != y.plays) return x.plays > y.plays ? -1 : 1;
                    return x.ms == y.ms ? 0 : (x.ms > y.ms ? -1 : 1);
                }
                return x.last == y.last ? 0 : (x.last > y.last ? -1 : 1);
            }
        });
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < l.size() && out.size() < cap; i++) out.add(l.get(i).song);
        return out;
    }

    // ------------------------------------------------------------ the rules

    private static List<Song> most(Context c) {
        return sorted(aggregate(c, 0L, Long.MAX_VALUE), 2, 0, CAP_MOST);
    }

    private static List<Song> onThisDay(Context c) {
        Calendar now = Calendar.getInstance();
        int year = now.get(Calendar.YEAR);
        Map<String, Agg> map = new HashMap<String, Agg>();
        List<StatsEngine.Play> all = PlayLog.all(c);
        Calendar t = Calendar.getInstance();
        for (int i = 0; i < all.size(); i++) {
            StatsEngine.Play p = all.get(i);
            if (p.cont) continue;
            t.setTimeInMillis(p.t);
            if (t.get(Calendar.YEAR) >= year) continue;
            if (!sameDay(now, t)) continue;
            String k = keyOf(p);
            Agg a = map.get(k);
            if (a == null) { a = new Agg(); map.put(k, a); }
            a.any++;
            a.plays++;
            a.ms += p.ms;
            if (p.t > a.last) a.last = p.t;
            if (a.song == null) a.song = songFor(p);
        }
        return sorted(map, 1, 0, CAP_OTHER);
    }

    /** The same calendar day, or the day before or after it, in another year. */
    private static boolean sameDay(Calendar now, Calendar then) {
        for (int d = -1; d <= 1; d++) {
            Calendar x = (Calendar) now.clone();
            x.add(Calendar.DAY_OF_MONTH, d);
            if (x.get(Calendar.MONTH) == then.get(Calendar.MONTH)
                    && x.get(Calendar.DAY_OF_MONTH) == then.get(Calendar.DAY_OF_MONTH)) return true;
        }
        return false;
    }

    private static List<Song> added(Context c, boolean monthOnly) {
        Calendar start = Calendar.getInstance();
        start.set(Calendar.DAY_OF_MONTH, 1);
        start.set(Calendar.HOUR_OF_DAY, 0);
        start.set(Calendar.MINUTE, 0);
        start.set(Calendar.SECOND, 0);
        start.set(Calendar.MILLISECOND, 0);
        long since = start.getTimeInMillis() / 1000L;
        List<Song> out = new ArrayList<Song>();
        Map<Long, Long> when = dateAdded(c);
        List<Long> ids = new ArrayList<Long>();
        for (Map.Entry<Long, Long> e : when.entrySet()) if (e.getValue().longValue() >= since) ids.add(e.getKey());
        final Map<Long, Long> w = when;
        Collections.sort(ids, new Comparator<Long>() {
            @Override public int compare(Long x, Long y) { return w.get(y).compareTo(w.get(x)); }
        });
        for (int i = 0; i < ids.size() && out.size() < CAP_OTHER; i++) {
            Song s = MusicRepo.I.byId(ids.get(i).longValue());
            if (s != null && !s.remote) out.add(s);
        }
        return out;
    }

    private static List<Song> stale(Context c) {
        long now = System.currentTimeMillis();
        long cut = now - YEAR_MS;
        Map<String, Agg> heard = aggregate(c, 0L, Long.MAX_VALUE);
        Map<Long, Long> when = dateAdded(c);
        final List<Agg> old = new ArrayList<Agg>();
        Set<Long> seenDevice = new HashSet<Long>();
        for (Agg a : heard.values()) {
            if (a.song == null) continue;
            if (!a.song.remote) seenDevice.add(Long.valueOf(a.song.id));
            if (a.last < cut) old.add(a);
        }
        // never heard, and sitting on the phone for over a year
        for (int i = 0; i < MusicRepo.I.songs.size(); i++) {
            Song s = MusicRepo.I.songs.get(i);
            if (s.remote || seenDevice.contains(Long.valueOf(s.id))) continue;
            Long added = when.get(Long.valueOf(s.id));
            if (added != null && added.longValue() * 1000L < cut) {
                Agg a = new Agg();
                a.song = s;
                a.last = added.longValue() * 1000L;
                old.add(a);
            }
        }
        Collections.sort(old, new Comparator<Agg>() {
            @Override public int compare(Agg x, Agg y) { return x.last == y.last ? 0 : (x.last < y.last ? -1 : 1); }
        });
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < old.size() && out.size() < CAP_OTHER; i++) out.add(old.get(i).song);
        return out;
    }

    private static List<Song> never(Context c) {
        Map<String, Agg> heard = aggregate(c, 0L, Long.MAX_VALUE);
        Set<Long> seen = new HashSet<Long>();
        for (Agg a : heard.values()) if (a.song != null && !a.song.remote) seen.add(Long.valueOf(a.song.id));
        final Map<Long, Long> when = dateAdded(c);
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < MusicRepo.I.songs.size(); i++) {
            Song s = MusicRepo.I.songs.get(i);
            if (!s.remote && s.id > 0 && !seen.contains(Long.valueOf(s.id))) out.add(s);
        }
        Collections.sort(out, new Comparator<Song>() {
            @Override public int compare(Song x, Song y) {
                Long a = when.get(Long.valueOf(x.id)), b = when.get(Long.valueOf(y.id));
                long av = a == null ? 0 : a.longValue(), bv = b == null ? 0 : b.longValue();
                return av == bv ? 0 : (av > bv ? -1 : 1);
            }
        });
        return out.size() > CAP_OTHER ? new ArrayList<Song>(out.subList(0, CAP_OTHER)) : out;
    }

    /** Counted plays by song id (device songs): how the search page puts library songs in order of play. */
    public static Map<Long, Integer> playCounts(Context c) {
        Map<Long, Integer> out = new HashMap<Long, Integer>();
        List<StatsEngine.Play> all = PlayLog.all(c);
        for (int i = 0; i < all.size(); i++) {
            StatsEngine.Play p = all.get(i);
            if (p.remote || !p.counted()) continue;
            Integer n = out.get(Long.valueOf(p.id));
            out.put(Long.valueOf(p.id), Integer.valueOf(n == null ? 1 : n.intValue() + 1));
        }
        return out;
    }

    // ------------------------------------------------------------ when files arrived

    private static Map<Long, Long> dateCache;
    private static long dateCacheAt;

    /** MediaStore id -> DATE_ADDED (seconds). Kept for a minute: a page may ask for it several times. */
    public static synchronized Map<Long, Long> dateAdded(Context c) {
        long now = System.currentTimeMillis();
        if (dateCache != null && now - dateCacheAt < 60000L) return dateCache;
        Map<Long, Long> out = new HashMap<Long, Long>();
        Cursor cur = null;
        try {
            Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            cur = c.getContentResolver().query(base,
                    new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATE_ADDED},
                    MediaStore.Audio.Media.IS_MUSIC + "!=0", null, null);
            if (cur != null) while (cur.moveToNext()) out.put(Long.valueOf(cur.getLong(0)), Long.valueOf(cur.getLong(1)));
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        dateCache = out;
        dateCacheAt = now;
        return out;
    }
}
