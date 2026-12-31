package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** The Stats page's pages, side by side, turned by a sideways drag. */
public class ShelfPager extends FrameLayout {

    public interface Listener {
        /** [pos] is the page in view, in between while it moves. */
        void moved(float pos);
        void settling(int page);
    }

    private final Listener listener;
    private final int slop;
    private float pos, downX, downY, downPos;
    private int page;
    private boolean dragging, locked;
    private VelocityTracker tracker;
    private ValueAnimator anim;

    public ShelfPager(Context c, Listener l) {
        super(c);
        listener = l;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    public int page() { return page; }

    public void setLocked(boolean v) { locked = v; }

    public void go(int to, boolean animate) {
        to = Math.max(0, Math.min(getChildCount() - 1, to));
        if (anim != null) anim.cancel();
        if (to != page) {
            page = to;
            listener.settling(to);
        }
        if (!animate || getWidth() == 0) {
            pos = to;
            place();
            return;
        }
        anim = ValueAnimator.ofFloat(pos, to);
        anim.setDuration(460);
        anim.setInterpolator(new PathInterpolator(0.65f, 0f, 0.35f, 1f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                pos = (Float) a.getAnimatedValue();
                place();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { anim = null; }
        });
        anim.start();
    }

    private void place() {
        int w = getWidth();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.setTranslationX((i - pos) * w);
            v.setVisibility(Math.abs(i - pos) < 0.999f ? VISIBLE : INVISIBLE);
        }
        listener.moved(pos);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        place();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (locked) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE: {
                float dx = Math.abs(e.getX() - downX), dy = Math.abs(e.getY() - downY);
                if (dx > slop * 2 && dx > dy * 1.5f) {
                    start(e);
                    return true;
                }
                break;
            }
            default:
                break;
        }
        return false;
    }

    private void start(MotionEvent e) {
        if (anim != null) anim.cancel();
        dragging = true;
        downX = e.getX();
        downPos = pos;
        tracker = VelocityTracker.obtain();
        tracker.addMovement(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (locked) return false;
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            downX = e.getX();
            downY = e.getY();
            return true;
        }
        if (!dragging) {
            if (a == MotionEvent.ACTION_MOVE && Math.abs(e.getX() - downX) > slop * 2) start(e);
            return true;
        }
        tracker.addMovement(e);
        float w = Math.max(1, getWidth());
        if (a == MotionEvent.ACTION_MOVE) {
            float n = downPos - (e.getX() - downX) / w;
            float last = getChildCount() - 1;
            if (n < 0) n *= 0.35f;
            if (n > last) n = last + (n - last) * 0.35f;
            pos = n;
            place();
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            tracker.computeCurrentVelocity(1000);
            float v = tracker.getXVelocity();
            tracker.recycle();
            tracker = null;
            dragging = false;
            int to = Math.round(pos);
            float density = getResources().getDisplayMetrics().density;
            if (to == page && Math.abs(v) > 400 * density) to = page + (v < 0 ? 1 : -1);
            go(to, true);
        }
        return true;
    }
}
