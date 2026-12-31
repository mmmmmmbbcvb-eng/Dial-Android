package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/**
 * The pieces of Dial's artist page that are colour rather than layout: the page palette Dial reads off the
 * picture (ArtworkPalette, dark theme), the foot that dissolves the photo into the page's wash, and the
 * blurred copy of the photo that melts under that foot (HeaderArt's "soft foot").
 */
public final class ArtistParts {
    private ArtistParts() { }

    public static final class Palette {
        public int wash = 0xFF121212, elevated = 0xFF2A2A2A, accent = 0xFFFFFFFF;
    }

    // ------------------------------------------------------------ palette

    /** wash from the picture's bottom edge, elevated from its dominant colour, accent a lit version of it. */
    public static Palette paletteOf(Bitmap b) {
        Palette p = new Palette();
        if (b == null || b.getWidth() < 2 || b.getHeight() < 2) return p;
        int dominant = ColorUtil.dominant(b);
        int edge = bottomEdge(b);
        float[] e = hsl(edge), d = hsl(dominant);
        p.wash = hslToColor(e[0], adapt(e[1], 0.18f, 0.58f), clamp(e[2], 0.14f, 0.24f));
        p.elevated = hslToColor(d[0], adapt(d[1], 0.20f, 0.62f), 0.22f);
        p.accent = hslToColor(d[0], adapt(d[1], 0.55f, 1f), clamp(d[2], 0.62f, 0.78f));
        return p;
    }

    /** Neutral pictures stay neutral: a little real colour is kept as it is. */
    private static float adapt(float s, float min, float max) {
        return s < 0.12f ? s : clamp(s, min, max);
    }

    private static int bottomEdge(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int y0 = Math.max(0, (int) (h * 0.85f));
        long r = 0, g = 0, bl = 0, n = 0;
        for (int y = y0; y < h; y += 2) {
            for (int x = 0; x < w; x += 3) {
                int c = b.getPixel(x, y);
                r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++;
            }
        }
        if (n == 0) return 0xFF121212;
        return Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private static float[] hsl(int c) {
        float r = Color.red(c) / 255f, g = Color.green(c) / 255f, b = Color.blue(c) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        float l = (mx + mn) / 2f, dd = mx - mn;
        if (dd == 0f) return new float[]{0f, 0f, l};
        float s = dd / (1f - Math.abs(2f * l - 1f));
        float h;
        if (mx == r) h = 60f * (((g - b) / dd) % 6f);
        else if (mx == g) h = 60f * ((b - r) / dd + 2f);
        else h = 60f * ((r - g) / dd + 4f);
        return new float[]{(h + 360f) % 360f, clamp(s, 0f, 1f), l};
    }

    private static int hslToColor(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = l - c / 2f;
        float r, g, b;
        if (h < 60f) { r = c; g = x; b = 0; }
        else if (h < 120f) { r = x; g = c; b = 0; }
        else if (h < 180f) { r = 0; g = c; b = x; }
        else if (h < 240f) { r = 0; g = x; b = c; }
        else if (h < 300f) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        return Color.rgb(Math.round((r + m) * 255f), Math.round((g + m) * 255f), Math.round((b + m) * 255f));
    }

    // ------------------------------------------------------------ the foot of the photo

    /**
     * Over the photo: a light veil at the very top (the status icons stay legible), then the wash coming in
     * from 45% down - 30% at 65%, 72% at 82%, 95% at 94% and solid at the foot, exactly Dial's stops.
     */
    public static final class FootFade extends View {
        private final Paint paint = new Paint();
        private int wash = 0xFF121212;
        private LinearGradient shader;

        private final boolean longFoot;

        public FootFade(Context c) { this(c, false); }

        /** longFoot: the artist page's photo, dissolved over its whole lower half instead of the last third. */
        public FootFade(Context c, boolean longFoot) { super(c); this.longFoot = longFoot; }

        public void setWash(int w) { wash = w; shader = null; invalidate(); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { shader = null; }

        @Override protected void onDraw(Canvas canvas) {
            int h = getHeight();
            if (h <= 0) return;
            if (shader == null) {
                int w0 = wash & 0x00FFFFFF;
                if (longFoot) {
                    // the photo's own colour is the fade: it tints the lower photo, then goes down to black
                    int dk = 0xFF000000 | (((wash >> 16 & 0xFF) / 2) << 16) | (((wash >> 8 & 0xFF) / 2) << 8) | ((wash & 0xFF) / 2);
                    shader = new LinearGradient(0, 0, 0, h,
                            new int[]{0x66000000, 0x00000000, 0x00000000, (w0 | 0x4D000000), (w0 | 0xA6000000), (dk & 0x00FFFFFF) | 0xE6000000, 0xFF000000},
                            new float[]{0f, 0.16f, 0.28f, 0.46f, 0.64f, 0.82f, 1f}, Shader.TileMode.CLAMP);
                } else {
                    shader = new LinearGradient(0, 0, 0, h,
                            new int[]{0x66000000, 0x00000000, 0x00000000, (w0 | 0x4D000000), (w0 | 0xB8000000), (w0 | 0xF2000000), wash},
                            new float[]{0f, 0.18f, 0.45f, 0.65f, 0.82f, 0.94f, 1f}, Shader.TileMode.CLAMP);
                }
                paint.setShader(shader);
            }
            canvas.drawRect(0, 0, getWidth(), h, paint);
        }
    }

    /**
     * The same photo blurred 48dp and faded in over its lower half (opaque from 75% down, nothing above
     * 35%), so the picture loses its detail before it loses its colour. Android 12+ only; elsewhere it
     * draws nothing and the fade alone does the job.
     */
    public static final class SoftFoot extends View {
        private Bitmap bitmap;
        private final Paint draw = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint mask = new Paint();
        private final RectF dst = new RectF();
        private final android.graphics.Rect src = new android.graphics.Rect();

        public SoftFoot(Context c) {
            super(c);
            mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            if (Build.VERSION.SDK_INT >= 31) {
                float r = 48f * c.getResources().getDisplayMetrics().density;
                setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
            }
        }

        public void setBitmap(Bitmap b) { bitmap = b; invalidate(); }

        // the blur clamps the photo's last row outwards: without a clip it smears a pale band below the photo
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            setClipBounds(new android.graphics.Rect(0, 0, w, h));
        }

        @Override protected void onDraw(Canvas canvas) {
            if (Build.VERSION.SDK_INT < 31 || bitmap == null) return;
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            // centre-crop the bitmap into the view
            float vr = w / (float) h, br = bitmap.getWidth() / (float) bitmap.getHeight();
            if (br > vr) {
                int sw = Math.round(bitmap.getHeight() * vr);
                int x0 = (bitmap.getWidth() - sw) / 2;
                src.set(x0, 0, x0 + sw, bitmap.getHeight());
            } else {
                int sh = Math.round(bitmap.getWidth() / vr);
                int y0 = (bitmap.getHeight() - sh) / 2;
                src.set(0, y0, bitmap.getWidth(), y0 + sh);
            }
            dst.set(0, 0, w, h);
            int layer = canvas.saveLayer(0, 0, w, h, null);
            canvas.drawBitmap(bitmap, src, dst, draw);
            mask.setShader(new LinearGradient(0, 0, 0, h, new int[]{0x00000000, 0x00000000, 0xFF000000, 0xFF000000},
                    new float[]{0f, 0.35f, 0.75f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, mask);
            canvas.restoreToCount(layer);
        }
    }
}
