package com.my.dial;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Map;

/**
 * App Sync: settings, pins, favourites, playlists, RSS feeds and listening history, kept the same through a WebDAV
 * folder or handed from phone to phone on the local network. Sign-ins never leave the phone (BackupManager's rule),
 * and the WebDAV password is stored apart from anything that is backed up or synced.
 */
public final class SyncManager {
    private SyncManager() { }

    /** Told on the main thread after new data arrived, so the screen can follow. */
    public interface Applied { void onApplied(boolean autoplay); }

    private static final Object LOCK = new Object();
    private static final String BASE = "sync_base.json";
    private static volatile Applied applied;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    static void setListener(Applied a) { applied = a; }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("dial_sync", Context.MODE_PRIVATE);
    }

    static String url(Context c) { return sp(c).getString("url", ""); }
    static String user(Context c) { return sp(c).getString("user", ""); }
    static String password(Context c) { return sp(c).getString("pass", ""); }
    static boolean configured(Context c) { return url(c).length() > 0; }
    static boolean auto(Context c) { return sp(c).getBoolean("auto", true); }
    static void setAuto(Context c, boolean on) { sp(c).edit().putBoolean("auto", on).apply(); }

    static void configure(Context c, String url, String user, String password) {
        if (!url.equals(url(c)) || !user.equals(user(c))) new File(c.getFilesDir(), BASE).delete();
        sp(c).edit().putString("url", url.trim()).putString("user", user.trim()).putString("pass", password).apply();
    }

    static String lastLabel(Context c) {
        long t = sp(c).getLong("last", 0L);
        String error = sp(c).getString("error", "");
        if (error.length() > 0) return "Failed: " + error;
        if (t == 0) return "Not synced yet";
        return "Last: " + new java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(new java.util.Date(t));
    }

    // ------------------------------------------------------------ this phone's data

    static JSONObject snapshot(Context c) throws Exception {
        JSONObject full = BackupManager.build(c, true);
        JSONObject out = new JSONObject();
        out.put("app", "dial");
        out.put("kind", "sync");
        JSONObject settings = full.optJSONObject("settings");
        JSONObject kept = new JSONObject();
        for (Map.Entry<String, String> e : SyncMerge.map(settings).entrySet()) {
            if (!SyncMerge.deviceOnly(e.getKey())) kept.put(e.getKey(), e.getValue());
        }
        kept.put("@autoplay", full.optBoolean("autoplay", true) ? "1" : "0");
        out.put("settings", kept);
        if (full.has("plays")) out.put("plays", full.getString("plays"));
        return out;
    }

    /** Writes [merged] into the app. What changed here since [atStart] was read is not lost. */
    private static void adopt(Context c, JSONObject atStart, JSONObject merged) throws Exception {
        JSONObject now = snapshot(c);
        Map<String, String> result = SyncMerge.settings(SyncMerge.map(atStart.optJSONObject("settings")),
                SyncMerge.map(now.optJSONObject("settings")), SyncMerge.map(merged.optJSONObject("settings")), false);
        final String autoplay = result.remove("@autoplay");
        Map<String, String> mine = SyncMerge.map(now.optJSONObject("settings"));
        final Map<String, String> changed = new java.util.HashMap<String, String>();
        for (Map.Entry<String, String> e : result.entrySet()) {
            if (!e.getValue().equals(mine.get(e.getKey()))) changed.put(e.getKey(), e.getValue());
        }
        Prefs.putAll(c, changed);
        int plays = PlayLog.restoreRaw(c, merged.optString("plays", ""));
        final boolean play = !"0".equals(autoplay);
        boolean autoplayChanged = autoplay != null && !autoplay.equals(mine.get("@autoplay"));
        if (changed.isEmpty() && plays == 0 && !autoplayChanged) return;
        UI.post(new Runnable() {
            @Override public void run() {
                Applied a = applied;
                if (a != null) a.onApplied(play);
            }
        });
    }

    // ------------------------------------------------------------ WebDAV

    /** Call off the main thread. Returns null when it worked, or what to tell the person. */
    static String syncNow(Context ctx) {
        Context c = ctx.getApplicationContext();
        synchronized (LOCK) {
            String error = null;
            try {
                DavClient dav = new DavClient(url(c), user(c), password(c));
                for (int attempt = 0; ; attempt++) {
                    DavClient.Remote remote = dav.get();
                    JSONObject mine = snapshot(c);
                    JSONObject merged = mine;
                    if (remote.text != null) {
                        JSONObject theirs = new JSONObject(remote.text);
                        if (!"dial".equals(theirs.optString("app"))) throw new Exception("dial-sync.json there is not a Dial file");
                        Map<String, String> base = readBase(c);
                        // joining for the first time takes the settings already there
                        merged = SyncMerge.documents(base, mine, theirs, base == null);
                    }
                    try {
                        dav.put(merged.toString(), remote);
                    } catch (DavClient.Changed again) {
                        if (attempt < 2) continue;
                        throw again;
                    }
                    adopt(c, mine, merged);
                    writeBase(c, merged.getJSONObject("settings"));
                    sp(c).edit().putLong("last", System.currentTimeMillis()).apply();
                    break;
                }
            } catch (javax.net.ssl.SSLException e) {
                error = "The server's certificate was not accepted";
            } catch (java.io.IOException e) {
                error = "Could not reach the server";
            } catch (org.json.JSONException e) {
                error = "The sync file there is damaged";
            } catch (Throwable e) {
                error = e.getMessage() == null ? "Sync failed" : e.getMessage();
            }
            sp(c).edit().putString("error", error == null ? "" : error).apply();
            return error;
        }
    }

    /** When the app is opened or left, at most every ten minutes. */
    static void maybeAuto(Context ctx) {
        final Context c = ctx.getApplicationContext();
        if (!configured(c) || !auto(c)) return;
        long now = System.currentTimeMillis();
        if (now - sp(c).getLong("tried", 0L) < 10 * 60 * 1000L) return;
        sp(c).edit().putLong("tried", now).apply();
        new Thread(new Runnable() {
            @Override public void run() { syncNow(c); }
        }).start();
    }

    private static Map<String, String> readBase(Context c) {
        try {
            File f = new File(c.getFilesDir(), BASE);
            if (!f.exists()) return null;
            byte[] data = new byte[(int) f.length()];
            FileInputStream in = new FileInputStream(f);
            try {
                int at = 0, n;
                while (at < data.length && (n = in.read(data, at, data.length - at)) > 0) at += n;
            } finally {
                in.close();
            }
            return SyncMerge.map(new JSONObject(new String(data, "UTF-8")));
        } catch (Throwable e) {
            return null;
        }
    }

    private static void writeBase(Context c, JSONObject settings) throws Exception {
        FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), BASE));
        try {
            out.write(settings.toString().getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    // ------------------------------------------------------------ phone to phone

    /** The showing side: merges what arrives (its own settings win a conflict) and sends the result back. */
    static String hostExchange(Context c, String theirs) throws Exception {
        synchronized (LOCK) {
            JSONObject other = new JSONObject(theirs);
            if (!"dial".equals(other.optString("app"))) throw new Exception("not Dial data");
            JSONObject mine = snapshot(c);
            JSONObject merged = SyncMerge.documents(null, mine, other, false);
            adopt(c, mine, merged);
            return merged.toString();
        }
    }

    /** The typing side. Call off the main thread. */
    static void join(Context ctx, String host, int port, String code) throws Exception {
        Context c = ctx.getApplicationContext();
        JSONObject mine = snapshot(c);
        String back = LanLink.connect(host, port, code, mine.toString());
        synchronized (LOCK) {
            adopt(c, mine, new JSONObject(back));
        }
    }
}
