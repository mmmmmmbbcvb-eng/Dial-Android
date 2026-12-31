package com.my.dial;

import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

/**
 * Liquid glass pane, built as the original's drawBackdrop is (Dial-main backdrop/ + LiquidGlass.kt + ClearLiquidGlass.kt).
 *
 * GLASS: the page scene is recorded into one RenderNode at the Glass quality's resolution (.5 / .75 / 1) with a padding
 * of one blur radius, run through saturation, blur and the ClearLiquidGlass shader on that same grid, drawn back up to
 * the pane's size inside its rounded clip, then the glass fill over it. The shader draws the edge light itself.
 * FROST: the same node at .33 with a 24dp blur and nothing else, under the theme's surface at 65% / 60%, in a hairline.
 * SOLID: the theme's surface and the hairline; nothing is sampled.
 * Below Android 12 the glass is Frost without the blur; between 12 and 13 it is blur without the shader.
 */
public class LiquidGlassSurface extends View {
    private static volatile boolean recordingScene;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private GlassBackdropRegistry registry;
    private RenderNode node;
    private LiveGlassScene live;     // the page as a live node (bars only); null means the recorded snapshot

    boolean hasLivePage() { return live != null && live.ready(); }

    /** Draws the live page into [c] (root coordinates) for the pill riding on this pane; false where it has none. */
    boolean drawLivePage(Canvas c) {
        if (live == null || !live.ready() || !c.isHardwareAccelerated()) return false;
        live.draw(c);
        return true;
    }

    /** This pane samples [scene] directly, in the same frame as the page moves. */
    public void setLiveScene(LiveGlassScene scene) {
        live = scene;
        scene.add(this);
        if (registry != null) registry.setSurfaceActive(this, false);
        recVersion = -1;
        invalidate();
    }
    private RuntimeShader clear;
    private final Path shape = new Path();
    private float radiusDp = 28f, minBlurDp = 10f;
    private boolean dark = true, playerClear = false, carriesText = false, stock = false;
    private int underlay = 0;
    private float readableDp = 0f;
    /** A list of choices: the page behind is blurred at least this much, whatever the glass adjustments say. */
    public void setReadableBlur(float dpValue) { readableDp = dpValue; effBuilt = false; invalidate(); }
    private float density = 1f;
    private static final float REFERENCE_HEIGHT_DP = 60f;
    private static final float REFR_TILT = 0.2f;
    private static final float ARC_SHAPE = 0.4f;
    private final int[] rootLoc = new int[2], me = new int[2];
    private boolean chainOffset;
    /** For a scene root inside a turned parent: this pane finds its place by walking the tree. */
    public void setChainOffset(boolean on) { chainOffset = on; }
    private final RectF rectF = new RectF();
    private final Path clipPath = new Path();
    private final ColorMatrix satMatrix = new ColorMatrix();
    // what the node was last recorded from / built for (nothing below is allocated while the pane is drawn)
    private int recVersion = -1, recSw, recSh, recDx, recDy, recPad, recStyleV = -1;
    private float recScale = 1f;
    private boolean nodeReady;
    private int effW, effH, effPad, effStyle = -1, effStyleV = -1; private float effSigma = -1f, effSat, effR, effDark, effCaustic, effScale;
    private boolean effBuilt, effShader;

    public LiquidGlassSurface(Context c) { super(c); init(); }
    public LiquidGlassSurface(Context c, AttributeSet a) { super(c, a); init(); }
    public static void setRecordingScene(boolean v) { recordingScene = v; }
    public static boolean isRecordingScene() { return recordingScene; }
    /** Scale between the pane's size and its recorded node: the Glass quality's. */
    public static float sampleScale() { return GlassStyle.qualityScale(); }

