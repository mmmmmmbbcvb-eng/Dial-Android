package com.my.dial;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An artist's photo the way Dial finds it (AppleArtistPhotos): the iTunes search turns the name into the
 * artist's Apple Music page, taken only when that Apple artist shares a song or album title with the
 * YouTube artist (a name alone has put the wrong face on an artist), and the page's og:image is the square
 * portrait. Answers, misses included, are kept for the process. Never throws; the callback gets null for
 * "no proven photo".
 */
public final class ArtistPhotos {
    private ArtistPhotos() { }

    public interface Cb { void onPhoto(String url); }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, String> KNOWN = new ConcurrentHashMap<String, String>();
    private static final Pattern OG_IMAGE = Pattern.compile("property=\"og:image\"\\s+content=\"([^\"]+)\"");
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36";
    private static final int HEAD_LIMIT = 64 * 1024;

    /** [names] are the artist's own song and album titles; with none, nothing can be proved. */
    public static void find(final String artistName, final List<String> titles, final Cb cb) {
        final String name = matchKey(artistName);
        if (name.length() == 0) { cb.onPhoto(null); return; }
        final Set<String> keys = titleKeys(titles);
        final String hit = KNOWN.containsKey(name) ? KNOWN.get(name) : KNOWN.get(proofKey(name, keys));
        if (hit != null) { cb.onPhoto(hit.length() == 0 ? null : hit); return; }
        if (keys.isEmpty()) { cb.onPhoto(null); return; }
        POOL.execute(new Runnable() {
            @Override public void run() {
                String found = null;
                boolean miss = false;
                try {
                    found = lookup(artistName, name, keys);
                    if (found == null) found = "";
                } catch (Throwable e) {
                    miss = true;               // a network failure: not remembered
                }
                if (!miss) KNOWN.put(found.length() == 0 ? proofKey(name, keys) : name, found);
                final String out = found == null || found.length() == 0 ? null : found;
                UI.post(new Runnable() { @Override public void run() { cb.onPhoto(out); } });
            }
        });
    }

    /** The photo at [px] square, cropped by Apple's image server. */
    public static String squareAt(String url, int px) {
        if (url == null) return null;
        int i = url.lastIndexOf('/');
        return i < 0 ? url : url.substring(0, i) + "/" + px + "x" + px + "cc.jpg";
    }

    private static String lookup(String artistName, String key, Set<String> keys) throws Exception {
        for (String m : matches(artistName, key, keys)) {
            String photo = ogImage(m.substring(m.indexOf('|') + 1));
            if (photo != null) return photo;
        }
        return null;
    }

    private static final ConcurrentHashMap<String, List<String>> MATCHES = new ConcurrentHashMap<String, List<String>>();
    private static final ConcurrentHashMap<String, Object> LOCKS = new ConcurrentHashMap<String, Object>();

    /** A miss belongs to the titles it was judged on: another page with other titles may still prove it. */
    static String proofKey(String key, Set<String> keys) { return key + "#" + keys.hashCode(); }

    /**
     * The Apple artists ("id|page") proved to be this one. Asked once for the photo, the logo and the
     * moving cover together: whoever comes second waits for the first. A network failure throws.
     */
    static List<String> matches(String artistName, String key, Set<String> keys) throws Exception {
        String k = proofKey(key, keys);
        Object fresh = new Object();
        Object lock = LOCKS.putIfAbsent(k, fresh);
        if (lock == null) lock = fresh;
        synchronized (lock) {
            List<String> have = MATCHES.get(k);
            if (have != null) return have;
            String body = get("https://itunes.apple.com/search?term=" + URLEncoder.encode(artistName, "UTF-8")
                    + "&entity=musicArtist&limit=5", 0);
            if (body == null) throw new Exception("search failed");
            List<String> out = new ArrayList<String>();
            JSONArray results = new JSONObject(body).optJSONArray("results");
            for (int i = 0; results != null && i < results.length() && out.size() < 2; i++) {
                JSONObject r = results.optJSONObject(i);
                if (r == null || !matchKey(r.optString("artistName", "")).equals(key)) continue;
                String link = r.optString("artistLinkUrl", "");
                if (!link.startsWith("https://music.apple.com/")) continue;
                long id = r.optLong("artistId", 0L);
                if (id == 0L || !sharesTitles(id, keys)) continue;
                int q = link.indexOf('?');
                out.add(id + "|" + (q < 0 ? link : link.substring(0, q)));
            }
            MATCHES.put(k, out);
            return out;
        }
    }

