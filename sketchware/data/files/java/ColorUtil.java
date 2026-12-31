package com.my.dial;

import android.graphics.Bitmap;
import android.graphics.Color;

public class ColorUtil {

    /** Removes emoji and pictographs from text that comes from outside (titles, shelf names). */
    public static String clean(String s) {
        if (s == null) return null;
        boolean dirty = false;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) >= 0x2190) { dirty = true; break; }
        }
        if (!dirty) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (!isPictograph(cp)) b.appendCodePoint(cp);
        }
        return b.toString().replaceAll("[ \\t]{2,}", " ").trim();
    }

    private static boolean isPictograph(int cp) {
        if (cp >= 0x1F000 && cp <= 0x1FAFF) return true;
        if (cp >= 0x2600 && cp <= 0x27BF) return !(cp >= 0x2669 && cp <= 0x266F);
        if (cp >= 0x2B00 && cp <= 0x2BFF) return true;
        if (cp >= 0x23E9 && cp <= 0x23FF) return true;
        if (cp >= 0xFE00 && cp <= 0xFE0F) return true;
        return cp == 0x200D || cp == 0x20E3 || cp == 0x231A || cp == 0x231B || cp == 0x2122 || cp == 0x00A9 || cp == 0x00AE;
    }

    public static int dominant(Bitmap b) {
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 24, 24, true);
            float[] hsv = new float[3];
            double r = 0, g = 0, bl = 0, w = 0;
            for (int x = 0; x < 24; x++) {
                for (int y = 0; y < 24; y++) {
                    int p = s.getPixel(x, y);
                    Color.colorToHSV(p, hsv);
                    double wt = 0.1 + hsv[1] * hsv[2];
                    r += Color.red(p) * wt;
                    g += Color.green(p) * wt;
                    bl += Color.blue(p) * wt;
                    w += wt;
                }
            }
            int c = Color.rgb((int) (r / w), (int) (g / w), (int) (bl / w));
            Color.colorToHSV(c, hsv);
            hsv[1] = Math.min(1f, hsv[1] * 1.15f);
            hsv[2] = Math.max(0.35f, Math.min(0.9f, hsv[2]));
            return Color.HSVToColor(hsv);
        } catch (Exception e) {
            return 0;
        }
    }

    public static int mix(int a, int b, float t) {
        int r = (int) (Color.red(a) * (1 - t) + Color.red(b) * t);
        int g = (int) (Color.green(a) * (1 - t) + Color.green(b) * t);
        int bl = (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t);
        return Color.rgb(r, g, bl);
    }

    public static int top(int c) {
        return mix(c, Color.BLACK, 0.62f);
    }

    public static int mid(int c) {
        return mix(c, Color.BLACK, 0.88f);
    }

    public static int light(int c) {
        return mix(c, Color.WHITE, 0.55f);
    }
}
