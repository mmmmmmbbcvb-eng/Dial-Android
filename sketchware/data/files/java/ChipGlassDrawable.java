package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * The original's lightweightLiquidGlass for the Home category chips (HomeCategory.kt CHIP_SHAPE, 12dp):
 * the glass fill, the angled highlight and the 0.5dp hairline. An optional accent fill (the chosen chip,
 * CHIP_GLASS_FILL 0.86) is laid under the light and the rim, so it reads as tinted glass, not paint.
 */
public class ChipGlassDrawable extends Drawable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassShaders.Rim rim = new GlassShaders.Rim();
    private final float radius, hairline, density;
    private int accent;
    private float accentStrength;

    public ChipGlassDrawable(Context c, float radiusDp) {
        density = c.getResources().getDisplayMetrics().density;
        radius = radiusDp * density;
        hairline = .5f * density;
    }

    public float accentStrength() { return accentStrength; }

    /** [argb] laid on the glass at [strength] 0..1 (0 = plain glass). */
    public void setAccent(int argb, float strength) {
        accent = argb;
        accentStrength = Math.max(0f, Math.min(1f, strength));
        invalidateSelf();
    }

    @Override public void draw(Canvas c) {
        RectF r = new RectF(getBounds());
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(GlassStyle.effective() == GlassStyle.SOLID ? GlassStyle.DARK_SURFACE : GlassStyle.tinted(GlassFill.lightweightFill(true)));
        c.drawRoundRect(r, radius, radius, p);
        if (accentStrength > 0f) {
            int a = Math.round(((accent >>> 24) & 0xFF) * accentStrength);
            p.setColor((accent & 0x00FFFFFF) | (a << 24));
            c.drawRoundRect(r, radius, radius, p);
        }
        // The page-scene copy (what the glass menus blur behind themselves) is drawn on a software canvas, where the
        // rim's runtime shader can't be drawn: it threw, the scene was never recorded and every menu opened on black.
        if (!LiquidGlassSurface.isRecordingScene()) {
            if (GlassStyle.effective() == GlassStyle.GLASS) rim.draw(c, r.left, r.top, r.right, r.bottom, radius, density, .5f, Math.round(128 * (accentStrength > 0f ? accentStrength : 1f)));
        }
        p.setShader(null);
        p.setBlendMode(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(hairline);
        p.setColor(GlassStyle.EDGE_DARK);
        c.drawRoundRect(r.left + .25f, r.top + .25f, r.right - .25f, r.bottom - .25f, radius, radius, p);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(android.graphics.ColorFilter f) { }
    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
}
