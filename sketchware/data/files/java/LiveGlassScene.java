package com.my.dial;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.util.WeakHashMap;

/**
 * The page behind the bars, handed to the glass as a live RenderNode instead of a software snapshot: the GPU
 * draws the very display lists on screen, so the glass moves in the same frame as the page.
 *
 * A node that reaches any glass pane would contain itself (the render thread dies), so subtrees that hold no
 * glass are taken whole and those that do are walked by hand, leaving the panes and their controls out. This is
 * checked again before every frame, so glass added later is left out too.
 */
public final class LiveGlassScene {
    private final View root;
    private final RenderNode node = new RenderNode("DialLiveScene");
    /** Each pane with the window position it was last drawn at. */
    private final WeakHashMap<View, Long> panes = new WeakHashMap<View, Long>();
    private static final WeakHashMap<LiveGlassScene, Boolean> SCENES = new WeakHashMap<LiveGlassScene, Boolean>();
    private final int[] loc = new int[2];
    private final WeakHashMap<View, Boolean> holdsGlass = new WeakHashMap<View, Boolean>();
    private int version = 1;
    private boolean ready;

    /** Only from Android 12, where the blur runs on a node. */
    public LiveGlassScene(View r) {
        root = r;
        SCENES.put(this, Boolean.TRUE);
        r.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                record();
                return true;
            }
        });
        r.getViewTreeObserver().addOnScrollChangedListener(new ViewTreeObserver.OnScrollChangedListener() {
            @Override public void onScrollChanged() {
                version++;
                wake();
            }
        });
    }

    void add(View pane) { panes.put(pane, Long.valueOf(Long.MIN_VALUE)); }

    private void wake() { for (View p : panes.keySet()) if (p != null) p.invalidate(); }

    /** The glass style or quality changed. */
    static void invalidateAll() {
        for (LiveGlassScene s : SCENES.keySet()) if (s != null) { s.version++; s.wake(); }
    }

    boolean ready() { return ready; }
    int version() { return version; }

    void draw(Canvas c) { c.drawRenderNode(node); }

    private void record() {
        int w = root.getWidth(), h = root.getHeight();
        if (w <= 0 || h <= 0 || !GlassStyle.blurs()) return;
        boolean wanted = false;
        // A pane that slid or animated without a scroll has to sample from its new place.
        for (java.util.Map.Entry<View, Long> e : panes.entrySet()) {
            View p = e.getKey();
            if (p == null || !p.isShown()) continue;
            wanted = true;
            p.getLocationInWindow(loc);
            long at = ((long) loc[0] << 32) | (loc[1] & 0xFFFFFFFFL);
            if (e.getValue().longValue() != at) { e.setValue(Long.valueOf(at)); p.invalidate(); }
        }
        if (!wanted) return;
        holdsGlass.clear();
        node.setPosition(0, 0, w, h);
        RecordingCanvas c = node.beginRecording(w, h);
        try {
            c.drawColor(0xFF000000);
            walk(c, root);
            if (!ready) { ready = true; wake(); }
        } catch (Throwable fail) {
            ready = false;
            GlassDebug.report(root, "live scene: recording failed", fail);
        } finally {
            node.endRecording();
        }
    }

    private static boolean isPane(View v) {
        return v instanceof LiquidGlassSurface || v instanceof GlassPillView || v instanceof GlassMenuBackdropView
                || v instanceof TopBlurBar || v instanceof GlassHolder;
    }

    private boolean holdsGlass(View v) {
        if (isPane(v)) return true;
        if (!(v instanceof ViewGroup)) return false;
        Boolean known = holdsGlass.get(v);
        if (known != null) return known;
        ViewGroup g = (ViewGroup) v;
        boolean found = false;
        for (int i = 0; i < g.getChildCount() && !found; i++) found = holdsGlass(g.getChildAt(i));
        holdsGlass.put(v, found);
        return found;
    }

    /** A small box with a pane of its own is a glass control (the nav bar, the mini player): none of it is page. */
    private boolean isControl(ViewGroup g) {
        if (g.getHeight() > root.getHeight() * 0.4f) return false;
        for (int i = 0; i < g.getChildCount(); i++) if (g.getChildAt(i) instanceof LiquidGlassSurface) return true;
        return false;
    }

    /** Draws [v] in its own coordinates (the canvas already stands at its top-left, its scroll not yet applied). */
    private void walk(Canvas c, View v) {
        Drawable bg = v.getBackground();
        if (bg != null) bg.draw(c);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) {
            View child = g.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0.01f || isPane(child)) continue;
            if (child instanceof ViewGroup && isControl((ViewGroup) child)) continue;
            int save = c.save();
            c.translate(child.getLeft() - g.getScrollX(), child.getTop() - g.getScrollY());
            c.concat(child.getMatrix());
            if (child.getAlpha() < 0.99f) {
                c.saveLayerAlpha(0, 0, child.getWidth(), child.getHeight(), Math.round(child.getAlpha() * 255f));
            }
            if (g.getClipChildren()) c.clipRect(0, 0, child.getWidth(), child.getHeight());
            if (holdsGlass(child)) {
                walk(c, child);
            } else {
                c.translate(-child.getScrollX(), -child.getScrollY());
                child.draw(c);
            }
            c.restoreToCount(save);
        }
    }
}
