package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.ViewParent;

/**
 * One grey placeholder block with a highlight sweeping across it (the Compose app's ShimmerBox).
 *
 * The sweep is driven by the clock, not by a per-view animator, and is measured against the whole
 * screen width. So every block on screen lights up with the same band, and a short row doesn't
 * flash end to end while a long one is only halfway.
 * The band travels from fully off one edge to fully off the other, which leaves a beat of flat grey
 * between passes.
 */
public class ShimmerView extends View {
    public static final int PERIOD_MS = 1600;
    private static final int BASE = 0x17FFFFFF;       // a faint veil, so the page's colour shows through
    private static final int HIGHLIGHT = 0x2EFFFFFF;  // the band's centre
    private static final float SLANT = 0.36f;         // the band leans about 20 degrees

    private static int animated = -1;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Matrix matrix = new Matrix();
    private final float screenW;
    private final float screenH;
    private final float band;
    private final LinearGradient shader;
    private float radius;
    private boolean circle;

    public ShimmerView(Context c) {
        super(c);
        screenW = c.getResources().getDisplayMetrics().widthPixels;
        screenH = c.getResources().getDisplayMetrics().heightPixels;
        band = screenW * 0.75f;
        float norm = 1f + SLANT * SLANT;
        shader = new LinearGradient(0, 0, band / norm, band * SLANT / norm,
                new int[]{0x00FFFFFF, 0x0AFFFFFF, HIGHLIGHT, 0x0AFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.3f, 0.5f, 0.7f, 1f}, Shader.TileMode.CLAMP);
        basePaint.setColor(BASE);
        sweepPaint.setShader(shader);
        if (animated < 0) {
            try {
                animated = Settings.Global.getFloat(c.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f ? 0 : 1;
            } catch (Throwable t) {
                animated = 1;
            }
        }
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Corner radius in pixels. */
    public ShimmerView radius(float px) {
        radius = px;
        circle = false;
        invalidate();
        return this;
    }

    public ShimmerView circle() {
        circle = true;
        invalidate();
        return this;
    }

    private final float[] origin = new float[2];

    /** This view's top-left inside the window, so the band lines up across views. */
    private void findOrigin() {
        float x = 0, y = 0;
        View cur = this;
        while (true) {
            x += cur.getLeft() + cur.getTranslationX();
            y += cur.getTop() + cur.getTranslationY();
            ViewParent p = cur.getParent();
            if (!(p instanceof View)) break;
            View pv = (View) p;
            x -= pv.getScrollX();
            y -= pv.getScrollY();
            cur = pv;
        }
        origin[0] = x;
        origin[1] = y;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        rect.set(0, 0, w, h);
        float r = circle ? Math.min(w, h) / 2f : Math.min(radius, Math.min(w, h) / 2f);
        canvas.drawRoundRect(rect, r, r, basePaint);
        // In the glass's page-scene copy the band is drawn nowhere: no sweep to paint, and no frame to ask for.
        if (animated == 1 && !LiquidGlassSurface.isRecordingScene()) {
            float t = (SystemClock.uptimeMillis() % PERIOD_MS) / (float) PERIOD_MS;
            float bandStart = -band + t * (screenW + screenH * SLANT + band);
            findOrigin();
            matrix.setTranslate(bandStart - origin[0] - SLANT * origin[1], 0);
            shader.setLocalMatrix(matrix);
            canvas.drawRoundRect(rect, r, r, sweepPaint);
            postInvalidateOnAnimation();
        }
    }
}
