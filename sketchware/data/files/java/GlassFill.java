package com.my.dial;

import android.graphics.Color;

/**
 * The glass fill, computed the way the original does it (GlassFill.kt clearGlassFillColor + LiquidGlass.kt
 * clearGlassFill), at the settings the original ships with: 90% transparency, black tint (white on light),
 * 30% shade on dark. Every glass surface (bars, buttons, menus) takes its fill from here so they all read
 * as the same material.
 *
 * Layers, bottom to top:
 *   1. the theme surface (0xFF121212 dark / 0xFFFAFAFA light) at (1 - transparency)
 *   2. the clear veil: white 3% on dark, 14% on light, scaled by strength
 *   3. the tint wash (black on dark, white on light) at TINT_WASH * strength
 *   4. the shade: black at darkness * MAX_SHADE * strength
 * where strength = (1 - transparency) / (1 - REFERENCE_TRANSPARENCY), clamped to 0..1.
 */
final class GlassFill {
    private GlassFill() {}

    /** DEFAULT_CLEAR_GLASS_TRANSPARENCY and CLEAR_GLASS_REFERENCE_TRANSPARENCY. */
    static final float TRANSPARENCY = 0.9f;
    static final float REFERENCE_TRANSPARENCY = 0.8f;
    static final float TINT_WASH = 0.28f;
    static final float MAX_SHADE = 0.85f;
    static final float DARKNESS_DARK = 0.3f;
    static final float DARKNESS_LIGHT = 0f;

    /** The selected-tab indicator: white at 14% on dark (DARK_INDICATOR_OPACITY), 50% on light. */
    static final int INDICATOR_DARK = 0x24FFFFFF;
    static final int INDICATOR_LIGHT = 0x80FFFFFF;

    private static int cacheDark, cacheLight;
    private static boolean haveDark, haveLight;

    static synchronized int clearFill(boolean dark) {
        if (dark) {
            if (!haveDark) { cacheDark = compute(true); haveDark = true; }
            return cacheDark;
        }
        if (!haveLight) { cacheLight = compute(false); haveLight = true; }
        return cacheLight;
    }

    private static int compute(boolean dark) {
        float strength = Math.max(0f, Math.min(1f, (1f - TRANSPARENCY) / (1f - REFERENCE_TRANSPARENCY)));
        float surfaceA = Math.max(0f, Math.min(1f, 1f - TRANSPARENCY));
        float gray = (dark ? 0x12 : 0xFA) / 255f;

        // 1. theme surface
        float a = surfaceA;
        float r = gray, g = gray, b = gray;
        // 2. veil (white) over it
        float[] c = over(1f, 1f, 1f, (dark ? 0.03f : 0.14f) * strength, r, g, b, a);
        // 3. tint wash
        float tint = dark ? 0f : 1f;
        c = over(tint, tint, tint, TINT_WASH * strength, c[0], c[1], c[2], c[3]);
        // 4. shade
        float shade = (dark ? DARKNESS_DARK : DARKNESS_LIGHT) * MAX_SHADE * strength;
        if (shade > 0f) c = over(0f, 0f, 0f, Math.min(1f, shade), c[0], c[1], c[2], c[3]);

        return Color.argb(Math.round(c[3] * 255f), Math.round(c[0] * 255f), Math.round(c[1] * 255f), Math.round(c[2] * 255f));
    }

    /** Source-over: src (straight alpha) onto dst (straight alpha). Returns {r, g, b, a}. */
    private static float[] over(float sr, float sg, float sb, float sa, float dr, float dg, float db, float da) {
        float oa = sa + da * (1f - sa);
        if (oa <= 0f) return new float[]{0f, 0f, 0f, 0f};
        float k = da * (1f - sa);
        return new float[]{(sr * sa + dr * k) / oa, (sg * sa + dg * k) / oa, (sb * sa + db * k) / oa, oa};
    }

    // ------------------------------------------------------------------------------------------
    // The original's other fills (LiquidGlass.kt / GlassFill.kt / GlassLegibility.kt), at its shipped options.
    // ------------------------------------------------------------------------------------------

    /** LEGIBLE_LIGHT_FILL: the least fill a menu's text is read off. */
    static final float LEGIBLE_FILL = 0.6f;
    /** SURFACE_OPACITY: classic glass's fill opacity at its reference transparency (1 - 0.6). */
    static final float SURFACE_OPACITY = 0.4f;
    /** GLASS_REFERENCE_TRANSPARENCY and the transparency the classic options ship at. */
    static final float CLASSIC_REFERENCE_TRANSPARENCY = 0.6f;

    /** clearGlassVeil(): the stock glass's whole fill (pages that do not follow the glass options). */
    static int clearVeil(boolean dark) { return Color.argb(Math.round((dark ? 0.03f : 0.14f) * 255f), 255, 255, 255); }

    /** clearGlassStrength() at the shipped transparency: how much caustic, veil and tint is left. */
    static float strength() { return Math.max(0f, Math.min(1f, (1f - TRANSPARENCY) / (1f - REFERENCE_TRANSPARENCY))); }

