package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;

/**
 * A tile's art. When new art arrives over art already showing, the old stays up and the new
 * sweeps in on a soft diagonal edge, top left to bottom right (ART_WIPE_MS 1400, feather 0.25
 * of the diagonal), rather than the tile blanking and popping. The first art just shows.
 */
public class DialArtView extends ImageView {
    private static final int WIPE_MS = 1400;
    private static final float FEATHER = 0.25f;

    private Bitmap incoming;
    private float wipe = -1f;
    private ValueAnimator anim;
    private Runnable frame;
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();

    public DialArtView(Context c) {
        super(c);
        init();
    }

    public DialArtView(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    private void init() {
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    /** Called on every frame of a wipe, so the tile's frosted edge can redraw the art. */
    public void setOnWipeFrame(Runnable r) {
        frame = r;
    }

    @Override public void setImageDrawable(android.graphics.drawable.Drawable d) {
        super.setImageDrawable(d);
        if (frame != null) frame.run();
    }

    public void clearArt() {
        cancelWipe();
        setImageDrawable(null);
    }

    public boolean hasArt() {
        return getDrawable() != null;
    }

    public void cancelWipe() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        incoming = null;
        wipe = -1f;
    }

    public void showArt(Bitmap b) {
        if (b == null) return;
        Drawable cur = getDrawable();
        if (!(cur instanceof BitmapDrawable) || getWidth() <= 0) {
            cancelWipe();
            setImageBitmap(b);
            return;
        }
        if (((BitmapDrawable) cur).getBitmap() == b) return;
        cancelWipe();
        incoming = b;
        wipe = 0f;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(WIPE_MS);
        anim.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                wipe = (Float) a.getAnimatedValue();
                invalidate();
                if (frame != null) frame.run();
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled) return;
                Bitmap done = incoming;
                incoming = null;
                wipe = -1f;
                anim = null;
                if (done != null) setImageBitmap(done);
                if (frame != null) frame.run();
            }
        });
        anim.start();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (incoming == null || wipe < 0f) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        int save = c.saveLayer(0, 0, w, h, null);
        float bw = incoming.getWidth();
        float bh = incoming.getHeight();
        float scale = Math.max(w / bw, h / bh);
        matrix.reset();
        matrix.postScale(scale, scale);
        matrix.postTranslate((w - bw * scale) / 2f, (h - bh * scale) / 2f);
        c.drawBitmap(incoming, matrix, bmpPaint);
        // Shown up to the edge, gone past it; the edge starts and ends fully off the tile.
        float edge = wipe * (1f + FEATHER) - FEATHER;
        maskPaint.setShader(new LinearGradient(w * edge, h * edge,
                w * (edge + FEATHER), h * (edge + FEATHER),
                0xFF000000, 0x00000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, maskPaint);
        maskPaint.setShader(null);
        c.restoreToCount(save);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelWipe();
        super.onDetachedFromWindow();
    }
}
