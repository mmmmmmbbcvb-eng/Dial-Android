package com.my.dial;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * The original's way of colouring the app from the playing song's artwork (ArtworkPalette.kt + MeshGradient.kt),
 * with no library behind it: the same median-cut quantiser androidx Palette uses, then
 *
 *  - the accent: the one swatch that reads most as a colour (pickAccentSwatch), lifted to a usable tone
 *    (accentOf, dark theme). This is what the buttons, the logo, the progress bars AND the main ambient blob wear;
 *  - the second ambient blob: the artwork's most colourful common swatch (the first mesh colour).
 */
public final class SongColors {
    private SongColors() { }

    /** accent: what the app wears. second: the ambient background's second blob (raw, the view tones it). 0 = unreadable. */
    public static final class Result {
        public int accent;
        public int second;
    }

    private static final int SWATCH_COUNT = 24;     // SWATCH_COUNT
    private static final int RESIZE_AREA = 112 * 112; // androidx Palette's default

    /** Reads [b]; never null, both colours are 0 when the picture has nothing to read. */
    public static Result of(Bitmap b) {
        Result r = new Result();
        if (b == null || b.getWidth() < 2 || b.getHeight() < 2) return r;
        try {
            Bitmap s = scaleDown(b);
            List<Swatch> all = swatches(s, SWATCH_COUNT, true);
            if (all.isEmpty()) return r;
            int[][] sw = new int[all.size()][2];
            for (int i = 0; i < sw.length; i++) { sw[i][0] = all.get(i).rgb; sw[i][1] = all.get(i).population; }
            r.accent = accentOf(pickAccentSwatch(sw), true);

            List<Swatch> found = swatches(s, SWATCH_COUNT, false);
            if (found.isEmpty()) found = all;
            r.second = meshFirst(found);
        } catch (Throwable t) {
            r.accent = 0;
            r.second = 0;
        }
        return r;
    }

    // ------------------------------------------------------------ the accent (ArtworkPalette.kt)

    private static final float ACCENT_DEEP_FULL_FROM = 0.25f;
    private static final float ACCENT_DEEP_KEPT = 0.5f;
    private static final float ACCENT_DEEP_MIN_LIGHTNESS = 0.07f;
    private static final float ACCENT_DEEP_MIN_SATURATION = 0.45f;
    private static final float ACCENT_MIN_LIGHTNESS = 0.16f;
    private static final float ACCENT_PALE_FROM = 0.80f;
    private static final float ACCENT_CHROMA_FLOOR = 0.01f;

    /** The one accent colour a sleeve gets out of its swatches ({rgb, population}): chroma against sqrt(population). */
    static int pickAccentSwatch(int[][] swatches) {
        List<int[]> candidates = new ArrayList<int[]>();
        for (int[] s : swatches) {
            float[] hsl = hsl(s[0]);
            // a deep colour of a real hue (navy, wine, forest) is a candidate; a near-black is not
            if (hsl[2] >= ACCENT_MIN_LIGHTNESS || (hsl[2] >= ACCENT_DEEP_MIN_LIGHTNESS && hsl[1] >= ACCENT_DEEP_MIN_SATURATION)) candidates.add(s);
        }
        if (candidates.isEmpty()) {
            int[] best = swatches[0];
            float bestL = hsl(best[0])[2];
            for (int[] s : swatches) {
                float l = hsl(s[0])[2];
                if (l > bestL) { best = s; bestL = l; }
            }
            return best[0];
        }
        int[] best = null;
        float bestScore = -1f;
        for (int[] s : candidates) {
            float[] hsl = hsl(s[0]);
            float pale = hsl[2] > ACCENT_PALE_FROM ? 0.5f : 1f;
            float score = (accentStrength(hsl[1], hsl[2]) * pale + ACCENT_CHROMA_FLOOR) * (float) Math.sqrt(s[1]);
            if (best == null || score > bestScore) { best = s; bestScore = score; }
        }
        return best[0];
    }

    static float accentStrength(float saturation, float lightness) {
        float l = clamp(lightness, 0f, 1f);
        float poles = 1f - Math.abs(2f * l - 1f);
        float shape = l < ACCENT_DEEP_FULL_FROM ? ACCENT_DEEP_KEPT : poles;
        return clamp(saturation, 0f, 1f) * shape;
    }

    /** The colour made into an accent: saturated enough to read as a colour, lit so it stays legible. */
    public static int accentOf(int color, boolean dark) {
        float[] hsl = hsl(color);
        hsl[1] = clamp(adaptedSaturation(hsl[1], 0.55f, 1f), 0f, 1f);
        hsl[2] = dark ? clamp(hsl[2], 0.62f, 0.78f) : clamp(hsl[2], 0.30f, 0.44f);
        return hslToColor(hsl[0], hsl[1], hsl[2]);
    }

