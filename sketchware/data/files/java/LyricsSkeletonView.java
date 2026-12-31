package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** The lyrics placeholder (Dial's lyrics skeleton): rounded bars in verses with a soft sheen sweeping across. */
public class LyricsSkeletonView extends View {
    private static final float[][] VERSES = {
            {0.97f, 0.54f}, {0.92f, 1.00f, 0.41f}, {0.68f}, {0.95f, 0.73f}, {0.89f, 1.00f, 0.37f}};
    private final float d;
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private ValueAnimator anim;
    private float phase;
    private int ink = 0xFFFFFFFF;

    public LyricsSkeletonView(Context c) { this(c, null); }

    public LyricsSkeletonView(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
    }

    public void setInk(int color) { ink = color; invalidate(); }

    @Override public void onVisibilityAggregated(boolean isVisible) {
        super.onVisibilityAggregated(isVisible);
        if (isVisible) start(); else stop();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isShown()) start();
    }

    @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }

    private void start() {
        if (anim != null) return;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(1400);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { phase = (Float) a.getAnimatedValue(); invalidate(); }
        });
        anim.start();
    }

    private void stop() {
        if (anim != null) { anim.cancel(); anim = null; }
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth() - 60f * d;
        if (w <= 0f) return;
        float x0 = 30f * d, y = 21f * d, bar = 26f * d, pitch = 41f * d, gap = 20f * d;
        float band = w * 0.55f;
        float sx = -band + (w + band * 2f) * phase + x0;
        sheen.setShader(new LinearGradient(sx, 0, sx + band, 0,
                new int[]{0x00FFFFFF & ink, (ink & 0x00FFFFFF) | 0x26000000, 0x00FFFFFF & ink},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        base.setColor((ink & 0x00FFFFFF) | 0x1F000000);
        for (int g = 0; g < VERSES.length; g++) {
            for (int i = 0; i < VERSES[g].length; i++) {
                if (y > getHeight()) return;
                r.set(x0, y, x0 + w * VERSES[g][i], y + bar);
                canvas.drawRoundRect(r, 8f * d, 8f * d, base);
                canvas.drawRoundRect(r, 8f * d, 8f * d, sheen);
                y += pitch;
            }
            y += gap;
        }
    }
}
