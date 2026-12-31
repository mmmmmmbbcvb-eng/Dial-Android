package com.my.dial;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

/**
 * Dial's switch, as the original draws it (the iOS 26 one, in frosted glass): a wide capsule and a pill
 * of a thumb that stretches toward where it is going while pressed. The track is see-through (a faint
 * white film when off, the accent when on), both pieces catch a sheen across their top and wear a light
 * rim, and the thumb is milky rather than solid white and clears further while held.
 *
 * Plain drawing only: a menu full of these costs nothing extra per frame.
 */
public class IosSwitchView extends View {
    public interface OnChange { void onChange(boolean checked); }

    // Original sizes: 64 x 28 track, 40 x 24 thumb, 2 padding.
    private static final float TRACK_W = 64f, TRACK_H = 28f, THUMB_W = 40f, THUMB_H = 24f, PAD = 2f;
    private static final int TRACK_OFF = 0x29FFFFFF;          // white .16
    private static final float ON_ALPHA = 0.78f;

    private final float d;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final ArgbEvaluator eval = new ArgbEvaluator();

    private boolean checked;
    private int onTint = 0xFF6F93D1;
    private OnChange listener;
    private boolean settled;

    // springs (Compose's spring(dampingRatio, stiffness), unit mass)
    private final Spring pos = new Spring(700.0, 0.78);
    private final Spring stretch = new Spring(900.0, 0.70);
    private final Spring clarity = new Spring(900.0, 0.80);
    private boolean pressed;
    private boolean running;
    private long last = -1L;

    public IosSwitchView(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        setClickable(true);
        setFocusable(true);
        stretch.x = 1.0; stretch.target = 1.0;
        clarity.x = 1.0; clarity.target = 1.0;
        rim.setStyle(Paint.Style.STROKE);
        shadow.setColor(Color.BLACK);
    }

    public void setOnTint(int rgb) { onTint = rgb | 0xFF000000; invalidate(); }
    public void setOnChange(OnChange l) { listener = l; }
    public boolean isChecked() { return checked; }

    /** Set without animating (first bind) or with the thumb's spring. */
    public void setChecked(boolean on, boolean animate) {
        if (checked == on && settled) return;
        checked = on;
        pos.target = on ? 1.0 : 0.0;
        if (!animate || !settled) { pos.x = pos.target; pos.v = 0; }
        else kick();
        settled = true;
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(TRACK_W * d), Math.round(TRACK_H * d));
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = true; stretch.target = 1.18; clarity.target = 0.55; kick();
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                boolean was = pressed;
                pressed = false; stretch.target = 1.0; clarity.target = 1.0; kick();
                if (was && e.getActionMasked() == MotionEvent.ACTION_UP) toggle();
                return true;
            default:
                return true;
        }
    }

    /** What a tap on the whole row does. */
    public void toggle() {
        boolean on = !checked;
        setChecked(on, true);
        Haptics.play(this, on ? Haptics.Haptic.TOGGLE_ON : Haptics.Haptic.TOGGLE_OFF);
        if (listener != null) listener.onChange(on);
    }

    // ------------------------------------------------------------------ drawing

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float tw = TRACK_W * d, th = TRACK_H * d;
        float ox = (w - tw) / 2f, oy = (h - th) / 2f;
        float p = (float) pos.x;

        int on = (onTint & 0x00FFFFFF) | (Math.round(255f * ON_ALPHA) << 24);
        int track = (Integer) eval.evaluate(Math.max(0f, Math.min(1f, p)), TRACK_OFF, on);

        // track
        r.set(ox, oy, ox + tw, oy + th);
        float tr = th / 2f;
        fill.setColor(track);
        c.drawRoundRect(r, tr, tr, fill);
        sheen.setShader(new LinearGradient(0f, r.top, 0f, r.bottom, new int[]{0x33FFFFFF, 0x08FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, tr, tr, sheen);
        float edge = Math.max(1f, 0.75f * d);
        rim.setStrokeWidth(edge);
        rim.setColor(0x29FFFFFF);
        c.drawRoundRect(r.left + edge / 2f, r.top + edge / 2f, r.right - edge / 2f, r.bottom - edge / 2f, tr, tr, rim);

        // thumb: grows from the edge it is leaving, so the stretch reads as reaching toward the other side
        float thw = THUMB_W * d, thh = THUMB_H * d, pad = PAD * d;
        float travel = tw - thw - pad * 2f;
        float x = ox + pad + travel * p;
        float sx = (float) stretch.x;
        float width = thw * sx;
        float left = checked ? x + thw - width : x;
        float top = oy + (th - thh) / 2f;
        r.set(left, top, left + width, top + thh);
        float hr = thh / 2f;

        shadow.setAlpha(46);
        c.drawRoundRect(r.left, r.top + 1.2f * d, r.right, r.bottom + 1.2f * d, hr, hr, shadow);
        int a = Math.round(255f * 0.84f * (float) clarity.x);
        fill.setColor(Color.argb(Math.max(0, Math.min(255, a)), 255, 255, 255));
        c.drawRoundRect(r, hr, hr, fill);
        sheen.setShader(new LinearGradient(0f, r.top, 0f, r.bottom, new int[]{0x8CFFFFFF, 0x14FFFFFF, 0x0F000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, hr, hr, sheen);
        rim.setColor(0xB3FFFFFF);
        c.drawRoundRect(r.left + edge / 2f, r.top + edge / 2f, r.right - edge / 2f, r.bottom - edge / 2f, hr, hr, rim);
    }

    // ------------------------------------------------------------------ springs

    private static final class Spring {
        double x, v, target;
        final double k, c;
        Spring(double stiffness, double ratio) { k = stiffness; c = 2.0 * ratio * Math.sqrt(stiffness); }
        void step(double dt) {
            double t = dt;
            while (t > 0) {
                double s = t > 1.0 / 240.0 ? 1.0 / 240.0 : t;
                double acc = -k * (x - target) - c * v;
                v += acc * s; x += v * s; t -= s;
            }
        }
        boolean rest() { return Math.abs(x - target) < 0.001 && Math.abs(v) < 0.01; }
        void snap() { x = target; v = 0; }
    }

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            if (!running) return;
            double dt = last < 0 ? 0.0 : Math.min(0.05, (nanos - last) / 1e9);
            last = nanos;
            pos.step(dt); stretch.step(dt); clarity.step(dt);
            boolean done = pos.rest() && stretch.rest() && clarity.rest();
            if (done) { pos.snap(); stretch.snap(); clarity.snap(); running = false; }
            invalidate();
            if (!done) Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private void kick() {
        if (running) return;
        running = true; last = -1L;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(frame);
        super.onDetachedFromWindow();
    }
}
