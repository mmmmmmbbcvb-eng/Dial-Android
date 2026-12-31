package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.LinearInterpolator;

/**
 * The original Dial's iOS overscroll (IosOverscroll.kt), for plain Views.
 *
 * - While a finger drags past an edge the content follows a UIKit rubber band:
 *   offset = (1 - 1 / (pull * 0.55 / size + 1)) * size / 0.55.
 * - Pulling back first pays the stretch down, then the list scrolls (the finger never "skips").
 * - On release, and when a fling runs into an edge, the stretch is a critically damped spring
 *   (stiffness 247, or 130 above 5000 px/s) with the leftover velocity (capped at 10000 px/s).
 *
 * One instance per scroll view. The view forwards dispatchTouchEvent, onInterceptTouchEvent,
 * fling and its scroll callbacks here.
 */
public class IosBounce {

    public interface Host {
        boolean superDispatch(MotionEvent e);
        /** Scroll offset along the axis; grows toward the end of the content. */
        float position();
        boolean vertical();
        /** Container size along the axis, for the rubber band. */
        float extent();
        /** Moves the content by [t] px along the axis (0 = at rest). */
        void applyTranslation(float t);
    }

    private static final float RUBBER = 0.55f;
    private static final float MAX_VELOCITY = 10000f;
    private static final float FAST_VELOCITY = 5000f;
    private static final float STIFF_NORMAL = 247f;
    private static final float STIFF_FAST = 130f;

    private final View view;
    private final Host host;
    private final int slop;

    private float pull;
    private boolean touching, dragging, capture, flinging, settling;
    private float downPos, lastPos, offset;
    private int activeId = -1;
    private VelocityTracker vt;
    private ValueAnimator anim;
    private long lastT;
    private float lastVel;
    private boolean blockStart;
    /** > 0: the pull past the start edge never shows more than this many px (a soft ceiling, tanh), see [setStartLimit]. */
    private float startLimit;
    private Release release;

    /** The finger let go while the page was held pulled past its start edge. */
    public interface Release {
        void onRelease(boolean cancelled, float shown);
    }

    public IosBounce(View view, Host host) {
        this.view = view;
        this.host = host;
        Context c = view.getContext();
        this.slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    public float pull() { return pull; }

    /** Caps what the pull past the start edge shows: it follows the finger at first and leans on [px] without passing it. */
    public void setStartLimit(float px) { startLimit = px; }

    public void setRelease(Release r) { release = r; }

    /** True where something else owns the pull past the start edge (Home's pull to refresh). */
    public void setBlockStart(boolean b) { blockStart = b; }

    public boolean isTouching() { return touching; }

    public boolean isFlinging() { return flinging; }

    /** Velocity estimate in finger space (px/s, positive = content moving toward the start), while flinging. */
    public float lastVelocity() { return lastVel; }

    public void onFling() {
        flinging = true;
        lastVel = 0f;
        lastT = System.nanoTime();
    }

    public void cancelFling() { flinging = false; }

    public static float band(float raw, float size) {
        float dim = size > 0f ? size : 2000f;
        float d = Math.abs(raw);
        float banded = (1f - 1f / (d * RUBBER / dim + 1f)) * dim / RUBBER;
        return raw < 0f ? -banded : banded;
    }

    private float coord(MotionEvent e, int idx) {
        boolean v = host.vertical();
        float base = v ? e.getRawY() : e.getRawX();
        if (idx == 0) return base;
        return base + (v ? e.getY(idx) - e.getY() : e.getX(idx) - e.getX());
    }

    private boolean canScroll(int direction) {
        return host.vertical() ? view.canScrollVertically(direction) : view.canScrollHorizontally(direction);
    }

    private float shown() {
        if (startLimit > 0f && pull > 0f) return startLimit * (float) Math.tanh(0.9f * pull / startLimit);
        return band(pull, host.extent());
    }

    private void apply() { host.applyTranslation(shown()); }

    public boolean wantsCapture(MotionEvent e) {
        return e.getActionMasked() == MotionEvent.ACTION_MOVE && dragging && (capture || pull != 0f);
    }

    public boolean dispatch(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            stopSettle();
            touching = true;
            dragging = false;
            capture = false;
            flinging = false;
            offset = 0f;
            lastVel = 0f;
            activeId = ev.getPointerId(0);
            downPos = lastPos = coord(ev, 0);
            if (vt != null) vt.recycle();
            vt = VelocityTracker.obtain();
        }
        if (vt != null) vt.addMovement(ev);

        float remaining = 0f;
        if (a == MotionEvent.ACTION_POINTER_DOWN) {
            int i = ev.getActionIndex();
            activeId = ev.getPointerId(i);
            lastPos = coord(ev, i);
        } else if (a == MotionEvent.ACTION_POINTER_UP) {
            int i = ev.getActionIndex();
            if (ev.getPointerId(i) == activeId) {
                int n = i == 0 ? 1 : 0;
                activeId = ev.getPointerId(n);
                lastPos = coord(ev, n);
            }
        } else if (a == MotionEvent.ACTION_MOVE) {
            int idx = ev.findPointerIndex(activeId);
            if (idx < 0) idx = 0;
            float p = coord(ev, idx);
            if (!dragging) {
                if (Math.abs(p - downPos) > slop) {
                    dragging = true;
                    lastPos = p;
                }
            } else {
                float d = p - lastPos;
                lastPos = p;
                float absorb = 0f;
                if (pull != 0f && d != 0f && Math.signum(pull) != Math.signum(d)) {
                    float target = pull + d;
                    float next = Math.signum(target) != Math.signum(pull) ? 0f : target;
                    absorb = next - pull;
                    pull = next;
                    remaining = d - absorb;
                    apply();
                } else {
                    remaining = d;
                }
                offset += absorb;
            }
        }

        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) touching = false;

