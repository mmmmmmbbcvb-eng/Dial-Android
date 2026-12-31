package com.my.dial;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Silent looping artist motion. HLS is downloaded and remuxed by HlsClip into a local MP4;
 * Android's native MediaPlayer plays that MP4, so this view has no Media3/ExoPlayer dependency.
 */
public class ArtistMotionView extends TextureView implements TextureView.SurfaceTextureListener {
    private MediaPlayer player;
    private Surface surface;
    private String url;
    private String pendingUri;
    private boolean onScreen = true;
    private boolean windowShown = true;
    private boolean released;
    private boolean prepared;
    private int vw, vh;
    private int generation;
    private static final ExecutorService FETCH = Executors.newFixedThreadPool(4);

    public ArtistMotionView(Context c) {
        super(c);
        setOpaque(false);
        setAlpha(0.01f);
        setSurfaceTextureListener(this);
    }

    /** Told once the loop is really on screen, with a small copy of one of its frames. */
    public interface OnFrame { void onFrame(android.graphics.Bitmap frame); }
    private OnFrame onFrame;
    public void setOnFrame(OnFrame f) { onFrame = f; }

    /** A clip may fade in from black, so a nearly black frame is asked for again a few times. */
    private void sample(final MediaPlayer p, final int tries) {
        postDelayed(new Runnable() {
            @Override public void run() {
                if (released || player != p || onFrame == null) return;
                android.graphics.Bitmap b = null;
                if (isAvailable() && getWidth() > 0 && getHeight() > 0)
                    b = getBitmap(96, Math.max(2, Math.round(96f * getHeight() / getWidth())));
                if (b != null && (tries <= 0 || !dark(b))) { onFrame.onFrame(b); return; }
                if (tries > 0) sample(p, tries - 1);
            }
        }, 700L);
    }

