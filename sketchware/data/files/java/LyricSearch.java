package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Search by a line of the song: type words you remember and find the song.
 *
 * Two sources. First, a private index on the phone: every time lyrics load for a song (the Lyrics tab, the player),
 * its words are kept in files/lyric_index.jsonl, so anything heard with lyrics is findable later, offline.
 * Second, YouTube Music is searched for the words, and the first few results have their lyrics fetched from
 * LRCLIB and checked for the phrase: those that really contain it are the verified matches, the others are
 * offered after them as possible matches.
 */
public final class LyricSearch {
    private LyricSearch() { }

    private static final String FILE = "lyric_index.jsonl";
    private static final int MAX_TEXT = 6000, CANDIDATES = 8;
    private static final long TIMEOUT_MS = 9000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final class Entry {
        String key, title, artist, videoId, thumb, web, folded;
        long id, dur;
        boolean remote;
    }

    public interface Cb { void onResult(List<Song> verified, List<Song> possible); }

    private static Context app;
    private static Map<String, Entry> index;

    public static void init(Context c) { app = c.getApplicationContext(); }

    // ------------------------------------------------------------ the index

    private static String fold(String t) {
        if (t == null) return "";
        String l = t.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        boolean gap = true;
        for (int i = 0; i < l.length(); i++) {
            char c = l.charAt(i);
            if (Character.isLetterOrDigit(c)) { b.append(c); gap = false; }
            else if (!gap) { b.append(' '); gap = true; }
        }
        return b.toString().trim();
    }

    private static String keyOf(Song s) {
        return s.remote && s.videoId != null ? "v:" + s.videoId : "i:" + s.id;
    }

    private static synchronized Map<String, Entry> load() {
        if (index != null) return index;
        Map<String, Entry> m = new HashMap<String, Entry>();
        if (app != null) {
            File f = new File(app.getFilesDir(), FILE);
            if (f.exists()) {
                BufferedReader r = null;
                try {
                    r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (line.length() < 8) continue;
                        try {
                            JSONObject o = new JSONObject(line);
                            Entry e = new Entry();
                            e.key = o.optString("k");
                            e.title = o.optString("n");
                            e.artist = o.optString("a");
                            e.dur = o.optLong("d");
                            e.id = o.optLong("i");
                            e.remote = o.optInt("r") == 1;
                            e.videoId = o.optString("v", null);
                            e.thumb = o.optString("u", null);
                            e.web = o.optString("w", null);
                            e.folded = o.optString("f");
                            if (e.key.length() > 0) m.put(e.key, e);
                        } catch (Exception ignored) { }
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { if (r != null) r.close(); } catch (Throwable ignored) { }
                }
            }
        }
        index = m;
        return m;
    }