        MotionEvent send = ev;
        if (offset != 0f) {
            send = MotionEvent.obtain(ev);
            if (host.vertical()) send.offsetLocation(0f, -offset); else send.offsetLocation(-offset, 0f);
        }
        float before = host.position();
        boolean r = host.superDispatch(send);
        if (send != ev) send.recycle();

        if (a == MotionEvent.ACTION_MOVE && dragging && remaining != 0f) {
            float consumed = -(host.position() - before);
            float leftover = remaining - consumed;
            boolean atEdge = !canScroll(remaining > 0f ? -1 : 1);
            boolean blocked = blockStart && remaining > 0f;
            if (atEdge && !blocked && Math.abs(leftover) >= 0.5f && Math.signum(leftover) == Math.signum(remaining)) {
                pull += leftover;
                capture = true;
                apply();
            }
        }

        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            float v = 0f;
            if (vt != null) {
                vt.computeCurrentVelocity(1000, MAX_VELOCITY);
                int id = ev.findPointerIndex(activeId) < 0 ? ev.getPointerId(0) : activeId;
                v = host.vertical() ? vt.getYVelocity(id) : vt.getXVelocity(id);
                vt.recycle();
                vt = null;
            }
            dragging = false;
            capture = false;
            offset = 0f;
            if (pull != 0f) {
                flinging = false;
                if (pull > 0f && release != null) {
                    try { release.onRelease(a == MotionEvent.ACTION_CANCEL, shown()); } catch (Throwable ignored) { }
                }
                settle(a == MotionEvent.ACTION_CANCEL ? 0f : v);
            }
        }
        return r;
    }

    /** Called with every scroll step (delta > 0 toward the end of the content). */
    public void onScrolled(float delta) {
        long now = System.nanoTime();
        float dt = (now - lastT) / 1e9f;
        lastT = now;
        if (flinging && dt >= 0.08f) flinging = false; // the scroller went quiet: a stale fling
        if (!flinging || touching || settling || pull != 0f || delta == 0f) return;
        boolean atStart = !canScroll(-1);
        boolean atEnd = !canScroll(1);
        if ((delta < 0f && atStart) || (delta > 0f && atEnd)) {
            flinging = false;
            if (Math.abs(lastVel) > 100f && !(blockStart && delta < 0f)) settle(lastVel);
            return;
        }
        if (dt > 0.001f && dt < 0.08f) lastVel = -delta / dt;
    }

    private void stopSettle() {
        if (anim != null) {
            ValueAnimator a = anim;
            anim = null;
            a.removeAllListeners();
            a.cancel();
        }
        settling = false;
    }

    /** Critically damped spring from the current pull to rest, starting with [v0] px/s. */
    public void settle(float v0) {
        stopSettle();
        final float x0 = pull;
        final float v = Math.max(-MAX_VELOCITY, Math.min(MAX_VELOCITY, v0));
        if (x0 == 0f && Math.abs(v) < 1f) return;
        final float k = Math.abs(v) > FAST_VELOCITY ? STIFF_FAST : STIFF_NORMAL;
        final float w = (float) Math.sqrt(k);
        settling = true;
        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        anim = va;
        va.setDuration(2000);
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator an) {
                float t = an.getAnimatedFraction() * 2f;
                float x = (x0 + (v + w * x0) * t) * (float) Math.exp(-w * t);
                pull = x;
                apply();
                if (t > 0.1f && Math.abs(x) < 0.2f) an.cancel();
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) {
                if (anim == va) anim = null;
                settling = false;
                pull = 0f;
                apply();
            }
        });
        va.start();
    }
}
