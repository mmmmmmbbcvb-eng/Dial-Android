package com.my.dial;

import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.RenderNode;
import android.os.Build;
import android.view.View;
import android.view.ViewTreeObserver;
import java.util.WeakHashMap;

/** Records the page container once per pre-draw; glass panes sample this shared scene. */
public final class GlassBackdropRegistry {
    private static final WeakHashMap<View, GlassBackdropRegistry> INSTANCES = new WeakHashMap<View, GlassBackdropRegistry>();
    private final View root;
    /**
     * The page scene is snapshotted into a small software bitmap, not recorded as a RenderNode. View
     * display lists are shared, so a RenderNode scene would contain the glass views' own lists, which
     * contain the scene: a cycle. A bitmap is a copy, so glass can sample it freely.
     */
    public static final float SCENE_SCALE = .18f;  // the glass blurs this away; fewer pixels to draw on the CPU
    private static final long MIN_GAP_MS = 16L;       // scene refresh at most once a frame ...
    private static final long MAX_GAP_MS = 66L;     // ... and slower when a refresh is expensive, so glass never eats the frame
    private long gap = MIN_GAP_MS;
    private int signature = 0;                      // a cheap fingerprint of the last scene: panes are only woken when it moved
    private boolean trailingPosted;
    private final Runnable trailing = new Runnable() {
        @Override public void run() { trailingPosted = false; record(true); }
    };
    private int version;                            // bumped on every refresh; panes skip re-recording when it hasn't moved
    private long lastRecord;
    private Bitmap scene;
    private Canvas sceneCanvas;
    private final Paint scenePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private boolean recording;
    private boolean valid;
    private final java.util.WeakHashMap<View, Boolean> active = new java.util.WeakHashMap<View, Boolean>();
    private final ViewTreeObserver.OnPreDrawListener listener = new ViewTreeObserver.OnPreDrawListener() {
        @Override public boolean onPreDraw() { if (!frozen || !valid) record(); return true; }
    };
    /** True while pages slide: the glass keeps its last picture instead of recording one per frame. */
    static boolean frozen;

    /** The slide is over: every scene is recorded again now, not at whatever next happens to redraw it. */
    static void thaw() {
        if (!frozen) return;
        frozen = false;
        invalidateAll();
    }

