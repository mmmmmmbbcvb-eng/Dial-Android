package com.my.dial;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

/** Two discs passing each other: one song giving way to the next. */
public final class FadeGlyph extends Drawable {
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);

    public FadeGlyph() {
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(-1);
        disc.setColor(-1);
    }

    @Override public void draw(Canvas c) {
        float s = Math.min(getBounds().width(), getBounds().height());
        float x = getBounds().exactCenterX(), y = getBounds().exactCenterY(), r = s * 0.3f;
        ring.setStrokeWidth(s * 0.09f);
        c.drawCircle(x - s * 0.18f, y, r, ring);
        c.drawCircle(x + s * 0.18f, y, r, disc);
    }

    @Override public void setAlpha(int a) { ring.setAlpha(a); disc.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { ring.setColorFilter(f); disc.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
