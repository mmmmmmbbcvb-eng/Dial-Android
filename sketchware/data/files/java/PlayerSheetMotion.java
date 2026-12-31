package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Where the player stands while the app moves it, as the original's PlayerSheetMotion: every open and close is the
 * same critically damped spring (stiffness 195, never bounces, leaves briskly and settles slowly), carrying on at
 * the speed the finger left it. [held] is how far below fully open the player is, from 0 to the dock's travel.
 */
final class PlayerSheetMotion {
    private static final float SLIDE_STIFFNESS = 195f;
    private static final float SETTLED_PX = 0.5f;
    private static final float BACK_PEEK_FRACTION = 0.3f;
    private static final float REVEAL_FRACTION = 0.8f;

    interface Host {
        /** The player has finished going down: hide it. */
        void onGone();
    }

    private final PlayerDock dock;
    private final View layer;
    private final Host host;
    private final float flingVelocity;
    private ValueAnimator anim;
    private float held;
    private boolean closing, pulling;
    private long pullStartNanos;
    private float pullStartAt;

    PlayerSheetMotion(PlayerDock dock, View layer, Host host, float density) {
        this.dock = dock;
        this.layer = layer;
        this.host = host;
        flingVelocity = 400f * density;
    }

    float held() { return held; }

    boolean isClosing() { return closing; }

    private void cancel() {
        if (anim != null) { anim.cancel(); anim = null; }
    }

    private void put(float h) {
        held = Math.max(0f, Math.min(dock.travel(), h));
        dock.apply(held);
    }

    /** A tap on the mini player: up from the pill, or back up from wherever a close had got to. */
    void open() {
        cancel();
        boolean resume = closing && layer.getVisibility() == View.VISIBLE && dock.isFrozen();
        closing = false;
        dock.freeze();
        final float from = resume ? held : dock.travel();
        layer.setVisibility(View.VISIBLE);
        put(from);
        // the player's views need a frame to be laid out before the first stretch of the slide has anything to move
        layer.post(new Runnable() {
            @Override public void run() { slide(from, 0f, 0f, null); }
        });
    }

    /** Whatever asks for the player to go (back, a tap, a flick), this is how it goes. */
    void close() {
        if (closing) return;
        closing = true;
        cancel();
        dock.freeze();
        // the pill may sit somewhere else than where the player left it: go down onto where it is now
        float k = dock.refresh();
        float from = layer.getVisibility() == View.VISIBLE ? held * k : 0f;
        slide(from, dock.travel(), 0f, new Runnable() {
            @Override public void run() { gone(); }
        });
    }

    private void gone() {
        closing = false;
        layer.setVisibility(View.GONE);
        dock.finish();
        host.onGone();
    }

    /** A predictive back swipe, [p] 0..1: the player follows it part of the way down. */
    void backProgress(float p) {
        if (closing) return;
        cancel();
        dock.freeze();
        put(dock.travel() * BACK_PEEK_FRACTION * Math.max(0f, Math.min(1f, p)));
    }

    /** The back swipe was abandoned: back up to fully open. */
    void backCancelled() {
        if (closing) return;
        slide(held, 0f, 0f, null);
    }

    /** A back swipe on a page the player opened starts: the player is raised from the mini player. */
    void revealStart() {
        cancel();
        closing = false;
        dock.freeze();
        layer.setVisibility(View.VISIBLE);
        put(dock.travel());
    }

    void revealProgress(float p) {
        cancel();
        put(dock.travel() * (1f - REVEAL_FRACTION * Math.max(0f, Math.min(1f, p))));
    }

    void revealCommit() { slide(held, 0f, 0f, null); }

    void revealCancel() { close(); }

    // ------------------------------------------------------------ a finger pulling the open player down

    void pull(float dy) {
        if (closing) return;
        if (!pulling) {
            cancel();
            dock.freeze();
            pulling = true;
            pullStartAt = held;
            pullStartNanos = System.nanoTime();
        }
        put(dy);
    }

    /** The finger lifted: the player goes home or goes, with the speed the finger had. Returns true when it goes. */
    boolean release(float velocity) {
        if (!pulling) return false;
        pulling = false;
        float k = dock.refresh();
        held *= k;
        pullStartAt *= k;
        float travel = dock.travel();
        float seconds = (System.nanoTime() - pullStartNanos) / 1e9f;
        float average = seconds > 0f ? (held - pullStartAt) / seconds : 0f;
        float speed = Math.abs(average) > Math.abs(velocity) ? average : velocity;
        boolean flick = Math.abs(speed) >= flingVelocity;
        boolean stay = flick ? speed < 0f : held < travel / 2f;
        if (stay) {
            slide(held, 0f, speed, null);
            return false;
        }
        closing = true;
        slide(held, travel, speed, new Runnable() {
            @Override public void run() { gone(); }
        });
        return true;
    }

    // ------------------------------------------------------------ the spring

    private void slide(final float from, final float to, float velocity, final Runnable end) {
        cancel();
        final float w = (float) Math.sqrt(SLIDE_STIFFNESS);
        final float a = from - to;
        final float b = velocity + w * a;
        float tEnd = 2.5f;
        for (float t = 0f; t < 2.5f; t += 0.008f) {
            double e = Math.exp(-w * t);
            double x = (a + b * t) * e;
            double v = (b - w * (a + b * t)) * e;
            if (Math.abs(x) < SETTLED_PX && Math.abs(v) < 20f) { tEnd = t; break; }
        }
        final float seconds = tEnd;
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setInterpolator(new LinearInterpolator());
        va.setDuration((long) (seconds * 1000f) + 16L);
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator animation) {
                float t = Math.min(seconds, animation.getAnimatedFraction() * (seconds + 0.016f));
                double x = to + (a + b * t) * Math.exp(-w * t);
                put((float) x);
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator animation) { cancelled = true; }
            @Override public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                put(to);
                anim = null;
                if (end != null) end.run();
            }
        });
        anim = va;
        va.start();
    }
}