    /** Keeps neutral artwork neutral instead of inventing a hue for it. */
    private static float adaptedSaturation(float source, float min, float max) {
        float s = clamp(source, 0f, 1f);
        return s < 0.12f ? s : clamp(s, min, max);
    }

    // ------------------------------------------------------------ the second blob (MeshGradient.kt, first mesh colour)

    private static final float MESH_MIN_CHROMA = 0.10f;
    private static final int MESH_FALLBACK = 0xFF3A1C71;

    /**
     * [found]: the art's swatches. Chromatic ones are ranked by chroma against the square root of how common they
     * are (rank, most common first); with no colour at all, the most common swatch wins.
     */
    private static int meshFirst(List<Swatch> found) {
        if (found.isEmpty()) return MESH_FALLBACK;
        List<Swatch> byPop = new ArrayList<Swatch>(found);
        Collections.sort(byPop, new Comparator<Swatch>() {
            @Override public int compare(Swatch a, Swatch b) { return b.population - a.population; }
        });
        int best = -1;
        float bestScore = -1f;
        for (int i = 0; i < byPop.size(); i++) {
            int c = byPop.get(i).rgb;
            float ch = chroma(c);
            if (ch < MESH_MIN_CHROMA) continue;
            float score = ch * (float) Math.sqrt(1f / (1 + i));
            if (best == -1 || score > bestScore) { best = c; bestScore = score; }
        }
        return best == -1 ? byPop.get(0).rgb : best;
    }

