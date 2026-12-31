package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finds the same song twice on the phone and merges the copies.
 *
 * Two files are one song when their title and artist match once case, punctuation, a "(1)" or "copy" tail and a
 * leading track number are set aside, and their lengths are within three seconds. The copy with the most bytes is the
 * one kept. Merging does not touch the files: the other copies leave Dial's library (MusicRepo skips them), and
 * favourites, recents and playlist entries that named a hidden copy now name the kept one. "Restore copies" brings
 * them back.
 */
public final class DupFinder {
    private DupFinder() { }

    private static final String K = "dup_merged";
    private static final long SAME_LENGTH_MS = 3000L;

    public static final class Group {
        public Song keep;
        public final List<Song> others = new ArrayList<Song>();
        public long bytesOther;
    }

    // ------------------------------------------------------------ what is merged

    private static Set<Long> merged;

    private static synchronized void load(Context c) {
        Set<Long> s = new HashSet<Long>();
        String raw = Prefs.getRaw(c, K, "");
        if (raw.length() > 0) {
            String[] parts = raw.split(",");
            for (int i = 0; i < parts.length; i++) {
                try { s.add(Long.valueOf(parts[i].trim())); } catch (Exception ignored) { }
            }
        }
        merged = s;
    }

    /** MusicRepo asks this for every file it reads. */
    public static synchronized boolean isMerged(Context c, long id) {
        if (merged == null) load(c);
        return !merged.isEmpty() && merged.contains(Long.valueOf(id));
    }

    public static synchronized int mergedCount(Context c) {
        if (merged == null) load(c);
        return merged.size();
    }

    private static synchronized void save(Context c) {
        StringBuilder sb = new StringBuilder();
        for (Long id : merged) {
            if (sb.length() > 0) sb.append(',');
            sb.append(id.longValue());
        }
        Prefs.putRaw(c, K, sb.toString());
    }

    public static synchronized void restoreAll(Context c) {
        merged = new HashSet<Long>();
        save(c);
    }

    // ------------------------------------------------------------ finding

    private static String norm(String t) {
        if (t == null) return "";
        String l = t.toLowerCase(Locale.ROOT).trim();
        l = l.replaceAll("^\\d{1,3}\\s*[-._)]\\s*", "");
        l = l.replaceAll("\\s*\\(\\d+\\)\\s*$", "");
        l = l.replaceAll("\\s*-?\\s*copy\\s*$", "");
        StringBuilder b = new StringBuilder();
        boolean gap = true;
        for (int i = 0; i < l.length(); i++) {
            char ch = l.charAt(i);
            if (Character.isLetterOrDigit(ch)) { b.append(ch); gap = false; }
            else if (!gap) { b.append(' '); gap = true; }
        }
        return b.toString().trim();
    }

    private static Map<Long, Long> sizes(Context c) {
        Map<Long, Long> out = new HashMap<Long, Long>();
        Cursor cur = null;
        try {
            Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            cur = c.getContentResolver().query(base,
                    new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.SIZE},
                    MediaStore.Audio.Media.IS_MUSIC + "!=0", null, null);
            if (cur != null) while (cur.moveToNext()) out.put(Long.valueOf(cur.getLong(0)), Long.valueOf(cur.getLong(1)));
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    public static List<Group> scan(Context c) {
        final Map<Long, Long> size = sizes(c);
        Map<String, List<Song>> buckets = new HashMap<String, List<Song>>();
        List<Song> songs = MusicRepo.I.songs;
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            if (s.remote || s.id <= 0 || isMerged(c, s.id)) continue;
            String t = norm(s.title);
            if (t.length() == 0) continue;
            String a = norm(s.artist);
            if ("unknown artist".equals(a)) a = "";
            String key = t + "|" + a;
            List<Song> l = buckets.get(key);
            if (l == null) { l = new ArrayList<Song>(); buckets.put(key, l); }
            l.add(s);
        }
        List<Group> out = new ArrayList<Group>();
        for (List<Song> l : buckets.values()) {
            if (l.size() < 2) continue;
            Collections.sort(l, new Comparator<Song>() {
                @Override public int compare(Song x, Song y) { return x.duration == y.duration ? 0 : (x.duration < y.duration ? -1 : 1); }
            });
            int i = 0;
            while (i < l.size()) {
                List<Song> run = new ArrayList<Song>();
                Song first = l.get(i);
                run.add(first);
                int j = i + 1;
                while (j < l.size() && Math.abs(l.get(j).duration - first.duration) <= SAME_LENGTH_MS) { run.add(l.get(j)); j++; }
                i = j;
                if (run.size() < 2) continue;
                Collections.sort(run, new Comparator<Song>() {
                    @Override public int compare(Song x, Song y) {
                        Long a = size.get(Long.valueOf(x.id)), b = size.get(Long.valueOf(y.id));
                        long av = a == null ? 0 : a.longValue(), bv = b == null ? 0 : b.longValue();
                        if (av != bv) return av > bv ? -1 : 1;
                        return x.id == y.id ? 0 : (x.id < y.id ? -1 : 1);
                    }
                });
                Group g = new Group();
                g.keep = run.get(0);
                for (int k = 1; k < run.size(); k++) {
                    g.others.add(run.get(k));
                    Long b = size.get(Long.valueOf(run.get(k).id));
                    if (b != null) g.bytesOther += b.longValue();
                }
                out.add(g);
            }
        }
        Collections.sort(out, new Comparator<Group>() {
            @Override public int compare(Group x, Group y) { return x.keep.title.compareToIgnoreCase(y.keep.title); }
        });
        return out;
    }

