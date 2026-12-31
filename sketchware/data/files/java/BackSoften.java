package com.my.dial;

import android.animation.ValueAnimator;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * A back swipe held on a page: the page fades as the finger goes (the original's detailBackProgress:
 * alpha 1 - 0.65 p; its source says "a fade only: no blur, which drew a whole page's worth each frame"),
 * and comes back if the swipe is given up.
 */
public final class BackSoften {
    public static final float FADE = 0.65f;
    /** Blur at a full swipe, in dp. The original has none (fade only), so neither does this. */
    public static final float BLUR_DP = 0f;

    private BackSoften() { }

    public static void apply(View v, float p) {
        if (v == null) return;
        p = Math.max(0f, Math.min(1f, p));
        v.animate().cancel();
        v.setAlpha(1f - FADE * p);
        blur(v, p);
    }

    /** Given up: back into focus. */
    public static void release(final View v) {
        if (v == null) return;
        v.animate().cancel();
        final float a0 = v.getAlpha();
        final float p0 = Math.max(0f, Math.min(1f, (1f - a0) / FADE));
        ValueAnimator va = ValueAnimator.ofFloat(p0, 0f);
        va.setDuration(320);
        va.setInterpolator(new PathInterpolator(0.32f, 0.72f, 0f, 1f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator an) {
                float p = (Float) an.getAnimatedValue();
                v.setAlpha(1f - FADE * p);
                blur(v, p);
            }
        });
        va.start();
    }

    /** Takes the blur off (the page is about to close on its own animation). */
    public static void clearBlur(View v) {
        if (v != null && Build.VERSION.SDK_INT >= 31) v.setRenderEffect(null);
    }

    private static void blur(View v, float p) {
        if (Build.VERSION.SDK_INT < 31 || BLUR_DP <= 0f) return;
        float r = BLUR_DP * v.getResources().getDisplayMetrics().density * p;
        if (r < 0.5f) v.setRenderEffect(null);
        else v.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
    }
}