    /** Keeps a song's words once its lyrics have loaded (call from any thread). */
    public static void remember(Song s, Lyrics l) {
        if (s == null || l == null || l.lines == null || l.lines.length == 0 || app == null) return;
        try {
            synchronized (LyricSearch.class) {
                Map<String, Entry> m = load();
                String k = keyOf(s);
                if (m.containsKey(k)) return;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < l.lines.length && sb.length() < MAX_TEXT; i++) sb.append(l.lines[i]).append(' ');
                String folded = fold(sb.toString());
                if (folded.length() < 20) return;
                if (folded.length() > MAX_TEXT) folded = folded.substring(0, MAX_TEXT);
                Entry e = new Entry();
                e.key = k;
                e.title = s.title == null ? "" : s.title;
                e.artist = s.artist == null ? "" : s.artist;
                e.dur = s.duration;
                e.id = s.id;
                e.remote = s.remote;
                e.videoId = s.videoId;
                e.thumb = s.thumbUrl;
                e.web = s.webUrl;
                e.folded = folded;
                m.put(k, e);
                JSONObject o = new JSONObject();
                o.put("k", k);
                o.put("n", e.title);
                o.put("a", e.artist);
                o.put("d", e.dur);
                o.put("i", e.id);
                if (e.remote) o.put("r", 1);
                if (e.videoId != null) o.put("v", e.videoId);
                if (e.thumb != null) o.put("u", e.thumb);
                if (e.web != null) o.put("w", e.web);
                o.put("f", folded);
                FileOutputStream out = null;
                try {
                    out = new FileOutputStream(new File(app.getFilesDir(), FILE), true);
                    out.write((o.toString() + "\n").getBytes("UTF-8"));
                } finally {
                    try { if (out != null) out.close(); } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) { }
    }

    public static synchronized int indexed() { return load().size(); }

    public static synchronized void clear() {
        index = new HashMap<String, Entry>();
        if (app != null) new File(app.getFilesDir(), FILE).delete();
    }

    private static Song songOf(Entry e) {
        if (!e.remote) return MusicRepo.I.byId(e.id);
        if (e.videoId == null) return null;
        Song s = new Song();
        s.remote = true;
        s.videoId = e.videoId;
        s.id = Song.idFor(e.videoId);
        s.title = e.title;
        s.artist = e.artist;
        s.album = "YouTube Music";
        s.duration = e.dur;
        s.thumbUrl = e.thumb;
        s.webUrl = e.web != null ? e.web : "https://www.youtube.com/watch?v=" + e.videoId;
        return s;
    }

    // ------------------------------------------------------------ asking

    /** The songs whose kept words hold the phrase, the closest first. */
    private static List<Song> local(String phrase) {
        String q = fold(phrase);
        List<Song> out = new ArrayList<Song>();
        if (q.length() < 3) return out;
        String[] words = q.split(" ");
        List<Entry> exact = new ArrayList<Entry>(), part = new ArrayList<Entry>();
        synchronized (LyricSearch.class) {
            for (Entry e : load().values()) {
                if (e.folded.contains(q)) { exact.add(e); continue; }
                if (words.length >= 3) {
                    int hit = 0;
                    for (int i = 0; i < words.length; i++) if (e.folded.contains(words[i])) hit++;
                    if (hit * 10 >= words.length * 9) part.add(e);
                }
            }
        }
        for (int i = 0; i < exact.size(); i++) { Song s = songOf(exact.get(i)); if (s != null) out.add(s); }
        for (int i = 0; i < part.size(); i++) { Song s = songOf(part.get(i)); if (s != null) out.add(s); }
        return out;
    }

    public static void find(final String phrase, final Cb cb) {
        final String q = fold(phrase);
        final List<Song> verified = new ArrayList<Song>(local(phrase));
        final Set<String> seen = new HashSet<String>();
        for (int i = 0; i < verified.size(); i++) seen.add(keyOf(verified.get(i)));
        if (q.length() < 3) { cb.onResult(verified, new ArrayList<Song>()); return; }
        YtMusic.searchAsync(phrase + " lyrics", new YtMusic.SearchCb() {
            @Override public void onResult(List<Song> list) {
                final List<Song> cand = new ArrayList<Song>();
                for (int i = 0; i < list.size() && cand.size() < CANDIDATES; i++) {
                    Song s = list.get(i);
                    if (s != null && s.videoId != null && seen.add(keyOf(s))) cand.add(s);
                }
                if (cand.isEmpty()) { cb.onResult(verified, new ArrayList<Song>()); return; }
                final boolean[] done = {false};
                final int[] left = {cand.size()};
                final List<Song> possible = new ArrayList<Song>(cand);
                final Runnable finish = new Runnable() {
                    @Override public void run() {
                        if (done[0]) return;
                        done[0] = true;
                        List<Song> p = new ArrayList<Song>();
                        for (int i = 0; i < possible.size(); i++) if (!verified.contains(possible.get(i))) p.add(possible.get(i));
                        cb.onResult(verified, p);
                    }
                };
                MAIN.postDelayed(finish, TIMEOUT_MS);
                for (int i = 0; i < cand.size(); i++) {
                    final Song s = cand.get(i);
                    Lyrics.load(s, new Lyrics.Callback() {
                        @Override public void onLyrics(Lyrics l) {
                            if (!done[0] && l != null && l.lines != null) {
                                StringBuilder sb = new StringBuilder();
                                for (int k = 0; k < l.lines.length; k++) sb.append(l.lines[k]).append(' ');
                                if (fold(sb.toString()).contains(q)) { verified.add(s); possible.remove(s); }
                            }
                            left[0]--;
                            if (left[0] <= 0) finish.run();
                        }
                    });
                }
            }

            @Override public void onError(Exception e) { cb.onResult(verified, new ArrayList<Song>()); }
        });
    }
}
