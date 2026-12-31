package com.my.dial;

import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * An artist's moving cover the way Apple Music's artist page has it (the original's AppleArtistArtRepository,
 * "videoArtwork" / "motionArtistSquare1x1"): the same page ArtistLogo reads, whose embedded JSON holds an HLS
 * playlist of a short silent loop that stands in for the still photograph. Most artists have none.
 * Same proof as ArtistPhotos: the Apple artist must share a song or album title with the YouTube artist.
 * Answers, misses included, are remembered for the process; a network failure is not. Never throws; the
 * callback gets null for "no clip".
 */
public final class ArtistMotion {
    private ArtistMotion() { }

    public interface Cb { void onMotion(String hlsUrl); }

    /** The clip a page showed last time, kept on disk so it can start the moment the page opens. */
    static void remember(java.io.File cacheDir, String key, String url) {
        if (key == null || url == null) return;
        try {
            java.io.File dir = new java.io.File(cacheDir, "motion_index");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, Integer.toHexString(key.hashCode())));
            try { o.write((key + "\n" + url).getBytes("UTF-8")); } finally { o.close(); }
        } catch (Throwable ignored) { }
    }

    static String recall(java.io.File cacheDir, String key) {
        if (key == null) return null;
        try {
            java.io.File f = new java.io.File(new java.io.File(cacheDir, "motion_index"), Integer.toHexString(key.hashCode()));
            if (!f.isFile()) return null;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            try { return key.equals(r.readLine()) ? r.readLine() : null; } finally { r.close(); }
        } catch (Throwable e) {
            return null;
        }
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, String> KNOWN = new ConcurrentHashMap<String, String>();   // "" = none
    private static final LruCache<String, String> PAGES = new LruCache<String, String>(4);
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<String, Object>();
    private static final int PAGE_LIMIT = 12 * 1024 * 1024;
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36";

    /** [titles] are the artist's own song and album titles; with none, nothing can be proved. */
    public static void find(final String artistName, final List<String> titles, final Cb cb) {
        final String key = ArtistPhotos.matchKey(artistName);
        if (key.length() == 0) { cb.onMotion(null); return; }
        final Set<String> keys = ArtistPhotos.titleKeys(titles);
        String hit = KNOWN.containsKey(key) ? KNOWN.get(key) : KNOWN.get(ArtistPhotos.proofKey(key, keys));
        if (hit != null) {
            MotionLog.add("artist " + artistName + ": remembered " + (hit.length() == 0 ? "no clip" : "a clip"));
            cb.onMotion(hit.length() == 0 ? null : hit);
            return;
        }
        if (keys.isEmpty()) { MotionLog.add("artist " + artistName + ": no titles to prove the match with"); cb.onMotion(null); return; }
        MotionLog.add("artist " + artistName + ": looking up (" + keys.size() + " titles)");
        POOL.execute(new Runnable() {
            @Override public void run() {
                String found = null;
                boolean failed = false;
                try {
                    found = lookup(artistName, key, keys);
                    if (found == null) found = "";
                } catch (Throwable e) {
                    failed = true;
                    MotionLog.add("artist " + artistName + ": lookup failed: " + e);
                }
                if (!failed) KNOWN.put(found.length() == 0 ? ArtistPhotos.proofKey(key, keys) : key, found);
                MotionLog.add("artist " + artistName + ": result " + (found == null || found.length() == 0 ? "no clip" : found));
                final String out = found == null || found.length() == 0 ? null : found;
                UI.post(new Runnable() { @Override public void run() { cb.onMotion(out); } });
            }
        });
    }

    private static String lookup(String artistName, String key, Set<String> keys) throws Exception {
        for (String m : ArtistPhotos.matches(artistName, key, keys)) {
            int bar = m.indexOf('|');
            // The catalog is a few kilobytes against the web page's megabytes, so it is asked first.
            String clip = null;
            Exception catalogFailed = null;
            try { clip = AlbumMotion.artistVideo(Long.parseLong(m.substring(0, bar))); }
            catch (Exception e) { catalogFailed = e; }
            if (clip == null) {
                String html = page(m.substring(bar + 1));
                if (html == null) throw new Exception("page failed");   // a failure is not an answer
                clip = clipFrom(html);
                if (clip == null && catalogFailed != null) throw catalogFailed;
            }
            if (clip != null) return clip;
        }
        MotionLog.add("  no clip for a matched artist");
        return null;
    }

    /** The clip named by the page's embedded JSON; null when the artist has none. */
    private static String clipFrom(String html) throws Exception {
        int marker = html.indexOf("id=\"serialized-server-data\"");
        if (marker < 0) { MotionLog.add("  page: no embedded data"); return null; }
        int start = html.indexOf('>', marker) + 1;
        int end = html.indexOf("</script>", start);
        if (start <= 0 || end < 0) return null;
        Object root = new JSONTokener(html.substring(start, end)).nextValue();
        JSONObject header = findHeader(root);
        JSONObject va = header == null ? null : header.optJSONObject("videoArtwork");
        boolean beside = va != null;
        if (va == null) va = findObject(root, "videoArtwork");      // not necessarily beside the logo
        if (va == null) { MotionLog.add("  page: header " + (header == null ? "missing" : "found") + ", no videoArtwork"); return null; }
        // away from the header a videoArtwork may belong to an album on a shelf: only the artist's own loop is taken
        String video;
        if (beside) video = pickVideo(va);
        else {
            JSONObject sq = findObject(va, "motionArtistSquare1x1");
            video = sq != null && sq.optString("video", "").startsWith("http") ? sq.optString("video", "") : null;
        }
        MotionLog.add("  page: videoArtwork " + (video == null ? "holds no clip" : "holds a clip"));
        return video;
    }

    /** The square artist loop when there is one, else the first loop of any shape; null when there is none. */
    static String pickVideo(JSONObject node) {
        JSONObject square = findObject(node, "motionArtistSquare1x1");
        if (square != null) {
            String v = square.optString("video", "");
            if (v.startsWith("http")) return v;
        }
        return anyVideo(node);
    }

    private static String anyVideo(Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            String v = o.optString("video", "");
            if (v.startsWith("http")) return v;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String f = anyVideo(o.opt(it.next()));
                if (f != null) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String f = anyVideo(a.opt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    /** The first object stored under [key] anywhere in [node]. */
    private static JSONObject findObject(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject here = o.optJSONObject(key);
            if (here != null) return here;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                JSONObject f = findObject(o.opt(it.next()), key);
                if (f != null) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = findObject(a.opt(i), key);
                if (f != null) return f;
            }
        }
        return null;
    }

    private static JSONObject findHeader(Object node) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("artistLogo")) return o;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                JSONObject f = findHeader(o.opt(it.next()));
                if (f != null) return f;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject f = findHeader(a.opt(i));
                if (f != null) return f;
            }
        }
        return null;
    }

    /**
     * An artist's Apple Music page, shared with ArtistLogo: whichever asks second gets the first one's copy
     * instead of downloading a few megabytes again. Null on any failure (not remembered).
     */
    static String page(String pageUrl) {
        Object lock = LOCKS.get(pageUrl);
        if (lock == null) {
            Object fresh = new Object();
            lock = LOCKS.putIfAbsent(pageUrl, fresh);
            if (lock == null) lock = fresh;
        }
        synchronized (lock) {
            String have = PAGES.get(pageUrl);
            if (have != null) return have;
            HttpURLConnection c = null;
            InputStream in = null;
            try {
                c = (HttpURLConnection) new URL(pageUrl).openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", UA);
                if (c.getResponseCode() != 200) return null;
                in = c.getInputStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > PAGE_LIMIT) return null;
                }
                String text = out.toString("UTF-8");
                PAGES.put(pageUrl, text);
                return text;
            } catch (Throwable e) {
                return null;
            } finally {
                try { if (in != null) in.close(); } catch (Throwable ignored) { }
                if (c != null) c.disconnect();
            }
        }
    }
}
