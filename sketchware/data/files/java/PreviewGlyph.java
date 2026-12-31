package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** The two marks the Preview page needs that the app has no drawable for: the speaker and add-in-a-circle. */
public class PreviewGlyph extends View {
    public static final int SPEAKER = 0, ADD = 1;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int kind;
    private boolean muted;

    public PreviewGlyph(Context c, int kind) {
        super(c);
        this.kind = kind;
        p.setColor(0xFFFFFFFF);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    public void setMuted(boolean m) {
        muted = m;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float u = Math.min(getWidth(), getHeight()) / 24f;
        c.translate((getWidth() - 24 * u) / 2f, (getHeight() - 24 * u) / 2f);
        p.setStrokeWidth(2f * u);
        if (kind == ADD) {
            p.setStyle(Paint.Style.STROKE);
            c.drawCircle(12 * u, 12 * u, 9 * u, p);
            c.drawLine(8 * u, 12 * u, 16 * u, 12 * u, p);
            c.drawLine(12 * u, 8 * u, 12 * u, 16 * u, p);
            return;
        }
        p.setStyle(Paint.Style.FILL_AND_STROKE);
        p.setStrokeWidth(1.4f * u);
        path.reset();
        path.moveTo(4 * u, 9.5f * u);
        path.lineTo(7.5f * u, 9.5f * u);
        path.lineTo(12.5f * u, 5 * u);
        path.lineTo(12.5f * u, 19 * u);
        path.lineTo(7.5f * u, 14.5f * u);
        path.lineTo(4 * u, 14.5f * u);
        path.close();
        c.drawPath(path, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2f * u);
        if (muted) {
            c.drawLine(15.5f * u, 9.5f * u, 20.5f * u, 14.5f * u, p);
            c.drawLine(20.5f * u, 9.5f * u, 15.5f * u, 14.5f * u, p);
        } else {
            c.drawArc(9 * u, 8 * u, 17 * u, 16 * u, -50, 100, false, p);
            c.drawArc(8 * u, 4.5f * u, 21 * u, 19.5f * u, -50, 100, false, p);
        }
    }
}
