package com.my.dial;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;

/**
 * The last good answer of each page request, kept on the phone. While there is a connection the
 * network always wins; the saved copy is read only when a request cannot reach the server.
 * Only page data is kept, never playback links (they expire).
 */
final class PageCache {
    private static final long MAX = 60L * 1024L * 1024L;
    private static volatile File dir;
    private static int writes;

    static void init(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "pages");
        if (!d.isDirectory()) d.mkdirs();
        dir = d;
    }

    /** The name a request is saved under, or null when it is not a page. */
    static String key(String url, String body) {
        if (url == null) return null;
        if (!(url.contains("/youtubei/v1/browse") || url.contains("/youtubei/v1/search")
                || url.contains("/youtubei/v1/navigation/resolve_url")
                || url.contains("/youtubei/v1/visitor_id") || url.contains("/sw.js"))) return null;
        String b = body == null ? "" : body;
        try {
            // client version and visitor data change between runs; language and account do not
            JSONObject o = new JSONObject(b);
            JSONObject ctx = o.optJSONObject("context");
            if (ctx != null) {
                JSONObject client = ctx.optJSONObject("client");
                JSONObject user = ctx.optJSONObject("user");
                String who = (client == null ? "" : client.optString("hl") + client.optString("clientName"))
                        + (user == null ? "" : user.optString("onBehalfOfUser"));
                o.remove("context");
                b = who + o.toString();
            }
        } catch (Exception ignored) { }
        try {
            byte[] h = MessageDigest.getInstance("MD5")
                    .digest((url + "\n" + YtAuth.signedIn() + "\n" + b).getBytes("UTF-8"));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < h.length; i++) s.append(String.format("%02x", h[i] & 0xFF));
            return s.toString();
        } catch (Exception e) {
            return null;
        }
    }

    static synchronized void put(String key, String text) {
        File d = dir;
        if (d == null || key == null || text == null || text.length() == 0) return;
        File tmp = new File(d, key + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try { out.write(text.getBytes("UTF-8")); } finally { out.close(); }
            if (!tmp.renameTo(new File(d, key))) tmp.delete();
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (++writes % 20 == 1) trim(d);
    }

    static synchronized String get(String key) {
        File d = dir;
        if (d == null || key == null) return null;
        File f = new File(d, key);
        if (!f.isFile()) return null;
        try {
            byte[] data = new byte[(int) f.length()];
            InputStream in = new FileInputStream(f);
            try {
                int at = 0, n;
                while (at < data.length && (n = in.read(data, at, data.length - at)) > 0) at += n;
            } finally {
                in.close();
            }
            f.setLastModified(System.currentTimeMillis());
            return new String(data, "UTF-8");
        } catch (IOException e) {
            return null;
        }
    }

    /** Over the cap, the pages not touched for longest go first. */
    private static void trim(File d) {
        File[] all = d.listFiles();
        if (all == null) return;
        long total = 0L;
        for (int i = 0; i < all.length; i++) total += all[i].length();
        if (total <= MAX) return;
        Arrays.sort(all, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.valueOf(a.lastModified()).compareTo(Long.valueOf(b.lastModified()));
            }
        });
        for (int i = 0; i < all.length && total > MAX * 3L / 4L; i++) {
            total -= all[i].length();
            all[i].delete();
        }
    }
}
