package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Updates from inside the app.
 *
 * The new build lives on GitHub: publish a Release in [REPO], attach the .apk to it, tag it with a version
 * higher than the installed one (the tag is compared with the app's versionName, number by number: 1.0.66 is
 * newer than 1.0.65), and write the update's description in the Release's text. The app reads the latest
 * Release, shows that text in a glass card, downloads the .apk behind the same Glow progress bar the player
 * uses, and hands it to the system installer (PackageInstaller, so no FileProvider is needed).
 */
public final class UpdateManager {
    private UpdateManager() { }

    /** "owner/repository" whose Releases carry the new .apk files. Set this to your own repository. */
    public static final String REPO = "mmmmmmbbcvb-eng/Dial-Android";

    private static final String PREFS = "dial_update";
    private static final String ACTION = "com.my.dial.UPDATE_STATUS";
    private static final long AUTO_GAP_MS = 0L;   // the launch check runs every time the app opens
    private static final int RULE = 0x2EFFFFFF;
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean checking;
    private static BroadcastReceiver installRx;

    private static final class Release {
        String tag = "", notes = "", apkUrl;
        long size;
    }

    // ------------------------------------------------------------ the version

    public static String installedVersion(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            if (v != null && v.length() > 0) return v;
        } catch (Throwable ignored) { }
        return "1.0";
    }

    private static int[] numbers(String s) {
        java.util.ArrayList<Integer> out = new java.util.ArrayList<Integer>();
        Matcher m = Pattern.compile("\\d{1,6}").matcher(s == null ? "" : s);
        while (m.find()) out.add(Integer.valueOf(Integer.parseInt(m.group())));
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i).intValue();
        return r;
    }

    /** True when [tag] names a higher version than [installed], compared number by number. */
    static boolean newer(String tag, String installed) {
        int[] a = numbers(tag), b = numbers(installed);
        if (a.length == 0) return false;
        int n = Math.max(a.length, b.length);
        for (int i = 0; i < n; i++) {
            int x = i < a.length ? a[i] : 0, y = i < b.length ? b[i] : 0;
            if (x != y) return x > y;
        }
        return false;
    }

    // ------------------------------------------------------------ looking for an update

    /**
     * Asks GitHub for the latest Release. [manual] is a tap on "Check for updates": it always answers (even
     * "up to date") and shows the card for a version skipped before. Otherwise it is the quiet launch check:
     * at most every few hours, and silent unless there is something new.
     */
    public static void check(final Activity act, final int accent, final boolean manual) {
        check(act, accent, manual, null);
    }

    /** What a check ended with, for the button on the Settings page. */
    public interface Result { void done(int state); }
    public static final int FAILED = 0, UP_TO_DATE = 1, NEW_VERSION = 2;

    private static void report(final Result cb, final int state) {
        if (cb != null) cb.done(state);
    }

    public static void check(final Activity act, final int accent, final boolean manual, final Result cb) {
        if (act == null || act.isFinishing()) return;
        if (REPO.startsWith("OWNER")) {
            if (manual) Notice.show(act, "Set the update repository first");
            report(cb, FAILED);
            return;
        }
        final SharedPreferences sp = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!manual && System.currentTimeMillis() - sp.getLong("last", 0L) < AUTO_GAP_MS) return;
        synchronized (UpdateManager.class) {
            if (checking) { report(cb, FAILED); return; }
            checking = true;
        }
        if (manual && cb == null) Notice.show(act, "Checking for updates…");
        new Thread(new Runnable() {
            @Override public void run() {
                Release found = null;
                boolean failed = false;
                try { found = fetch(); } catch (Throwable e) { failed = true; }
                final Release r = found;
                final boolean bad = failed;
                UI.post(new Runnable() {
                    @Override public void run() {
                        synchronized (UpdateManager.class) { checking = false; }
                        if (act.isFinishing()) return;
                        if (bad) {
                            if (manual && cb == null) Notice.show(act, "Couldn't check for updates");
                            report(cb, FAILED);
                            return;
                        }
                        sp.edit().putLong("last", System.currentTimeMillis()).apply();
                        if (r == null || !newer(r.tag, installedVersion(act))) {
                            if (manual && cb == null) Notice.show(act, "Dial is up to date");
                            report(cb, UP_TO_DATE);
                            return;
                        }
                        report(cb, NEW_VERSION);
                        show(act, r, accent);
                    }
                });
            }
        }, "dial-update-check").start();
    }

    private static Release fetch() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("User-Agent", "Dial-Updater");
            int code = c.getResponseCode();
            if (code == 404) return null;                       // no Release published yet
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 2000000) bo.write(buf, 0, n);
            in.close();
            JSONObject o = new JSONObject(bo.toString("UTF-8"));
            Release r = new Release();
            r.tag = o.optString("tag_name", "");
            r.notes = plain(o.optString("body", ""));
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "").toLowerCase(Locale.US);
                    if (name.endsWith(".apk")) {
                        r.apkUrl = a.optString("browser_download_url", null);
                        r.size = a.optLong("size", 0L);
                        break;
                    }
                }
            }
            return r.apkUrl == null ? null : r;
        } finally {
            c.disconnect();
        }
    }

    /** A Release's Markdown as plain lines: no markers, bullets as dots. */
    static String plain(String md) {
        if (md == null) return "";
        String s = md.replace("\r\n", "\n").replace('\r', '\n');
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "");
        s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        StringBuilder out = new StringBuilder();
        String[] lines = s.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("#")) t = t.replaceFirst("^#+\\s*", "");
            else if (t.startsWith("- ") || t.startsWith("* ")) t = "• " + t.substring(2);
            t = t.replace("**", "").replace("__", "").replace("`", "");
            out.append(t).append('\n');
        }
        return out.toString().trim().replaceAll("\n{3,}", "\n\n");
    }

    // ------------------------------------------------------------ the card

    private static final class Flow {
        Dialog dlg;
        GlowSeekBar bar;
        TextView status, left, right;
        View panel;
        File file;
        volatile boolean cancel;
        int state;          // 0 idle, 1 downloading, 2 downloaded and ready, 3 handed to the installer
    }

    private static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    private static TextView label(Activity a, String text, float sp, int color, int weight) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(a, weight));
        return t;
    }

    private static View rule(Activity a) {
        float d = a.getResources().getDisplayMetrics().density;
        View v = new View(a);
        v.setBackgroundColor(RULE);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, (int) (0.5f * d))));
        return v;
    }

    private static void show(final Activity act, final Release r, final int accent) {
        final float d = act.getResources().getDisplayMetrics().density;
        final Flow f = new Flow();
        f.dlg = GlassDialogSurface.create(act);
        final SharedPreferences sp = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);

        // heading: what, which version, how big
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding((int) (16 * d), (int) (19 * d), (int) (16 * d), (int) (17 * d));
        TextView title = label(act, "Update available", 17, Color.WHITE, 600);
        Fonts.title(title, 600);   // follows the Pixel / Dial header font
        title.setGravity(Gravity.CENTER);
        head.addView(title, new LinearLayout.LayoutParams(-1, -2));
        String ver = r.tag.replaceFirst("^[vV]", "");
        TextView sub = label(act, "Dial " + ver + (r.size > 0 ? "  ·  " + mb(r.size) : ""), 13, 0x99FFFFFF, 400);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sub1 = new LinearLayout.LayoutParams(-1, -2);
        sub1.topMargin = (int) (4 * d);
        head.addView(sub, sub1);
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        card.addView(rule(act));

        // the description, scrolling when it is long
        LinearLayout nb = new LinearLayout(act);
        nb.setOrientation(LinearLayout.VERTICAL);
        nb.setPadding((int) (16 * d), (int) (13 * d), (int) (16 * d), (int) (14 * d));
        TextView what = label(act, "What's new", 13, 0x99FFFFFF, 600);
        nb.addView(what, new LinearLayout.LayoutParams(-1, -2));
        TextView body = label(act, r.notes.length() > 0 ? r.notes : "Fixes and improvements.", 15, 0xE6FFFFFF, 400);
        body.setLineSpacing(0f, 1.12f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = (int) (6 * d);
        nb.addView(body, bp);
        final int cap = (int) (230 * d);
        ScrollView sv = new IosScrollView(act) {
            @Override protected void onMeasure(int wSpec, int hSpec) {
                int h = Math.min(View.MeasureSpec.getSize(hSpec) == 0 ? cap : View.MeasureSpec.getSize(hSpec), cap);
                super.onMeasure(wSpec, View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST));
            }
        };
        sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        sv.addView(nb, new ViewGroup.LayoutParams(-1, -2));
        card.addView(sv, new LinearLayout.LayoutParams(-1, -2));

        // the download: the player's own Glow progress bar, and a line of numbers under it
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding((int) (16 * d), (int) (2 * d), (int) (16 * d), (int) (12 * d));
        f.bar = new GlowSeekBar(act);
        f.bar.setMax(1000);
        f.bar.setProgress(0);
        f.bar.setAccentColor(accent | 0xFF000000, false);
        f.bar.setInactiveColor(0x47FFFFFF);
        f.bar.setInk(Color.WHITE, false);
        f.bar.setPlaying(true);
        f.bar.setEnabled(false);                    // it only shows progress; a finger does nothing to it
        panel.addView(f.bar, new LinearLayout.LayoutParams(-1, (int) (30 * d)));
        f.status = label(act, "Starting…", 13, 0x99FFFFFF, 400);
        f.status.setGravity(Gravity.CENTER);
        panel.addView(f.status, new LinearLayout.LayoutParams(-1, -2));
        panel.setVisibility(View.GONE);
        f.panel = panel;
        card.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        card.addView(rule(act));

        // the two actions
        LinearLayout actions = new LinearLayout(act);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        f.left = label(act, "Later", 17, 0xCCFFFFFF, 400);
        f.left.setGravity(Gravity.CENTER);
        GlassDialogSurface.wash(f.left);
        f.right = label(act, "Update", 17, Color.WHITE, 600);
        f.right.setGravity(Gravity.CENTER);
        GlassDialogSurface.wash(f.right);
        actions.addView(f.left, new LinearLayout.LayoutParams(0, (int) (46 * d), 1f));
        View cut = new View(act);
        cut.setBackgroundColor(RULE);
        actions.addView(cut, new LinearLayout.LayoutParams(Math.max(1, (int) (0.5f * d)), (int) (46 * d)));
        actions.addView(f.right, new LinearLayout.LayoutParams(0, (int) (46 * d), 1f));
        card.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        f.left.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (f.state == 1) {                 // Cancel
                    f.cancel = true;
                    return;
                }
                if (f.state == 0) sp.edit().putString("skip", r.tag).apply();   // Later: not again for this version on its own
                GlassDialogSurface.close(f.dlg);
            }
        });
        f.right.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (f.state == 0) beginDownload(act, f, r);
                else if (f.state == 2) install(act, f);
            }
        });

        Fonts.tree(card);
        GlassDialogSurface.show(f.dlg, card, 14f, 300f, false);
    }

    // ------------------------------------------------------------ download

    private static void beginDownload(final Activity act, final Flow f, final Release r) {
        // first time: the system asks the user to allow installs from this app
        if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
            Notice.show(act, "Allow installs from Dial, then tap Update again");
            try {
                act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName())));
            } catch (Throwable ignored) { }
            return;
        }
        f.state = 1;
        f.cancel = false;
        f.panel.setAlpha(0f);
        f.panel.setVisibility(View.VISIBLE);
        f.panel.animate().alpha(1f).setDuration(220).start();
        f.left.setText("Cancel");
        f.right.setText("Downloading…");
        f.right.setAlpha(0.5f);
        f.right.setEnabled(false);
        f.status.setText("Starting…");
        f.bar.setProgress(0);

        new Thread(new Runnable() {
            @Override public void run() {
                File dir = new File(act.getCacheDir(), "update");
                dir.mkdirs();
                File[] old = dir.listFiles();
                if (old != null) for (int i = 0; i < old.length; i++) old[i].delete();
                final File out = new File(dir, "dial-update.apk");
                HttpURLConnection c = null;
                String error = null;
                try {
                    c = (HttpURLConnection) new URL(r.apkUrl).openConnection();
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "Dial-Updater");
                    if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
                    long total = c.getContentLengthLong();
                    if (total <= 0) total = r.size;
                    final long all = total;
                    InputStream in = c.getInputStream();
                    OutputStream os = new FileOutputStream(out);
                    byte[] buf = new byte[32768];
                    long got = 0, lastPost = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (f.cancel) break;
                        os.write(buf, 0, n);
                        got += n;
                        long now = SystemClock.uptimeMillis();
                        if (now - lastPost > 60L) {
                            lastPost = now;
                            final long g = got;
                            UI.post(new Runnable() { @Override public void run() { progress(f, g, all); } });
                        }
                    }
                    os.close();
                    in.close();
                    if (!f.cancel && out.length() < 100000L) throw new Exception("short file");
                    if (!f.cancel) {
                        final long g = got;
                        UI.post(new Runnable() { @Override public void run() { progress(f, g, all); } });
                    }
                } catch (Throwable e) {
                    error = "Download failed";
                } finally {
                    if (c != null) c.disconnect();
                }
                final boolean cancelled = f.cancel;
                final String err = error;
                if (cancelled || err != null) out.delete();
                UI.post(new Runnable() {
                    @Override public void run() {
                        if (act.isFinishing()) return;
                        if (cancelled || err != null) {
                            f.state = 0;
                            f.panel.setVisibility(View.GONE);
                            f.left.setText("Later");
                            f.right.setText(err != null ? "Try again" : "Update");
                            f.right.setAlpha(1f);
                            f.right.setEnabled(true);
                            if (err != null) Notice.show(act, err);
                            return;
                        }
                        f.file = out;
                        f.state = 2;
                        install(act, f);
                    }
                });
            }
        }, "dial-update-download").start();
    }

    private static void progress(Flow f, long got, long total) {
        if (f.state != 1) return;
        if (total > 0) {
            f.bar.setProgress((int) Math.min(1000L, got * 1000L / total));
            f.status.setText(Math.min(100L, got * 100L / total) + "%  ·  " + mb(got) + " of " + mb(total));
        } else {
            f.status.setText(mb(got));
        }
    }

    // ------------------------------------------------------------ install

    private static void install(final Activity act, final Flow f) {
        if (f.file == null || !f.file.exists()) { f.state = 0; return; }
        f.state = 3;
        f.bar.setProgress(1000);
        f.status.setText("Installing…");
        f.left.setText("Close");
        f.right.setText("Installing…");
        f.right.setAlpha(0.5f);
        f.right.setEnabled(false);
        f.left.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(f.dlg); }
        });
        watchInstaller(act.getApplicationContext(), act, f);
        new Thread(new Runnable() {
            @Override public void run() {
                String error = null;
                try {
                    Context app = act.getApplicationContext();
                    PackageInstaller pi = app.getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    int id = pi.createSession(params);
                    PackageInstaller.Session session = pi.openSession(id);
                    try {
                        InputStream in = new FileInputStream(f.file);
                        OutputStream os = session.openWrite("dial_update", 0L, f.file.length());
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                        session.fsync(os);
                        os.close();
                        in.close();
                        Intent cb = new Intent(ACTION).setPackage(app.getPackageName());
                        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                        PendingIntent pend = PendingIntent.getBroadcast(app, id, cb, flags);
                        session.commit(pend.getIntentSender());
                    } finally {
                        session.close();
                    }
                } catch (Throwable e) {
                    error = "Couldn't start the install";
                }
                final String err = error;
                if (err != null) {
                    UI.post(new Runnable() {
                        @Override public void run() { installFailed(act, f, err); }
                    });
                }
            }
        }, "dial-update-install").start();
    }

    private static void installFailed(Activity act, Flow f, String message) {
        if (message != null) Notice.show(act, message);
        if (act.isFinishing()) return;
        f.state = 2;                                // the file is still here: one tap tries again
        f.status.setText("Ready to install");
        f.right.setText("Install");
        f.right.setAlpha(1f);
        f.right.setEnabled(true);
    }

    /** Listens for the installer's answers: the system's confirm screen, and a failure or a cancel. */
    private static void watchInstaller(final Context app, final Activity act, final Flow f) {
        if (installRx != null) {
            try { app.unregisterReceiver(installRx); } catch (Throwable ignored) { }
            installRx = null;
        }
        installRx = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        try { ctx.startActivity(confirm); } catch (Throwable ignored) { }
                    }
                    return;
                }
                try { ctx.unregisterReceiver(this); } catch (Throwable ignored) { }
                installRx = null;
                if (status == PackageInstaller.STATUS_SUCCESS) return;   // the app is replaced and restarts
                String msg = status == PackageInstaller.STATUS_FAILURE_ABORTED ? null : "Couldn't install the update";
                installFailed(act, f, msg);
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(installRx, filter, Context.RECEIVER_NOT_EXPORTED);
        else app.registerReceiver(installRx, filter);
    }
}
