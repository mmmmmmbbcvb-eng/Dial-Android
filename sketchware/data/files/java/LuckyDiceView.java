package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;

import java.util.Random;

/**
 * The I'm Feeling Lucky die: a 3x3 grid of squares on a dark ground with colour washes. Tapped,
 * its lights chase round the edge at one speed until the song is sounding ({@link #land}), then
 * slow to a stop and land on a face from one to six. Port of the original LuckyDiceTile.
 */
public class LuckyDiceView extends View {
    private static final int[] RING = {0, 1, 2, 5, 8, 7, 6, 3};
    private static final int[][] FACES = {
            {4}, {2, 6}, {0, 4, 8}, {0, 2, 6, 8}, {0, 2, 4, 6, 8}, {0, 2, 3, 5, 6, 8}};
    private static final float SPEED = 8f / 720f;      // squares a millisecond
    private static final long MIN_MS = 450L;
    private static final long WAIT_MAX_MS = 12000L;
    private static final float REST_STEPS = 2f;
    private static final float TAIL = 3.2f;
    private static final int FADE_MS = 140;
    private static final int UNLIT = 0xFF262626;
    private static final float GLOW = 0.45f;

    // washes: colour, x, y (fractions of the tile), radius (of the longer side), alpha
    private static final int[] WASH_COLOR = {0xFFFA5A72, 0xFF8B5CF6, 0xFF38BDF8};
    private static final float[][] WASH = {{0f, 0.15f, 0.62f, 0.26f}, {1f, 0.85f, 0.68f, 0.26f}, {1f, 0.1f, 0.5f, 0.18f}};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private float spin;
    private float settle = 1f;
    private int face = 3;
    private boolean rolling;
    private long rollStart;
    private ValueAnimator chase, fade, rest, land;

    public LuckyDiceView(Context c) {
        super(c);
    }

    public LuckyDiceView(Context c, AttributeSet a) {
        super(c, a);
    }

    public boolean isRolling() {
        return rolling;
    }

    /** Starts the lights going round. Ignored while a roll is under way. */
    public void roll() {
        if (rolling) return;
        rolling = true;
        rollStart = SystemClock.uptimeMillis();
        spin = 0f;
        stopAnims();
        chase = ValueAnimator.ofFloat(0f, WAIT_MAX_MS * SPEED);
        chase.setDuration(WAIT_MAX_MS);
        chase.setInterpolator(new LinearInterpolator());
        chase.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                spin = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        chase.start();
        fade = ValueAnimator.ofFloat(settle, 0f);
        fade.setDuration(FADE_MS);
        fade.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                settle = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        fade.start();
        handler.removeCallbacks(finishRoll);
        handler.postDelayed(finishRoll, WAIT_MAX_MS);
    }

    /** The song is sounding: slow to a stop (after the least time a roll turns) and land. */
    public void land() {
        if (!rolling) return;
        long wait = Math.max(0L, MIN_MS - (SystemClock.uptimeMillis() - rollStart));
        handler.removeCallbacks(finishRoll);
        handler.postDelayed(finishRoll, wait);
    }