    /** [top] (straight ARGB) laid over [under]; [top] itself when nothing is under it. */
    static int over(int top, int under) {
        if (Color.alpha(under) == 0) return top;
        if (Color.alpha(top) == 0) return under;
        float[] c = over(Color.red(top) / 255f, Color.green(top) / 255f, Color.blue(top) / 255f, Color.alpha(top) / 255f,
                Color.red(under) / 255f, Color.green(under) / 255f, Color.blue(under) / 255f, Color.alpha(under) / 255f);
        return Color.argb(Math.round(c[3] * 255f), Math.round(c[0] * 255f), Math.round(c[1] * 255f), Math.round(c[2] * 255f));
    }

    /** [argb] with its alpha replaced by [alpha] (0..1). */
    static int withAlpha(int argb, float alpha) {
        return Color.argb(Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f), Color.red(argb), Color.green(argb), Color.blue(argb));
    }

    /** legibleFloor(): all of LEGIBLE_FILL up to the reference transparency, fading to none at 100%. */
    private static float legibleFloor() {
        float strength = Math.max(0f, Math.min(1f, (1f - TRANSPARENCY) / (1f - REFERENCE_TRANSPARENCY)));
        return LEGIBLE_FILL * strength;
    }

    private static int cacheMenuDark, cacheMenuLight, cacheLwDark, cacheLwLight;
    private static boolean haveMenuDark, haveMenuLight, haveLwDark, haveLwLight;

    /**
     * The clear glass's fill under a menu's text (glassMenu: carriesText): brought up to the legible floor with
     * the theme's own near-black (dark) or near-white (light), as legibleOnDark / legibleOnLight do.
     */
    static synchronized int menuFill(boolean dark) {
        if (dark) {
            if (!haveMenuDark) { cacheMenuDark = legible(clearFill(true), 0xFF121212, legibleFloor()); haveMenuDark = true; }
            return cacheMenuDark;
        }
        if (!haveMenuLight) { cacheMenuLight = legible(clearFill(false), 0xFFFAFAFA, legibleFloor()); haveMenuLight = true; }
        return cacheMenuLight;
    }

    private static int legible(int fill, int ground, float floor) {
        float a = Color.alpha(fill) / 255f;
        if (a >= floor || floor <= 0f) return fill;
        float under = (floor - a) / (1f - a);
        return over(fill, withAlpha(ground, under));
    }

    /**
     * lightweightLiquidGlass's fill: classicGlassFillColor over the theme's tint at SURFACE_OPACITY, with the classic
     * options at their shipped values (transparency 90%, black tint and 30% shade on dark, white and none on light).
     * It is what the settings' switches, the segmented track, the chips and the detail pages' small controls wear.
     */
    static synchronized int lightweightFill(boolean dark) {
        if (dark) {
            if (!haveLwDark) { cacheLwDark = classicFill(true); haveLwDark = true; }
            return cacheLwDark;
        }
        if (!haveLwLight) { cacheLwLight = classicFill(false); haveLwLight = true; }
        return cacheLwLight;
    }

    private static int classicFill(boolean dark) {
        float density = Math.max(0f, (1f - TRANSPARENCY) / SURFACE_OPACITY);
        float gray = (dark ? 0x12 : 0xFA) / 255f;
        float a = Math.max(0f, Math.min(1f, SURFACE_OPACITY * density));
        float[] c = {gray, gray, gray, a};
        float tint = dark ? 0f : 1f;
        c = over(tint, tint, tint, Math.max(0f, Math.min(1f, TINT_WASH * density)), c[0], c[1], c[2], c[3]);
        float shade = (dark ? DARKNESS_DARK : DARKNESS_LIGHT) * MAX_SHADE * density;
        if (shade > 0f) c = over(0f, 0f, 0f, Math.min(1f, shade), c[0], c[1], c[2], c[3]);
        return Color.argb(Math.round(c[3] * 255f), Math.round(c[0] * 255f), Math.round(c[1] * 255f), Math.round(c[2] * 255f));
    }

    /** The Frost style's fill: the theme's surface, see-through (FROST_FILL_DARK .65 / FROST_FILL_LIGHT .6). */
    static int frostFill(boolean dark, boolean carriesText) {
        int f = withAlpha(dark ? GlassStyle.DARK_SURFACE : GlassStyle.LIGHT_SURFACE, dark ? GlassStyle.FROST_FILL_DARK : GlassStyle.FROST_FILL_LIGHT);
        // legibleOnLight at the full floor, for black text on a light theme's frost
        if (carriesText && !dark) f = legible(f, 0xFFFAFAFA, LEGIBLE_FILL);
        return f;
    }

    /** A frosted button told its ground: a pale lift (FROST_BUTTON_LIFT on dark, FROST_PAGE_BUTTON_VEIL on light). */
    static int frostButtonFill(boolean dark, int underlay) {
        int lift = withAlpha(0xFFFFFFFF, dark ? GlassStyle.FROST_BUTTON_LIFT : GlassStyle.FROST_PAGE_BUTTON_VEIL);
        return over(lift, underlay);
    }
}