    // ------------------------------------------------------------ merging

    /** Hides the other copies and points what named them at the kept one. */
    public static void merge(Context c, Group g) {
        Map<Long, Long> map = new HashMap<Long, Long>();
        for (int i = 0; i < g.others.size(); i++) map.put(Long.valueOf(g.others.get(i).id), Long.valueOf(g.keep.id));
        Prefs.remapIds(c, map);
        LocalPlaylists.remap(c, map);
        synchronized (DupFinder.class) {
            if (merged == null) load(c);
            merged.addAll(map.keySet());
            save(c);
        }
    }

    // ------------------------------------------------------------ the sheet

    private static String mb(long bytes) {
        if (bytes <= 0) return "";
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private static String clock(long ms) {
        long s = ms / 1000L;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    /** Opens the finder. [changed] runs when the library has to be read again. */
    public static void show(final Activity a, final int accent, final Runnable changed) {
        final ListSheet.Sheet sh = ListSheet.show(a, "Duplicate songs", "Looking", null);
        render(a, sh, accent, changed);
    }

    private static void render(final Activity a, final ListSheet.Sheet sh, final int accent, final Runnable changed) {
        sh.list.removeAllViews();
        final List<Group> groups = scan(a);
        int hiddenNow = mergedCount(a);
        if (groups.isEmpty()) {
            sh.setSub(hiddenNow > 0 ? hiddenNow + (hiddenNow == 1 ? " copy is merged" : " copies are merged") : "Your library is clean");
            sh.list.addView(ListSheet.message(a, "No songs appear twice."));
        } else {
            long total = 0;
            int copies = 0;
            for (int i = 0; i < groups.size(); i++) { total += groups.get(i).bytesOther; copies += groups.get(i).others.size(); }
            String sub = groups.size() + (groups.size() == 1 ? " song" : " songs") + " with " + copies + (copies == 1 ? " extra copy" : " extra copies");
            if (total > 0) sub += " \u00B7 " + mb(total);
            sh.setSub(sub);
            for (int i = 0; i < groups.size(); i++) {
                final Group g = groups.get(i);
                String line = (g.keep.artist == null ? "" : g.keep.artist) + " \u00B7 " + clock(g.keep.duration) + " \u00B7 " + (g.others.size() + 1) + " copies";
                sh.list.addView(ListSheet.row(a, g.keep.title, line, "Merge", accent, new Runnable() {
                    @Override public void run() {
                        merge(a, g);
                        Notice.show(a, "Merged");
                        if (changed != null) changed.run();
                        render(a, sh, accent, changed);
                    }
                }));
            }
            sh.list.addView(ListSheet.button(a, "Merge all", accent, 0xFFFFFFFF, new Runnable() {
                @Override public void run() {
                    for (int i = 0; i < groups.size(); i++) merge(a, groups.get(i));
                    Notice.show(a, "Merged " + groups.size());
                    if (changed != null) changed.run();
                    render(a, sh, accent, changed);
                }
            }));
        }
        if (hiddenNow > 0) {
            sh.list.addView(ListSheet.button(a, "Restore merged copies", 0x24FFFFFF, 0xFFFFFFFF, new Runnable() {
                @Override public void run() {
                    restoreAll(a);
                    if (changed != null) changed.run();
                    render(a, sh, accent, changed);
                }
            }));
        }
    }
}
