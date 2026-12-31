package com.my.dial;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Saves YouTube Music tracks to the device so they play without a connection.
 *
 * - Two tracks at a time. Each resolves a fresh stream URL through NewPipe, then pulls it in
 *   2 MB ranges (googlevideo slows one long GET down to playback speed; ranges run at line speed).
 * - Bytes land in "<id>.<ext>.part" and the file is renamed when complete, so a stopped, failed or
 *   killed download resumes where it was and never leaves a half song that looks finished.
 * - Honours Wi-Fi only, the storage limit and free space; waiting items start by themselves later.
 * - All state changes are announced on the main thread through Listener (progress at most ~3x/second).
 *
 * Everything public is called from the main thread.
 */
public class Downloads {

    public interface Listener {
        void onDownloadsChanged();
    }

    public static final int ADDED = 0, ALREADY_DONE = 1, ALREADY_QUEUED = 2, NOT_REMOTE = 3;

    private static final int MAX_PARALLEL = 2;
    private static final long CHUNK = 2L * 1024 * 1024;
    private static final long MIN_FREE = 80L * 1024 * 1024;
    private static final String CHANNEL = "dial_downloads";
    private static final int NOTIF_ID = 72;

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(MAX_PARALLEL);
    private static final List<Listener> listeners = new ArrayList<Listener>();
    private static final List<Task> running = new ArrayList<Task>();

    private static Context app;
    private static boolean inited;
    private static long lastNotify, lastNotif;
    private static boolean pollScheduled;

    private static class Task {
        final DownloadStore.Entry e;
        volatile boolean stop;
        volatile boolean cancel;

        Task(DownloadStore.Entry e) {
            this.e = e;
        }
    }

    // ------------------------------------------------------------ lifecycle

    public static void init(Context c) {
        if (inited) return;
        inited = true;
        app = c.getApplicationContext();
        DownloadStore.init(app);
        pump();
    }

    public static void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public static void removeListener(Listener l) {
        listeners.remove(l);
    }

