package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

/**
 * The original's page motion, in one place (MainActivity.kt: PAGE_SLIDE_MS, SETTINGS_FADE_MS, TAB_FADE_*, the
 * seekable page transition behind a predictive back swipe).
 *
 * Nothing here bounces: every page move is a tween on FastOutSlowIn. A back swipe SEEKS the transition (the value
 * follows the same curve as the move itself), letting go carries on from where the finger left it for the time that
 * is left, and giving up runs back in from * 340 ms. The only bounce in the original's back is a page closing into
 * the tile it grew out of (DetailPage's closeCurve) and a menu opening out again after a cancelled swipe.
 */
final class BackMotion {
    /** A page pushed or popped sideways (PAGE_SLIDE_MS). */
    static final int SLIDE_MS = 340;
    /** Settings closing over the tab it was opened from (SETTINGS_FADE_MS); opening takes 9/11 of it. */
    static final int SETTINGS_FADE_MS = 440;
    static final int SETTINGS_OPEN_MS = SETTINGS_FADE_MS * 9 / 11;
    /** A tab swap: the page leaving fades in 90 ms, then the new one fades and settles in from 0.96 over 220 ms. */
    static final int TAB_OUT_MS = 90;
    static final int TAB_IN_MS = 220;
    static final float TAB_IN_SCALE = 0.96f;
    /** The page under a pushed Stats page goes back a third of the width and down to this scale. */
    static final float UNDER_SCALE = 0.96f;
    /** detailBackProgress: a page held by a back swipe is at 1 - SOFT * progress. */
    static final float SOFT = 0.65f;
    /** How long the softness takes to leave once a swipe is let go, and to return once it is given up. */
    static final int SOFT_COMMIT_MS = 220;
    static final int SOFT_CANCEL_MS = 180;

    private static final PathInterpolator FOSI = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    private BackMotion() { }

    /** FastOutSlowInEasing, the default of every tween() in the original. */
    static float ease(float t) {
        return FOSI.getInterpolation(Math.max(0f, Math.min(1f, t)));
    }

    /** ease() the other way: the t whose eased value is e. */
    static float invEase(float e) {
        e = Math.max(0f, Math.min(1f, e));
        float lo = 0f, hi = 1f;
        for (int i = 0; i < 24; i++) {
            float mid = (lo + hi) / 2f;
            if (ease(mid) < e) lo = mid; else hi = mid;
        }
        return (lo + hi) / 2f;
    }

    /** "Reduce animation": every move lands at once and a back swipe is not drawn. */
    static boolean reduced() {
        return AppSettings.reduceNow;
    }

    interface Step {
        void at(float fraction);
    }

    /**
     * Runs a transition's fraction from [from] to [to] over [ms], linearly: the caller shapes it with ease(), as a
     * seekable transition's own animateTo carries on from where the swipe left it. [end] runs once at [to].
     */
    static ValueAnimator run(final float from, final float to, long ms, final Step step, final Runnable end) {
        final ValueAnimator va = ValueAnimator.ofFloat(from, to);
        va.setDuration(Math.max(1L, ms));
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                step.at((Float) a.getAnimatedValue());
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                step.at(to);
                if (end != null) end.run();
            }
        });
        va.start();
        return va;
    }

    /**
     * A swipe given up, from fraction [from]: it runs back to 0 over from * SLIDE_MS, the fraction falling as
     * from * (1 - ease(t)) (the original's cancel loop on the seekable transition).
     */
    static ValueAnimator back(final float from, final Step step, final Runnable end) {
        long ms = Math.round(from * SLIDE_MS);
        if (ms <= 0L) {
            step.at(0f);
            if (end != null) end.run();
            return null;
        }
        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(ms);
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                step.at(from * (1f - ease((Float) a.getAnimatedValue())));
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                step.at(0f);
                if (end != null) end.run();
            }
        });
        va.start();
        return va;
    }

    /**
     * Two pages side by side: slideInHorizontally / slideOutHorizontally by the full width, [e] being how far the
     * move has gone (0..1, already eased). Forward, the page arriving comes in from the right and the one leaving
     * goes off to the left; back is the reverse.
     */
    static void slide(View leaving, View arriving, float w, float e, boolean forward) {
        float dir = forward ? 1f : -1f;
        if (arriving != null) arriving.setTranslationX(dir * w * (1f - e));
        if (leaving != null) leaving.setTranslationX(-dir * w * e);
    }

    /** A picture of [v], laid over it in its parent (a FrameLayout), or null where one cannot be had. */
    /** Orders the two pages and caches them as GPU layers, so a frame only moves them. */
    static void pushStart(ImageView snap, View live, boolean forward) {
        if (forward && snap.getParent() instanceof FrameLayout) {
            FrameLayout p = (FrameLayout) snap.getParent();
            p.removeView(snap);
            p.addView(snap, p.indexOfChild(live));
        }
        GlassBackdropRegistry.frozen = true;
        snap.setBackgroundColor(0xFF000000);
        live.setBackgroundColor(0xFF000000);
        snap.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        live.setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }

    static void pushEnd(View live) {
        GlassBackdropRegistry.thaw();
        if (live == null) return;
        reset(live);
        live.setBackground(null);
        live.setLayerType(View.LAYER_TYPE_NONE, null);
    }

    static ImageView snapshotOver(View v) {
        try {
            if (v == null || v.getWidth() <= 0 || v.getHeight() <= 0 || !(v.getParent() instanceof FrameLayout)) return null;
            Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(b));
            ImageView iv = new ImageView(v.getContext());
            iv.setImageBitmap(b);
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            FrameLayout p = (FrameLayout) v.getParent();
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(v.getWidth(), v.getHeight());
            lp.leftMargin = v.getLeft();
            lp.topMargin = v.getTop();
            p.addView(iv, p.indexOfChild(v) + 1, lp);
            return iv;
        } catch (Throwable t) {
            return null;
        }
    }

    static void drop(ImageView iv) {
        if (iv != null && iv.getParent() instanceof ViewGroup) ((ViewGroup) iv.getParent()).removeView(iv);
    }

    static void reset(View v) {
        if (v == null) return;
        v.setTranslationX(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setAlpha(1f);
    }
}