    /** Colourfulness as max minus min channel, 0..1. */
    private static float chroma(int c) {
        int mx = Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c)));
        int mn = Math.min(Color.red(c), Math.min(Color.green(c), Color.blue(c)));
        return (mx - mn) / 255f;
    }

    // ------------------------------------------------------------ the quantiser (androidx Palette's ColorCutQuantizer)

    private static final class Swatch {
        final int rgb;
        final int population;
        Swatch(int rgb, int population) { this.rgb = rgb; this.population = population; }
    }

    private static Bitmap scaleDown(Bitmap b) {
        int area = b.getWidth() * b.getHeight();
        if (area <= RESIZE_AREA) return b;
        double ratio = Math.sqrt(RESIZE_AREA / (double) area);
        return Bitmap.createScaledBitmap(b, (int) Math.ceil(b.getWidth() * ratio), (int) Math.ceil(b.getHeight() * ratio), false);
    }

    private static final int WORD = 5;

    private static int quantizedRed(int c) { return (c >> (WORD + WORD)) & 31; }
    private static int quantizedGreen(int c) { return (c >> WORD) & 31; }
    private static int quantizedBlue(int c) { return c & 31; }

    private static int approximateToRgb888(int r, int g, int b) { return Color.rgb(r << 3, g << 3, b << 3); }

    private static int approximateToRgb888(int c) {
        return approximateToRgb888(quantizedRed(c), quantizedGreen(c), quantizedBlue(c));
    }

    private static int quantizeFromRgb888(int c) {
        return ((Color.red(c) >> 3) << (WORD + WORD)) | ((Color.green(c) >> 3) << WORD) | (Color.blue(c) >> 3);
    }

    /** Palette's default filter: not near-black, not near-white, not the red "I line". */
    private static boolean ignored(int rgb) {
        float[] hsl = hsl(rgb);
        boolean black = hsl[2] <= 0.05f;
        boolean white = hsl[2] >= 0.95f;
        boolean redLine = hsl[0] >= 10f && hsl[0] <= 37f && hsl[1] <= 0.82f;
        return black || white || redLine;
    }

    private static List<Swatch> swatches(Bitmap bmp, int maxColors, boolean clearFilters) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        final int[] hist = new int[1 << 15];
        for (int i = 0; i < px.length; i++) hist[quantizeFromRgb888(px[i])]++;

        int distinct = 0;
        for (int i = 0; i < hist.length; i++) {
            if (hist[i] > 0 && !clearFilters && ignored(approximateToRgb888(i))) hist[i] = 0;
            if (hist[i] > 0) distinct++;
        }
        final int[] colors = new int[distinct];
        int n = 0;
        for (int i = 0; i < hist.length; i++) if (hist[i] > 0) colors[n++] = i;

        List<Swatch> out = new ArrayList<Swatch>();
        if (distinct == 0) return out;
        if (distinct <= maxColors) {
            for (int c : colors) out.add(new Swatch(approximateToRgb888(c), hist[c]));
            return out;
        }
        PriorityQueue<Vbox> queue = new PriorityQueue<Vbox>(maxColors, new Comparator<Vbox>() {
            @Override public int compare(Vbox a, Vbox b) { return b.volume() - a.volume(); }
        });
        queue.offer(new Vbox(colors, hist, 0, colors.length - 1));
        while (queue.size() < maxColors) {
            Vbox v = queue.poll();
            if (v != null && v.canSplit()) {
                queue.offer(v.split());
                queue.offer(v);
            } else {
                break;
            }
        }
        for (Vbox v : queue) out.add(v.average());
        return out;
    }

    /** A box in RGB space over colors[lower..upper]. */
    private static final class Vbox {
        final int[] colors;
        final int[] hist;
        int lower, upper;
        int population;
        int minR, maxR, minG, maxG, minB, maxB;

        Vbox(int[] colors, int[] hist, int lower, int upper) {
            this.colors = colors;
            this.hist = hist;
            this.lower = lower;
            this.upper = upper;
            fit();
        }

        int volume() { return (maxR - minR + 1) * (maxG - minG + 1) * (maxB - minB + 1); }

        boolean canSplit() { return upper > lower; }

        void fit() {
            int rMin = Integer.MAX_VALUE, gMin = Integer.MAX_VALUE, bMin = Integer.MAX_VALUE;
            int rMax = Integer.MIN_VALUE, gMax = Integer.MIN_VALUE, bMax = Integer.MIN_VALUE;
            int total = 0;
            for (int i = lower; i <= upper; i++) {
                int c = colors[i];
                total += hist[c];
                int r = quantizedRed(c), g = quantizedGreen(c), b = quantizedBlue(c);
                if (r > rMax) rMax = r;
                if (r < rMin) rMin = r;
                if (g > gMax) gMax = g;
                if (g < gMin) gMin = g;
                if (b > bMax) bMax = b;
                if (b < bMin) bMin = b;
            }
            minR = rMin; maxR = rMax; minG = gMin; maxG = gMax; minB = bMin; maxB = bMax;
            population = total;
        }

        Vbox split() {
            int point = splitPoint();
            Vbox other = new Vbox(colors, hist, point + 1, upper);
            upper = point;
            fit();
            return other;
        }

        private int splitPoint() {
            int rl = maxR - minR, gl = maxG - minG, bl = maxB - minB;
            int dim = (rl >= gl && rl >= bl) ? 0 : (gl >= rl && gl >= bl) ? 1 : 2;
            swizzle(dim);
            Arrays.sort(colors, lower, upper + 1);
            swizzle(dim);
            int mid = population / 2;
            for (int i = lower, count = 0; i <= upper; i++) {
                count += hist[colors[i]];
                if (count >= mid) return Math.min(upper - 1, i);
            }
            return lower;
        }

        /** Puts the longest dimension in the most significant bits so a plain sort orders by it (self-inverse). */
        private void swizzle(int dim) {
            if (dim == 1) {
                for (int i = lower; i <= upper; i++) {
                    int c = colors[i];
                    colors[i] = (quantizedGreen(c) << (WORD + WORD)) | (quantizedRed(c) << WORD) | quantizedBlue(c);
                }
            } else if (dim == 2) {
                for (int i = lower; i <= upper; i++) {
                    int c = colors[i];
                    colors[i] = (quantizedBlue(c) << (WORD + WORD)) | (quantizedGreen(c) << WORD) | quantizedRed(c);
                }
            }
        }

        Swatch average() {
            long rs = 0, gs = 0, bs = 0;
            int total = 0;
            for (int i = lower; i <= upper; i++) {
                int c = colors[i];
                int p = hist[c];
                total += p;
                rs += (long) p * quantizedRed(c);
                gs += (long) p * quantizedGreen(c);
                bs += (long) p * quantizedBlue(c);
            }
            int r = Math.round(rs / (float) total), g = Math.round(gs / (float) total), b = Math.round(bs / (float) total);
            return new Swatch(approximateToRgb888(r, g, b), total);
        }
    }

    // ------------------------------------------------------------ HSL (same maths as androidx ColorUtils)

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    static float[] hsl(int c) {
        float r = Color.red(c) / 255f, g = Color.green(c) / 255f, b = Color.blue(c) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        float d = mx - mn, l = (mx + mn) / 2f, h, s;
        if (mx == mn) {
            h = 0f;
            s = 0f;
        } else {
            if (mx == r) h = ((g - b) / d) % 6f;
            else if (mx == g) h = ((b - r) / d) + 2f;
            else h = ((r - g) / d) + 4f;
            s = d / (1f - Math.abs(2f * l - 1f));
        }
        h = (h * 60f) % 360f;
        if (h < 0f) h += 360f;
        return new float[]{clamp(h, 0f, 360f), clamp(s, 0f, 1f), clamp(l, 0f, 1f)};
    }

    static int hslToColor(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float m = l - 0.5f * c;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float r, g, b;
        switch ((int) h / 60) {
            case 0: r = c; g = x; b = 0f; break;
            case 1: r = x; g = c; b = 0f; break;
            case 2: r = 0f; g = c; b = x; break;
            case 3: r = 0f; g = x; b = c; break;
            case 4: r = x; g = 0f; b = c; break;
            default: r = c; g = 0f; b = x; break;
        }
        return Color.rgb(Math.round(255f * clamp(r + m, 0f, 1f)), Math.round(255f * clamp(g + m, 0f, 1f)), Math.round(255f * clamp(b + m, 0f, 1f)));
    }
}
