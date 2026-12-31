package com.my.dial;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.util.Log;

/** Keeps the last crash's trace, and offers to copy it the next time the app starts. */
public final class CrashNote {
    private CrashNote() { }

    private static boolean installed;

    static void install(final Activity a) {
        final SharedPreferences p = a.getApplicationContext().getSharedPreferences("crash_note", Context.MODE_PRIVATE);
        if (!installed) {
            installed = true;
            final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                @Override public void uncaughtException(Thread t, Throwable e) {
                    String trace = Log.getStackTraceString(e);
                    p.edit().putString("trace", trace.length() > 6000 ? trace.substring(0, 6000) : trace).commit();
                    if (next != null) next.uncaughtException(t, e);
                }
            });
        }
        final String last = p.getString("trace", null);
        if (last == null) return;
        p.edit().remove("trace").apply();
        new AlertDialog.Builder(a).setTitle("Last crash").setMessage(last)
                .setPositiveButton("Copy", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        ClipboardManager c = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
                        c.setPrimaryClip(ClipData.newPlainText("crash", last));
                    }
                })
                .setNegativeButton("Close", null).show();
    }
}