    private static boolean dark(android.graphics.Bitmap b) {
        long sum = 0, n = 0;
        for (int y = 0; y < b.getHeight(); y += 4) {
            for (int x = 0; x < b.getWidth(); x += 4) {
                int c = b.getPixel(x, y);
                sum += ((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10;
                n++;
            }
        }
        return n == 0 || sum / n < 16;
    }

    /** The hero on a page is square and about a screen wide; only the lock screen fills the whole display. */
    private int maxHeight = 768;
    public void setFullQuality() { maxHeight = 1080; }

    public void start(String hls, String other) {
        if (hls == null || released || hls.equals(url)) return;
        url = hls;
        final int gen = ++generation;
        final String first = hls, second = other != null && !other.equals(hls) ? other : null;
        final File dir = new File(getContext().getApplicationContext().getCacheDir(), "motion");
        FETCH.execute(new Runnable() {
            @Override public void run() {
                File f = null;
                try { f = HlsClip.fetch(dir, first, maxHeight); }
                catch (Throwable e) { MotionLog.add("  clip download failed: " + e); }
                if (f == null && second != null) {
                    try { f = HlsClip.fetch(dir, second, maxHeight); }
                    catch (Throwable e) { MotionLog.add("  second clip failed: " + e); }
                }
                MotionLog.add(f != null ? "  clip ready: " + f.length() / 1024 + " KB" : "  no local clip");
                final String play = f == null ? null : Uri.fromFile(f).toString();
                post(new Runnable() {
                    @Override public void run() {
                        if (released || gen != generation) return;
                        if (play == null) {
                            MotionLog.add("  player setup skipped: no local MP4");
                            return;
                        }
                        pendingUri = play;
                        startIfReady();
                    }
                });
            }
        });
    }

    public void start(String hls) { start(hls, null); }

    private void startIfReady() {
        if (released || pendingUri == null || surface == null || !isAvailable()) return;
        final String uri = pendingUri;
        pendingUri = null;
        releasePlayer();
        try {
            final MediaPlayer p = new MediaPlayer();
            player = p;
            prepared = false;
            p.setSurface(surface);
            p.setVolume(0f, 0f);
            p.setLooping(true);
            p.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override public void onVideoSizeChanged(MediaPlayer mp, int width, int height) {
                    if (width > 0 && height > 0) {
                        vw = width;
                        vh = height;
                        cover();
                    }
                }
            });
            p.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer mp) {
                    if (player != p || released) return;
                    prepared = true;
                    MotionLog.add("  player state: READY");
                    if (onScreen && windowShown) {
                        try { p.start(); }
                        catch (Throwable e) { MotionLog.add("  player start failed: " + e); }
                    }
                }
            });
            p.setOnInfoListener(new MediaPlayer.OnInfoListener() {
                @Override public boolean onInfo(MediaPlayer mp, int what, int extra) {
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        MotionLog.add("  first frame shown");
                        animate().alpha(1f).setDuration(600L).start();
                        sample(p, 5);
                    }
                    return true;
                }
            });
            p.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    MotionLog.add("  player error: MediaPlayer what=" + what + " extra=" + extra);
                    animate().alpha(0f).setDuration(200L).start();
                    if (player == p) player = null;
                    try { p.reset(); p.release(); } catch (Throwable ignored) { }
                    return true;
                }
            });
            p.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override public void onCompletion(MediaPlayer mp) {
                    try { if (player == p) p.start(); } catch (Throwable ignored) { }
                }
            });
            MotionLog.add("  native player prepare: " + uri.substring(0, Math.min(uri.length(), 90)));
            p.setDataSource(getContext().getApplicationContext(), Uri.parse(uri));
            p.prepareAsync();
        } catch (Throwable t) {
            MotionLog.add("  player setup failed: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            releasePlayer();
        }
    }

    private void releasePlayer() {
        prepared = false;
        if (player != null) {
            try { player.setOnPreparedListener(null); player.setOnErrorListener(null); player.reset(); player.release(); }
            catch (Throwable ignored) { }
            player = null;
        }
    }

    public void setOnScreen(boolean on) {
        if (on == onScreen) return;
        onScreen = on;
        sync();
    }

    public void release() {
        released = true;
        generation++;
        pendingUri = null;
        releasePlayer();
        if (surface != null) {
            try { surface.release(); } catch (Throwable ignored) { }
            surface = null;
        }
    }

    private void sync() {
        try {
            if (player != null && prepared) {
                if (onScreen && windowShown) {
                    if (!player.isPlaying()) player.start();
                } else if (player.isPlaying()) player.pause();
            }
        } catch (Throwable ignored) { }
    }

    private void cover() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || vw <= 0 || vh <= 0) return;
        float have = vw / (float) vh;
        float sx = 1f, sy = 1f;
        if (have > w / (float) h) sx = (h * have) / w;
        else sy = (w / have) / h;
        Matrix m = new Matrix();
        m.setScale(sx, sy, w / 2f, h / 2f);
        setTransform(m);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        cover();
    }

    private final android.graphics.Rect seen = new android.graphics.Rect();
    private final android.view.ViewTreeObserver.OnScrollChangedListener scrollWatch =
        new android.view.ViewTreeObserver.OnScrollChangedListener() {
            @Override public void onScrollChanged() {
                boolean visible = getGlobalVisibleRect(seen) &&
                    seen.height() > getResources().getDisplayMetrics().density * 40f;
                setOnScreen(visible);
            }
        };

    /**
     * The glass records the page on a software canvas, where a TextureView draws nothing: the panes saw the still
     * photo under the video (other colours, and never moving). This twin, laid right over the video, draws the
     * current frame into that recording only, and nothing on screen.
     */
    private static final class GlassTwin extends View {
        private final ArtistMotionView video;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.RectF into = new android.graphics.RectF();
        private android.graphics.Bitmap frame;
        private long taken;

        GlassTwin(ArtistMotionView v) {
            super(v.getContext());
            video = v;
        }

        @Override protected void onDraw(android.graphics.Canvas canvas) {
            if (!LiquidGlassSurface.isRecordingScene()) return;
            int w = video.getWidth(), h = video.getHeight();
            if (video.released || !video.prepared || w <= 0 || h <= 0 || !video.isAvailable()) return;
            long now = android.os.SystemClock.uptimeMillis();
            int bh = Math.max(2, Math.round(96f * h / w));
            try {
                if (frame == null || frame.getHeight() != bh) {
                    frame = android.graphics.Bitmap.createBitmap(96, bh, android.graphics.Bitmap.Config.ARGB_8888);
                    taken = 0L;
                }
                if (now - taken >= 66L) {
                    video.getBitmap(frame);
                    taken = now;
                }
            } catch (Throwable failed) { return; }
            paint.setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, video.getAlpha()))));
            float x = video.getLeft() + video.getTranslationX() - getLeft();
            float y = video.getTop() + video.getTranslationY() - getTop();
            into.set(x, y, x + w, y + h);
            canvas.drawBitmap(frame, null, into, paint);
        }
    }

    private GlassTwin twin;

    private void addTwin() {
        if (twin != null || released || !(getParent() instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout parent = (android.widget.FrameLayout) getParent();
        android.view.ViewGroup.LayoutParams own = getLayoutParams();
        android.widget.FrameLayout.LayoutParams p = new android.widget.FrameLayout.LayoutParams(own.width, own.height);
        if (own instanceof android.widget.FrameLayout.LayoutParams) p.gravity = ((android.widget.FrameLayout.LayoutParams) own).gravity;
        twin = new GlassTwin(this);
        parent.addView(twin, parent.indexOfChild(this) + 1, p);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        post(new Runnable() { @Override public void run() { addTwin(); } });
        getViewTreeObserver().addOnScrollChangedListener(scrollWatch);
    }

    @Override protected void onWindowVisibilityChanged(int v) {
        super.onWindowVisibilityChanged(v);
        windowShown = v == VISIBLE;
        sync();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        try { getViewTreeObserver().removeOnScrollChangedListener(scrollWatch); } catch (Throwable ignored) { }
        release();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        if (surface != null) try { surface.release(); } catch (Throwable ignored) { }
        surface = new Surface(st);
        startIfReady();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        cover();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        releasePlayer();
        if (surface != null) {
            try { surface.release(); } catch (Throwable ignored) { }
            surface = null;
        }
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
}
