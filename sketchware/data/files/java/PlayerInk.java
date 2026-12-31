package com.my.dial;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * The player's colours, ported from Dial's WaveProgress.kt: the accent the song wears (HSL, lifted to a bright
 * saturated tone), the "ink" its text and glyphs are drawn in (white leaning a little toward the accent, or a
 * dark form over a bright sleeve), and the scrim behind the controls over a band that is bright.
 */
final class PlayerInk {
    private PlayerInk() { }

    static final float INK_TINT = 0.28f, INK_TINT_BRIGHT = 0.40f, INK_DARKEN = 0.85f;
    static final float BAND_DARK_FROM = 0.55f, BAND_LIGHT_BELOW = 0.45f;

    static int lerp(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    static int alpha(int c, float a) {
        return (c & 0x00FFFFFF) | (Math.round(Math.max(0f, Math.min(1f, a)) * 255f) << 24);
    }

    static float[] hsl(int c) {
        float r = Color.red(c) / 255f, g = Color.green(c) / 255f, b = Color.blue(c) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        float l = (mx + mn) / 2f, d = mx - mn;
        float[] out = new float[3];
        if (d == 0f) { out[2] = l; return out; }
        float s = d / (1f - Math.abs(2f * l - 1f));
        float h;
        if (mx == r) h = 60f * (((g - b) / d) % 6f);
        else if (mx == g) h = 60f * ((b - r) / d + 2f);
        else h = 60f * ((r - g) / d + 4f);
        out[0] = (h + 360f) % 360f;
        out[1] = Math.max(0f, Math.min(1f, s));
        out[2] = l;
        return out;
    }

    static int fromHsl(float h, float s, float l) {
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

    /** The song's accent: saturated, mid-light. A grey sleeve stays grey. */
    static int accent(int base) {
        if (base == 0) return 0xFFC8C8C8;
        float[] h = hsl(base);
        float s = h[1] < 0.08f ? 0f : Math.max(h[1], 0.6f);
        return fromHsl(h[0], s, Math.max(0.56f, Math.min(0.66f, h[2])));
    }

    /** White leaning toward the accent; over a bright sleeve, the accent taken most of the way to black. */
    static int ink(int base, boolean dark) {
        int acc = accent(base);
        if (!dark) return lerp(Color.WHITE, acc, INK_TINT) | 0xFF000000;
        return lerp(lerp(Color.WHITE, acc, INK_TINT_BRIGHT), Color.BLACK, INK_DARKEN) | 0xFF000000;
    }

    private static float lin(int v) {
        float c = v / 255f;
        return c <= 0.03928f ? c / 12.92f : (float) Math.pow((c + 0.055f) / 1.055f, 2.4f);
    }

    /** Mean relative luminance (linear light) of the sleeve's lower part, where the credits and controls sit. */
    static float bandLuminance(Bitmap art) {
        if (art == null) return 0f;
        try {
            Bitmap t = Bitmap.createScaledBitmap(art, 12, 12, true);
            double sum = 0;
            int n = 0;
            for (int y = 4; y < 12; y++) {
                for (int x = 0; x < 12; x++) {
                    int p = t.getPixel(x, y);
                    sum += 0.2126 * lin(Color.red(p)) + 0.7152 * lin(Color.green(p)) + 0.0722 * lin(Color.blue(p));
                    n++;
                }
            }
            return (float) (sum / n);
        } catch (Throwable e) {
            return 0f;
        }
    }

    static boolean isDark(float band, boolean was) {
        return was ? band >= BAND_LIGHT_BELOW : band >= BAND_DARK_FROM;
    }

    /** Black scrim behind light ink over a bright band: none over a dark one, up to 0.56 at 0.65 and above. */
    static float scrimAlpha(float band) {
        float t = Math.max(0f, Math.min(1f, (band - 0.20f) / (0.65f - 0.20f)));
        float eased = t * t * (3f - 2f * t);
        return Math.round(0.56f * eased * 50f) / 50f;
    }
}
