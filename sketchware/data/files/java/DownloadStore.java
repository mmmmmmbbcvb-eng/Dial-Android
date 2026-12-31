package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.os.StatFs;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything Dial knows about offline songs: which ones are queued, downloading, finished or failed,
 * where their files are, and the download settings. One JSON array under "dl_entries" in Prefs.
 * Files live in the app's own folder (no storage permission needed) and go away with the app.
 *
 * Thread-safe: the download threads and the UI both call in here.
 */
public class DownloadStore {

    public static final int QUEUED = 0, ACTIVE = 1, PAUSED = 2, DONE = 3, FAILED = 4;

    public static class Entry {
        public String videoId;
        public String title, artist, album, thumbUrl, webUrl;
        public long durationMs;
        /** File name inside the downloads folder (empty until the stream is known). */
        public String file = "";
        public String ext = "m4a";
        /** Bytes on disk so far / total size of the stream (0 = not known yet). */
        public long bytes, total;
        public int state = QUEUED;
        public String error = "";
        public long added;
        /** Not saved: why a queued item is not moving ("Waiting for Wi-Fi"). */
        public String waiting = "";

        public Song toSong() {
            Song s = new Song();
            s.remote = true;
            s.videoId = videoId;
            s.id = Song.idFor(videoId);
            s.title = title;
            s.artist = artist;
            s.album = album == null || album.length() == 0 ? "YouTube Music" : album;
            s.duration = durationMs;
            s.thumbUrl = thumbUrl;
            s.webUrl = webUrl == null || webUrl.length() == 0 ? "https://www.youtube.com/watch?v=" + videoId : webUrl;
            return s;
        }

        public float progress() {
            return total > 0 ? Math.max(0f, Math.min(1f, bytes / (float) total)) : 0f;
        }
    }

    private static final String K_ENTRIES = "dl_entries";
    private static final String K_WIFI = "dl_wifi_only";
    private static final String K_SAVER = "dl_saver";
    private static final String K_LIMIT = "dl_limit_mb";
    private static final String K_SORT = "dl_sort";

    private static final List<Entry> entries = new ArrayList<Entry>();
    private static boolean loaded;
    private static File dir;

