package com.my.dial;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/** Reliable platform playback engine for local MediaStore URIs and progressive HTTP audio. */
public class MpEngine implements AudioEngine {

    private static final String TAG = "DialPlayback";
    private final Context app;
    private final AudioManager am;
    private AudioFocusRequest focus;
    private MediaPlayer mp;
    private Callback cb;
    private boolean pwr, ready, ended, loaded;
    private long pendingSeek;
    private float speed = 1f;
    private int gen;
    private BroadcastReceiver noisyReceiver;

    public MpEngine(Context c) {
        app = c.getApplicationContext();
        am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            AudioAttributes aa = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(aa)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener(new AudioManager.OnAudioFocusChangeListener() {
                        @Override public void onAudioFocusChange(int change) {
                            if (change == AudioManager.AUDIOFOCUS_LOSS
                                    || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                                if (pwr) {
                                    pwr = false;
                                    pauseInternal();
                                    if (cb != null) cb.onPlayWhenReady(false);
                                }
                            }
                        }
                    }).build();
        }
        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                if (pwr) {
                    pwr = false;
                    pauseInternal();
                    if (cb != null) cb.onPlayWhenReady(false);
                }
            }
        };
        try {
            IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else app.registerReceiver(noisyReceiver, filter);
        } catch (Throwable t) {
            Log.w(TAG, "Could not register noisy receiver", t);
        }
    }

    @Override public void setCallback(Callback c) { cb = c; }

    @Override public void load(String source, boolean playWhenReady) {
        stop();
        final int request = ++gen;
        pwr = playWhenReady;
        pendingSeek = 0;
        ready = false;
        ended = false;
        loaded = true;
        try {
            if (source == null || source.trim().length() == 0) throw new IllegalArgumentException("Empty audio source");
            Uri uri = Uri.parse(source);
            mp = new MediaPlayer();
            if (surface != null) mp.setSurface(surface);
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setVolume(1.0f, 1.0f);
            try { mp.setWakeMode(app, PowerManager.PARTIAL_WAKE_LOCK); } catch (Throwable ignored) {}

            String scheme = uri.getScheme();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                Map<String, String> headers = new HashMap<String, String>();
                headers.put("User-Agent", YtMusic.UA);
                headers.put("Accept", "*/*");
                headers.put("Referer", "https://www.youtube.com/");
                headers.put("Origin", "https://www.youtube.com");
                mp.setDataSource(app, uri, headers);
            } else {
                // MediaStore content:// and file:// sources must use the URI overload.
                mp.setDataSource(app, uri);
            }

            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer player) {
                    if (request != gen) return;
                    ready = true;
                    if (pendingSeek > 0) {
                        try { player.seekTo((int) pendingSeek); } catch (Throwable ignored) { }
                        pendingSeek = 0;
                    }
                    if (pwr) startNow();
                    if (cb != null) cb.onReady();
                }
            });
            mp.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer player) {
                    if (request != gen) return;
                    ended = true;
                    pwr = false;
                    if (cb != null) cb.onEnded();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer player, int what, int extra) {
                    if (request != gen) return true;
                    ready = false;
                    pwr = false;
                    Log.e(TAG, "MediaPlayer error what=" + what + " extra=" + extra);
                    if (cb != null) cb.onError();
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Exception e) {
            ready = false;
            pwr = false;
            Log.e(TAG, "Could not prepare source: " + source, e);
            if (cb != null) cb.onError();
        }
    }

    private void requestFocus() {
        try {
            if (AudioMix.on(app)) {
                // let other apps keep playing, and give up any focus held from before
                if (Build.VERSION.SDK_INT >= 26 && focus != null) am.abandonAudioFocusRequest(focus);
                else am.abandonAudioFocus(null);
                return;
            }
            if (Build.VERSION.SDK_INT >= 26 && focus != null) am.requestAudioFocus(focus);
            else am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        } catch (Throwable t) { Log.w(TAG, "Audio focus request failed", t); }
    }

    private void startNow() {
        if (mp == null || !ready) return;
        try {
            requestFocus();
            mp.setVolume(1.0f, 1.0f);
            if (!mp.isPlaying()) mp.start();
            applySpeed();
        } catch (Exception e) {
            Log.e(TAG, "MediaPlayer start failed", e);
            pwr = false;
            if (cb != null) cb.onError();
        }
    }

    /** Only while playing: on a paused MediaPlayer, setting a speed starts it. */
    private void applySpeed() {
        if (Build.VERSION.SDK_INT < 23 || mp == null || !ready) return;
        try {
            if (mp.isPlaying()) mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));
        } catch (Throwable t) { Log.w(TAG, "speed failed", t); }
    }

    @Override public void setVolume(float v) {
        if (mp != null) try { mp.setVolume(v, v); } catch (Throwable ignored) { }
    }

    private android.view.Surface surface;

    @Override public void setSurface(android.view.Surface s) {
        surface = s;
        if (mp != null) try { mp.setSurface(s); } catch (Throwable ignored) { }
    }

    @Override public float videoAspect() {
        if (mp == null || !ready) return 0f;
        int h = mp.getVideoHeight();
        return h > 0 ? mp.getVideoWidth() / (float) h : 0f;
    }

    @Override public void setSpeed(float s) { speed = s; applySpeed(); }

    private void pauseInternal() {
        if (mp != null && ready) {
            try { if (mp.isPlaying()) mp.pause(); } catch (Throwable ignored) {}
        }
    }

    @Override public void setPlayWhenReady(boolean on) {
        pwr = on;
        if (mp != null && ready) {
            if (on) startNow(); else pauseInternal();
        }
        if (cb != null) cb.onChanged();
    }

    @Override public boolean getPlayWhenReady() { return pwr; }

    @Override public void seekTo(long ms) {
        if (mp != null && !ready && loaded) { pendingSeek = Math.max(0L, ms); return; }
        if (mp == null || !ready) return;
        try { mp.seekTo((int) Math.max(0L, ms)); ended = false; } catch (Throwable t) { Log.w(TAG, "seek failed", t); }
    }

    @Override public long position() {
        if (mp == null || !ready) return 0L;
        try { return mp.getCurrentPosition(); } catch (Throwable e) { return 0L; }
    }

    @Override public long duration() {
        if (mp == null || !ready) return -1L;
        try { int d = mp.getDuration(); return d > 0 ? d : -1L; } catch (Throwable e) { return -1L; }
    }

    @Override public boolean isIdle() { return !loaded; }
    @Override public boolean isEnded() { return ended; }

    @Override public void stop() {
        gen++;
        ready = false;
        ended = false;
        pwr = false;
        loaded = false;
        if (mp != null) {
            try { mp.setOnPreparedListener(null); mp.setOnCompletionListener(null); mp.setOnErrorListener(null); mp.reset(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
            mp = null;
        }
        try {
            if (Build.VERSION.SDK_INT >= 26 && focus != null) am.abandonAudioFocusRequest(focus);
            else am.abandonAudioFocus(null);
        } catch (Throwable ignored) {}
    }

    @Override public String name() { return "Android MediaPlayer"; }
}
