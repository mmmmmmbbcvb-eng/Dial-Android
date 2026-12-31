package com.my.dial;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.os.Build;
import android.view.View;

/**
 * One of the two layers of the selection pill (see GlassPill).
 *
 * FLAT is the plain pill: a fill, drawn under the tab row.
 *
 * LENS is the lifted pill: a glass lens drawn over the tab row. It refracts, bottom to top, the page,
 * the bar's own glass, the selection fill and the tab row, all magnified about the pill's centre, with
 * chromatic-aberration lens refraction at its rim, a lit edge and a contact shadow. The fill fades as the
 * material comes on; the rim, shadow and refraction are shed as the pill lands, until it draws exactly
 * what the flat pill draws.
 */
public class GlassPillView extends View {
    public static final int FLAT = 0;
    public static final int LENS = 1;

    private float lensMagnify = 0.2f;
    private float lensHeightDp = 12f;
    private float shadowRadiusDp = 12f, shadowOffsetDp = 2f, shadowAlpha = 0.3f;
    private float lensAmountDp = 14f;
    /** 0 = a capsule (the tab bar); above 0 = a rounded rectangle of this radius (the segmented control). */
    private float cornerDp = 0f;
    /** A bead of milky glass at rest: sheen, light rim and a hairline of shadow (the segmented control's thumb). */
    private boolean bead = false;

    private final int mode;
    private final RectF rect = new RectF();
    private final Path path = new Path();
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassShaders.Rim rim = new GlassShaders.Rim();
    private final int[] me = new int[2], other = new int[2];
    private final float density;

    private GlassPillMotion motion;
    private View tabRow, sceneRoot;
    private LiquidGlassSurface barGlass;
    private GlassBackdropRegistry registry;
    private int fillColor = GlassFill.INDICATOR_DARK;
    private RenderNode node;
    private RuntimeShader lens;
    private boolean lensFull;

    public GlassPillView(Context c, int mode) {
        super(c);
        this.mode = mode;
        density = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        shadowPaint.setColor(Color.BLACK);
        shadowPaint.setMaskFilter(new BlurMaskFilter(12f * density, BlurMaskFilter.Blur.NORMAL));
        if (mode == LENS && Build.VERSION.SDK_INT >= 29) node = new RenderNode("DialGlassPill");
    }

    void bind(GlassPillMotion m, View tabRow, LiquidGlassSurface barGlass, View sceneRoot, int fillColor) {
        this.motion = m;
        this.tabRow = tabRow;
        this.barGlass = barGlass;
        this.sceneRoot = sceneRoot;
        this.fillColor = fillColor;
        if (sceneRoot != null) registry = GlassBackdropRegistry.obtain(sceneRoot);
        if (registry != null && mode == LENS) registry.addExtra(this);
    }

    /** The tab bar's lens is 0.2 / 12 / 14; the segmented control's is 0.14 / 8 / 10. */
    public void setLensStyle(float magnify, float heightDp, float amountDp) {
        lensMagnify = magnify; lensHeightDp = heightDp; lensAmountDp = amountDp;
    }

    /** The lifted lens's shadow: the tab bar's is 12dp / 2dp / 30%, the segmented control's 10dp / 2dp / 28%. */
    public void setLensShadow(float radiusDp, float offsetDp, float alpha) {
        shadowRadiusDp = radiusDp; shadowOffsetDp = offsetDp; shadowAlpha = alpha;
        shadowPaint.setMaskFilter(new BlurMaskFilter(radiusDp * density, BlurMaskFilter.Blur.NORMAL));
    }

    /** Rounded-rectangle thumb instead of a capsule: [dp] is its corner radius (clamped to half its height). */
    public void setCornerDp(float dp) { cornerDp = dp; invalidate(); }

    /** The resting thumb is drawn as the original's: milky fill, top sheen, light rim, faint shadow. */
    public void setBead(boolean on) { bead = on; invalidate(); }

    private float radiusFor(float w, float h) {
        float half = Math.min(w, h) / 2f;
        return cornerDp > 0f ? Math.min(cornerDp * density, half) : half;
    }

