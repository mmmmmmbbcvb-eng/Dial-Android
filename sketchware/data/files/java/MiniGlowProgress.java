package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * The playhead of the docked player pill as light in the glass (Dial's miniPlayerProgress, glow = true):
 * a lit edge along the bottom (2dp) with a 16dp rise of the song's colour inside the pill and 6dp of it
 * spilling out below along the flat, all tapering to nothing over the last 36dp before the playhead.
 * Put it over the pill's glass, same size; it never takes touches.
 */
public class MiniGlowProgress extends View {
    private static final float EDGE_DP = 2.5f, RISE_DP = 16f, SPILL_DP = 6f, TAPER_DP = 36f;

    private final float d;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mask = new Paint();
    private final RectF box = new RectF();
    private final Path outline = new Path();
    private int color = 0xFFFF9F45;
    private int max = 1, progress;
    private float cornerDp = 24f;

    public MiniGlowProgress(Context c) { this(c, null); }

    public MiniGlowProgress(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        setClickable(false);
        setFocusable(false);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    public void setCornerDp(float dp) { cornerDp = dp; invalidate(); }
    public void setColor(int c) { color = c | 0xFF000000; invalidate(); }

    public void setProgress(int p, int m) {
        int mm = Math.max(1, m), pp = Math.max(0, Math.min(mm, p));
        if (mm == max && pp == progress) return;
        max = mm; progress = pp;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // the light spills a little below the pill's flat, so neither the pill nor the bar may cut it
        android.view.ViewParent p = getParent();
        for (int i = 0; i < 2 && p instanceof android.view.ViewGroup; i++, p = p.getParent()) {
            ((android.view.ViewGroup) p).setClipChildren(false);
            ((android.view.ViewGroup) p).setClipToPadding(false);
        }
    }

    /**
     * The line on the pill's own bottom edge, following its curve, with the original's glow: a rise of
     * the colour inside the pill, a little spilling below the flat, the line brightening towards the
     * playhead, and all of it tapering away over the last stretch.
     */
    @Override protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight();
        float end = w * Math.max(0f, Math.min(1f, progress / (float) max));
        if (end <= 0f || h <= 0f) return;
        float sw = EDGE_DP * d, rise = RISE_DP * d, spill = SPILL_DP * d;
        float corner = Math.min(cornerDp * d, Math.min(w, h) / 2f);
        // a very dark cover would vanish on black: lift it until it reads
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[2] = Math.max(hsv[2], 0.75f);
        int tint = Color.HSVToColor(hsv);

        int layer = canvas.saveLayer(0f, 0f, w, h + spill, null);

        // the light inside the glass, strongest at the bottom edge
        outline.reset();
        box.set(0f, 0f, w, h);
        outline.addRoundRect(box, corner, corner, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(outline);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFF000000);
        paint.setShader(new LinearGradient(0f, h - rise, 0f, h, tint & 0x00FFFFFF, alpha(tint, 0.42f), Shader.TileMode.CLAMP));
        canvas.drawRect(0f, h - rise, end, h, paint);
        canvas.restore();

        // a little of it spilling out below, only along the flat of the bottom
        float spillEnd = Math.min(end, w - corner);
        if (spillEnd > corner) {
            paint.setShader(new LinearGradient(0f, h, 0f, h + spill, alpha(tint, 0.32f), tint & 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawRect(corner, h, spillEnd, h + spill, paint);
        }

        // the edge line itself, curved with the pill
        box.set(sw / 2f, sw / 2f, w - sw / 2f, h - sw / 2f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(sw);
        paint.setShader(new LinearGradient(0f, 0f, end, 0f, tint, towardsWhite(tint, 0.45f), Shader.TileMode.CLAMP));
        canvas.save();
        canvas.clipRect(0f, h - corner * 0.5f, end, h);
        canvas.drawRoundRect(box, corner - sw / 2f, corner - sw / 2f, paint);
        canvas.restore();

        // taper everything out towards the playhead; past it the mask clamps to clear
        float taper = Math.min(TAPER_DP * d, end * 0.5f);
        mask.setShader(new LinearGradient(0f, 0f, end, 0f,
                new int[]{0xFF000000, 0xFF000000, 0x00000000},
                new float[]{0f, (end - taper) / end, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, w, h + spill, mask);
        canvas.restoreToCount(layer);
    }

    private static int alpha(int c, float a) { return (c & 0x00FFFFFF) | (Math.round(255f * a) << 24); }

    private static int towardsWhite(int c, float t) {
        return Color.rgb(Math.round(Color.red(c) + (255 - Color.red(c)) * t),
                Math.round(Color.green(c) + (255 - Color.green(c)) * t),
                Math.round(Color.blue(c) + (255 - Color.blue(c)) * t));
    }

    @Override public boolean onTouchEvent(android.view.MotionEvent e) { return false; }
}
