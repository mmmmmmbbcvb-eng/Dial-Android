package com.my.dial;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;

/** A HorizontalScrollView with the original's iOS rubber band (see [IosBounce]), for shelves and chip rows. */
public class IosHScrollView extends HorizontalScrollView implements IosBounce.Host {

    private final IosBounce bounce = new IosBounce(this, this);

    public IosHScrollView(Context c) { this(c, null); }

    public IosHScrollView(Context c, AttributeSet a) { this(c, a, 0); }

    public IosHScrollView(Context c, AttributeSet a, int d) {
        super(c, a, d);
        super.setOverScrollMode(OVER_SCROLL_NEVER);
    }

    @Override public void setOverScrollMode(int mode) { super.setOverScrollMode(OVER_SCROLL_NEVER); }

    @Override public boolean superDispatch(MotionEvent e) { return super.dispatchTouchEvent(e); }
    @Override public float position() { return getScrollX(); }
    @Override public boolean vertical() { return false; }
    @Override public float extent() { return getWidth(); }
    @Override public void applyTranslation(float t) {
        View c = getChildAt(0);
        if (c != null) c.setTranslationX(t);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) { return bounce.dispatch(ev); }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (super.onInterceptTouchEvent(e)) return true;
        return bounce.wantsCapture(e);
    }

    @Override public void fling(int velocityX) {
        bounce.onFling();
        super.fling(velocityX);
    }

    @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
        super.onScrollChanged(l, t, ol, ot);
        if (bounce != null) bounce.onScrolled(l - ol);
    }
}
