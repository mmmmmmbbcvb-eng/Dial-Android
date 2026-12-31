package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

/**
 * The artist page's favourite star (the original's LikeHeart with star icons): starring pops it in filled
 * and yellow (0 -> 1.2 -> 1) with a ring of eight short lines bursting off it, then it settles back to
 * white. Taking the star back is instant.
 */
public class StarGlyphView extends View {
    private static final int YELLOW = 0xFFFFCC00, YELLOW_BRIGHT = 0xFFFFE680, INK = Color.WHITE;
    private static final long MS = 1100L;

    private final float d;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PathInterpolator ease = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    private final Drawable filled, outline;
    private boolean starred;
    private float p = 1f;               // burst progress; 1 = at rest
    private ValueAnimator anim;

    public StarGlyphView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        filled = c.getDrawable(R.drawable.ic_star_rounded).mutate();
        outline = c.getDrawable(R.drawable.ic_star_border_rounded).mutate();
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
    }

    public boolean isStarred() { return starred; }

    /** Shows the state as it is, with no animation. */
    public void setStarred(boolean on) {
        if (anim != null) anim.cancel();
        starred = on;
        p = 1f;
        invalidate();
    }

    /** The state after a tap: starring plays the burst, unstarring cuts a running one short. */
    public void toggleTo(boolean on) {
        setStarred(on);
        if (!on) return;
        p = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(MS);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                p = a.getAnimatedFraction();
                invalidate();
            }
        });
        anim.start();
    }

    private static float segment(float p, float from, float to) {
        return Math.max(0f, Math.min(1f, (p - from) / (to - from)));
    }

    private float popScale(float q) {
        if (q >= 1f) return 1f;
        if (q < 0.25f) return 1.2f * ease.getInterpolation(segment(q, 0f, 0.25f));
        if (q < 0.5f) return 1.2f - 0.2f * ease.getInterpolation(segment(q, 0.25f, 0.5f));
        return 1f;
    }

    private static int mix(int a, int b, float t) {
        return Color.argb(255,
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    private void drawBurst(Canvas c, float cx, float cy, float half) {
        float t = segment(p, 0.08f, 0.5f);
        if (t <= 0f || t >= 1f) return;
        float grow = ease.getInterpolation(t);
        float alpha = t < 0.5f ? 1f : 1f - (t - 0.5f) * 2f;
        float outer = half * (0.75f + 0.65f * grow);
        float length = half * 0.32f * (1f - grow * 0.6f);
        line.setStrokeWidth(half * 2f * 0.08f);
        line.setColor(mix(YELLOW, YELLOW_BRIGHT, alpha * 0.5f));
        line.setAlpha(Math.round(255 * alpha));
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45 + 22.5);
            float reach = i % 2 == 0 ? outer : outer * 0.88f;
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            c.drawLine(cx + ca * (reach - length), cy + sa * (reach - length), cx + ca * reach, cy + sa * reach, line);
        }
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        int half = Math.round(11f * d);                 // a 22dp glyph
        boolean playing = p < 1f;
        if (playing) drawBurst(c, cx, cy, half);
        int color = INK;
        if (playing) {
            float bright = p < 0.5f ? segment(p, 0.2f, 0.5f) : 1f - segment(p, 0.5f, 0.65f);
            int flash = mix(YELLOW, YELLOW_BRIGHT, bright * 0.6f);
            color = mix(flash, INK, ease.getInterpolation(segment(p, 0.62f, 1f)));
        }
        Drawable star = starred || playing ? filled : outline;
        star.setBounds(Math.round(cx) - half, Math.round(cy) - half, Math.round(cx) + half, Math.round(cy) + half);
        star.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        float s = popScale(p);
        c.save();
        c.scale(s, s, cx, cy);
        star.draw(c);
        c.restore();
    }
}
