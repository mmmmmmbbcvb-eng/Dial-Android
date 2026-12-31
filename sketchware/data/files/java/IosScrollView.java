package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.ScrollView;

/**
 * A ScrollView with the original's feel: iOS rubber band at both ends (see [IosBounce]) and,
 * optionally, Home's dial page fling (DialPageFling.kt): let go on the dial page and the list
 * settles on the page or on what follows it, like turning a page; a fling that glides onto the
 * dial page is caught and settled the same way.
 */
public class IosScrollView extends ScrollView implements IosBounce.Host {

    /** Where what follows the first page rests, as a scroll offset. 0 = no page snapping now. */
    public interface PageSnap {
        int nextScroll();
    }

    private static final float PAGE_FLING_VELOCITY = 600f;

    private final IosBounce bounce = new IosBounce(this, this);
    private PageSnap snap;
    private boolean flingCalled;
    private ValueAnimator snapAnim;

    public IosScrollView(Context c) { this(c, null); }

    public IosScrollView(Context c, AttributeSet a) { this(c, a, 0); }

    public IosScrollView(Context c, AttributeSet a, int d) {
        super(c, a, d);
        super.setOverScrollMode(OVER_SCROLL_NEVER);
    }

    @Override public void setOverScrollMode(int mode) { super.setOverScrollMode(OVER_SCROLL_NEVER); }

    public void setPageSnap(PageSnap s) { snap = s; }

    /** The pull past the top shows at most [px] (a page that refreshes when it is pulled to the limit). */
    public void setTopPullLimit(float px) { bounce.setStartLimit(px); }

    /** Told when a finger lets go of a page that is held pulled past its top. */
    public void setOnTopRelease(IosBounce.Release r) { bounce.setRelease(r); }

    /** Leaves the pull past the top to the page (Home's pull to refresh). */
    public void setBlockTopBounce(boolean b) { bounce.setBlockStart(b); }

    // ---- Host
    @Override public boolean superDispatch(MotionEvent e) { return super.dispatchTouchEvent(e); }
    @Override public float position() { return getScrollY(); }
    @Override public boolean vertical() { return true; }
    @Override public float extent() { return getHeight(); }
    @Override public void applyTranslation(float t) {
        View c = getChildAt(0);
        if (c != null) c.setTranslationY(t);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            stopSnap();
            flingCalled = false;
        }
        boolean r = bounce.dispatch(ev);
        if (a == MotionEvent.ACTION_UP && snap != null && !flingCalled && bounce.pull() == 0f) {
            float[] st = straddle();
            if (st != null) settlePage(st, 0f);
        }
        return r;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (super.onInterceptTouchEvent(e)) return true;
        return bounce.wantsCapture(e);
    }

    @Override public void fling(int velocityY) {
        flingCalled = true;
        if (snap != null && bounce.pull() == 0f) {
            float[] st = straddle();
            if (st != null) {
                settlePage(st, velocityY);
                return;
            }
        }
        bounce.onFling();
        super.fling(velocityY);
    }

    @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
        super.onScrollChanged(l, t, ol, ot);
        if (bounce == null) return;
        bounce.onScrolled(t - ot);
        if (snap != null && bounce.isFlinging() && !bounce.isTouching() && snapAnim == null) {
            float[] st = straddle();
            if (st != null) {
                // the glide has reached the dial page: stop it and settle on the side it would have shown more of
                float v = -bounce.lastVelocity();
                bounce.cancelFling();
                smoothScrollBy(0, 0);
                float lands = v * 0.32f;
                float toTop = st[0], toNext = st[1];
                float target = lands > (toTop + toNext) / 2f ? toNext : toTop;
                springScroll(target, v);
            }
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopSnap();
        super.onDetachedFromWindow();
    }

    /** {toTop, toNext}: the scrolls that bring the page back to rest / bring what follows it to rest. Null off the page. */
    private float[] straddle() {
        int next = snap.nextScroll();
        int s = getScrollY();
        if (next <= 0 || s < 0 || s >= next) return null;
        return new float[]{-s, next - s};
    }

    private void settlePage(float[] st, float v) {
        float toTop = st[0], toNext = st[1];
        boolean forward;
        if (v > PAGE_FLING_VELOCITY) forward = true;
        else if (v < -PAGE_FLING_VELOCITY) forward = false;
        else forward = -toTop > (toNext - toTop) / 3f;
        springScroll(forward ? toNext : toTop, v);
    }

    private void stopSnap() {
        if (snapAnim != null) {
            ValueAnimator a = snapAnim;
            snapAnim = null;
            a.removeAllListeners();
            a.cancel();
        }
    }

    /** Spring.StiffnessMediumLow (400), no bounce, from the current offset by [target] px with [v0] px/s. */
    private void springScroll(final float target, final float v0) {
        stopSnap();
        if (Math.abs(target) < 1f) return;
        final int start = getScrollY();
        final float w = 20f;
        final float A = -target;
        final float B = v0 + w * A;
        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        snapAnim = va;
        va.setDuration(1200);
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator an) {
                float t = an.getAnimatedFraction() * 1.2f;
                float x = target + (A + B * t) * (float) Math.exp(-w * t);
                scrollTo(getScrollX(), start + Math.round(x));
                if (t > 0.05f && Math.abs(x - target) < 0.5f) an.cancel();
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) {
                if (snapAnim == va) snapAnim = null;
                scrollTo(getScrollX(), start + Math.round(target));
            }
        });
        va.start();
    }
}
