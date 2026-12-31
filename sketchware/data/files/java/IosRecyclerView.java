package com.my.dial;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import androidx.recyclerview.widget.RecyclerView;

/** A RecyclerView with the original's iOS rubber band (see [IosBounce]). Rows move, the view's frame stays. */
public class IosRecyclerView extends RecyclerView implements IosBounce.Host {

    private final IosBounce bounce = new IosBounce(this, this);
    private float pos;
    private float curT;
    private boolean dragLock;

    /** While a row is being dragged to a new place the rubber band stays out of the way. */
    public void setDragLock(boolean b) { dragLock = b; }

    public IosRecyclerView(Context c) { this(c, null); }

    public IosRecyclerView(Context c, AttributeSet a) { this(c, a, 0); }

    public IosRecyclerView(Context c, AttributeSet a, int d) {
        super(c, a, d);
        super.setOverScrollMode(OVER_SCROLL_NEVER);
        addOnChildAttachStateChangeListener(new OnChildAttachStateChangeListener() {
            @Override public void onChildViewAttachedToWindow(View v) {
                if (curT != 0f) { if (vertical()) v.setTranslationY(curT); else v.setTranslationX(curT); }
            }
            @Override public void onChildViewDetachedFromWindow(View v) { }
        });
    }

    @Override public void setOverScrollMode(int mode) { super.setOverScrollMode(OVER_SCROLL_NEVER); }

    @Override public boolean superDispatch(MotionEvent e) { return super.dispatchTouchEvent(e); }
    @Override public float position() { return pos; }
    @Override public boolean vertical() {
        LayoutManager lm = getLayoutManager();
        return lm == null || lm.canScrollVertically() || !lm.canScrollHorizontally();
    }
    @Override public float extent() { return vertical() ? getHeight() : getWidth(); }
    @Override public void applyTranslation(float t) {
        curT = t;
        boolean v = vertical();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (v) c.setTranslationY(t); else c.setTranslationX(t);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent ev) { return dragLock ? super.dispatchTouchEvent(ev) : bounce.dispatch(ev); }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (super.onInterceptTouchEvent(e)) return true;
        return bounce.wantsCapture(e);
    }

    @Override public boolean fling(int vx, int vy) {
        boolean r = super.fling(vx, vy);
        if (r) bounce.onFling();
        return r;
    }

    @Override public void onScrolled(int dx, int dy) {
        super.onScrolled(dx, dy);
        float d = vertical() ? dy : dx;
        pos += d;
        if (bounce != null) bounce.onScrolled(d);
    }

    @Override public void onScrollStateChanged(int state) {
        super.onScrollStateChanged(state);
        if (state == SCROLL_STATE_IDLE) bounce.cancelFling();
    }
}