    private GlassBackdropRegistry(View root) {
        this.root = root;
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().addOnPreDrawListener(listener);
            }
            @Override public void onViewDetachedFromWindow(View v) {
                if (root.getViewTreeObserver().isAlive()) root.getViewTreeObserver().removeOnPreDrawListener(listener);
                valid = false;
                root.removeCallbacks(trailing); trailingPosted = false;
                synchronized (INSTANCES) { INSTANCES.remove(root); }
            }
        });
        if (root.isAttachedToWindow() && root.getViewTreeObserver().isAlive())
            root.getViewTreeObserver().addOnPreDrawListener(listener);
    }
    public static GlassBackdropRegistry obtain(View root) {
        if (root == null || Build.VERSION.SDK_INT < 29) return null;
        synchronized (INSTANCES) {
            GlassBackdropRegistry r = INSTANCES.get(root);
            if (r == null) { r = new GlassBackdropRegistry(root); INSTANCES.put(root, r); }
            return r;
        }
    }
    /** The style or the quality changed: every pane of every scene draws again, with a fresh recording. */
    public static void invalidateAll() {
        java.util.ArrayList<GlassBackdropRegistry> all;
        synchronized (INSTANCES) { all = new java.util.ArrayList<GlassBackdropRegistry>(INSTANCES.values()); }
        for (int i = 0; i < all.size(); i++) all.get(i).refreshNow();
        if (Build.VERSION.SDK_INT >= 31) LiveGlassScene.invalidateAll();
    }

    private void refreshNow() {
        version++;
        root.post(new Runnable() {
            @Override public void run() {
                record(true);
                synchronized (GlassBackdropRegistry.this) {
                    for (View v : active.keySet()) if (v != null) v.invalidate();
                }
            }
        });
    }

    public boolean hasScene() { return valid && scene != null; }
    public int getVersion() { return version; }
    /** Draws the scene so that the root's top-left lands at (tx, ty) in [c]'s current units, at full size. */
    public void drawScene(Canvas c, float tx, float ty) {
        if (!hasScene()) return;
        c.save();
        c.translate(tx, ty);
        c.scale(1f / SCENE_SCALE, 1f / SCENE_SCALE);
        c.drawBitmap(scene, 0f, 0f, scenePaint);
        c.restore();
    }
    public View getRootView() { return root; }
    public synchronized void setSurfaceActive(View v, boolean on) {
        if (on) active.put(v, Boolean.TRUE); else active.remove(v);
    }
    private synchronized boolean hasVisibleSurface() {
        for (View v : active.keySet()) if (v != null && v.isShown()) return true;
        return false;
    }
    public void addExtra(View v) { }
    private boolean isInsideRoot(View v) {
        android.view.ViewParent p = v.getParent();
        while (p instanceof View) {
            if (p == root) return true;
            p = p.getParent();
        }
        return v == root;
    }
    private void record() { record(false); }

    /**
     * Refreshes the page scene. A refresh skipped because the last one was too recent is not dropped: it is
     * posted to run once the gap is over, so the scene always ends on the final frame of a scroll instead of
     * on whichever intermediate frame happened to get through (that was the glass keeping an old scroll).
     */
    private void record(boolean force) {
        if (recording) return;
        // The Solid style samples nothing (the original stops recording its backdrop layer too).
        if (!GlassStyle.blurs()) return;
        if (!hasVisibleSurface()) { GlassDebug.recSkipNoSurface++; return; }
        if (!root.isShown()) { GlassDebug.recSkipHidden++; return; }
        if (root.getWidth() <= 0 || root.getHeight() <= 0) { GlassDebug.recSkipSize++; return; }
        long now = android.os.SystemClock.uptimeMillis();
        if (!force && valid && now - lastRecord < gap) {
            if (!trailingPosted) { trailingPosted = true; root.postDelayed(trailing, Math.max(1L, gap - (now - lastRecord))); }
            return;
        }
        lastRecord = now;
        recording = true;
        try {
            int bw = Math.max(2, Math.round(root.getWidth() * SCENE_SCALE)), bh = Math.max(2, Math.round(root.getHeight() * SCENE_SCALE));
            if (scene == null || scene.getWidth() != bw || scene.getHeight() != bh) {
                scene = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                sceneCanvas = new Canvas(scene);
                signature = 0;
            }
            scene.eraseColor(0xFF000000);
            sceneCanvas.save();
            sceneCanvas.scale(SCENE_SCALE, SCENE_SCALE);
            LiquidGlassSurface.setRecordingScene(true);
            try { root.draw(sceneCanvas); }
            finally { LiquidGlassSurface.setRecordingScene(false); sceneCanvas.restore(); }
            boolean first = !valid;
            valid = true;
            // Pace the refresh to what it costs, so the snapshot takes about a quarter of the time at most.
            long took = android.os.SystemClock.uptimeMillis() - now;
            gap = Math.max(MIN_GAP_MS, Math.min(MAX_GAP_MS, took * 4));
            GlassDebug.recOk++;
            int sig = fingerprint();
            if (first || sig != signature) {
                signature = sig;
                version++;
                // Wake every pane. Panes inside the page used to be left as they were, which is why the glass
                // could sit on an old scroll position until something unrelated redrew it.
                synchronized (this) {
                    for (View v : active.keySet()) if (v != null) v.invalidate();
                }
            }
        } catch (Throwable fail) {
            GlassDebug.recErr++;
            GlassDebug.report(root, "registry: recording the page scene failed", fail);
            LiquidGlassSurface.setRecordingScene(false);
        } finally { recording = false; }
    }

    /** 32 x 64 pixels of the scene, folded into one int. Cheap, and enough to tell "the page moved". */
    private int fingerprint() {
        int bw = scene.getWidth(), bh = scene.getHeight();
        int h = 17;
        for (int j = 0; j < 64; j++) {
            int y = Math.min(bh - 1, (int) ((j + .5f) * bh / 64f));
            for (int i = 0; i < 32; i++) {
                int x = Math.min(bw - 1, (int) ((i + .5f) * bw / 32f));
                h = h * 31 + scene.getPixel(x, y);
            }
        }
        return h;
    }
}