    private void init() {
        GlassStyle.ensure(getContext());
        density = getResources().getDisplayMetrics().density;
        setWillNotDraw(false); setClickable(false);
        fill.setColor(Color.TRANSPARENT);
        shadowPaint.setMaskFilter(new BlurMaskFilter(dp(GlassStyle.SHADOW_RADIUS_DP), BlurMaskFilter.Blur.NORMAL));
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(dp(GlassStyle.EDGE_DP));
        if (Build.VERSION.SDK_INT >= 29) node = new RenderNode("DialGlassPane");
    }
    private float dp(float x) { return x * density; }
    public void setBackdropRoot(View root) { if (registry != null) registry.setSurfaceActive(this, false); registry = GlassBackdropRegistry.obtain(root); if (isAttachedToWindow() && registry != null) registry.setSurfaceActive(this, true); invalidate(); }
    /** [minBlurDp] is the least the glass blurs (the user's 10dp, or a menu's own: the held menu 14dp). */
    public void setGlass(float cornerDp, float minBlur) {
        radiusDp = cornerDp; minBlurDp = minBlur; playerClear = false; effBuilt = false; invalidate();
    }
    /** The player's buttons: clear glass by a rule of their own (10dp blur, full saturation, no fill). */
    public void setPlayerClearGlass(float cornerDp) {
        radiusDp = cornerDp; minBlurDp = GlassStyle.PLAYER_BUTTON_BLUR_DP; playerClear = true; effBuilt = false; invalidate();
    }
    private float clearBlurDp = GlassStyle.CLEAR_BLUR_DP;
    /** How much this pane's clear glass blurs, where the app-wide figure is not the one wanted. */
    public void setClearBlur(float dpValue) { clearBlurDp = dpValue; effBuilt = false; invalidate(); }
    public void setDarkTheme(boolean value) { dark = value; effBuilt = false; invalidate(); }
    /** glassMenu(): a menu's text is read off this glass; [scrim] is the dim under it (see menuScrimColor), 0 for none. */
    public void setMenu(boolean carriesText, int scrim) { this.carriesText = carriesText; this.underlay = scrim; invalidate(); }
    /** A page that does not follow the glass options (LocalGlassFollowsOptions false): the veil alone, the caustic whole. */
    public void setStock(boolean on) { stock = on; effBuilt = false; invalidate(); }

    /** The surface's own fill for the style in force, over the scrim. */
    private int surfaceFill(int style) {
        if (style == GlassStyle.SOLID) return dark ? GlassStyle.DARK_SURFACE : GlassStyle.LIGHT_SURFACE;
        if (style == GlassStyle.FROST) {
            if (playerClear) return GlassFill.frostButtonFill(dark, underlay);
            int frost = GlassFill.frostFill(dark, carriesText);
            // a menu's text is read off this glass: it may get denser, never thinner
            return carriesText && GlassStyle.fx(GlassStyle.TINT) < 100 ? frost : GlassStyle.tinted(frost);
        }
        if (playerClear) return underlay;
        int base = stock ? GlassFill.clearVeil(dark) : (carriesText ? GlassFill.menuFill(dark) : GlassFill.clearFill(dark));
        if (!carriesText || GlassStyle.fx(GlassStyle.TINT) > 100) base = GlassStyle.tinted(base);
        return GlassFill.over(base, underlay);
    }

    /**
     * Draws this pane's glass (no edge hairline or shadow) into [canvas], whose origin must be this view's top-left.
     * Used by the selection pill, which refracts the bar's glass: the recorded layer with its effects, then the fill.
     */
    public void exportGlass(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = Math.min(dp(radiusDp), Math.min(w, h) * .5f);
        int style = GlassStyle.effective();
        rectF.set(0, 0, w, h);
        clipPath.reset();
        clipPath.addRoundRect(rectF, r, r, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);
        if (nodeReady && node != null && canvas.isHardwareAccelerated() && Build.VERSION.SDK_INT >= 31 && style != GlassStyle.SOLID) {
            canvas.translate(-recPad / recScale, -recPad / recScale);
            canvas.scale(1f / recScale, 1f / recScale);
            canvas.drawRenderNode(node);
            canvas.scale(recScale, recScale);
            canvas.translate(recPad / recScale, recPad / recScale);
        }
        if (!playerClear) {
            fill.setColor(surfaceFill(style));
            canvas.drawRect(0, 0, w, h, fill);
        }
        canvas.restore();
    }

    // ---- Coloured glow (the account button wears its photo's colour: a halo, a lit rim and a warm wash from the bottom)
    private int glowColor;                                   // 0 = no glow
    private Paint glowHalo, glowRim, glowWash;
    private LinearGradient glowGrad; private int glowGradH = -1, glowGradColor;
    private final Path glowShape = new Path();

