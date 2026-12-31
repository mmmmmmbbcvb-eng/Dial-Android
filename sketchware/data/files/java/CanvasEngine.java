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
 * The Canvas behind the player: the picture of the music video picked for the playing song (CanvasStore), silent,
 * held to the main player's clock, like the original's Canvas. It is the same idea as VideoEngine (which plays the
 * song's own video full screen) but it follows the video a person picked, not the song's own, and it lives in the
 * player's background, so it only streams while the player is open, the app is in front and the full-screen video
 * is not showing.
 */
public final class CanvasEngine {
    private CanvasEngine() { }

    public interface Listener {
        /** The picture's own shape, once known. */
        void onSize(int w, int h);

        /** True while a picture is ready to show. */
        void onState(boolean hasPicture);
    }

    private static final long SEEK_DRIFT_MS = 450L;
    private static final long IGNORE_DRIFT_MS = 40L;
    private static final long SYNC_EVERY_MS = 250L;
    private static final long SEEK_COOLDOWN_MS = 1500L;

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    private static Context app;
    private static PlayerHub hub;
    private static TextureView view;
    private static Listener listener;
    private static Surface surface;
    private static MediaPlayer mp;
    private static String loadedId;
    private static int gen;
    private static int cap = 1080;
    private static boolean running, prepared, failed;
    private static boolean hostPaused, videoOpen;
    private static int vw = 16, vh = 9;
    private static long lastSeek;
    private static float speed = 1f;
    /** Song time = video time + offset; the picture is shown at (song position - offset). */
    private static volatile long offsetMs;
    private static boolean offsetKnown;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (hostPaused || videoOpen) {
                if (mp != null || loadedId != null) {
                    releasePlayer();
                    loadedId = null;
                    state(false);
                }
            } else {
                ensureLoaded();
                sync();
            }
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

    // ------------------------------------------------------------ lifecycle

    /** Starts showing the Canvas of whatever song is playing on [tv]. */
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

    /** The app went to the background (or came back): the picture stops streaming while it is away. */
    public static void setHostPaused(boolean paused) {
        hostPaused = paused;
        if (!paused) loadedId = null;
    }

    /** The full-screen video is showing: the Canvas gives it the network and steps aside. */
    public static void setVideoOpen(boolean open) {
        videoOpen = open;
        if (!open) loadedId = null;
    }

    /** A shift was measured or changed: pick it up now. */
    public static void offsetChanged() {
        H.post(new Runnable() {
            @Override public void run() {
                loadOffset();
                lastSeek = 0L;
                if (hub != null && prepared && !failed) seek(pictureAt(hub.position()) + 300L);
            }
        });
    }

    private static void loadOffset() {
        Song s = hub == null ? null : hub.current();
        String v = loadedId;
        Long o = app == null || s == null || v == null ? null : CanvasStore.offset(app, v, s);
        offsetKnown = o != null;
        offsetMs = o == null ? 0L : o.longValue();
    }

    /** Where the picture has to be when the song is at [songMs]. */
    private static long pictureAt(long songMs) { return songMs - offsetMs; }

    /** "Canvas is out of sync": measures the video against the song again and lines the picture up with the answer. */
    public static void resync(final Runnable measuring, final CanvasPrep.Callback done) {
        Song s = hub == null ? null : hub.current();
        final String v = loadedId;
        lastSeek = 0L;
        if (s == null || v == null || app == null) { done.onDone(null); return; }
        if (measuring != null) measuring.run();
        CanvasPrep.remeasure(s, v, done);
    }

    // ------------------------------------------------------------ loading

    private static void ensureLoaded() {
        Song s = hub == null ? null : hub.current();
        String want = app == null ? null : CanvasStore.activeId(app, s);
        if (want == null) {
            if (loadedId != null || prepared || mp != null) {
                releasePlayer();
                loadedId = null;
                failed = false;
                state(false);
            }
            return;
        }
        if (want.equals(loadedId)) return;
        loadedId = want;
        failed = false;
        releasePlayer();
        state(false);
        loadOffset();
        final int my = ++gen;
        final int ask = cap;
        final String wantId = want;
        // the listener's own video: no stream to look up
        if (wantId.startsWith("file:")) { prepare(null, my); return; }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                YtMusic.VideoPick pick = null;
                try {
                    pick = CanvasPrep.pickFor(wantId, ask);
                } catch (Throwable ignored) {
                }
                final YtMusic.VideoPick got = pick;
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
        try {
            m.setVolume(0f, 0f);
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("User-Agent", YtMusic.UA);
            if (pick != null) m.setDataSource(app, Uri.parse(pick.url), headers);
            else {
                m.setDataSource(loadedId.substring(5));
                m.setLooping(true);
            }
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
                    if (pick != null && pick.width > 0 && pick.height > 0 && p.getVideoWidth() <= 0) {
                        vw = pick.width;
                        vh = pick.height;
                    }
                    if (listener != null) listener.onSize(vw, vh);
                    try {
                        boolean own = pick == null;
                        if (!own) seek(Math.max(0L, pictureAt(hub.position())));
                        if (hub.isPlaying() && (own || pictureAt(hub.position()) >= 0L)) p.start();
                    } catch (Throwable ignored) {
                    }
                    state(true);
                }
            });
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    if (m != mp) return true;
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
            // your own video just loops while the song plays: there is nothing to line up
            if (loadedId != null && loadedId.startsWith("file:")) {
                if (want && !m.isPlaying()) m.start();
                else if (!want && m.isPlaying()) m.pause();
                return;
            }
            long audio = pictureAt(hub.position());
            long now = SystemClock.uptimeMillis();
            // the picture starts later than the song: it waits at its first frame
            if (audio < 0L) {
                if (m.isPlaying()) m.pause();
                if (m.getCurrentPosition() > 80 && now - lastSeek > 400L) { lastSeek = now; seek(0L); }
                return;
            }
            int dur = m.getDuration();
            // a video shorter than the song loops under it
            if (dur > 1000 && audio > dur) audio = audio % dur;
            long drift = audio - m.getCurrentPosition();
            if (want && !m.isPlaying()) m.start();
            else if (!want && m.isPlaying()) m.pause();

            if (Math.abs(drift) > SEEK_DRIFT_MS && now - lastSeek > SEEK_COOLDOWN_MS) {
                lastSeek = now;
                seek(audio + (want ? 300L : 0L));
            } else if (!want && Math.abs(drift) > 80L && now - lastSeek > 400L) {
                lastSeek = now;
                seek(audio);
            } else if (want && Build.VERSION.SDK_INT >= 23 && m.isPlaying()) {
                float next = Math.abs(drift) < IGNORE_DRIFT_MS ? 1f : (drift > 0 ? 1.04f : 0.96f);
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