    private static void changed(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotify < 350) return;
        lastNotify = now;
        List<Listener> copy = new ArrayList<Listener>(listeners);
        for (int i = 0; i < copy.size(); i++) copy.get(i).onDownloadsChanged();
        updateNotification(force);
    }

    // ------------------------------------------------------------ network

    /** True when the phone has a connection at all. Without the permission it assumes yes. */
    public static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo n = cm.getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean metered(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            return cm.isActiveNetworkMetered();
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------ requests

    public static int enqueue(Context c, Song s) {
        init(c);
        if (s == null || !s.remote || s.videoId == null || s.videoId.length() == 0) return NOT_REMOTE;
        DownloadStore.Entry e = DownloadStore.get(s.videoId);
        if (e != null) {
            if (e.state == DownloadStore.DONE) return ALREADY_DONE;
            if (e.state == DownloadStore.QUEUED || e.state == DownloadStore.ACTIVE) return ALREADY_QUEUED;
            // paused or failed: asking again means "go"
            e.state = DownloadStore.QUEUED;
            e.error = "";
            DownloadStore.save(app);
            pump();
            changed(true);
            return ADDED;
        }
        e = new DownloadStore.Entry();
        e.videoId = s.videoId;
        e.title = s.title == null ? "" : s.title;
        e.artist = s.artist == null ? "" : s.artist;
        e.album = s.album == null ? "" : s.album;
        e.thumbUrl = s.thumbUrl;
        e.webUrl = s.webUrl;
        e.durationMs = s.duration;
        e.added = System.currentTimeMillis();
        DownloadStore.add(e);
        DownloadStore.save(app);
        pump();
        changed(true);
        return ADDED;
    }

    /** Queues every YouTube track in the list. Returns how many were new. */
    public static int enqueueAll(Context c, List<Song> list) {
        init(c);
        int n = 0;
        for (int i = 0; i < list.size(); i++) {
            if (enqueue(c, list.get(i)) == ADDED) n++;
        }
        return n;
    }

    public static void pause(String videoId) {
        DownloadStore.Entry e = DownloadStore.get(videoId);
        if (e == null || e.state == DownloadStore.DONE) return;
        Task t = taskOf(videoId);
        e.state = DownloadStore.PAUSED;
        e.waiting = "";
        if (t != null) t.stop = true;
        DownloadStore.save(app);
        changed(true);
    }

    public static void resume(String videoId) {
        DownloadStore.Entry e = DownloadStore.get(videoId);
        if (e == null || e.state == DownloadStore.DONE) return;
        if (e.state == DownloadStore.PAUSED || e.state == DownloadStore.FAILED) {
            e.state = DownloadStore.QUEUED;
            e.error = "";
            DownloadStore.save(app);
            pump();
            changed(true);
        }
    }

    public static void pauseAll() {
        List<DownloadStore.Entry> l = DownloadStore.inState(DownloadStore.QUEUED, DownloadStore.ACTIVE);
        for (int i = 0; i < l.size(); i++) pause(l.get(i).videoId);
    }

    public static void resumeAll() {
        List<DownloadStore.Entry> l = DownloadStore.inState(DownloadStore.PAUSED, DownloadStore.FAILED);
        for (int i = 0; i < l.size(); i++) resume(l.get(i).videoId);
    }

    /** Stops a queued or running download and throws away what it had saved. */
    public static void cancel(String videoId) {
        Task t = taskOf(videoId);
        if (t != null) {
            t.cancel = true;
            t.stop = true;
        }
        DownloadStore.remove(app, videoId);
        changed(true);
    }

    /** Deletes a finished download. */
    public static void delete(String videoId) {
        DownloadStore.remove(app, videoId);
        changed(true);
    }

    public static void deleteAll() {
        DownloadStore.removeAllDone(app);
        changed(true);
    }

    private static Task taskOf(String videoId) {
        for (int i = 0; i < running.size(); i++) if (running.get(i).e.videoId.equals(videoId)) return running.get(i);
        return null;
    }

    // ------------------------------------------------------------ scheduling

    /** Starts as many queued downloads as there is room for. Safe to call any time. */
    public static void pump() {
        if (app == null) return;
        List<DownloadStore.Entry> queued = DownloadStore.inState(DownloadStore.QUEUED);
        boolean waiting = false;
        for (int i = 0; i < queued.size(); i++) {
            DownloadStore.Entry e = queued.get(i);
            if (taskOf(e.videoId) != null) continue;
            String block = blocker();
            if (block != null) {
                e.waiting = block;
                waiting = true;
                continue;
            }
            if (running.size() >= MAX_PARALLEL) {
                e.waiting = "";
                continue;
            }
            e.waiting = "";
            start(e);
        }
        if (waiting && !pollScheduled) {
            // Nothing wakes us when Wi-Fi comes back (no network permission to listen with), so look again soon.
            pollScheduled = true;
            UI.postDelayed(new Runnable() {
                @Override public void run() {
                    pollScheduled = false;
                    pump();
                    changed(true);
                }
            }, 12000);
        }
        if (waiting) changed(false);
    }

    /** Why nothing can download right now, or null. */
    private static String blocker() {
        if (!online(app)) return "Waiting for connection";
        if (DownloadStore.wifiOnly(app) && metered(app)) return "Waiting for Wi-Fi";
        return null;
    }

    private static void start(final DownloadStore.Entry e) {
        final Task t = new Task(e);
        running.add(t);
        e.state = DownloadStore.ACTIVE;
        e.error = "";
        DownloadStore.save(app);
        startService();
        POOL.execute(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    transfer(t);
                } catch (final StopException s) {
                    err = null;
                } catch (final Exception x) {
                    err = x.getMessage() == null || x.getMessage().length() == 0 ? "Download failed" : x.getMessage();
                }
                finish(t, err);
            }
        });
    }

    private static class StopException extends Exception {
    }

    private static void finish(final Task t, final String err) {
        UI.post(new Runnable() {
            @Override public void run() {
                running.remove(t);
                DownloadStore.Entry e = t.e;
                if (t.cancel) {
                    // already removed from the store by cancel()
                } else if (e.state == DownloadStore.PAUSED) {
                    // paused by the user: leave it
                } else if (err != null) {
                    e.state = DownloadStore.FAILED;
                    e.error = err;
                } else if (e.state == DownloadStore.DONE) {
                    Notice.show(app, "Downloaded \u201C" + e.title + "\u201D");
                }
                DownloadStore.save(app);
                changed(true);
                pump();
                if (running.isEmpty()) stopService();
            }
        });
    }

    // ------------------------------------------------------------ the transfer (background thread)

    private static void transfer(Task t) throws Exception {
        DownloadStore.Entry e = t.e;
        File dir = DownloadStore.dir(app);

        if (DownloadStore.deviceFree(app) < MIN_FREE) throw new IOException("Not enough free space on the device");

        YtMusic.Src src = YtMusic.resolveSync(e.webUrl, DownloadStore.saver(app));
        if (t.stop) throw new StopException();
        if (e.durationMs <= 0) e.durationMs = src.durationMs;

        // A resumed download must be the same stream as before, or the bytes would not line up.
        String ext = src.ext;
        if (e.file != null && e.file.length() > 0 && !e.file.equals(e.videoId + "." + ext)) {
            new File(dir, e.file + ".part").delete();
            e.bytes = 0;
        }
        e.ext = ext;
        e.file = e.videoId + "." + ext;
        File part = new File(dir, e.file + ".part");

        long total = lengthOf(src.url);
        if (total <= 0) throw new IOException("Couldn't read the song size");
        if (e.total != 0 && e.total != total) {
            part.delete();
            e.bytes = 0;
        }
        e.total = total;

        long limit = DownloadStore.limitMb(app) * 1024L * 1024L;
        if (limit > 0 && DownloadStore.diskBytes() - e.bytes + total > limit) {
            throw new IOException("Storage limit reached (" + DownloadStore.size(limit) + ")");
        }
        if (DownloadStore.deviceFree(app) < total + MIN_FREE) throw new IOException("Not enough free space on the device");

        long pos = part.isFile() ? part.length() : 0;
        if (pos > total) {
            part.delete();
            pos = 0;
        }
        e.bytes = pos;
        post(true);

        FileOutputStream out = new FileOutputStream(part, pos > 0);
        String url = src.url;
        boolean reresolved = false;
        byte[] buf = new byte[64 * 1024];
        try {
            while (pos < total) {
                if (t.stop) throw new StopException();
                long want = Math.min(CHUNK, total - pos);
                HttpURLConnection c = open(url, pos, want);
                int code = c.getResponseCode();
                if (code == 403 || code == 404 || code == 410) {
                    c.disconnect();
                    if (reresolved) throw new IOException("The server refused the download (HTTP " + code + ")");
                    reresolved = true;
                    YtMusic.Src again = YtMusic.resolveSync(e.webUrl, DownloadStore.saver(app));
                    if (!again.ext.equals(ext) || lengthOf(again.url) != total) throw new IOException("The stream changed, try again");
                    url = again.url;
                    continue;
                }
                if (code == 200 && pos > 0) {
                    c.disconnect();
                    throw new IOException("The server ignored the range request");
                }
                if (code != 200 && code != 206) {
                    c.disconnect();
                    throw new IOException("Download failed (HTTP " + code + ")");
                }
                InputStream in = c.getInputStream();
                long got = 0;
                try {
                    int n;
                    // A 200 means the whole stream is coming; keep reading to the end then.
                    long limitBytes = code == 206 ? want : Long.MAX_VALUE;
                    while (got < limitBytes && (n = in.read(buf, 0, (int) Math.min(buf.length, limitBytes - got))) > 0) {
                        if (t.stop) throw new StopException();
                        out.write(buf, 0, n);
                        got += n;
                        pos += n;
                        e.bytes = pos;
                        post(false);
                    }
                } finally {
                    try {
                        in.close();
                    } catch (Throwable ignored) {
                    }
                    c.disconnect();
                }
                if (got == 0) throw new IOException("The download stalled");
                if (code == 200) break;
            }
        } finally {
            try {
                out.flush();
                out.close();
            } catch (Throwable ignored) {
            }
        }

        if (pos < total) throw new IOException("The download stopped early, try again");
        File done = new File(dir, e.file);
        if (done.exists()) done.delete();
        if (!part.renameTo(done)) throw new IOException("Couldn't save the file");
        e.bytes = done.length();
        saveCover(e);
        e.state = DownloadStore.DONE;
        e.waiting = "";
    }

    private static HttpURLConnection open(String url, long from, long len) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", YtMusic.UA);
        c.setRequestProperty("Range", "bytes=" + from + "-" + (from + len - 1));
        return c;
    }

    /** googlevideo URLs carry clen=<bytes>; for any other URL a one-byte range tells the size. */
    private static long lengthOf(String url) {
        try {
            int i = url.indexOf("clen=");
            if (i >= 0) {
                int j = i + 5;
                int k = j;
                while (k < url.length() && Character.isDigit(url.charAt(k))) k++;
                if (k > j) {
                    long v = Long.parseLong(url.substring(j, k));
                    if (v > 0) return v;
                }
            }
        } catch (Exception ignored) {
        }
        HttpURLConnection c = null;
        try {
            c = open(url, 0, 1);
            String r = c.getHeaderField("Content-Range");
            if (r != null && r.indexOf('/') > 0) return Long.parseLong(r.substring(r.indexOf('/') + 1).trim());
            return c.getResponseCode() == 200 ? c.getContentLengthLong() : 0;
        } catch (Exception ex) {
            return 0;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** The cover is saved beside the song so Library, notification and lock screen still have it offline. */
    private static void saveCover(DownloadStore.Entry e) {
        if (e.thumbUrl == null || e.thumbUrl.length() == 0) return;
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            String u = ArtLoader.sized(e.thumbUrl, 544);
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", YtMusic.UA);
            if (c.getResponseCode() != 200) return;
            in = c.getInputStream();
            File f = DownloadStore.artFile(e.videoId);
            File tmp = new File(f.getParentFile(), e.videoId + ".jpg.tmp");
            out = new FileOutputStream(tmp);
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.close();
            out = null;
            if (f.exists()) f.delete();
            tmp.renameTo(f);
        } catch (Throwable ignored) {
        } finally {
            try {
                if (in != null) in.close();
            } catch (Throwable ignored) {
            }
            try {
                if (out != null) out.close();
            } catch (Throwable ignored) {
            }
            if (c != null) c.disconnect();
        }
    }

    private static void post(final boolean force) {
        UI.post(new Runnable() {
            @Override public void run() {
                changed(force);
            }
        });
    }

    // ------------------------------------------------------------ notification + optional service

    public static boolean busy() {
        return !running.isEmpty();
    }

    private static void startService() {
        try {
            Intent i = new Intent(app, DownloadService.class);
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
            else app.startService(i);
        } catch (Throwable ignored) {
            // Service not declared in the manifest: downloads still run while the app is alive.
        }
    }

    private static void stopService() {
        try {
            app.stopService(new Intent(app, DownloadService.class));
        } catch (Throwable ignored) {
        }
        try {
            ((NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(NOTIF_ID);
        } catch (Throwable ignored) {
        }
    }

    private static void updateNotification(boolean force) {
        if (app == null || running.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastNotif < 1000) return;
        lastNotif = now;
        try {
            ((NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE)).notify(NOTIF_ID, buildNotification(app));
        } catch (Throwable ignored) {
        }
    }

    /** Also used by DownloadService as its foreground notification. */
    public static Notification buildNotification(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        List<DownloadStore.Entry> act = DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED);
        long bytes = 0, total = 0;
        for (int i = 0; i < act.size(); i++) {
            bytes += act.get(i).bytes;
            total += act.get(i).total;
        }
        int pct = total > 0 ? (int) (bytes * 100 / total) : 0;
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        String title = act.size() == 1 ? "Downloading \u201C" + act.get(0).title + "\u201D" : "Downloading " + act.size() + " songs";
        b.setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(total > 0 ? pct + "%  \u00B7  " + DownloadStore.size(bytes) + " of " + DownloadStore.size(total) : "Getting ready\u2026")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setProgress(100, pct, total <= 0);
        try {
            int f = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) f |= android.app.PendingIntent.FLAG_IMMUTABLE;
            b.setContentIntent(android.app.PendingIntent.getActivity(c, 7,
                    new Intent(c, DialActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), f));
        } catch (Throwable ignored) {
        }
        return b.build();
    }

    public static int notificationId() {
        return NOTIF_ID;
    }

    // ------------------------------------------------------------ helpers for callers

    /** Short status line for a row: "42% \u00B7 1.8 MB of 4.3 MB", "Waiting for Wi-Fi", "Paused"... */
    public static String status(DownloadStore.Entry e) {
        if (e.state == DownloadStore.ACTIVE) {
            if (e.total <= 0) return "Starting\u2026";
            return (int) (e.progress() * 100) + "%  \u00B7  " + DownloadStore.size(e.bytes) + " of " + DownloadStore.size(e.total);
        }
        if (e.state == DownloadStore.QUEUED) return e.waiting != null && e.waiting.length() > 0 ? e.waiting : "Queued";
        if (e.state == DownloadStore.PAUSED) return e.bytes > 0 ? "Paused  \u00B7  " + (int) (e.progress() * 100) + "%" : "Paused";
        if (e.state == DownloadStore.FAILED) return e.error == null || e.error.length() == 0 ? "Failed, tap to retry" : e.error + "  \u00B7  tap to retry";
        return DownloadStore.size(e.bytes);
    }

    public static Uri uriOf(File f) {
        return Uri.fromFile(f);
    }
}
