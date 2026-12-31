package com.my.dial;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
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
 * An artist's title logo the way the original gets it (AppleArtistArtRepository): the iTunes search turns
 * the name into the artist's Apple Music page, the page carries its header art in the JSON it embeds
 * (serialized-server-data), and that JSON holds "artistLogo", a transparent PNG drawn in place of the name.
 * Most artists have none: those, and every settled miss, are remembered for the process. A network failure
 * is not remembered. Same proof as ArtistPhotos: the Apple artist must share a song or album title with the
 * YouTube artist, so a name alone never puts another band's logo on this page. Never throws; the callback
 * gets null for "no logo".
 */
public final class ArtistLogo {
    private ArtistLogo() { }

    public interface Cb { void onLogo(Bitmap logo); }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(24);
    private static final ConcurrentHashMap<String, Boolean> MISSES = new ConcurrentHashMap<String, Boolean>();
    private static final int LOGO_WIDTH = 1000;
    private static final int PAGE_LIMIT = 6 * 1024 * 1024;
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36";

    private static volatile File dir;

    static void keepIn(File d) { dir = d; }

    private static void save(Bitmap b, File f) {
        try {
            FileOutputStream out = new FileOutputStream(f);
            try { b.compress(Bitmap.CompressFormat.PNG, 100, out); } finally { out.close(); }
        } catch (Throwable ignored) { f.delete(); }
    }

    /** [titles] are the artist's own song and album titles; with none, nothing can be proved. */
    public static void find(final String artistName, final List<String> titles, final Cb cb) {
        final String key = ArtistPhotos.matchKey(artistName);
        if (key.length() == 0) { cb.onLogo(null); return; }
        Bitmap hit = CACHE.get(key);
        if (hit != null) { cb.onLogo(hit); return; }
        final Set<String> keys = ArtistPhotos.titleKeys(titles);
        if (MISSES.containsKey(ArtistPhotos.proofKey(key, keys))) { cb.onLogo(null); return; }
        if (keys.isEmpty()) { cb.onLogo(null); return; }
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap found = null;
                boolean failed = false;
                try {
                    // kept on the phone: a logo seen once shows at once, even after the app is closed
                    File f = dir == null ? null : new File(dir, "logo_" + key.hashCode() + ".png");
                    if (f != null && f.exists()) found = BitmapFactory.decodeFile(f.getPath());
                    if (found == null) {
                        found = lookup(artistName, key, keys);
                        if (found != null && f != null) save(found, f);
                    }
                } catch (Throwable e) {
                    failed = true;                 // a network failure is not an answer
                }
                if (!failed) {
                    if (found != null) CACHE.put(key, found);
                    else MISSES.put(ArtistPhotos.proofKey(key, keys), Boolean.TRUE);
                }
                final Bitmap out = found;
                UI.post(new Runnable() { @Override public void run() { cb.onLogo(out); } });
            }
        });
    }

    private static Bitmap lookup(String artistName, String key, Set<String> keys) throws Exception {
        for (String m : ArtistPhotos.matches(artistName, key, keys)) {
            String html = ArtistMotion.page(m.substring(m.indexOf('|') + 1));   // shared with the moving cover
            if (html == null) throw new Exception("page failed");   // a failure is not an answer
            Bitmap logo = logoFrom(html);
            if (logo != null) return logo;
        }
        return null;
    }

    /** The logo named by the page's embedded JSON, downloaded and decoded; null when the artist has none. */
    private static Bitmap logoFrom(String html) throws Exception {
        int marker = html.indexOf("id=\"serialized-server-data\"");
        if (marker < 0) return null;
        int start = html.indexOf('>', marker) + 1;
        int end = html.indexOf("</script>", start);
        if (start <= 0 || end < 0) return null;
        Object root = new JSONTokener(html.substring(start, end)).nextValue();
        JSONObject header = findHeader(root);
        if (header == null) return null;
        JSONObject art = header.optJSONObject("artistLogo");     // present for every artist, null for most
        if (art == null) return null;
        JSONObject dict = art.optJSONObject("dictionary");
        if (dict == null) return null;
        int w = dict.optInt("width"), h = dict.optInt("height");
        String template = dict.optString("url", "");
        if (w <= 0 || h <= 0 || template.length() == 0 || !template.contains("{w}")) return null;
        int outH = Math.max(1, Math.round(LOGO_WIDTH * (float) h / w));
        String url = template.replace("{w}", String.valueOf(LOGO_WIDTH)).replace("{h}", String.valueOf(outH))
                .replace("{c}", "bb").replace("{f}", "png");
        byte[] data = fetchBytes(url);
        if (data == null || data.length == 0) return null;
        return BitmapFactory.decodeByteArray(data, 0, data.length);
    }

    /** The first object anywhere in [node] that has an artistLogo key. */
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

    private static String fetchText(String url) throws Exception {
        byte[] b = fetchBytes(url);
        return b == null ? null : new String(b, "UTF-8");
    }

    private static byte[] fetchBytes(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        InputStream in = null;
        try {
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
            return out.toByteArray();
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            c.disconnect();
        }
    }
}
