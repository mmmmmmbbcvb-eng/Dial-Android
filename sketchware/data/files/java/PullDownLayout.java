package com.my.dial;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/** A FrameLayout that hands a downward drag to its owner, so the player can be pulled away like the original. */
public class PullDownLayout extends FrameLayout {

    public interface Callback {
        boolean canPull(float x, float y);
        void onPull(float dy);
        void onRelease(float dy, float velocityY);
    }

    private Callback callback;
    private final int slop;
    private float downX, downY;
    private boolean pulling, armed;
    private VelocityTracker tracker;

    public PullDownLayout(Context c) { this(c, null); }

    public PullDownLayout(Context c, AttributeSet a) {
        super(c, a);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    public void setCallback(Callback cb) { callback = cb; }

    /** A drag that scrolls the player's page, followed finger by finger (positive is upward). */
    public interface UpDrag {
        boolean canDrag(float y);
        /** True once the page has left its top: a downward drag then scrolls back instead of pulling the player down. */
        boolean scrolled();
        void onDrag(float up);
        void onRelease(float velocityY);
    }

    private UpDrag upDrag;
    private boolean upArmed, rising;
    public void setUpDrag(UpDrag u) { upDrag = u; }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (callback == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                pulling = false;
                rising = false;
                upArmed = upDrag != null && upDrag.canDrag(downY);
                armed = callback.canPull(downX, downY);
                if (tracker != null) tracker.recycle();
                tracker = VelocityTracker.obtain();
                tracker.addMovement(e);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!armed && !upArmed) return false;
                if (tracker != null) tracker.addMovement(e);
                float dy = e.getY() - downY, dx = e.getX() - downX;
                if (upArmed && !rising && (-dy > slop || (upDrag.scrolled() && dy > slop)) && Math.abs(dy) > Math.abs(dx) * 1.4f) {
                    rising = true;
                    return true;
                }
                if (!armed) return false;
                if (!pulling && dy > slop && dy > Math.abs(dx) * 1.4f) {
                    pulling = true;
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                armed = false;
                upArmed = false;
                if (tracker != null) { tracker.recycle(); tracker = null; }
                return false;
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (callback == null) return super.onTouchEvent(e);
        if (tracker != null) tracker.addMovement(e);
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN && upArmed) return true;
        if (act == MotionEvent.ACTION_MOVE && upArmed && !pulling) {
            float dy = e.getY() - downY;
            if (!rising && (-dy > slop || (upDrag.scrolled() && dy > slop)) && Math.abs(dy) > Math.abs(e.getX() - downX) * 1.4f) rising = true;
            if (rising) {
                upDrag.onDrag(-dy);
                return true;
            }
        }
        if ((act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) && rising) {
            float vy = 0f;
            if (tracker != null) {
                tracker.computeCurrentVelocity(1000);
                vy = tracker.getYVelocity();
            }
            rising = false;
            upArmed = false;
            armed = false;
            upDrag.onRelease(vy);
            if (tracker != null) { tracker.recycle(); tracker = null; }
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                if (pulling) callback.onPull(Math.max(0f, e.getY() - downY));
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (pulling) {
                    float vy = 0f;
                    if (tracker != null) {
                        tracker.computeCurrentVelocity(1000);
                        vy = tracker.getYVelocity();
                    }
                    pulling = false;
                    callback.onRelease(Math.max(0f, e.getY() - downY), vy);
                }
                armed = false;
                if (tracker != null) { tracker.recycle(); tracker = null; }
                return true;
            default:
                return pulling || super.onTouchEvent(e);
        }
    }
}