    /** The pill's rectangle in this view's coordinates. */
    void setPillRect(float l, float t, float r, float b) {
        rect.set(l, t, r, b);
        invalidate();
    }

    /** The rim and its shadow are gone by the time the hand-off is 55% through. */
    private static float rimOf(float presence) {
        return Math.max(0f, Math.min(1f, (presence - 0.45f) / 0.55f));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode == LENS) GlassDebug.lensCalls++;
        if (motion == null || rect.width() < 2f || rect.height() < 2f) { if (mode == LENS) GlassDebug.lensSkipRect++; return; }
        if (tabRow != null && !tabRow.isShown()) { if (mode == LENS) GlassDebug.lensSkipHidden++; return; }      // the row is hidden (a drilled-in library page)
        if (mode == FLAT) {
            float r = radiusFor(rect.width(), rect.height());
            if (bead) { drawBead(canvas, r); return; }
            fillPaint.setColor(fillColor);
            canvas.drawRoundRect(rect, r, r, fillPaint);
            return;
        }
        if (motion.isFlat) { GlassDebug.lensSkipFlat++; return; }
        if (GlassStyle.effective() != GlassStyle.GLASS) return;   // the lens is liquid glass: Frost and Solid keep the flat pill
        if (LiquidGlassSurface.isRecordingScene()) { GlassDebug.lensSkipRec++; return; }
        float material = motion.material, presence = motion.glassPresence;
        float rimStrength = material * rimOf(presence);
        float w = rect.width(), h = rect.height();
        float radius = radiusFor(w, h);
        path.reset();
        path.addRoundRect(rect, radius, radius, Path.Direction.CW);

        // Contact shadow, outside the pill only.
        if (rimStrength > 0f && Build.VERSION.SDK_INT >= 26) {
            shadowPaint.setAlpha(Math.round(255f * shadowAlpha * rimStrength));
            canvas.save();
            canvas.clipOutPath(path);
            canvas.drawRoundRect(rect.left, rect.top + shadowOffsetDp * density, rect.right, rect.bottom + shadowOffsetDp * density, radius, radius, shadowPaint);
            canvas.restore();
        }

        if (node != null) {
            try { drawLens(canvas, w, h, material, presence); }
            catch (Throwable fail) { GlassDebug.lensErr++; GlassDebug.report(this, "pill: lens draw failed", fail); }
        }

