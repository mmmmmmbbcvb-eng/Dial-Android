package com.my.dial;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The picture of a video, the way the original's MusicVideoEngine plays one: a second player that shows the
 * picture only, silent, held to the main player's clock.
 *
 * The sound stays in PlayerHub, with everything that runs on it (the queue, the lock screen, the notification,
 * downloads) and stays the clock. The picture follows it: its speed nudged a few percent for a small drift, a
 * seek for a large one. It streams only while a surface is showing it, so a video playing with the screen off
 * costs no more data than the audio alone.
 */
public final class VideoEngine {
    private VideoEngine() { }

    public interface Listener {
        /** The picture's own shape, once known. */
        void onSize(int w, int h);

        /** True while a picture is ready to show; false when there is none (loading, no stream, or it failed). */
        void onState(boolean hasPicture);
    }

    /** Past this the picture jumps to the audio; under it, its speed is nudged. */
    private static final long SEEK_DRIFT_MS = 1200L;
    private static final long IGNORE_DRIFT_MS = 40L;
    private static final long SYNC_EVERY_MS = 250L;
    private static final long SEEK_COOLDOWN_MS = 4000L;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);

    private static Context app;
    private static PlayerHub hub;
    private static TextureView view;
    private static Listener listener;
    private static Surface surface;
    private static MediaPlayer mp;
    private static String loadedId;
    private static int gen;
    private static int cap = 720;
    private static boolean running, prepared, failed;
    private static int vw = 16, vh = 9;
    private static long lastSeek;
    private static float speed = 1f;
    /** The picture is waiting for data: left alone, since a seek would start the loading over. */
    private static boolean buffering;
    /** When the seek in flight was asked for, 0 when there is none: a second one would start the loading over. */
    private static long seeking;
    private static long lastAudio = -1, audioMovedAt;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            ensureLoaded();
            sync();
            H.postDelayed(this, SYNC_EVERY_MS);
        }
    };

    private static final TextureView.SurfaceTextureListener SURFACE = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            releaseSurface();
            surface = new Surface(st);
            if (mp != null) {
                try { mp.setSurface(surface); } catch (Throwable ignored) { }
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            if (mp != null) {
                try { mp.setSurface(null); } catch (Throwable ignored) { }
            }
            releaseSurface();
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    };

    /** Song id -> the page of its music video. The picture plays that one while the song stays the sound. */
    private static final Map<Long, String> CLIPS = new java.util.concurrent.ConcurrentHashMap<Long, String>();

    public static void setClip(long songId, String webUrl) {
        if (webUrl == null) CLIPS.remove(songId); else CLIPS.put(songId, webUrl);
    }

    /** Stream links already resolved, so a picture that was asked for ahead starts at once. */
    private static final Map<String, YtMusic.VideoPick> PICKS = new java.util.concurrent.ConcurrentHashMap<String, YtMusic.VideoPick>();
    private static final Map<String, Long> PICKED_AT = new java.util.concurrent.ConcurrentHashMap<String, Long>();

    private static YtMusic.VideoPick cached(String key) {
        Long at = PICKED_AT.get(key);
        return at != null && SystemClock.elapsedRealtime() - at < 3 * 60 * 60 * 1000L ? PICKS.get(key) : null;
    }

    private static YtMusic.VideoPick resolve(String web, int max) {
        String key = max + " " + web;
        YtMusic.VideoPick p = cached(key);
        if (p != null) return p;
        try {
            p = YtMusic.pickVideo(web, max);
            PICKS.put(key, p);
            PICKED_AT.put(key, SystemClock.elapsedRealtime());
        } catch (Throwable ignored) { }
        return p;
    }

    /** Resolves a picture's link before it is wanted. Only the link: no video data is downloaded. */
    public static void prefetch(final String web, final int max) {
        POOL.execute(new Runnable() { @Override public void run() { resolve(web, max); } });
    }

    public static boolean isOn(TextureView tv) { return running && view == tv; }

    public static boolean failed() { return failed; }

    // ------------------------------------------------------------ lifecycle

    /** Starts showing the current video on [tv]. [maxHeight] is the tallest picture to ask for. */
    public static void start(Context c, PlayerHub h, TextureView tv, Listener l, int maxHeight) {
        stop();
        app = c.getApplicationContext();
        hub = h;
        view = tv;
        listener = l;
        cap = maxHeight;
        running = true;
        tv.setSurfaceTextureListener(SURFACE);
        if (tv.isAvailable() && tv.getSurfaceTexture() != null) surface = new Surface(tv.getSurfaceTexture());
        H.removeCallbacks(TICK);
        H.post(TICK);
    }

    public static void stop() {
        running = false;
        H.removeCallbacks(TICK);
        gen++;
        releasePlayer();
        if (view != null) view.setSurfaceTextureListener(null);
        releaseSurface();
        view = null;
        listener = null;
        loadedId = null;
        failed = false;
    }

    /** A taller or shorter picture was asked for (fullscreen wants more pixels than the inline player). */
    public static void setMaxHeight(int h) {
        if (h == cap) return;
        cap = h;
        loadedId = null;
    }

    public static boolean hasPicture() {
        return prepared && !failed;
    }

    public static int width() { return vw; }

    public static int height() { return vh; }

    // ------------------------------------------------------------ loading

    private static void ensureLoaded() {
        Song s = hub == null ? null : hub.current();
        String clip = s == null ? null : CLIPS.get(s.id);
        final String web = clip != null ? clip : (s != null && s.remote && s.videoId != null ? s.webUrl : null);
        if (web == null) {
            if (loadedId != null || prepared) {
                releasePlayer();
                loadedId = null;
                state(false);
            }
            return;
        }
        if (web.equals(loadedId)) return;
        loadedId = web;
        failed = false;
        releasePlayer();
        state(false);
        final int my = ++gen;
        final int ask = cap;
        YtMusic.VideoPick ready = cached(ask + " " + web);
        if (ready != null) {
            prepare(ready, my);
            return;
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                final YtMusic.VideoPick got = resolve(web, ask);
                H.post(new Runnable() {
                    @Override
                    public void run() {
                        if (my != gen || !running) return;
                        if (got == null) {
                            failed = true;
                            state(false);
                        } else {
                            prepare(got, my);
                        }
                    }
                });
            }
        });
    }

    private static void prepare(final YtMusic.VideoPick pick, final int my) {
        final MediaPlayer m = new MediaPlayer();
        mp = m;
        prepared = false;
        speed = 1f;
        buffering = false;
        try {
            m.setVolume(0f, 0f);
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("User-Agent", YtMusic.UA);
            RangeSource ranges = Build.VERSION.SDK_INT >= 23 ? RangeSource.of(pick.url) : null;
            if (ranges != null) m.setDataSource(ranges);
            else m.setDataSource(app, Uri.parse(pick.url), headers);
            seeking = 0;
            lastAudio = -1;
            m.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
                @Override
                public void onSeekComplete(MediaPlayer p) {
                    if (m == mp) seeking = 0;
                }
            });
            if (surface != null) m.setSurface(surface);
            m.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(MediaPlayer p, int w, int h) {
                    if (m != mp || w <= 0 || h <= 0) return;
                    vw = w;
                    vh = h;
                    if (listener != null) listener.onSize(w, h);
                }
            });
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer p) {
                    if (m != mp || my != gen) return;
                    prepared = true;
                    if (pick.width > 0 && pick.height > 0 && p.getVideoWidth() <= 0) {
                        vw = pick.width;
                        vh = pick.height;
                    }
                    if (listener != null) listener.onSize(vw, vh);
                    try {
                        seek(hub.position());
                        if (hub.isPlaying()) p.start();
                    } catch (Throwable ignored) {
                    }
                    state(true);
                }
            });
            m.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                @Override
                public boolean onInfo(MediaPlayer p, int what, int extra) {
                    if (m != mp) return false;
                    if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) buffering = true;
                    else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END) buffering = false;
                    return false;
                }
            });
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    if (m != mp) return true;
                    PICKED_AT.remove(cap + " " + loadedId);   // a stale link: ask again next time
                    failed = true;
                    prepared = false;
                    state(false);
                    return true;
                }
            });
            m.prepareAsync();
        } catch (Throwable t) {
            failed = true;
            state(false);
        }
    }

    // ------------------------------------------------------------ holding the picture to the sound

    private static void sync() {
        MediaPlayer m = mp;
        if (m == null || !prepared || failed || hub == null) return;
        try {
            boolean want = hub.isPlaying() && !hub.isLoading();
            long audio = hub.position();
            long drift = audio - m.getCurrentPosition();
            long now = SystemClock.uptimeMillis();
            // Picture shorter than the song: hold its last frame, as the original does, instead of replaying it.
            int length = m.getDuration();
            if (length > 0 && audio >= length - 500L) {
                if (m.isPlaying()) m.pause();
                return;
            }
            if (audio != lastAudio) {
                lastAudio = audio;
                audioMovedAt = now;
            }
            // the sound itself is waiting for data: the picture waits with it
            if (want && now - audioMovedAt > 1000L) {
                if (m.isPlaying()) m.pause();
                return;
            }
            if (seeking != 0 && now - seeking < 12000L) return;
            if (want && !m.isPlaying()) m.start();
            else if (!want && m.isPlaying()) m.pause();

            if (buffering) return;
            if (Math.abs(drift) > SEEK_DRIFT_MS && now - lastSeek > SEEK_COOLDOWN_MS) {
                lastSeek = now;
                seek(audio + (want ? 700L : 0L));
            } else if (!want && Math.abs(drift) > 40L && now - lastSeek > 120L) {
                // Paused (or scrubbing): the frame at the sound's place.
                lastSeek = now;
                seek(audio);
            } else if (want && Build.VERSION.SDK_INT >= 23 && m.isPlaying()) {
                // Three speeds only: changing it every quarter second makes the picture stutter.
                float next = speed;
                if (Math.abs(drift) <= IGNORE_DRIFT_MS) next = 1f;
                else if (Math.abs(drift) > 150L) next = drift > 0 ? 1.06f : 0.94f;
                if (next != speed) {
                    speed = next;
                    m.setPlaybackParams(new PlaybackParams().setSpeed(next));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void seek(long ms) {
        MediaPlayer m = mp;
        if (m == null) return;
        int to = (int) Math.max(0L, ms);
        seeking = SystemClock.uptimeMillis();
        try {
            if (Build.VERSION.SDK_INT >= 26) m.seekTo(to, MediaPlayer.SEEK_CLOSEST);
            else m.seekTo(to);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ housekeeping

    private static void state(boolean on) {
        if (listener != null) listener.onState(on);
    }

    private static void releasePlayer() {
        MediaPlayer m = mp;
        mp = null;
        prepared = false;
        if (m == null) return;
        try { m.setOnPreparedListener(null); m.setOnErrorListener(null); m.setOnVideoSizeChangedListener(null); } catch (Throwable ignored) { }
        try { m.setSurface(null); } catch (Throwable ignored) { }
        final MediaPlayer dead = m;
        new Thread(new Runnable() {
            @Override public void run() {
                try { dead.reset(); } catch (Throwable ignored) { }
                try { dead.release(); } catch (Throwable ignored) { }
            }
        }).start();
    }

    private static void releaseSurface() {
        Surface s = surface;
        surface = null;
        if (s != null) {
            try { s.release(); } catch (Throwable ignored) { }
        }
    }
}
