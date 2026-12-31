package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/**
 * The page's top bar as frosted glass instead of a flat black rectangle.
 *
 * It samples the same page scene the other glass panes use (GlassBackdropRegistry), blurs it on the GPU,
 * tints it a little and fades it out along its bottom edge, so the page content scrolls up underneath it and
 * shows through as a soft fog. The bar draws nothing while the scene itself is being recorded (like the glass
 * panes do), so it never samples itself.
 *
 * Use {@link #bind} to let a page's scrolling content run underneath the bar.
 * Below API 31 (no RenderEffect) the bar falls back to a dark fade.
 */
public class TopBlurBar extends LinearLayout {
    private static final float SAMPLE_SCALE = .33f;   // the sampled strip is small; the blur hides the loss
    private static final float BLUR_DP = 24f;         // UPSTREAM_BLUR_MAX
        private static final float FADE_DP = 30f;         // how far the bar melts into the page along its bottom edge
    private static final float FOOT_START = 0.6f;     // UPSTREAM_FOOT_FADE_START
    private static final int FOOT_STOPS = 8;          // UPSTREAM_FOOT_FADE_STOPS

    private GlassBackdropRegistry registry;
    private LiveGlassScene live;   // the page as a live node; null means the recorded snapshot
    private RenderNode node;
    private final int[] rootLoc = new int[2], me = new int[2];
    private int recVersion = -1, recSw, recSh, recDx, recDy;
    private int effSw, effSh;
    private boolean effBuilt;
    private final Paint maskPaint = new Paint();
    private int shaderH = -1;
    private final ColorMatrix satMatrix = new ColorMatrix();

    public TopBlurBar(Context c) { super(c); init(); }
    public TopBlurBar(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        setWillNotDraw(false);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        if (Build.VERSION.SDK_INT >= 29) node = new RenderNode("DialTopBlur");
    }

    private float dp(float x) { return x * getResources().getDisplayMetrics().density; }

    public void setBackdropRoot(View root) {
        if (registry != null) registry.setSurfaceActive(this, false);
        registry = GlassBackdropRegistry.obtain(root);
        if (isAttachedToWindow() && registry != null) registry.setSurfaceActive(this, true);
        invalidate();
    }

    /** Samples the live page: no software snapshot of it is taken for this bar. */
    public void setLiveScene(LiveGlassScene scene) {
        live = scene;
        scene.add(this);
        if (registry != null) registry.setSurfaceActive(this, false);
        recVersion = -1;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (registry == null) {
            View top = getRootView();
            View r = top == null ? null : top.findViewById(R.id.dial_root);
            if (r != null) registry = GlassBackdropRegistry.obtain(r);
        }
        if (registry != null && live == null) registry.setSurfaceActive(this, true);
    }

    @Override protected void onDetachedFromWindow() {
        if (registry != null) registry.setSurfaceActive(this, false);
        effBuilt = false;
        recVersion = -1;
        super.onDetachedFromWindow();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        // The page scene is being recorded: stay out of it (the content under the bar must be what gets sampled).
        if (LiquidGlassSurface.isRecordingScene()) return;
        drawFrost(canvas);
        super.dispatchDraw(canvas);
    }

    private void drawFrost(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (shaderH != h) {
            // The blur's own mask is the progressive gradient (1 at the top, eased out to 0 at the foot: EaseInOut), times
            // the strip's foot fade (whole to 60% of its height, then eased out): TopFadeBlur.kt, as one DST_IN mask.
            final int n = 24;
            int[] cols = new int[n + 1];
            float[] pos = new float[n + 1];
            android.view.animation.PathInterpolator ease = new android.view.animation.PathInterpolator(0.42f, 0f, 0.58f, 1f);
            for (int i = 0; i <= n; i++) {
                float y = i / (float) n;
                float prog = 1f - ease.getInterpolation(y);
                float foot = 1f;
                if (y > FOOT_START) {
                    float t = (y - FOOT_START) / (1f - FOOT_START);
                    t = Math.round(t * FOOT_STOPS) / (float) FOOT_STOPS;   // the original's 8 stops
                    foot = 1f - ease.getInterpolation(t);
                }
                cols[i] = ((int) (255f * prog * foot + .5f) << 24);
                pos[i] = y;
            }
            maskPaint.setShader(new LinearGradient(0f, 0f, 0f, h, cols, pos, Shader.TileMode.CLAMP));
            shaderH = h;
        }
        boolean blurred = false;
        if (Build.VERSION.SDK_INT >= 31 && node != null && registry != null && GlassStyle.blurs() && (live != null ? live.ready() : registry.hasScene())
                && canvas.isHardwareAccelerated()) {
            try {
                blurred = drawBlur(canvas, w, h);
            } catch (Throwable fail) {
                blurred = false;
                try { node.endRecording(); } catch (Throwable ignored) { }
            }
        }
        if (!blurred) {
            // fallback: a plain dark fade, still no hard black rectangle
            int layer = canvas.saveLayer(0f, 0f, w, h, null);
            canvas.drawColor(0xE6000000);
            canvas.drawRect(0f, 0f, w, h, maskPaint);
            canvas.restoreToCount(layer);
        }
    }

