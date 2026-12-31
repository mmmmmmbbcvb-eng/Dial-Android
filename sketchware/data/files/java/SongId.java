package com.my.dial;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * "What's this song?": listens through the microphone for ten seconds and asks AudD, an audio-recognition service,
 * who it is. It needs the listener's own free AudD token (Settings, Miscellaneous) and the microphone permission;
 * nothing is sent unless the listener taps the microphone, and only that one clip leaves the phone.
 */
public final class SongId {
    private SongId() { }

    private static final String K = "audd_token";
    private static final int LISTEN_MS = 10000;
    private static final int REQ_MIC = 7311;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static String key(Context c) { return Prefs.getRaw(c, K, ""); }
    public static boolean hasKey(Context c) { return key(c).length() > 0; }
    public static void setKey(Context c, String v) { Prefs.putRaw(c, K, v == null ? "" : v.trim()); }

    public interface Found { void onFound(String query); }

    private static MediaRecorder rec;
    private static File clip;
    private static boolean busy;

    /** Opens the sheet and listens. [onFound] gets "title artist" to put in the search field. */
    public static void show(final Activity a, final int accent, final Found onFound) {
        final ListSheet.Sheet sh = ListSheet.show(a, "Listening", "Hold the phone near the music", new Runnable() {
            @Override public void run() { stop(); }
        });
        if (!hasKey(a)) {
            sh.setSub("No token yet");
            sh.list.addView(ListSheet.message(a, "Add your free AudD token in Settings, under Miscellaneous, then try again."));
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            sh.setSub("Microphone");
            sh.list.addView(ListSheet.message(a, "Allow the microphone, then tap the microphone in search again."));
            return;
        }
        listen(a, sh, accent, onFound);
    }

    private static void listen(final Activity a, final ListSheet.Sheet sh, final int accent, final Found onFound) {
        sh.list.removeAllViews();
        sh.setSub("Hold the phone near the music");
        sh.list.addView(ListSheet.message(a, "Listening for 10 seconds"));
        if (busy) return;
        busy = true;
        try {
            clip = new File(a.getCacheDir(), "songid.m4a");
            rec = new MediaRecorder();
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioSamplingRate(44100);
            rec.setAudioEncodingBitRate(96000);
            rec.setAudioChannels(1);
            rec.setOutputFile(clip.getAbsolutePath());
            rec.prepare();
            rec.start();
        } catch (Throwable e) {
            stop();
            fail(a, sh, accent, onFound, "The microphone could not start.");
            return;
        }
        MAIN.postDelayed(new Runnable() {
            @Override public void run() {
                if (rec == null) return;
                stop();
                sh.setSub("Looking");
                sh.list.removeAllViews();
                sh.list.addView(ListSheet.message(a, "Finding the song"));
                final String token = key(a);
                new Thread(new Runnable() {
                    @Override public void run() {
                        String found = null, error = null;
                        try {
                            found = ask(token);
                            if (found == null) error = "No match. Try again closer to the speaker.";
                        } catch (Throwable e) {
                            error = "Couldn't reach AudD. Check the connection and the token.";
                        }
                        final String f = found, er = error;
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                if (f != null) found(a, sh, accent, onFound, f);
                                else fail(a, sh, accent, onFound, er);
                            }
                        });
                    }
                }).start();
            }
        }, LISTEN_MS);
    }

    private static void found(final Activity a, final ListSheet.Sheet sh, final int accent, final Found onFound, final String line) {
        sh.list.removeAllViews();
        sh.setSub("This is what it heard");
        String[] p = line.split("\n", 2);
        final String query = (p[0] + " " + (p.length > 1 ? p[1] : "")).trim();
        sh.list.addView(ListSheet.row(a, p[0], p.length > 1 ? p[1] : "", "Search", accent, new Runnable() {
            @Override public void run() {
                sh.close();
                onFound.onFound(query);
            }
        }));
    }

    private static void fail(final Activity a, final ListSheet.Sheet sh, final int accent, final Found onFound, String why) {
        sh.list.removeAllViews();
        sh.setSub("Nothing found");
        sh.list.addView(ListSheet.message(a, why));
        sh.list.addView(ListSheet.button(a, "Try again", accent, 0xFFFFFFFF, new Runnable() {
            @Override public void run() { listen(a, sh, accent, onFound); }
        }));
    }

    private static void stop() {
        MediaRecorder r = rec;
        rec = null;
        busy = false;
        if (r != null) {
            try { r.stop(); } catch (Throwable ignored) { }
            try { r.release(); } catch (Throwable ignored) { }
        }
    }

    /** Sends the clip to AudD; returns "title\nartist" or null when it knew nothing. */
    private static String ask(String token) throws Exception {
        String boundary = "----dial" + System.currentTimeMillis();
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.audd.io/").openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        DataOutputStream out = new DataOutputStream(c.getOutputStream());
        out.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"api_token\"\r\n\r\n" + token + "\r\n");
        out.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"clip.m4a\"\r\nContent-Type: audio/mp4\r\n\r\n");
        InputStream in = new FileInputStream(clip);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.writeBytes("\r\n--" + boundary + "--\r\n");
        out.flush();
        out.close();
        InputStream body = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        while ((n = body.read(buf)) > 0) bo.write(buf, 0, n);
        JSONObject o = new JSONObject(bo.toString("UTF-8"));
        JSONObject r = o.optJSONObject("result");
        if (r == null) return null;
        String title = r.optString("title");
        if (title.length() == 0) return null;
        return title + "\n" + r.optString("artist");
    }
}
