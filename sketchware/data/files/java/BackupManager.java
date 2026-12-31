package com.my.dial;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Automatic backups. Once a week (a JobScheduler job, plus a catch-up when the app opens late) Dial writes one
 * JSON file with the same data "Export data" shares (settings, pins, playlists, tag edits) and the listening
 * history, into the folder the person picked, or into the app's own storage when none is picked. The newest
 * {@link #KEEP} files are kept. "Restore from file" reads one back.
 *
 * The folder is chosen with the system folder picker, so it can be anywhere the picker can reach: internal
 * storage, an SD card, or a folder a sync app (Drive, Syncthing, FolderSync) uploads for you. Dial does not talk
 * to Google Drive itself.
 */
public final class BackupManager {
    private BackupManager() { }

    public static final int REQ_FOLDER = 7711;
    public static final int REQ_RESTORE = 7712;
    public static final int JOB_ID = 7713;

    private static final long WEEK = 7L * 24L * 3600L * 1000L;
    private static final String SP = "dial_backup";
    private static final String PREFIX = "dial-backup-";
    private static final int KEEP = 5;
    private static final Object LOCK = new Object();

    // ------------------------------------------------------------ state (not part of the backup itself)

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) { return sp(c).getBoolean("on", false); }

    public static void setEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean("on", on).apply();
        if (on) schedule(c); else cancel(c);
    }

    public static long last(Context c) { return sp(c).getLong("last", 0L); }

    public static void setTree(Context c, Uri tree) {
        sp(c).edit().putString("tree", tree == null ? "" : tree.toString()).apply();
    }

    private static String tree(Context c) { return sp(c).getString("tree", ""); }

    /** "Internal storage/Backups" style label for the folder row. */
    public static String folderLabel(Context c) {
        String t = tree(c);
        if (t.length() == 0) return "App storage";
        try {
            String id = DocumentsContract.getTreeDocumentId(Uri.parse(t));
            int i = id.indexOf(':');
            String path = i >= 0 ? id.substring(i + 1) : id;
            return path.length() == 0 ? "Storage root" : path;
        } catch (Throwable e) {
            return "Chosen folder";
        }
    }

    public static String lastLabel(Context c) {
        long t = last(c);
        if (t == 0) return "No backup yet";
        return "Last: " + new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(new Date(t));
    }

    // ------------------------------------------------------------ content

    /** Anything that looks like a sign-in is left out of a file that sits in a folder other apps may sync. */
    private static boolean secret(String key) {
        String k = key.toLowerCase(Locale.US);
        return k.contains("token") || k.contains("cookie") || k.contains("secret") || k.contains("auth")
                || k.contains("password") || k.contains("session");
    }

    public static JSONObject build(Context c, boolean withHistory) throws Exception {
        JSONObject root = new JSONObject();
        JSONObject main = new JSONObject();
        for (Map.Entry<String, ?> e : Prefs.all(c).entrySet()) {
            if (e.getValue() instanceof String && !secret(e.getKey())) main.put(e.getKey(), e.getValue());
        }
        root.put("app", "dial");
        root.put("kind", "backup");
        root.put("time", System.currentTimeMillis());
        root.put("settings", main);
        root.put("autoplay", c.getApplicationContext().getSharedPreferences("dial_player", Context.MODE_PRIVATE)
                .getBoolean(AppSettings.AUTOPLAY, true));
        if (withHistory) {
            String plays = PlayLog.exportRaw(c);
            if (plays.length() > 0) root.put("plays", plays);
        }
        return root;
    }

    /** Applies a backup (or a copied export). Returns the parsed file so the caller can read "autoplay". */
    public static JSONObject apply(Context c, String text) throws Exception {
        JSONObject root = new JSONObject(text);
        if (!"dial".equals(root.optString("app"))) throw new Exception("not a Dial file");
        JSONObject main = root.optJSONObject("settings");
        Map<String, String> values = new HashMap<String, String>();
        if (main != null) {
            Iterator<String> it = main.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (!secret(k)) values.put(k, main.getString(k));
            }
        }
        Prefs.putAll(c, values);
        String plays = root.optString("plays", "");
        if (plays.length() > 0) PlayLog.restoreRaw(c, plays);
        return root;
    }

    public static String readText(Context c, Uri uri) throws Exception {
        InputStream in = null;
        try {
            in = c.getContentResolver().openInputStream(uri);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 64 * 1024 * 1024) throw new Exception("too big");
            }
            return out.toString("UTF-8");
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
    }

    // ------------------------------------------------------------ writing

    /** Writes one backup now. Returns where it went ("Backups" or "App storage"), or null if it failed. Call off the main thread. */
    public static String writeBackup(Context ctx) {
        final Context c = ctx.getApplicationContext();
        synchronized (LOCK) {
            byte[] data;
            try {
                data = build(c, true).toString().getBytes("UTF-8");
            } catch (Throwable e) {
                return null;
            }
            String name = PREFIX + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".json";
            String where = null;
            if (tree(c).length() > 0) {
                try {
                    if (writeToTree(c, Uri.parse(tree(c)), name, data)) where = folderLabel(c);
                } catch (Throwable ignored) {
                }
            }
            if (where == null) {
                try {
                    if (writeToFiles(c, name, data)) where = "App storage";
                } catch (Throwable ignored) {
                }
            }
            if (where != null) sp(c).edit().putLong("last", System.currentTimeMillis()).apply();
            return where;
        }
    }

    private static boolean writeToTree(Context c, Uri tree, String name, byte[] data) throws Exception {
        String docId = DocumentsContract.getTreeDocumentId(tree);
        Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
        Uri f = DocumentsContract.createDocument(c.getContentResolver(), dir, "application/json", name);
        if (f == null) return false;
        OutputStream out = null;
        try {
            out = c.getContentResolver().openOutputStream(f);
            if (out == null) return false;
            out.write(data);
            out.flush();
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) { }
        }
        // keep the newest few
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        Cursor cur = null;
        List<String[]> mine = new ArrayList<String[]>();
        try {
            cur = c.getContentResolver().query(kids, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            while (cur != null && cur.moveToNext()) {
                String n = cur.getString(1);
                if (n != null && n.startsWith(PREFIX)) mine.add(new String[]{n, cur.getString(0)});
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        Collections.sort(mine, new java.util.Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) { return b[0].compareTo(a[0]); }
        });
        for (int i = KEEP; i < mine.size(); i++) {
            try {
                DocumentsContract.deleteDocument(c.getContentResolver(), DocumentsContract.buildDocumentUriUsingTree(tree, mine.get(i)[1]));
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    private static boolean writeToFiles(Context c, String name, byte[] data) throws Exception {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getFilesDir();
        File dir = new File(base, "backups");
        if (!dir.exists() && !dir.mkdirs()) return false;
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(new File(dir, name));
            out.write(data);
            out.flush();
        } finally {
            try { if (out != null) out.close(); } catch (Throwable ignored) { }
        }
        File[] all = dir.listFiles();
        if (all != null) {
            List<File> mine = new ArrayList<File>();
            for (int i = 0; i < all.length; i++) if (all[i].getName().startsWith(PREFIX)) mine.add(all[i]);
            Collections.sort(mine, new java.util.Comparator<File>() {
                @Override public int compare(File a, File b) { return b.getName().compareTo(a.getName()); }
            });
            for (int i = KEEP; i < mine.size(); i++) mine.get(i).delete();
        }
        return true;
    }

    // ------------------------------------------------------------ schedule

    public static void schedule(Context ctx) {
        try {
            Context c = ctx.getApplicationContext();
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            if (Build.VERSION.SDK_INT >= 24 && js.getPendingJob(JOB_ID) != null) return;
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(c, BackupJobService.class));
            b.setPeriodic(WEEK);
            if (Build.VERSION.SDK_INT >= 26) b.setRequiresBatteryNotLow(true);
            js.schedule(b.build());
        } catch (Throwable ignored) {
        }
    }

    public static void cancel(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getApplicationContext().getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) js.cancel(JOB_ID);
        } catch (Throwable ignored) {
        }
    }

    /** At launch: the job is kept scheduled, and a backup that is a week overdue is made now (the job may have been skipped). */
    public static void onAppStart(final Context ctx) {
        if (!enabled(ctx)) return;
        schedule(ctx);
        if (System.currentTimeMillis() - last(ctx) < WEEK) return;
        new Thread(new Runnable() {
            @Override public void run() { writeBackup(ctx); }
        }).start();
    }

    // ------------------------------------------------------------ pickers (used by Settings)

    public static Intent folderIntent() {
        Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        return in;
    }

    public static Intent restoreIntent() {
        Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        in.setType("*/*");
        in.addCategory(Intent.CATEGORY_OPENABLE);
        return in;
    }

    /** The folder picker returned: keep the permission across restarts and remember the folder. */
    public static boolean takeFolder(Context c, Intent data) {
        try {
            Uri u = data.getData();
            if (u == null) return false;
            c.getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            setTree(c, u);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }
}
