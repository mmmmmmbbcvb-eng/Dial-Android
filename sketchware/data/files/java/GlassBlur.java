package com.my.dial;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;

import android.view.View;

/**
 * Legacy bitmap blur utility retained for compatibility. Live glass no longer
 * polls or snapshots the window; GlassBackdropRegistry supplies the RenderNode scene.
 */
public class GlassBlur {

    public interface Shot {
        /** full is the window at full resolution, or null when no snapshot was possible. */
        void onShot(Bitmap full);
    }

    public static void snapshot(Activity a, final Shot cb) {
        final View decor = a.getWindow().getDecorView();
        final int w = decor.getWidth();
        final int h = decor.getHeight();
        if (w <= 0 || h <= 0) {
            cb.onShot(null);
            return;
        }
        // Live glass is supplied by GlassBackdropRegistry; this legacy method is one-shot only.
        cb.onShot(draw(decor, w, h));
    }

    private static Bitmap draw(View v, int w, int h) {
        try {
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            v.draw(new Canvas(b));
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Shrinks src by div and blurs it. radius is in shrunk pixels (6 at div 10 is strong). */
    public static Bitmap blur(Bitmap src, int div, int radius) {
        int w = Math.max(2, src.getWidth() / div);
        int h = Math.max(2, src.getHeight() / div);
        Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
        int[] a = new int[w * h];
        int[] b = new int[w * h];
        small.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 3; pass++) {
            box(a, b, w, h, radius, true);
            box(b, a, w, h, radius, false);
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(a, 0, w, 0, 0, w, h);
        return out;
    }

    private static int clamp(int v, int max) {
        return v < 0 ? 0 : (v > max ? max : v);
    }

    private static void box(int[] in, int[] out, int w, int h, int r, boolean horiz) {
        int len = horiz ? w : h;
        int lines = horiz ? h : w;
        int step = horiz ? 1 : w;
        int div = 2 * r + 1;
        int last = len - 1;
        for (int l = 0; l < lines; l++) {
            int base = horiz ? l * w : l;
            int sa = 0, sr = 0, sg = 0, sb = 0;
            for (int i = -r; i <= r; i++) {
                int p = in[base + clamp(i, last) * step];
                sa += p >>> 24;
                sr += (p >> 16) & 255;
                sg += (p >> 8) & 255;
                sb += p & 255;
            }
            for (int i = 0; i < len; i++) {
                out[base + i * step] = ((sa / div) << 24) | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                int add = in[base + clamp(i + r + 1, last) * step];
                int rem = in[base + clamp(i - r, last) * step];
                sa += (add >>> 24) - (rem >>> 24);
                sr += ((add >> 16) & 255) - ((rem >> 16) & 255);
                sg += ((add >> 8) & 255) - ((rem >> 8) & 255);
                sb += (add & 255) - (rem & 255);
            }
        }
    }
}
