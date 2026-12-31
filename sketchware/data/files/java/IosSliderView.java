package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** A thin slider in the Settings style: a hairline track, the accent up to the thumb, a white round thumb; ticks per step. */
public class IosSliderView extends View {
    public interface OnChange { void onChange(int value, boolean fromUser); }

    private final float d;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int min, max = 100, step = 1, value;
    private int accent = 0xFF0A84FF;
    private OnChange listener;
    private boolean dragging;
    private float grow;       // 0..1, the thumb swells while held

    public IosSliderView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
    }

    public void setAccent(int c) { accent = c | 0xFF000000; invalidate(); }
    public void setOnChange(OnChange l) { listener = l; }
    public void setRange(int min, int max, int step) { this.min = min; this.max = Math.max(min + 1, max); this.step = Math.max(1, step); invalidate(); }
    public void setValue(int v) { value = clamp(v); invalidate(); }
    public int getValue() { return value; }

    private int clamp(int v) {
        v = Math.round((float) (v - min) / step) * step + min;
        return Math.max(min, Math.min(max, v));
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(32f * d));
    }

    private float left() { return 14f * d; }
    private float right() { return getWidth() - 14f * d; }

    @Override protected void onDraw(Canvas c) {
        float cy = getHeight() / 2f, l = left(), rt = right();
        float t = (value - min) / (float) (max - min);
        float x = l + (rt - l) * t;
        float th = 4f * d;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33FFFFFF);
        r.set(l, cy - th / 2f, rt, cy + th / 2f);
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        paint.setColor(accent);
        r.set(l, cy - th / 2f, x, cy + th / 2f);
        c.drawRoundRect(r, th / 2f, th / 2f, paint);
        float rad = (10f + 1.5f * grow) * d;
        paint.setColor(0x40000000);
        c.drawCircle(x, cy + 1.2f * d, rad, paint);
        paint.setColor(Color.WHITE);
        c.drawCircle(x, cy, rad, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                grow = 1f;
                move(e.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) move(e.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                grow = 0f;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void move(float x) {
        float t = (x - left()) / (right() - left());
        int v = clamp(Math.round(min + t * (max - min)));
        if (v != value) {
            value = v;
            Haptics.play(this, Haptics.Haptic.SELECT);
            if (listener != null) listener.onChange(v, true);
        }
        invalidate();
    }
}