    static boolean sharesTitles(long artistId, Set<String> keys) throws Exception {
            String body = get("https://itunes.apple.com/lookup?id=" + artistId + "&entity=song&limit=200", 0);
            if (body == null) throw new Exception("lookup failed");
            JSONArray rows = new JSONObject(body).optJSONArray("results");
            if (rows == null) return false;
            for (int i = 0; i < rows.length(); i++) {
                JSONObject o = rows.optJSONObject(i);
                if (o == null) continue;
                String a = titleKey(o.optString("trackName", ""));
                String b = titleKey(o.optString("collectionName", ""));
                if ((a != null && keys.contains(a)) || (b != null && keys.contains(b))) return true;
            }
        return false;
    }

    /** The page's og:image, read off the first kilobytes of the page only. */
    private static String ogImage(String pageUrl) {
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            c = (HttpURLConnection) new URL(pageUrl).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            in = c.getInputStream();
            StringBuilder head = new StringBuilder();
            byte[] buf = new byte[8192];
            int n;
            while (head.length() < HEAD_LIMIT && (n = in.read(buf)) > 0) {
                head.append(new String(buf, 0, n, "UTF-8"));
                Matcher m = OG_IMAGE.matcher(head);
                if (m.find()) return isArtistPhoto(m.group(1)) ? m.group(1) : null;
                if (head.indexOf("</head>") >= 0) return null;
            }
        } catch (Throwable ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
            if (c != null) c.disconnect();
        }
        return null;
    }

    /** A portrait rather than a stand-in: Apple's artist photos live under Features... or AMCArtistImages.... */
    private static boolean isArtistPhoto(String url) {
        int i = url.indexOf("mzstatic.com/image/thumb/");
        if (i < 0) return false;
        String rest = url.substring(i + "mzstatic.com/image/thumb/".length());
        int s = rest.indexOf('/');
        String bucket = s < 0 ? rest : rest.substring(0, s);
        return bucket.startsWith("Features") || bucket.startsWith("AMCArtistImages");
    }

    static String get(String url, int attempt) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(5000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------ name and title matching

    /** Case, accents and punctuation are not what makes two names different. */
    static String matchKey(String name) {
        if (name == null) return "";
        String s = Normalizer.normalize(name.toLowerCase(Locale.ROOT).replace('$', 's'), Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch)) b.append(ch);
        }
        return b.toString();
    }

    /** A title reduced to what both services agree on; too short a title proves nothing. */
    static String titleKey(String title) {
        if (title == null) return null;
        int p = title.indexOf(" (");
        if (p >= 0) title = title.substring(0, p);
        p = title.indexOf(" [");
        if (p >= 0) title = title.substring(0, p);
        if (title.endsWith(" - Single")) title = title.substring(0, title.length() - 9);
        if (title.endsWith(" - EP")) title = title.substring(0, title.length() - 5);
        String k = matchKey(title);
        return k.length() >= 4 ? k : null;
    }

    static Set<String> titleKeys(List<String> titles) {
        Set<String> out = new HashSet<String>();
        if (titles == null) return out;
        for (int i = 0; i < titles.size(); i++) {
            String k = titleKey(titles.get(i));
            if (k != null) out.add(k);
        }
        return out;
    }

    /** Convenience for callers holding songs and albums. */
    public static List<String> titlesOf(List<Song> songs, List<YtMusic.Entity> albums) {
        List<String> out = new ArrayList<String>();
        if (songs != null) for (int i = 0; i < songs.size(); i++) out.add(songs.get(i).title);
        if (albums != null) for (int i = 0; i < albums.size(); i++) out.add(albums.get(i).name);
        return out;
    }
}
