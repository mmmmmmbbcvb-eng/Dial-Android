package com.my.dial;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.os.SystemClock;
import android.view.View;

/**
 * How a page laid over the tabs (Stats, Spotify, Downloads, Settings) comes in, goes out and follows a back swipe,
 * as the original's pages do (MainActivity.kt, the AnimatedContent transitionSpec and the seekable page transition):
 *
 *   PUSH  - Stats: the page slides in from the right and fades in over 340 ms while the page under goes back a third
 *           of the width, down to 0.96 and out. Back reverses it, and the swipe seeks it.
 *   SLIDE - Library's pages (Spotify, Downloads): both pages slide the full width, side by side.
 *   FADE  - Settings itself over its tab: it fades in over 360 ms and out over 440 ms; the swipe fades it and
 *           softens it (1 - 0.65 * progress) while the tab comes back under it.
 *
 * No bounce anywhere: every curve is FastOutSlowIn.
 */
final class OverlayMotion {
    /** The page a swipe drives, as DialActivity sees it. */
    interface BackSwipe {
        void swipeMove(float p);
        void swipeCommit();
        void swipeCancel();
    }

    static final int PUSH = 0, SLIDE = 1, FADE = 2, PAGE = 3;

    private final Activity act;
    private final int style;
    private ValueAnimator anim;
    /** How far in the page is (1 open, 0 gone), as last drawn. */
    private float cur = 1f;
    private boolean swiping;
    private float swipeF;

    OverlayMotion(Activity a, int style) {
        this.act = a;
        this.style = style;
    }

    private View under() {
        return act.findViewById(R.id.pages);
    }

    private float widthOf(View layer) {
        int w = layer.getWidth();
        return w > 0 ? w : act.getResources().getDisplayMetrics().widthPixels;
    }

    private void place(View layer, float e, float soft) {
        cur = e;
        float w = widthOf(layer);
        View u = under();
        if (style == PUSH) {
            layer.setTranslationX(w * (1f - e));
            layer.setAlpha(e);
            if (u != null) {
                u.setTranslationX(-w / 3f * e);
                float s = 1f - (1f - BackMotion.UNDER_SCALE) * e;
                u.setScaleX(s);
                u.setScaleY(s);
                u.setAlpha(1f - e);
            }
        } else if (style == SLIDE) {
            layer.setTranslationX(w * (1f - e));
            layer.setAlpha(1f);
            if (u != null) {
                u.setTranslationX(-w * e);
                u.setScaleX(1f);
                u.setScaleY(1f);
                u.setAlpha(1f);
            }
        } else if (style == PAGE) {
            // an opaque page sliding in over the tabs, which drift back a little under it
            layer.setTranslationX(w * (1f - e));
            layer.setAlpha(1f);
            if (u != null) {
                u.setTranslationX(-w * 0.3f * e);
                u.setScaleX(1f);
                u.setScaleY(1f);
                u.setAlpha(1f - 0.5f * e);
            }
        } else {
            layer.setTranslationX(0f);
            layer.setAlpha(e * soft);
            if (u != null) u.setAlpha(1f - e);
        }
    }

    private void clearUnder() {
        BackMotion.reset(under());
    }

    private void settle(View layer) {
        cur = 1f;
        layer.setTranslationX(0f);
        layer.setAlpha(1f);
        clearUnder();
    }

    private void stop() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    /** Stops everything and puts the page under back as it was (the page is going away at once). */
    void reset() {
        stop();
        swiping = false;
        cur = 1f;
        clearUnder();
    }

    /** The page has just been added: it comes in. */
    void in(final View layer) {
        stop();
        swiping = false;
        if (BackMotion.reduced()) {
            settle(layer);
            return;
        }
        place(layer, 0f, 1f);
        anim = BackMotion.run(0f, 1f, style == FADE ? BackMotion.SETTINGS_OPEN_MS : BackMotion.SLIDE_MS, new BackMotion.Step() {
            @Override public void at(float f) { place(layer, BackMotion.ease(f), 1f); }
        }, new Runnable() {
            @Override public void run() { anim = null; settle(layer); }
        });
    }

    /** Back by a button or the key: it goes out, from wherever it is now. */
    void out(final View layer, final Runnable end) {
        stop();
        swiping = false;
        if (BackMotion.reduced()) {
            clearUnder();
            end.run();
            return;
        }
        // the fraction at which 1 - ease(f) is where the page is now
        run(layer, BackMotion.invEase(1f - cur), 0f, end);
    }

    private void run(final View layer, float f0, final float softP, final Runnable end) {
        final int total = style == FADE ? BackMotion.SETTINGS_FADE_MS : BackMotion.SLIDE_MS;
        final long t0 = SystemClock.uptimeMillis();
        anim = BackMotion.run(f0, 1f, Math.round((1f - f0) * total), new BackMotion.Step() {
            @Override public void at(float f) {
                float soft = 1f;
                if (style == FADE && softP > 0f) {
                    float k = Math.min(1f, (SystemClock.uptimeMillis() - t0) / (float) BackMotion.SOFT_COMMIT_MS);
                    soft = 1f - BackMotion.SOFT * softP * (1f - k);
                }
                place(layer, 1f - BackMotion.ease(f), soft);
            }
        }, new Runnable() {
            @Override public void run() {
                anim = null;
                clearUnder();
                end.run();
            }
        });
    }

    /** A back swipe held on the page, 0..1. */
    void swipe(View layer, float p) {
        if (!swiping) {
            stop();
            swiping = true;
        }
        p = Math.max(0f, Math.min(1f, p));
        swipeF = p;
        place(layer, 1f - BackMotion.ease(p), style == FADE ? 1f - BackMotion.SOFT * p : 1f);
    }

    /** The swipe was let go: the move carries on from where the finger left it, for the time that is left. */
    void commit(View layer, Runnable end) {
        float f0 = swiping ? swipeF : 0f;
        swiping = false;
        stop();
        if (BackMotion.reduced()) {
            clearUnder();
            end.run();
            return;
        }
        run(layer, f0, f0, end);
    }

    /** The swipe was given up: the page slides back in over from * 340 ms. */
    void cancel(final View layer) {
        if (!swiping) return;
        swiping = false;
        final float from = swipeF;
        stop();
        anim = BackMotion.back(from, new BackMotion.Step() {
            @Override public void at(float f) {
                place(layer, 1f - BackMotion.ease(f), style == FADE ? 1f - BackMotion.SOFT * f : 1f);
            }
        }, new Runnable() {
            @Override public void run() { anim = null; settle(layer); }
        });
        if (anim == null) settle(layer);
    }
}
