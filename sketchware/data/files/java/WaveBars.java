package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.View;

/** The playing mark: three thick capsules in the song's colour moving on a soft dark rounded square, over a cover. */
public class WaveBars extends View {
    private static final float[] CENTER = {0.287f, 0.5f, 0.713f};
    private static final float[] REST = {0.455f, 0.56f, 0.425f};
    private static final float[] SPEED = {6.4f, 5.1f, 7.3f};
    private static final float[] PHASE = {0f, 1.9f, 3.8f};
    private static final long POP_MS = 260;

    private final Paint plate = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final boolean plated;
    private long shownAt;

    /** The playing song's colour, set by the activity; every mark on screen reads it. */
    static volatile int songColor = 0xFFFFFFFF;

    public WaveBars(Context c) {
        this(c, true);
    }

    /** Without the plate the bars stand alone, larger, as in a track number's place. */
    public WaveBars(Context c, boolean plated) {
        super(c);
        this.plated = plated;
        plate.setColor(0x80000000);
    }

    @Override
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == VISIBLE) {
            if (shownAt == 0) shownAt = SystemClock.uptimeMillis();
            invalidate();
        } else if (changed == this) {
            shownAt = 0;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float s = Math.min(getWidth(), getHeight());
        if (s <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (shownAt == 0) shownAt = now;
        boolean still = AppSettings.reduceNow;
        float p = still ? 1f : Math.min(1f, (now - shownAt) / (float) POP_MS);
        float ease = 1f - (1f - p) * (1f - p) * (1f - p);

        bar.setColor(songColor | 0xFF000000);
        canvas.save();
        canvas.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        float scale = (0.7f + 0.3f * ease) * (plated ? 1f : 1.5f);
        canvas.scale(scale, scale, s / 2f, s / 2f);
        if (plated) {
            plate.setAlpha(Math.round(0x80 * ease));
            r.set(0, 0, s, s);
            canvas.drawRoundRect(r, s * 0.25f, s * 0.25f, plate);
        }
        float w = s * 0.12f, base = s * 0.80f, t = now / 1000f;
        for (int i = 0; i < 3; i++) {
            float h = REST[i];
            if (!still) {
                h += 0.13f * (float) Math.sin(t * SPEED[i] + PHASE[i])
                        + 0.07f * (float) Math.sin(t * SPEED[i] * 1.9f + PHASE[2 - i]);
            }
            h = s * Math.max(0.2f, Math.min(0.62f, h));
            float x = s * CENTER[i] - w / 2f;
            r.set(x, base - h, x + w, base);
            canvas.drawRoundRect(r, w / 2f, w / 2f, bar);
        }
        canvas.restore();
        if (!still) postInvalidateOnAnimation();
    }
}