    /** Gives this pane a glow of [color] (an opaque colour; 0 switches it off). */
    public void setGlowColor(int color) {
        int c = color == 0 ? 0 : (color | 0xFF000000);
        if (c == glowColor) return;
        glowColor = c;
        glowGrad = null;
        invalidate();
    }

    /** The halo outside the pane. Drawn under the pane, only where the pane is not. */
    private void drawGlowOutside(Canvas canvas, int w, int h, float r) {
        if (glowColor == 0) return;
        if (glowHalo == null) {
            glowHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
            glowHalo.setMaskFilter(new BlurMaskFilter(dp(9f), BlurMaskFilter.Blur.NORMAL));
        }
        glowHalo.setColor(glowColor);
        glowHalo.setAlpha(150);
        glowShape.reset();
        glowShape.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
        canvas.save();
        canvas.clipOutPath(glowShape);
        canvas.drawRoundRect(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f), r, r, glowHalo);
        canvas.restore();
    }

    /** The light inside the pane: a wash climbing from the bottom edge and a lit rim, over the glass fill. */
    private void drawGlowInside(Canvas canvas, int w, int h, float r) {
        if (glowColor == 0) return;
        if (glowWash == null) {
            glowWash = new Paint(Paint.ANTI_ALIAS_FLAG);
            glowRim = new Paint(Paint.ANTI_ALIAS_FLAG);
            glowRim.setStyle(Paint.Style.STROKE);
            glowRim.setStrokeWidth(dp(1.25f));
        }
        if (glowGrad == null || glowGradH != h || glowGradColor != glowColor) {
            int hi = (glowColor & 0x00FFFFFF) | 0x73000000;   // 45%
            int lo = glowColor & 0x00FFFFFF;
            glowGrad = new LinearGradient(0f, h, 0f, h * .15f, hi, lo, Shader.TileMode.CLAMP);
            glowGradH = h; glowGradColor = glowColor;
        }
        glowWash.setShader(glowGrad);
        glowShape.reset();
        glowShape.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(glowShape);
        canvas.drawRect(0, 0, w, h, glowWash);
        canvas.restore();
        glowRim.setColor(glowColor);
        glowRim.setAlpha(190);
        float inset = glowRim.getStrokeWidth() / 2f;
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, Math.max(0f, r - inset), Math.max(0f, r - inset), glowRim);
    }

    /** Solid, and Frost below Android 12: no backdrop, only the fill and the hairline. */
    private void drawFlat(Canvas canvas, int w, int h, float r, int style) {
        int c = surfaceFill(style);
        if (style == GlassStyle.FROST) c = GlassFill.withAlpha(c, Math.max(0.92f, Color.alpha(c) / 255f));   // no blur here: denser, as the original's haze fallback
        fill.setColor(c);
        canvas.drawRoundRect(0, 0, w, h, r, r, fill);
        drawEdge(canvas, w, h, r);
        drawGlowInside(canvas, w, h, r);
    }

    /** border(GLASS_EDGE_WIDTH, surfaceEdgeColor): a hairline kept inside the shape. */
    private void drawEdge(Canvas canvas, int w, int h, float r) {
        float half = edgePaint.getStrokeWidth() / 2f;
        edgePaint.setColor(GlassStyle.edge(dark));
        canvas.drawRoundRect(half, half, w - half, h - half, Math.max(0f, r - half), Math.max(0f, r - half), edgePaint);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (recordingScene) { GlassDebug.surfSkipRec++; return; }
        if (!isShown()) { GlassDebug.surfSkipHidden++; return; }
        GlassStyle.ensure(getContext());
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float r = Math.min(dp(radiusDp), Math.min(w, h) * .5f);
        int style = GlassStyle.effective();
        if (!GlassStyle.blurs()) { nodeReady = false; drawFlat(canvas, w, h, r, style); return; }
        if (registry == null) { GlassDebug.report(this, "surface: no registry (setBackdropRoot not called)", null); return; }
        if (node == null) { GlassDebug.report(this, "surface: node null", null); return; }
        if (live != null ? !live.ready() : !registry.hasScene()) {
            drawFlat(canvas, w, h, r, style);   // the shape is there at once; the blur joins when the page is recorded
            GlassDebug.surfSkipNoSrc++; GlassDebug.report(this, "surface: page scene not recorded (registry invalid)", null); return; }
        GlassDebug.surfDraw++;
        boolean glass = style == GlassStyle.GLASS;

        // The clear glass casts a soft, cool shadow on the light theme only (17dp, down 14dp, 0xFF13252F at 21%).
        if (glass && !playerClear && !dark) {
            shape.reset();
            shape.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
            shadowPaint.setColor(GlassStyle.SHADOW_COLOR);
            shadowPaint.setAlpha(Math.round(255f * GlassStyle.SHADOW_ALPHA));
            canvas.save();
            canvas.clipOutPath(shape);
            canvas.drawRoundRect(0, dp(GlassStyle.SHADOW_OFFSET_DP), w, h + dp(GlassStyle.SHADOW_OFFSET_DP), r, r, shadowPaint);
            canvas.restore();
        }
        if (!playerClear) drawGlowOutside(canvas, w, h, r);
        try {
            int dx, dy;
            if (chainOffset) {
                View top = registry.getRootView();
                int ox = 0, oy = 0;
                View v = this;
                while (v != null && v != top) {
                    ox += v.getLeft() + Math.round(v.getTranslationX());
                    oy += v.getTop() + Math.round(v.getTranslationY());
                    ViewParent par = v.getParent();
                    if (par instanceof View) {
                        ox -= ((View) par).getScrollX();
                        oy -= ((View) par).getScrollY();
                        v = (View) par;
                    } else {
                        v = null;
                    }
                }
                dx = ox; dy = oy;
            } else {
                registry.getRootView().getLocationInWindow(rootLoc);
                getLocationInWindow(me);
                dx = me[0] - rootLoc[0];
                dy = me[1] - rootLoc[1];
            }
            float scale = glass ? GlassStyle.qualityScale() : GlassStyle.FROST_SCALE;
            float blurDp = glass ? (playerClear ? GlassStyle.PLAYER_BUTTON_BLUR_DP : Math.max(minBlurDp, clearBlurDp))
                                 : Math.max(minBlurDp, GlassStyle.FROST_BLUR_DP);
            blurDp = Math.max(blurDp * GlassStyle.fxScale(GlassStyle.BLUR), readableDp);
            float sat = glass ? (playerClear ? GlassStyle.PLAYER_BUTTON_SATURATION : GlassStyle.CLEAR_SATURATION)
                    * GlassStyle.fxScale(GlassStyle.SATURATION) : 1f;
            float sigma = dp(blurDp) * scale;
            // The blur pads the layer by its radius only where a colour effect runs before it (Blur.kt).
            int pad = (glass && sat != 1f && sigma > 0f) ? (int) sigma : 0;
            int sw = Math.max(1, (int) (w * scale)), sh = Math.max(1, (int) (h * scale));
            int lw = sw + pad * 2, lh = sh + pad * 2;

            int ver = live != null ? live.version() : registry.getVersion();
            if (ver != recVersion || sw != recSw || sh != recSh || dx != recDx || dy != recDy || pad != recPad || scale != recScale || recStyleV != GlassStyle.version()) {
                node.setPosition(0, 0, lw, lh);
                Canvas c = node.beginRecording(lw, lh);
                c.save();
                c.translate(pad, pad);
                c.scale(scale, scale);
                c.translate(-dx, -dy);
                if (live != null) live.draw(c); else registry.drawScene(c, 0f, 0f);
                c.restore();
                node.endRecording();
                recVersion = ver; recSw = sw; recSh = sh; recDx = dx; recDy = dy; recPad = pad; recScale = scale; recStyleV = GlassStyle.version();
            }

            float darkF = dark ? 1f : 0f;
            float caustic = playerClear ? 0f : (stock ? 1f : GlassFill.strength());
            float fw = w * scale, fh = h * scale;
            float rS = Math.min(r * scale, Math.min(fw, fh) * .5f);
            if (!effBuilt || effStyle != style || effStyleV != GlassStyle.version() || lw != effW || lh != effH || pad != effPad || sigma != effSigma || sat != effSat
                    || rS != effR || darkF != effDark || caustic != effCaustic || scale != effScale) {
                RenderEffect e = null;
                if (glass && sat != 1f) {
                    satMatrix.setSaturation(sat);
                    e = RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(satMatrix));
                }
                if (sigma > 0f) {
                    e = e == null ? RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP)
                                  : RenderEffect.createBlurEffect(sigma, sigma, e, Shader.TileMode.CLAMP);
                }
                boolean shaded = false;
                if (glass && Build.VERSION.SDK_INT >= 33) {
                    if (clear == null) clear = GlassShaders.newClear();
                    if (clear != null) {
                        try {
                            float shortSide = Math.min(fw, fh);
                            float s = Math.max(0.6f, Math.min(1.4f, shortSide / (REFERENCE_HEIGHT_DP * density * scale)));
                            float unit = REFERENCE_HEIGHT_DP * density * scale / 60f * s;
                            float rr = Math.max(rS, 0.01f);
                            float straight = Math.max(0f, Math.min(1f, (Math.max(fw, fh) / 2f - rr) / rr));
                            clear.setFloatUniform("size", fw, fh);
                            clear.setFloatUniform("offset", -pad, -pad);
                            clear.setFloatUniform("cornerRadii", rS, rS, rS, rS);
                            clear.setFloatUniform("unit", unit);
                            clear.setFloatUniform("dark", darkF);
                            clear.setFloatUniform("caustic", caustic);
                            clear.setFloatUniform("tilt", REFR_TILT * straight);
                            clear.setFloatUniform("lens", GlassStyle.fxScale(GlassStyle.LENS));
                            clear.setFloatUniform("arcScale",
                                    (float) (1.0 / Math.pow(Math.max(1f, fw) / 2f, ARC_SHAPE)),
                                    (float) (1.0 / Math.pow(Math.max(1f, fh) / 2f, ARC_SHAPE)));
                            RenderEffect se = RenderEffect.createRuntimeShaderEffect(clear, "content");
                            e = e == null ? se : RenderEffect.createChainEffect(se, e);
                            shaded = true;
                        } catch (Throwable shaderFail) {
                            clear = null;
                            GlassDebug.report(this, "surface: clear shader failed", shaderFail);
                        }
                    }
                }
                node.setRenderEffect(e);
                effShader = shaded;
                effStyle = style; effStyleV = GlassStyle.version(); effW = lw; effH = lh; effPad = pad; effSigma = sigma; effSat = sat;
                effR = rS; effDark = darkF; effCaustic = caustic; effScale = scale; effBuilt = true;
            }
            nodeReady = true;
            rectF.set(0, 0, w, h);
            clipPath.reset();
            clipPath.addRoundRect(rectF, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clipPath);
            canvas.translate(-pad / scale, -pad / scale);
            canvas.scale(1f / scale, 1f / scale);
            canvas.drawRenderNode(node);
            canvas.restore();
        } catch (Throwable fail) {
            GlassDebug.surfErr++; GlassDebug.report(this, "surface: draw failed", fail);
            try { node.endRecording(); } catch (Throwable ignored2) { }
        }
        // The surface over the backdrop: the glass fill over the scrim, or the frost's.
        int c = surfaceFill(style);
        if (Color.alpha(c) > 0) { fill.setColor(c); canvas.drawRoundRect(0, 0, w, h, r, r, fill); }
        if (!glass) drawEdge(canvas, w, h, r);
        if (!playerClear) drawGlowInside(canvas, w, h, r);
    }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (registry != null && live == null) registry.setSurfaceActive(this, true);
        ViewParent p = getParent();
        for (int i = 0; i < 2 && p instanceof ViewGroup; i++) { ((ViewGroup) p).setClipChildren(false); p = p.getParent(); }
    }
    @Override protected void onDetachedFromWindow() {
        if (registry != null) registry.setSurfaceActive(this, false);
        clear = null; effBuilt = false; recVersion = -1; nodeReady = false;
        super.onDetachedFromWindow();
    }
}