    private final Runnable finishRoll = new Runnable() {
        @Override public void run() {
            if (!rolling) return;
            if (chase != null) {
                chase.cancel();
                chase = null;
            }
            final float from = spin;
            // Out of that speed to a stop with no step in it: the curve starts at twice its mean speed.
            rest = ValueAnimator.ofFloat(0f, 1f);
            rest.setDuration((long) (2f * REST_STEPS / SPEED));
            rest.setInterpolator(new Interpolator() {
                @Override public float getInterpolation(float t) { return 1f - (1f - t) * (1f - t); }
            });
            rest.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    spin = from + REST_STEPS * (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            rest.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(Animator a) { cancelled = true; }
                @Override public void onAnimationEnd(Animator a) {
                    if (cancelled) return;
                    face = 1 + random.nextInt(6);
                    land = ValueAnimator.ofFloat(0f, 1f);
                    land.setDuration(600);
                    land.setInterpolator(new SpringInterpolator(0.55f, 1500f, 600));
                    land.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(ValueAnimator x) {
                            settle = (Float) x.getAnimatedValue();
                            invalidate();
                        }
                    });
                    land.addListener(new AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(Animator x) {
                            settle = 1f;
                            rolling = false;
                            invalidate();
                        }
                        @Override public void onAnimationCancel(Animator x) { rolling = false; }
                    });
                    land.start();
                }
            });
            rest.start();
        }
    };

    private void stopAnims() {
        if (chase != null) chase.cancel();
        if (fade != null) fade.cancel();
        if (rest != null) rest.cancel();
        if (land != null) land.cancel();
        chase = fade = rest = land = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(finishRoll);
        stopAnims();
        rolling = false;
        settle = 1f;
        super.onDetachedFromWindow();
    }

    private static int withAlpha(int color, float a) {
        int al = Math.max(0, Math.min(255, Math.round(a * 255f)));
        return (al << 24) | (color & 0x00FFFFFF);
    }

    private static int lerpColor(int a, int b, float t) {
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    private static boolean lit(int[] pips, int i) {
        for (int k = 0; k < pips.length; k++) if (pips[k] == i) return true;
        return false;
    }

    /** "Accent" die style: a solid ground in the app's colour, pale squares, no glow. */
    static boolean accentStyle;

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        float longer = Math.max(w, h);
        int tone = accentStyle ? DialTileEdgeView.accentColor() | 0xFF000000 : 0;
        boolean solid = accentStyle && (DialTileEdgeView.accentColor() != 0);
        if (solid) c.drawColor(tone);
        else for (int i = 0; i < WASH_COLOR.length; i++) {
            float cx = w * WASH[i][0];
            float cy = h * WASH[i][1];
            float rad = longer * WASH[i][2];
            paint.setShader(new RadialGradient(cx, cy, rad,
                    withAlpha(WASH_COLOR[i], WASH[i][3]), withAlpha(WASH_COLOR[i], 0f), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, paint);
        }
        paint.setShader(null);
        // Three squares of 80 with gaps of 30 on a 512 ground, dead centre.
        float unit = Math.min(w, h) / 512f;
        float cell = 80f * unit;
        float gap = 30f * unit;
        float gridSide = cell * 3f + gap * 2f;
        float left = (w - gridSide) / 2f;
        float top = (h - gridSide) / 2f;
        float head = spin % RING.length;
        float toFace = settle;
        int[] pips = FACES[face - 1];
        for (int i = 0; i < 9; i++) {
            int ring = -1;
            for (int k = 0; k < RING.length; k++) if (RING[k] == i) ring = k;
            float spinner = 0f;
            if (ring >= 0) {
                float behind = ((head - ring) % RING.length + RING.length) % RING.length;
                spinner = Math.max(0f, Math.min(1f, 1f - behind / TAIL));
            }
            float pip = lit(pips, i) ? 1f : 0f;
            float level = Math.max(0f, Math.min(1f, spinner + (pip - spinner) * toFace));
            // A lit square swells a touch with the landing's overshoot.
            float pop = (pip > 0f && toFace > 1f) ? 1f + (toFace - 1f) * 0.6f : 1f;
            float side = cell * pop;
            float cx = left + (i % 3) * (cell + gap) + cell / 2f;
            float cy = top + (i / 3) * (cell + gap) + cell / 2f;
            if (level > 0f && !solid) {
                // The soft glow round a lit square (the original's radial, 0.45 at full, out to 1.05 sides).
                float gr = side * 1.05f;
                paint.setShader(new RadialGradient(cx, cy, gr,
                        withAlpha(0xFFFFFFFF, GLOW * level), withAlpha(0xFFFFFFFF, 0f), Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, gr, paint);
                paint.setShader(null);
            }
            paint.setColor(solid ? lerpColor(lerpColor(tone, 0xFF000000, 0.28f), lerpColor(tone, 0xFFFFFFFF, 0.82f), level)
                    : lerpColor(UNLIT, 0xFFFFFFFF, level));
            rect.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f);
            c.drawRoundRect(rect, side * 0.08f, side * 0.08f, paint);
        }
    }
}
