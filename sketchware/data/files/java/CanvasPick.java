package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Picks a video from the phone and keeps a copy as the song's Canvas. */
public class CanvasPick extends Activity {
    static Song song;
    static Runnable done;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (b == null) startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("video/*"), 1);
    }

    @Override protected void onActivityResult(int request, int result, final Intent data) {
        final Song s = song;
        final Runnable then = done;
        song = null;
        done = null;
        finish();
        if (result != RESULT_OK || data == null || data.getData() == null || s == null) return;
        final android.content.Context app = getApplicationContext();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        Notice.show(app, "Adding your video\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                String said = "Couldn't add this video";
                File temp = null;
                try {
                    File dir = new File(app.getFilesDir(), "canvas");
                    dir.mkdirs();
                    temp = File.createTempFile("pick", ".tmp", dir);
                    InputStream in = app.getContentResolver().openInputStream(data.getData());
                    OutputStream out = new FileOutputStream(temp);
                    try {
                        byte[] buffer = new byte[65536];
                        long total = 0;
                        for (int n; (n = in.read(buffer)) > 0; ) {
                            total += n;
                            if (total > 200L * 1024 * 1024) throw new java.io.IOException("too big");
                            out.write(buffer, 0, n);
                        }
                    } finally {
                        out.close();
                        in.close();
                    }
                    // a new name each time, so a replaced video is noticed and reloaded
                    File kept = new File(dir, s.videoId + "_" + System.currentTimeMillis() + ".mp4");
                    String old = CanvasStore.chosen(app, s);
                    if (temp.renameTo(kept)) {
                        CanvasStore.set(app, s, "file:" + kept.getAbsolutePath());
                        if (old != null && old.startsWith("file:")) new File(old.substring(5)).delete();
                        said = "Video added";
                    }
                } catch (Exception failed) {
                    if (temp != null) temp.delete();
                }
                final String message = said;
                main.post(new Runnable() {
                    @Override public void run() {
                        Notice.show(app, message);
                        if (then != null) then.run();
                    }
                });
            }
        }).start();
    }
}
