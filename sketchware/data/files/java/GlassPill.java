package com.my.dial;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * The tab bar's selection pill, as Dial draws it: a flat pill under the tabs, and a glass lens over
 * them that lifts, travels on springs, squashes with acceleration and refracts the icons beneath it.
 * Also used for any other row of equal "tabs" (the library's Songs / Artists / Albums control).
 *
 * Usage:
 *   GlassPill pill = GlassPill.attach(navFrame, navGlass, navTabs, new View[]{...}, root, fillColor, listener);
 *   pill.select(index, animate);     // from your own tab logic
 *   pill.hide();                     // when no tab of this row is selected
 *
 * A finger can pick the pill up by pressing the selected tab and drag it across the others.
 */
public final class GlassPill implements GlassPillMotion.Host {
    public interface OnSelect { void onSelect(int index); }

    private static final float OVERLAY_EXTRA_DP = 28f;

    private final FrameLayout container;
    private final ViewGroup tabRow;
    private final View[] tabs;
    private final GlassPillMotion motion;
    private final GlassPillView flat, lens;
    private final float density;
    private final OnSelect listener;
    private final int touchSlop;
    private float growDp = 9f;
    private boolean placed, hidden;
    private float factor = 1f;

    private GlassPill(FrameLayout container, LiquidGlassSurface barGlass, ViewGroup tabRow, View[] tabs,
                      View sceneRoot, int fillColor, OnSelect listener) {
        this.container = container;
        this.tabRow = tabRow;
        this.tabs = tabs;
        this.listener = listener;
        density = container.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(container.getContext()).getScaledTouchSlop();
        motion = new GlassPillMotion(this, 0);
        motion.reduceMotion = AppSettings.reduceMotion(container.getContext());
        flat = new GlassPillView(container.getContext(), GlassPillView.FLAT);
        lens = new GlassPillView(container.getContext(), GlassPillView.LENS);
        flat.bind(motion, tabRow, barGlass, sceneRoot, fillColor);
        lens.bind(motion, tabRow, barGlass, sceneRoot, fillColor);

        int extra = Math.round(OVERLAY_EXTRA_DP * density);
        int at = container.indexOfChild(tabRow);
        container.addView(flat, Math.max(0, at), overlayParams(extra));
        container.addView(lens, overlayParams(extra));

        // The lifted lens stands past the bar: nothing above it may clip it.
        for (ViewParent p = container; p instanceof ViewGroup; p = p.getParent()) {
            ((ViewGroup) p).setClipChildren(false);
            ((ViewGroup) p).setClipToPadding(false);
        }

        View.OnLayoutChangeListener relayout = new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (!geometryReady()) return;
                if (!placed && !hidden) { placed = true; motion.snapTo(motion.getIndex()); }
                else if (!motion.isDragging()) updateRect();
            }
        };
        container.addOnLayoutChangeListener(relayout);
        tabRow.addOnLayoutChangeListener(relayout);
        lens.addOnLayoutChangeListener(relayout);

        for (int i = 0; i < tabs.length; i++) tabs[i].setOnTouchListener(touch);
        GlassDebug.report(container, "Fix4 running: pill attached to a row of " + tabs.length + " tabs (sdk " + android.os.Build.VERSION.SDK_INT + ")", null);
    }

    private static FrameLayout.LayoutParams overlayParams(int extra) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.setMargins(-extra, -extra, -extra, -extra);
        return lp;
    }

    /**
     * @param container the bar's frame: it holds the glass surface, the tab row and (now) the pill layers
     * @param barGlass  the bar's own LiquidGlassSurface, which the lens refracts
     * @param tabRow    the horizontal row whose direct children are the tabs
     * @param sceneRoot the view the page backdrop is recorded from (R.id.dial_root)
     */
    public static GlassPill attach(FrameLayout container, LiquidGlassSurface barGlass, ViewGroup tabRow, View[] tabs,
                                   View sceneRoot, int fillColor, OnSelect listener) {
        return new GlassPill(container, barGlass, tabRow, tabs, sceneRoot, fillColor, listener);
    }

    /** The lens of other controls differs a little (segmented control: 0.14 / 8 / 10, lifts 6dp). */
    public GlassPill lensStyle(float magnify, float heightDp, float amountDp, float growDp) {
        lens.setLensStyle(magnify, heightDp, amountDp);
        if (magnify < 0.19f) lens.setLensShadow(10f, 2f, 0.28f);   // the segmented control's lens
        this.growDp = growDp;
        return this;
    }

    /** Rounded-rectangle thumb with the original's bead look (the segmented control). */
    public GlassPill thumb(float cornerDp, boolean bead) {
        flat.setCornerDp(cornerDp); lens.setCornerDp(cornerDp);
        flat.setBead(bead); lens.setBead(bead);
        return this;
    }

    /** Called every frame the pill moves: its place in tab steps and how much glass is on (0 flat .. 1 lifted). */
    public interface OnFrame { void onFrame(float position, float material); }
    private OnFrame frameListener;
    public GlassPill onFrame(OnFrame l) { frameListener = l; return this; }

    public void setReduceMotion(boolean on) { motion.reduceMotion = on; }
    public int getIndex() { return motion.getIndex(); }
    /** True while a finger holds the pill (the bar must keep its shape and not fold meanwhile). */
    public boolean isDragging() { return motion.isDragging(); }

    /** Choose a tab. Animated if the pill is already showing. */
    public void select(int index, boolean animate) {
        if (index < 0) { hide(); return; }
        boolean wasHidden = hidden;
        hidden = false;
        fade(1f);
        if (!geometryReady()) { motion.snapTo(index); placed = false; return; }
        if (!animate || wasHidden || !placed) { placed = true; motion.snapTo(index); return; }
        motion.animateTo(index);
    }

    /** No tab of this row is selected: the pill fades out. */
    public void hide() {
        hidden = true;
        placed = false;
        fade(0f);
    }

    public void release() { motion.stop(); }

    private void fade(float to) {
        flat.animate().cancel(); lens.animate().cancel();
        flat.animate().alpha(to * factor).setDuration(160).start();
        lens.animate().alpha(to * factor).setDuration(160).start();
    }

    /** 1 = normal, 0 = invisible: the pill gives way to the tab's own circle when the bar folds inline. */
    public void setCollapse(float c) {
        factor = 1f - Math.max(0f, Math.min(1f, c));
        flat.animate().cancel(); lens.animate().cancel();
        float a = hidden ? 0f : factor;
        flat.setAlpha(a); lens.setAlpha(a);
    }

    // ------------------------------------------------------------ geometry

    private boolean geometryReady() {
        if (container.getWidth() <= 0 || tabRow.getWidth() <= 0 || lens.getWidth() <= 0) return false;
        for (int i = 0; i < tabs.length; i++) if (tabs[i].getWidth() <= 0 || tabs[i].getHeight() <= 0) return false;
        return tabs.length > 0;
    }

    private float centerX(int i) { return tabRow.getLeft() + tabs[i].getLeft() + tabs[i].getWidth() / 2f; }
    private float centerY(int i) { return tabRow.getTop() + tabs[i].getTop() + tabs[i].getHeight() / 2f; }

    @Override public void onPillFrame() {
        updateRect();
        if (frameListener != null) frameListener.onFrame(motion.position, motion.material);
    }

    private void updateRect() {
        if (!geometryReady()) return;
        int n = tabs.length;
        float step = 0f;
        if (n > 1) {
            for (int i = 1; i < n; i++) step += Math.abs(centerX(i) - centerX(i - 1));
            step /= (n - 1);
        }
        motion.stepDp = step / density;

        float cx, cy, rw, rh;
        if (n == 1) {
            cx = centerX(0); cy = centerY(0); rw = tabs[0].getWidth(); rh = tabs[0].getHeight();
        } else {
            float pos = motion.position;
            int i0 = Math.max(0, Math.min(n - 2, (int) Math.floor(pos)));
            float t = pos - i0;       // may leave 0..1 while the spring overshoots: extrapolate
            cx = lerp(centerX(i0), centerX(i0 + 1), t);
            cy = lerp(centerY(i0), centerY(i0 + 1), t);
            rw = lerp(tabs[i0].getWidth(), tabs[i0 + 1].getWidth(), Math.max(0f, Math.min(1f, t)));
            rh = lerp(tabs[i0].getHeight(), tabs[i0 + 1].getHeight(), Math.max(0f, Math.min(1f, t)));
        }
        float barH = container.getHeight();
        float liftedH = barH + growDp * density;
        float liftedW = liftedH * rw / rh;
        float w = Math.max(2f, motion.liveWidth(rw, liftedW));
        float h = Math.max(2f, motion.liveHeight(rh, liftedH));

        // Lens: free to stand past the bar.
        place(lens, cx, cy, w, h);

        // Flat: kept inside the bar so its clip can never cut it.
        float halfRoom = Math.max(0f, Math.min(cx, container.getWidth() - cx));
        place(flat, cx, cy, Math.min(w, halfRoom * 2f), Math.min(h, barH));
    }

    private void place(GlassPillView v, float cx, float cy, float w, float h) {
        float ox = cx - v.getLeft(), oy = cy - v.getTop();
        v.setPillRect(ox - w / 2f, oy - h / 2f, ox + w / 2f, oy + h / 2f);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    // ------------------------------------------------------------ touch

    private int indexOf(View v) {
        for (int i = 0; i < tabs.length; i++) if (tabs[i] == v) return i;
        return -1;
    }

    /** The finger's x (screen) as a position in tab steps. */
    private float positionForRawX(float rawX) {
        int[] loc = new int[2];
        container.getLocationOnScreen(loc);
        float x = rawX - loc[0];
        int n = tabs.length;
        if (n == 1) return 0f;
        float bestPos = motion.getIndex(), bestDist = Float.MAX_VALUE;
        for (int i = 0; i < n - 1; i++) {
            float a = centerX(i), b = centerX(i + 1);
            float span = b - a;
            if (Math.abs(span) < 1f) continue;        // folded tabs sit on top of each other: no NaN from 0/0
            float t = (x - a) / span;
            t = Math.max(0f, Math.min(1f, t));
            float px = a + span * t;
            float dist = Math.abs(x - px);
            if (dist < bestDist) { bestDist = dist; bestPos = i + t; }
        }
        return bestPos;
    }

    private final View.OnTouchListener touch = new View.OnTouchListener() {
        private boolean armed, dragging;
        private float downX;
        private int startIndex;
        private int lastIdx;

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startIndex = motion.getIndex();
                    lastIdx = startIndex;
                    armed = !hidden && factor > 0.98f && geometryReady() && indexOf(v) == startIndex;   // not while the bar is folded
                    dragging = false;
                    downX = e.getRawX();
                    if (armed) motion.startDrag();           // press-and-hold lifts the selected pill
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!armed) return false;
                    if (!dragging && Math.abs(e.getRawX() - downX) > touchSlop) {
                        dragging = true;
                        v.setPressed(false);
                        v.cancelLongPress();
                        ViewParent p = v.getParent();
                        if (p != null) p.requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging) {
                        float dragPos = positionForRawX(e.getRawX());
                        if (Float.isNaN(dragPos) || Float.isInfinite(dragPos)) return true;
                        motion.dragTo(dragPos);
                        int idx = Math.max(0, Math.min(tabs.length - 1, Math.round(dragPos)));
                        if (idx != lastIdx) { lastIdx = idx; Haptics.play(v, Haptics.Haptic.TICK); }
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!armed) return false;
                    armed = false;
                    if (dragging) {
                        dragging = false;
                        int next = Math.max(0, Math.min(tabs.length - 1, Math.round(motion.getDragTarget())));
                        motion.release(next);
                        if (next != startIndex) Haptics.play(v, Haptics.Haptic.SELECT);
                        if (next != startIndex && listener != null) listener.onSelect(next);
                        return true;                         // swallow the click: this was a drag
                    }
                    motion.release(startIndex);              // a plain press: let it down again; the click goes on
                    return false;
                default:
                    return false;
            }
        }
    };
}