        if (rimStrength > 0f) rim.draw(canvas, rect.left, rect.top, rect.right, rect.bottom, radius, density, .5f, Math.round(128f * rimStrength));
    }

    private Paint sheenPaint, rimPaint, beadShadow;
    private int sheenH = -1;

    /** The thumb at rest: the original's milky white with a sheen across its top and a thin bright rim. */
    private void drawBead(Canvas canvas, float r) {
        if (sheenPaint == null) {
            sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            rimPaint.setStyle(Paint.Style.STROKE);
        }
        // a faint shadow around the thumb, never under its fill
        if (Build.VERSION.SDK_INT >= 26) {
            if (beadShadow == null) {
                beadShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
                beadShadow.setColor(Color.BLACK);
                beadShadow.setMaskFilter(new BlurMaskFilter(2f * density, BlurMaskFilter.Blur.NORMAL));
            }
            beadShadow.setAlpha(Math.round(255f * 0.22f));
            path.reset();
            path.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipOutPath(path);
            canvas.drawRoundRect(rect.left, rect.top + density, rect.right, rect.bottom + density, r, r, beadShadow);
            canvas.restore();
        }
        fillPaint.setColor(fillColor);
        canvas.drawRoundRect(rect, r, r, fillPaint);
        sheenPaint.setShader(new android.graphics.LinearGradient(0f, rect.top, 0f, rect.bottom,
                new int[]{0x8CFFFFFF, 0x14FFFFFF, 0x0F000000}, new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, r, r, sheenPaint);
        float edge = GlassStyle.EDGE_DP * density;
        rimPaint.setStrokeWidth(edge);
        rimPaint.setColor(0xB3FFFFFF);
        canvas.drawRoundRect(rect.left + edge / 2f, rect.top + edge / 2f, rect.right - edge / 2f, rect.bottom - edge / 2f,
                Math.max(0f, r - edge / 2f), Math.max(0f, r - edge / 2f), rimPaint);
    }

    private void drawLens(Canvas canvas, float w, float h, float material, float presence) {
        int iw = Math.max(2, Math.round(w)), ih = Math.max(2, Math.round(h));
        getLocationInWindow(me);
        node.setPosition(0, 0, iw, ih);
        Canvas c = node.beginRecording(iw, ih);
        try {
            float mag = 1f + lensMagnify * material;
            c.save();
            c.scale(mag, mag, iw / 2f, ih / 2f);
            c.translate(-rect.left, -rect.top);

            // 1) the page
            if (registry != null && registry.getRootView() != null && (registry.hasScene() || (barGlass != null && barGlass.hasLivePage()))) {
                registry.getRootView().getLocationInWindow(other);
                c.save();
                c.translate(other[0] - me[0], other[1] - me[1]);
                if (barGlass == null || !barGlass.drawLivePage(c)) registry.drawScene(c, 0f, 0f);
                c.restore();
            }
            // 2) the bar's glass
            if (barGlass != null) {
                barGlass.getLocationInWindow(other);
                c.save();
                c.translate(other[0] - me[0], other[1] - me[1]);
                barGlass.exportGlass(c);
                c.restore();
            }
            // 3) the selection fill, under the tabs so it never greys their glyphs
            int a = bead ? Math.round(255f * (Color.alpha(fillColor) / 255f + (0.12f - Color.alpha(fillColor) / 255f) * material))
                    : Math.round(Color.alpha(fillColor) * (1f - material));
            if (a > 0) {
                fillPaint.setColor(Color.argb(a, Color.red(fillColor), Color.green(fillColor), Color.blue(fillColor)));
                c.drawRect(rect.left - 2f, rect.top - 2f, rect.right + 2f, rect.bottom + 2f, fillPaint);
            }
            // 4) the tab row
            if (tabRow != null) {
                tabRow.getLocationInWindow(other);
                c.save();
                c.translate(other[0] - me[0], other[1] - me[1]);
                tabRow.draw(c);
                c.restore();
            }
            c.restore();
        } finally {
            node.endRecording();
        }

        RenderEffect effect = null;
        if (Build.VERSION.SDK_INT >= 33) {
            float rh = lensHeightDp * density * presence;
            float ra = lensAmountDp * density * material;
            if (rh > 0f && ra > 0f) {
                try {
                    if (lens == null) { lens = GlassShaders.newLensAberration(); lensFull = lens != null; if (lens == null) lens = GlassShaders.newLens(); }
                    float rr = radiusFor(iw, ih);
                    lens.setFloatUniform("size", iw, ih);
                    lens.setFloatUniform("cornerRadii", rr, rr, rr, rr);
                    lens.setFloatUniform("refractionHeight", rh);
                    lens.setFloatUniform("refractionAmount", -ra);
                    lens.setFloatUniform("depthEffect", 0f);
                    if (lensFull) lens.setFloatUniform("chromaticAberration", 1f);
                    effect = RenderEffect.createRuntimeShaderEffect(lens, "content");
                } catch (Throwable t) { lens = null; GlassDebug.report(this, "pill: lens shader failed", t); }
            }
        }
        if (Build.VERSION.SDK_INT >= 31) node.setRenderEffect(effect);
        GlassDebug.lensDrawn++;
        if (GlassDebug.ENABLED) GlassDebug.report(this, "pill: lens drawn (page=" + (registry != null && registry.hasScene())
                + ", barGlass=" + (barGlass != null) + ", effect=" + (effect != null) + ", sdk=" + Build.VERSION.SDK_INT + ")", null);

        canvas.save();
        canvas.clipPath(path);
        canvas.translate(rect.left, rect.top);
        canvas.drawRenderNode(node);
        canvas.restore();
    }

    @Override protected void onDetachedFromWindow() {
        lens = null;
        rim.release();
        super.onDetachedFromWindow();
    }
}
