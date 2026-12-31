package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.AudioManager;
import android.view.MotionEvent;
import android.view.View;

/** The media volume as a soft bar that swells under the finger. */
public final class VolumeBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final AudioManager am;
    private float level, grow, downX, downLevel;
    private boolean held;
    private ValueAnimator anim;
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            if (!held) glide(now());          // the side keys move it too
            postDelayed(this, 400);
        }
    };

    public VolumeBar(Context c) {
        super(c);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        level = now();
    }

    private float now() {
        return am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
    }

    private void glide(float to) {
        if (Math.abs(to - level) < 0.005f || (anim != null && anim.isRunning())) return;
        anim = ValueAnimator.ofFloat(level, to);
        anim.setDuration(180);
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { level = (Float) a.getAnimatedValue(); invalidate(); }
        });
        anim.start();
    }

    private void swell(float to) {
        ValueAnimator a = ValueAnimator.ofFloat(grow, to);
        a.setDuration(360);
        a.setInterpolator(new android.view.animation.OvershootInterpolator(2f)); // its medium-bouncy spring
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) { grow = (Float) v.getAnimatedValue(); invalidate(); }
        });
        a.start();
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); post(watch); }
    @Override protected void onDetachedFromWindow() { removeCallbacks(watch); super.onDetachedFromWindow(); }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density, h = (7f + 5f * grow) * d; // the original's idle 7 dp, held 12 dp
        float top = (getHeight() - h) / 2f, side = 30f * d, w = getWidth() - side * 2f, mid = getHeight() / 2f;
        paint.setColor(0xB3FFFFFF);
        speaker(c, 4f * d, mid, d, false);
        speaker(c, getWidth() - 20f * d, mid, d, true);
        c.save();
        c.translate(side, 0);
        paint.setColor(0x33FFFFFF);
        c.drawRoundRect(0, top, w, top + h, h / 2f, h / 2f, paint);
        c.save();
        c.clipRect(0, top, w * level, top + h);
        paint.setColor(grow > 0.5f ? 0xFFFFFFFF : 0xB3FFFFFF);
        c.drawRoundRect(0, top, w, top + h, h / 2f, h / 2f, paint);
        c.restore();
        c.restore();
    }

    private final android.graphics.Path horn = new android.graphics.Path();

    private void speaker(Canvas c, float x, float mid, float d, boolean loud) {
        horn.rewind();
        horn.moveTo(x, mid - 3 * d);
        horn.lineTo(x + 3 * d, mid - 3 * d);
        horn.lineTo(x + 8 * d, mid - 7 * d);
        horn.lineTo(x + 8 * d, mid + 7 * d);
        horn.lineTo(x + 3 * d, mid + 3 * d);
        horn.lineTo(x, mid + 3 * d);
        horn.close();
        c.drawPath(horn, paint);
        if (!loud) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * d);
        for (int i = 1; i <= 2; i++) {
            float r = (1f + 3f * i) * d;
            c.drawArc(x + 8 * d - r, mid - r, x + 8 * d + r, mid + r, -45f, 90f, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            held = true;
            if (anim != null) anim.cancel();
            downX = e.getX(); downLevel = level;
            getParent().requestDisallowInterceptTouchEvent(true);
            swell(1f);
        } else if (act == MotionEvent.ACTION_MOVE) {
            level = Math.max(0f, Math.min(1f, downLevel + (e.getX() - downX) / Math.max(1f, getWidth() - 60f * getResources().getDisplayMetrics().density)));
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(level * am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0);
            invalidate();
        } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            held = false;
            swell(0f);
        }
        return true;
    }
}
