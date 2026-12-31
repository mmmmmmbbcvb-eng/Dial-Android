package com.my.dial;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.security.MessageDigest;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ArtLoader {

    public static final int S_ROW = 160;
    public static final int S_TILE = 320;
    /** The dial's tiles ask for this size (the original's CARD_ART_PX), so the art is as sharp as there. */
    public static final int S_DIAL = 480;
    public static final int S_SESSION = 512;
    public static final int S_BIG = 1024;

    public interface Callback {
        void onArt(Bitmap b);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    /** Covers off the network get their own threads: a slow line must not hold up the covers on the device. */
    private static final ExecutorService NET_POOL = Executors.newFixedThreadPool(6);
    /** The covers kept on disk (the original's image cache): a tile whose art came once shows it again with no line at all. */
    private static final long DISK_MAX = 150L * 1024L * 1024L;
    private static int diskWrites;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final Set<String> MISSES = Collections.synchronizedSet(new HashSet<String>());
    private static final Uri ALBUM_ART = Uri.parse("content://media/external/audio/albumart");
    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6)) {
                @Override
                protected int sizeOf(String key, Bitmap b) {
                    return b.getByteCount();
                }
            };

    private static String key(Song s, int px) {
        if (s.remote) return "y" + s.videoId + ":" + px;
        if (TagStore.coverPath(s.id) != null) return "t" + s.id + ":" + px;
        // The song's own picture, never the album's: two songs of one album keep their own covers.
        return "s" + s.id + ":" + px;
    }

    /** Google-hosted artwork is asked for at the size drawn (Dial's artworkAt). */
    public static String sized(String url, int px) {
        if (url == null) return null;
        String r = url.replaceAll("w\\d+-h\\d+", "w" + px + "-h" + px);
        String host = r.indexOf("://") >= 0 ? r.substring(r.indexOf("://") + 3) : r;
        int sl = host.indexOf('/');
        if (sl >= 0) host = host.substring(0, sl);
        if (host.endsWith("ggpht.com") || host.endsWith("googleusercontent.com")) r = r.replaceAll("=s\\d+", "=s" + px);
        return r;
    }

    /** A music video's picture is a YouTube frame (16:9); a song's cover is square. */
    public static boolean isVideoArt(String url) {
        return url != null && url.contains("ytimg.com/vi");
    }

    /** Widens a row's picture box to 16:9 for a video, and puts it back to square for anything else (rows are reused). */
    public static void shape(android.view.View box, String url) {
        android.view.ViewGroup.LayoutParams lp = box.getLayoutParams();
        if (lp == null || lp.height <= 0) return;
        int w = isVideoArt(url) ? Math.round(lp.height * 16f / 9f) : lp.height;
        if (lp.width == w) return;
        lp.width = w;
        box.setLayoutParams(lp);
    }

    private static File artDir(Context c) {
        Context app = c.getApplicationContext();
        File d = new File(app.getFilesDir(), "art");
        // covers saved by an earlier version move over once
        if (!d.exists()) new File(app.getCacheDir(), "art").renameTo(d);
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    private static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < d.length; i++) b.append(String.format("%02x", d[i] & 0xFF));
            return b.toString();
        } catch (Throwable e) {
            return String.valueOf(s.hashCode());
        }
    }

    private static void writeDisk(File dir, File f, byte[] data) {
        File tmp = new File(dir, f.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            out.write(data);
            out.close();
            out = null;
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Throwable e) {
            try { if (out != null) out.close(); } catch (Throwable ignored) { }
            tmp.delete();
            return;
        }
        if (++diskWrites % 40 == 0) trimDisk(dir);
    }

    /** Over the cap, the oldest covers go first. */
    private static void trimDisk(File dir) {
        try {
            File[] all = dir.listFiles();
            if (all == null) return;
            long total = 0L;
            for (int i = 0; i < all.length; i++) total += all[i].length();
            if (total <= DISK_MAX) return;
            java.util.Arrays.sort(all, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) {
                    return a.lastModified() < b.lastModified() ? -1 : (a.lastModified() > b.lastModified() ? 1 : 0);
                }
            });
            for (int i = 0; i < all.length && total > DISK_MAX * 3L / 4L; i++) {
                total -= all[i].length();
                all[i].delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static Bitmap fetchRemote(Context ctx, String url, int px) {
        if (url == null) return null;
        url = sized(url, Math.max(px, 160));
        File dir = artDir(ctx);
        File cached = new File(dir, hash(url));
        if (cached.isFile() && cached.length() > 0) {
            FileInputStream fin = null;
            try {
                fin = new FileInputStream(cached);
                Bitmap hit = decode(readAll(fin), px);
                if (hit != null) return hit;
            } catch (Throwable ignored) {
            } finally {
                try { if (fin != null) fin.close(); } catch (Throwable ignored) { }
            }
            cached.delete();
        }
        HttpURLConnection c = null;
        InputStream in = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", YtMusic.UA);
            if (c.getResponseCode() != 200) return null;
            in = c.getInputStream();
            byte[] data = readAll(in);
            Bitmap b = decode(data, px);
            if (b != null) writeDisk(dir, cached, data);
            return b;
        } catch (Throwable e) {
            return null;
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            if (c != null) c.disconnect();
        }
    }

    public static void load(final Context ctx, final Song s, final int px, final Callback cb) {
        final String k = key(s, px);
        Bitmap hit = CACHE.get(k);
        if (hit != null) {
            cb.onArt(hit);
            return;
        }
        if (MISSES.contains(k)) {
            cb.onArt(null);
            return;
        }
        final Context app = ctx.getApplicationContext();
        (s.remote ? NET_POOL : POOL).execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap b = fetch(app, s, px);
                if (b != null) CACHE.put(k, b);
                else if (!s.remote && (s.thumbUrl == null || !s.thumbUrl.startsWith("https://"))) MISSES.add(k);
                UI.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onArt(b);
                    }
                });
            }
        });
    }

    private static Bitmap fetch(Context c, Song s, int px) {
        if (s.remote) {
            // A downloaded song keeps its cover on disk, so it still shows offline.
            // The saved cover is small: the full player asks for the sharp one first and falls back to it.
            if (px >= S_BIG) {
                Bitmap sharp = fetchRemote(c, s.thumbUrl, px);
                if (sharp != null) return sharp;
            }
            Bitmap saved = DownloadStore.localArt(s.videoId, px);
            if (saved != null) return saved;
            return fetchRemote(c, s.thumbUrl, px);
        }
        // An RSS episode: it plays from its own address and its picture is on the web.
        if (s.thumbUrl != null && s.thumbUrl.startsWith("https://")) return fetchRemote(c, s.thumbUrl, px);
        Bitmap b = null;
        String own = TagStore.coverPath(s.id);
        if (own != null) {
            java.io.FileInputStream fin = null;
            try {
                fin = new java.io.FileInputStream(own);
                b = decode(readAll(fin), px);
            } catch (Throwable ignored) {
            } finally {
                try { if (fin != null) fin.close(); } catch (Throwable ignored) { }
            }
            if (b != null) return b;
        }
        if (b == null) {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(c, s.uri);
                byte[] pic = r.getEmbeddedPicture();
                if (pic != null) b = decode(pic, px);
            } catch (Throwable ignored) {
            } finally {
                try {
                    r.release();
                } catch (Throwable ignored) {
                }
            }
        }
        if (b == null && Build.VERSION.SDK_INT >= 29) {
            try {
                Method m = ContentResolver.class.getMethod("loadThumbnail",
                        Uri.class, Size.class, CancellationSignal.class);
                b = (Bitmap) m.invoke(c.getContentResolver(), s.uri, new Size(px, px), null);
            } catch (Throwable ignored) {
            }
        }
        if (b == null && s.albumId > 0) {
            InputStream in = null;
            try {
                in = c.getContentResolver().openInputStream(ContentUris.withAppendedId(ALBUM_ART, s.albumId));
                if (in != null) b = decode(readAll(in), px);
            } catch (Throwable ignored) {
            } finally {
                try {
                    if (in != null) in.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return b;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static Bitmap decode(byte[] data, int px) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= px && o.outHeight / (sample * 2) >= px) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }
}