    private boolean drawBlur(Canvas canvas, int w, int h) {
        registry.getRootView().getLocationInWindow(rootLoc);
        getLocationInWindow(me);
        int dx = me[0] - rootLoc[0];
        int dy = me[1] - rootLoc[1];
        int sw = Math.max(2, (int) (w * SAMPLE_SCALE));
        int sh = Math.max(2, (int) (h * SAMPLE_SCALE));
        int ver = live != null ? live.version() : registry.getVersion();
        if (ver != recVersion || sw != recSw || sh != recSh || dx != recDx || dy != recDy) {
            node.setPosition(0, 0, sw, sh);
            Canvas c = node.beginRecording(sw, sh);
            c.save();
            c.scale(sw / (float) w, sh / (float) h);
            c.translate(-dx, -dy);
            if (live != null) live.draw(c); else registry.drawScene(c, 0f, 0f);
            c.restore();
            node.endRecording();
            recVersion = ver; recSw = sw; recSh = sh; recDx = dx; recDy = dy;
        }
        if (!effBuilt || sw != effSw || sh != effSh) {
            float sigma = dp(BLUR_DP) * SAMPLE_SCALE;
            node.setRenderEffect(sigma > 0f ? RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP) : null);
            effSw = sw; effSh = sh; effBuilt = true;
        }
        int layer = canvas.saveLayer(0f, 0f, w, h, null);
        canvas.save();
        canvas.scale(w / (float) sw, h / (float) sh);
        canvas.drawRenderNode(node);
        canvas.restore();
        canvas.drawRect(0f, 0f, w, h, maskPaint);   // DST_IN: melts the blur out along the bottom edge
        canvas.restoreToCount(layer);
        return true;
    }

    /** True when [v] is [ancestor] or sits somewhere below it. */
    private static boolean inside(View v, View ancestor) {
        View p = v;
        while (p != null) {
            if (p == ancestor) return true;
            android.view.ViewParent par = p.getParent();
            p = par instanceof View ? (View) par : null;
        }
        return false;
    }

    /**
     * Lets a page's content run underneath [bar]. [slot] is the view right below the bar in the page's
     * vertical LinearLayout: it is pulled up by the bar's height. Each of [pads] gets the bar's height
     * added to its top padding (and stops clipping to it), so the first row still starts below the bar
     * but scrolls up under it. The bar is lifted above the content so it draws on top of it.
     */
    public static void bind(final TopBlurBar bar, final View slot, final View... pads) {
        if (bar == null || slot == null) return;
        final int n = pads == null ? 0 : pads.length;
        final int[] basePad = new int[n];
        for (int i = 0; i < n; i++) basePad[i] = pads[i] == null ? 0 : pads[i].getPaddingTop();
        final int baseMargin = slot.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                ? ((ViewGroup.MarginLayoutParams) slot.getLayoutParams()).topMargin : 0;
        // Loading spinners, messages and skeletons that sit loose in the slot belong below the bar too.
        final java.util.ArrayList<View> loose = new java.util.ArrayList<View>();
        final java.util.ArrayList<Integer> looseBase = new java.util.ArrayList<Integer>();
        boolean slotIsPad = false;   // a ScrollView is a FrameLayout too: its own content is already padded
        for (int k = 0; k < n; k++) if (pads[k] == slot) slotIsPad = true;
        if (slot instanceof FrameLayout && !slotIsPad) {
            ViewGroup g = (ViewGroup) slot;
            for (int i = 0; i < g.getChildCount(); i++) {
                View c = g.getChildAt(i);
                boolean holdsPad = false;
                for (int k = 0; k < n && !holdsPad; k++) holdsPad = pads[k] != null && inside(pads[k], c);
                if (!holdsPad && c.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    loose.add(c);
                    looseBase.add(((ViewGroup.MarginLayoutParams) c.getLayoutParams()).topMargin);
                }
            }
        }
        final int[] applied = { -1 };
        bar.setTranslationZ(bar.dp(2f));
        bar.setOutlineProvider(null);   // no outline, so lifting it casts no shadow
        bar.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                int h = b - t;
                if (h <= 0 || h == applied[0]) return;
                applied[0] = h;
                // Pull the content up under the bar with a negative BOTTOM margin on the bar. The slot is a
                // weighted 0dp child, and LinearLayout ignores a negative margin on those (it never lowers the
                // used length), so a negative top margin on the slot left it h short: a black strip at the page
                // bottom, behind the nav. On the bar the margin counts, and the slot gets the full height.
                ViewGroup.LayoutParams blp = bar.getLayoutParams();
                if (blp instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) blp).bottomMargin = -h;
                    bar.setLayoutParams(blp);
                }
                ViewGroup.LayoutParams lp = slot.getLayoutParams();
                if (lp instanceof ViewGroup.MarginLayoutParams && ((ViewGroup.MarginLayoutParams) lp).topMargin != baseMargin) {
                    ((ViewGroup.MarginLayoutParams) lp).topMargin = baseMargin;
                    slot.setLayoutParams(lp);
                }
                for (int i = 0; i < loose.size(); i++) {
                    View c = loose.get(i);
                    ViewGroup.MarginLayoutParams cl = (ViewGroup.MarginLayoutParams) c.getLayoutParams();
                    cl.topMargin = looseBase.get(i).intValue() + h;
                    c.setLayoutParams(cl);
                }
                for (int i = 0; i < n; i++) {
                    View p = pads[i];
                    if (p == null) continue;
                    p.setPadding(p.getPaddingLeft(), basePad[i] + h, p.getPaddingRight(), p.getPaddingBottom());
                    if (p instanceof ViewGroup) ((ViewGroup) p).setClipToPadding(false);
                }
            }
        });
    }
}
