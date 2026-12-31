package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * The player's sleeve (Dial's full-bleed banner): the artwork runs edge to edge from the top of the screen
 * and melts into the backdrop over its lower part. With [setCollapse] 1 it has travelled to the header's
 * square thumbnail (54dp, 8dp corners) that the queue and the lyrics hang under, and the fade is gone.
 */
public class HeroArtView extends View {
    private final float d;
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fadePaint = new Paint();
    private final Path clip = new Path();
    private final RectF dst = new RectF();
    private final Rect src = new Rect();

    private Bitmap bitmap, previous;
    private float crossfade = 1f;
    private ValueAnimator crossAnim;
    private float collapse;
    private float heroBottom;                 // px: where the banner ends while expanded
    private float thumbLeft, thumbTop, thumbSize;
    private float dockF = 1f, dockPillTop;
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dockMini = new RectF();
    private boolean docking;
    private float paused = 1f;                // reserved: 1 = full size
    private LinearGradient fadeShader;
    private int fadeH = -1;

    public HeroArtView(Context c) { this(c, null); }

    public HeroArtView(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** Swaps the sleeve; the old one fades out under the new. */
    public void setBitmap(Bitmap b, boolean animate) {
        if (b == bitmap) return;
        if (crossAnim != null) crossAnim.cancel();
        previous = animate ? bitmap : null;
        bitmap = b;
        if (!animate || b == null) { crossfade = 1f; previous = null; invalidate(); return; }
        crossfade = 0f;
        crossAnim = ValueAnimator.ofFloat(0f, 1f);
        crossAnim.setDuration(420);
        crossAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { crossfade = (Float) a.getAnimatedValue(); invalidate(); }
        });
        crossAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { previous = null; invalidate(); }
        });
        crossAnim.start();
    }

    public void setGeometry(float heroBottomPx, float thumbLeftPx, float thumbTopPx, float thumbSizePx) {
        heroBottom = heroBottomPx;
        thumbLeft = thumbLeftPx;
        thumbTop = thumbTopPx;
        thumbSize = thumbSizePx;
        invalidate();
    }

    /**
     * The player docking into the mini player (see PlayerDock): [f] 1 with the player open, 0 down on the pill, [held] how far
     * down the pill's top is, [miniCover] where the pill's cover is on screen (null: not docking).
     */
    private boolean running = true;
    private android.animation.ValueAnimator breath;

    /** The sleeve draws back to 0.86 while paused, on the original's low, lightly bouncy spring. */
    public void setPlaying(boolean playing) {
        if (running == playing) return;
        running = playing;
        if (breath != null) breath.cancel();
        breath = android.animation.ValueAnimator.ofFloat(paused, playing ? 1f : 0.86f);
        breath.setDuration(700);
        breath.setInterpolator(new android.animation.TimeInterpolator() {
            @Override public float getInterpolation(float x) {
                if (x >= 1f) return 1f;
                // damping ratio 0.75, stiffness 200
                double t = x * 0.7, w = Math.sqrt(200.0), z = 0.75, wd = w * Math.sqrt(1 - z * z);
                return (float) (1 - Math.exp(-z * w * t) * (Math.cos(wd * t) + z * w / wd * Math.sin(wd * t)));
            }
        });
        breath.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                paused = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        breath.start();
    }

    public void setDock(float f, float pillTop, RectF miniCover) {
        docking = miniCover != null && f < 0.999f;
        dockF = f;
        dockPillTop = pillTop;
        if (miniCover != null) dockMini.set(miniCover);
        invalidate();
    }

    public void setCollapse(float p) {
        collapse = Math.max(0f, Math.min(1f, p));
        invalidate();
    }

    private void cover(Bitmap b, RectF to, Rect out) {
        float bw = b.getWidth(), bh = b.getHeight();
        float want = to.width() / Math.max(1f, to.height());
        float have = bw / bh;
        float sw, sh;
        if (have > want) { sh = bh; sw = bh * want; } else { sw = bw; sh = bw / want; }
        float centred = collapse > 0.5f ? 1f : (docking ? Math.min(1f, Math.max(0f, (1f - dockF) / 0.2f)) : 0f);
        float l = (bw - sw) / 2f, t = (bh - sh) / 2f * centred;
        out.set(Math.round(l), Math.round(t), Math.round(l + sw), Math.round(t + sh));
    }

    private void paint(Canvas c, Bitmap b, float alpha) {
        if (b == null || b.isRecycled()) return;
        cover(b, dst, src);
        bmpPaint.setAlpha(Math.round(255f * alpha));
        c.drawBitmap(b, src, dst, bmpPaint);
    }

    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth();
        if (w <= 0f || (bitmap == null && previous == null)) return;
        float e = collapse;
        // At rest the cover is full bleed, from the top edge down to the credits, as in the original.
        float left = thumbLeft * e;
        float top = thumbTop * e;
        float right = w + (thumbLeft + thumbSize - w) * e;
        float bottom = heroBottom + (thumbTop + thumbSize - heroBottom) * e;
        dst.set(left, top, right, bottom);
        float flight = 1f;
        float settle = 1f;                    // how far the flying cover has turned into the full-bleed banner
        if (docking) {
            // The original's movement: the cover sits on the panel's top edge the whole way up (these are the player's
            // own coordinates, so it rides with it), widens early and grows tall late.
            float x = Math.max(0f, Math.min(1f, dockF));
            float sm = x * x * (3f - 2f * x);
            float oL = dst.left, oT = dst.top, oW = dst.width(), oH = dst.height();
            float mL = dockMini.left, mT = dockMini.top - dockPillTop, mW = dockMini.width(), mH = dockMini.height();
            float l = mL + (oL - mL) * x, t = mT + (oT - mT) * x;
            dst.set(l, t, l + mW + (oW - mW) * sm, t + mH + (oH - mH) * x * x);
            float z = Math.max(0f, Math.min(1f, (x - 0.8f) / 0.2f));
            settle = z * z * (3f - 2f * z);
        }

        int save = canvas.saveLayer(0, 0, w, getHeight(), null);
        // none once it has collapsed into the header, or while it flies to the mini player
        float r = docking ? 10f * d * (1f - settle) + 8f * e * d * settle : 8f * e * d;
        if (docking) {
            // round as the mini player's cover, opening into the rounded square over the first part of the way up
            float k = Math.max(0f, Math.min(1f, dockF / 0.35f));
            float round = Math.min(dst.width(), dst.height()) / 2f;
            r = round + (r - round) * k * k * (3f - 2f * k);
        } // square edges when full; no shrink on pause
        clip.reset();
        clip.addRoundRect(dst, r, r, Path.Direction.CW);
        canvas.clipPath(clip);
        if (previous != null) paint(canvas, previous, 1f - crossfade);
        paint(canvas, bitmap, previous != null ? crossfade : 1f);
        // The lower third dissolves into the backdrop.
        float soft = (1f - e) * settle;
        if (soft > 0f) {
            float h = dst.height() * 0.34f;
            fadePaint.setShader(new LinearGradient(0f, dst.bottom - h, 0f, dst.bottom, 0x00000000, 0xFF000000, android.graphics.Shader.TileMode.CLAMP));
            fadePaint.setAlpha(Math.round(255f * soft));
            canvas.drawRect(dst.left, dst.bottom - h, dst.right, dst.bottom + 1f, fadePaint);
        }

        canvas.restoreToCount(save);

        // the thin lit edge the cover wears while it travels
        if (docking && settle < 1f) {
            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(d);
            rimPaint.setColor(0xFFFFFFFF);
            rimPaint.setAlpha(Math.round(110f * (1f - settle)));
            canvas.drawRoundRect(dst, r, r, rimPaint);
        }
    }
}
