package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The Podcast page's follow control: a plus that turns green, folds into a tick with a burst of eight
 * sparks round it and a dark disc behind, then the tick settles to white; unfollowing runs the tick back
 * to a white plus. Drawn by hand so the two strokes can travel between the two shapes.
 */
public class FollowGlyphView extends View {
    private static final int GREEN = 0xFF34C759;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private boolean followed;
    private float shape;     // 0 = plus, 1 = tick
    private float tint;      // 0 = white, 1 = green
    private float ring;      // alpha of the dark disc, 0..1
    private float spark = -1f; // burst progress 0..1, -1 = none
    private float glow;      // green flash at the start, 0..1
    private ValueAnimator anim;

    public FollowGlyphView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        disc.setStyle(Paint.Style.FILL);
        glowPaint.setStyle(Paint.Style.FILL);
    }

    public boolean isFollowed() { return followed; }

    public void setFollowed(boolean on, boolean animate) {
        if (anim != null) anim.cancel();
        followed = on;
        if (!animate) {
            shape = on ? 1f : 0f; tint = 0f; ring = 0f; spark = -1f; glow = 0f;
            invalidate();
            return;
        }
        final boolean forward = on;
        final long dur = on ? 1000L : 700L;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(dur);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                step(forward, a.getAnimatedFraction() * dur);
                invalidate();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                shape = forward ? 1f : 0f; tint = 0f; ring = 0f; spark = -1f; glow = 0f;
                invalidate();
            }
        });
        anim.start();
    }

    private static float clamp(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }
    private static float decel(float t) { float u = 1f - t; return 1f - u * u * u; }

    /** Where every part of the glyph is [ms] into the animation. */
    private void step(boolean on, float ms) {
        if (on) {
            shape = decel(clamp(ms / 330f));
            tint = ms < 600f ? 1f : 1f - clamp((ms - 600f) / 400f);
            ring = ms < 120f ? ms / 120f : ms < 600f ? 1f : 1f - clamp((ms - 600f) / 300f);
            spark = ms < 150f ? -1f : clamp((ms - 150f) / 450f);
            if (spark >= 1f) spark = -1f;
            glow = 1f - clamp(ms / 250f);
        } else {
            shape = 1f - decel(clamp(ms / 350f));
            tint = 0f;
            ring = ms < 100f ? ms / 100f : ms < 350f ? 1f : 1f - clamp((ms - 350f) / 350f);
            spark = -1f;
            glow = 0f;
        }
    }

    private static int mix(int a, int b, float t) {
        return Color.argb(255,
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float s = 22f * d / 24f;                      // the glyph is drawn on a 24-unit grid, 22dp across
        if (ring > 0f) {
            disc.setColor(Color.argb(Math.round(0x38 * ring), 0, 0, 0));
            c.drawCircle(cx, cy, 19f * d, disc);
        }
        if (glow > 0f) {
            glowPaint.setShader(new RadialGradient(cx, cy, 14f * d,
                    Color.argb(Math.round(150 * glow), 52, 199, 89), Color.TRANSPARENT, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, 14f * d, glowPaint);
            glowPaint.setShader(null);
        }
        int col = mix(Color.WHITE, GREEN, tint);
        if (spark >= 0f) {
            line.setColor(Color.argb(Math.round(255 * (1f - spark)), 52, 199, 89));
            line.setStrokeWidth(1.6f * d);
            float r0 = (10f + 5f * spark) * d, r1 = r0 + 3f * d;
            for (int k = 0; k < 8; k++) {
                double a = Math.toRadians(k * 45 + 22.5);
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                c.drawLine(cx + ca * r0, cy + sa * r0, cx + ca * r1, cy + sa * r1, line);
            }
        }
        line.setColor(col);
        line.setStrokeWidth(2.2f * s);
        // vertical stroke of the plus -> long stroke of the tick; horizontal -> short stroke
        float ax1 = lerp(12f, 19f, shape), ay1 = lerp(5f, 6.9f, shape);
        float ax2 = lerp(12f, 9.6f, shape), ay2 = lerp(19f, 17.4f, shape);
        float bx1 = lerp(5f, 5f, shape), by1 = lerp(12f, 12.8f, shape);
        float bx2 = lerp(19f, 9.6f, shape), by2 = lerp(12f, 17.4f, shape);
        c.drawLine(cx + (ax1 - 12f) * s, cy + (ay1 - 12f) * s, cx + (ax2 - 12f) * s, cy + (ay2 - 12f) * s, line);
        c.drawLine(cx + (bx1 - 12f) * s, cy + (by1 - 12f) * s, cx + (bx2 - 12f) * s, cy + (by2 - 12f) * s, line);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
