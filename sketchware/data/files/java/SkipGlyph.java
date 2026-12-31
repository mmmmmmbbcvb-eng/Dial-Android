package com.my.dial;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;

/** The podcast skip buttons: a round arrow with the number of seconds inside it. */
public final class SkipGlyph extends Drawable {
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean forward;
    private final String label;

    public SkipGlyph(int seconds, boolean forward) {
        this.forward = forward;
        label = String.valueOf(seconds);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(-1);
        head.setColor(-1);
        text.setColor(-1);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.DEFAULT_BOLD);
    }

    @Override public void draw(Canvas c) {
        float s = Math.min(getBounds().width(), getBounds().height());
        float cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY() + s * 0.04f, r = s * 0.37f;
        line.setStrokeWidth(s * 0.075f);
        RectF o = new RectF(cx - r, cy - r, cx + r, cy + r);
        // the ring is open at the top, where the arrow head points the way of the jump
        if (forward) c.drawArc(o, -55f, 325f, false, line);
        else c.drawArc(o, -90f, 325f, false, line);
        float d = forward ? 1f : -1f, a = s * 0.13f;
        Path p = new Path();
        p.moveTo(cx - d * a * 0.4f, cy - r - a);
        p.lineTo(cx + d * a, cy - r);
        p.lineTo(cx - d * a * 0.4f, cy - r + a);
        p.close();
        c.drawPath(p, head);
        text.setTextSize(s * 0.30f);
        c.drawText(label, cx, cy - (text.ascent() + text.descent()) / 2f, text);
    }

    @Override public void setAlpha(int alpha) { line.setAlpha(alpha); text.setAlpha(alpha); head.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter f) { line.setColorFilter(f); text.setColorFilter(f); head.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