    public static synchronized void init(Context c) {
        if (loaded) return;
        loaded = true;
        dir = folder(c);
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_ENTRIES, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.videoId = o.optString("v");
                if (e.videoId.length() == 0) continue;
                e.title = o.optString("n");
                e.artist = o.optString("s");
                e.album = o.optString("a");
                e.thumbUrl = o.optString("t", null);
                e.webUrl = o.optString("w");
                e.durationMs = o.optLong("d");
                e.file = o.optString("f");
                e.ext = o.optString("x", "m4a");
                e.bytes = o.optLong("b");
                e.total = o.optLong("T");
                e.state = o.optInt("st");
                e.error = o.optString("er");
                e.added = o.optLong("ad");
                // A download the app died in the middle of simply starts again (it resumes from its .part file).
                if (e.state == ACTIVE) e.state = QUEUED;
                entries.add(e);
            }
        } catch (Exception ignored) {
        }
        // Drop finished entries whose file was deleted behind our back.
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry e = entries.get(i);
            if (e.state == DONE && !new File(dir, e.file).isFile()) entries.remove(i);
        }
    }

    // ------------------------------------------------------------ folder

    private static File folder(Context c) {
        File base = null;
        try {
            base = c.getApplicationContext().getExternalFilesDir("downloads");
        } catch (Throwable ignored) {
        }
        if (base == null) base = new File(c.getApplicationContext().getFilesDir(), "downloads");
        if (!base.exists()) base.mkdirs();
        return base;
    }

    public static File dir(Context c) {
        if (dir == null) dir = folder(c);
        return dir;
    }

    // ------------------------------------------------------------ save / load

    public static synchronized void save(Context c) {
        JSONArray a = new JSONArray();
        try {
            for (int i = 0; i < entries.size(); i++) {
                Entry e = entries.get(i);
                JSONObject o = new JSONObject();
                o.put("v", e.videoId);
                o.put("n", e.title == null ? "" : e.title);
                o.put("s", e.artist == null ? "" : e.artist);
                o.put("a", e.album == null ? "" : e.album);
                if (e.thumbUrl != null) o.put("t", e.thumbUrl);
                o.put("w", e.webUrl == null ? "" : e.webUrl);
                o.put("d", e.durationMs);
                o.put("f", e.file);
                o.put("x", e.ext);
                o.put("b", e.bytes);
                o.put("T", e.total);
                o.put("st", e.state);
                o.put("er", e.error == null ? "" : e.error);
                o.put("ad", e.added);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        Prefs.putRaw(c, K_ENTRIES, a.toString());
    }

    // ------------------------------------------------------------ queries

    public static synchronized List<Entry> all() {
        return new ArrayList<Entry>(entries);
    }

    public static synchronized Entry get(String videoId) {
        if (videoId == null) return null;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).videoId.equals(videoId)) return entries.get(i);
        return null;
    }

    public static synchronized boolean isDone(String videoId) {
        Entry e = get(videoId);
        return e != null && e.state == DONE;
    }

    /** The finished file for a track, or null when it is not downloaded (or the file is gone). */
    public static synchronized File fileFor(String videoId) {
        Entry e = get(videoId);
        if (e == null || e.state != DONE || dir == null) return null;
        File f = new File(dir, e.file);
        return f.isFile() && f.length() > 0 ? f : null;
    }

    public static synchronized List<Entry> inState(int... states) {
        List<Entry> out = new ArrayList<Entry>();
        for (int i = 0; i < entries.size(); i++) {
            for (int k = 0; k < states.length; k++) {
                if (entries.get(i).state == states[k]) {
                    out.add(entries.get(i));
                    break;
                }
            }
        }
        return out;
    }

    public static synchronized List<Entry> done() {
        return inState(DONE);
    }

    public static synchronized List<Song> doneSongs() {
        List<Entry> l = done();
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < l.size(); i++) out.add(l.get(i).toSong());
        return out;
    }

    /** Bytes taken by finished downloads. */
    public static synchronized long usedBytes() {
        long n = 0;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).state == DONE) n += entries.get(i).bytes;
        return n;
    }

    /** Bytes taken by everything, partial files included. */
    public static synchronized long diskBytes() {
        long n = 0;
        for (int i = 0; i < entries.size(); i++) n += entries.get(i).bytes;
        return n;
    }

    public static synchronized int doneCount() {
        int n = 0;
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).state == DONE) n++;
        return n;
    }

    /** Changes when the set of finished songs does; the Playlists page uses it to redraw its card. */
    public static synchronized String signature() {
        return doneCount() + ":" + usedBytes();
    }

    // ------------------------------------------------------------ changes

    public static synchronized void add(Entry e) {
        entries.add(e);
    }

    /** Deletes the track and every file that belongs to it. */
    public static synchronized void remove(Context c, String videoId) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry e = entries.get(i);
            if (!e.videoId.equals(videoId)) continue;
            deleteFiles(c, e);
            entries.remove(i);
        }
        save(c);
    }

    public static synchronized void removeAllDone(Context c) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry e = entries.get(i);
            if (e.state != DONE) continue;
            deleteFiles(c, e);
            entries.remove(i);
        }
        save(c);
    }

    private static void deleteFiles(Context c, Entry e) {
        File d = dir(c);
        if (e.file != null && e.file.length() > 0) {
            new File(d, e.file).delete();
            new File(d, e.file + ".part").delete();
        }
        new File(d, e.videoId + ".jpg").delete();
    }

    /** Anything in the folder that no entry owns (an interrupted delete, an old crash). Returns bytes freed. */
    public static synchronized long sweepOrphans(Context c) {
        File d = dir(c);
        File[] files = d.listFiles();
        if (files == null) return 0;
        long freed = 0;
        for (int i = 0; i < files.length; i++) {
            String n = files[i].getName();
            boolean owned = false;
            for (int k = 0; k < entries.size() && !owned; k++) {
                Entry e = entries.get(k);
                if (n.equals(e.file) || n.equals(e.file + ".part") || n.equals(e.videoId + ".jpg")) owned = true;
            }
            if (!owned) {
                freed += files[i].length();
                files[i].delete();
            }
        }
        return freed;
    }

    // ------------------------------------------------------------ cover art, stored beside the audio

    public static File artFile(String videoId) {
        return dir == null || videoId == null ? null : new File(dir, videoId + ".jpg");
    }

    /** The saved cover for a downloaded track, decoded near px, or null. */
    public static Bitmap localArt(String videoId, int px) {
        File f = artFile(videoId);
        if (f == null || !f.isFile()) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ device storage

    public static long deviceTotal(Context c) {
        try {
            StatFs s = new StatFs(dir(c).getAbsolutePath());
            return s.getTotalBytes();
        } catch (Throwable t) {
            try {
                return new StatFs(Environment.getDataDirectory().getAbsolutePath()).getTotalBytes();
            } catch (Throwable t2) {
                return 0;
            }
        }
    }

    public static long deviceFree(Context c) {
        try {
            StatFs s = new StatFs(dir(c).getAbsolutePath());
            return s.getAvailableBytes();
        } catch (Throwable t) {
            return Long.MAX_VALUE;
        }
    }

    // ------------------------------------------------------------ settings

    public static boolean wifiOnly(Context c) {
        return "1".equals(Prefs.getRaw(c, K_WIFI, "0"));
    }

    public static void setWifiOnly(Context c, boolean on) {
        Prefs.putRaw(c, K_WIFI, on ? "1" : "0");
    }

    /** Data saver: the smallest listenable stream instead of the best one. */
    public static boolean saver(Context c) {
        return "1".equals(Prefs.getRaw(c, K_SAVER, "0"));
    }

    public static void setSaver(Context c, boolean on) {
        Prefs.putRaw(c, K_SAVER, on ? "1" : "0");
    }

    /** Most space downloads may take, in MB; 0 = no limit. */
    public static long limitMb(Context c) {
        try {
            return Long.parseLong(Prefs.getRaw(c, K_LIMIT, "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    public static void setLimitMb(Context c, long mb) {
        Prefs.putRaw(c, K_LIMIT, String.valueOf(mb));
    }

    /** 0 = recently added, 1 = title, 2 = biggest first. */
    public static int sort(Context c) {
        try {
            return Integer.parseInt(Prefs.getRaw(c, K_SORT, "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    public static void setSort(Context c, int s) {
        Prefs.putRaw(c, K_SORT, String.valueOf(s));
    }

    // ------------------------------------------------------------ formatting

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(java.util.Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(java.util.Locale.US, mb < 10 ? "%.1f MB" : "%.0f MB", mb);
        return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0);
    }
}
