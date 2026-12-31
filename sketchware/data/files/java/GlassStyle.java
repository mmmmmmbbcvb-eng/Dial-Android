package com.my.dial;

import android.content.Context;
import android.os.Build;

/**
 * What every glass surface of the app is made of, and at what resolution it is drawn: the original's AppStyle
 * (GLASS / FROST / SOLID) and GlassQuality (LOW .5 / MEDIUM .75 / HIGH 1), with every constant its glass uses.
 *
 *   GLASS  liquid glass: the page behind, saturated, blurred and bent, with the edge light (ClearLiquidGlass).
 *   FROST  the page behind blurred 24dp, under the theme's surface at 65% (dark) / 60% (light), in a hairline.
 *   SOLID  the theme's surface, nothing sampled or blurred ("Reduce dynamic blur" in the original).
 *
 * Glass needs Android 12 (RenderEffect); below it the style is Frost, drawn without a blur.
 */
public final class GlassStyle {
    private GlassStyle() {}

    public static final int GLASS = 0, FROST = 1, SOLID = 2;
    public static final int LOW = 0, MEDIUM = 1, HIGH = 2;

    public static final String KEY_STYLE = "glass_style";
    public static final String KEY_QUALITY = "glass_quality";

    // ---- LiquidGlass.kt: the Frost style's material
    public static final float FROST_BLUR_DP = 24f;
    /** GLASS_RESOLUTION_SCALE: the share of the screen's resolution Frost (and classic glass) records its backdrop at. */
    public static final float FROST_SCALE = 0.33f;
    public static final float FROST_FILL_LIGHT = 0.6f;
    public static final float FROST_FILL_DARK = 0.65f;
    /** FROST_BUTTON_LIFT and FROST_PAGE_BUTTON_VEIL (GlassFill.kt). */
    public static final float FROST_BUTTON_LIFT = 0.16f;
    public static final float FROST_PAGE_BUTTON_VEIL = 0.35f;

    // ---- the themes' own surfaces (DARK_SURFACE / LIGHT_SURFACE)
    public static final int DARK_SURFACE = 0xFF0D0D0F;
    public static final int LIGHT_SURFACE = 0xFFF7F7F9;

    // ---- GLASS_EDGE_WIDTH / GLASS_EDGE_COLOR / surfaceEdgeColor
    public static final float EDGE_DP = 0.5f;
    public static final int EDGE_DARK = 0x1AFFFFFF;    // white 10%
    public static final int EDGE_LIGHT = 0x1A000000;   // black 10%

    // ---- the player's buttons (PLAYER_BUTTON_GLASS_*): clear glass by a rule of their own
    public static final float PLAYER_BUTTON_BLUR_DP = 10f;
    public static final float PLAYER_BUTTON_SATURATION = 1f;

    // ---- the New style's defaults (DEFAULT_CLEAR_GLASS_BLUR / _SATURATION)
    public static final float CLEAR_BLUR_DP = 12f;
    public static final float CLEAR_SATURATION = 0.9f;

    // ---- the glass's drop shadow in the clear style (ClearLiquidGlass.kt): radius 17dp, offset 14dp, 0xFF13252F
    public static final float SHADOW_RADIUS_DP = 17f;
    public static final float SHADOW_OFFSET_DP = 14f;
    public static final int SHADOW_COLOR = 0xFF13252F;
    /** 0.35 * 0.6, light theme only. */
    public static final float SHADOW_ALPHA = 0.35f * 0.6f;

    /** menuScrimColor(): the dim under a menu hung off a button. */
    public static final int MENU_SCRIM_DARK = 0x52000000;    // black 32%
    public static final int MENU_SCRIM_LIGHT = 0x73FFFFFF;   // white 45%

    // ---- "Adjust Glass Effect": percentages of the look above; 100 is the look as shipped
    public static final String KEY_BLUR = "glass_fx_blur";
    public static final String KEY_SATURATION = "glass_fx_saturation";
    public static final String KEY_TINT = "glass_fx_tint";
    public static final String KEY_LENS = "glass_fx_lens";
    public static final int BLUR = 0, SATURATION = 1, TINT = 2, LENS = 3;
    private static final String[] FX_KEYS = {KEY_BLUR, KEY_SATURATION, KEY_TINT, KEY_LENS};
    private static final int[] FX_MAX = {250, 200, 250, 200};
    private static final int[] fx = {100, 100, 100, 100};

    private static volatile int style = GLASS;
    private static volatile int quality = MEDIUM;
    private static volatile int version;
    private static volatile boolean loaded;

    /** Reads the saved choice the first time anything asks. */
    public static void ensure(Context c) {
        if (!loaded && c != null) load(c);
    }

    public static synchronized void load(Context c) {
        style = clamp(AppSettings.number(c.getApplicationContext(), KEY_STYLE, GLASS), GLASS, SOLID);
        quality = clamp(AppSettings.number(c.getApplicationContext(), KEY_QUALITY, MEDIUM), LOW, HIGH);
        for (int i = 0; i < fx.length; i++) fx[i] = clamp(AppSettings.number(c.getApplicationContext(), FX_KEYS[i], 100), 0, FX_MAX[i]);
        loaded = true;
        changed();
    }

    /** One of the glass's adjustments in percent: BLUR, SATURATION, TINT or LENS. */
    public static int fx(int which) { return fx[which]; }
    public static int fxMax(int which) { return FX_MAX[which]; }
    /** The same as a multiplier of the shipped value. */
    public static float fxScale(int which) { return fx[which] / 100f; }

    public static void setFx(Context c, int which, int percent) {
        percent = clamp(percent, 0, FX_MAX[which]);
        AppSettings.setNumber(c.getApplicationContext(), FX_KEYS[which], percent);
        fx[which] = percent;
        changed();
    }

    public static void resetFx(Context c) {
        for (int i = 0; i < fx.length; i++) setFx(c, i, 100);
    }

    /** [argb] with its alpha scaled by the Tint adjustment. */
    public static int tinted(int argb) {
        if (fx[TINT] == 100) return argb;
        int a = Math.min(255, Math.round((argb >>> 24) * fxScale(TINT)));
        return (argb & 0x00FFFFFF) | (a << 24);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** The style as chosen (Glass is kept as Glass even where it cannot be drawn; see [effective]). */
    public static int chosen() { return style; }
    public static int quality() { return quality; }

    /** The style that is drawn: Glass falls back to Frost below Android 12 (AppStyle.choices / PlayerStyle.resolve). */
    public static int effective() {
        int s = style;
        if (s == GLASS && Build.VERSION.SDK_INT < 31) return FROST;
        return s;
    }

    /** True where a surface samples and blurs the page behind it. */
    public static boolean blurs() { return effective() != SOLID && Build.VERSION.SDK_INT >= 31; }

    /** GlassQuality.scaleFor(1f): LOW .5, MEDIUM .75, HIGH 1. */
    public static float qualityScale() {
        switch (quality) {
            case LOW: return 0.5f;
            case HIGH: return 1f;
            default: return 0.75f;
        }
    }

    /** Bumped whenever the style or the quality changes; a surface that drew for an older one draws again. */
    public static int version() { return version; }

    public static void setStyle(Context c, int value) {
        value = clamp(value, GLASS, SOLID);
        AppSettings.setNumber(c.getApplicationContext(), KEY_STYLE, value);
        style = value;
        loaded = true;
        changed();
    }

    public static void setQuality(Context c, int value) {
        value = clamp(value, LOW, HIGH);
        AppSettings.setNumber(c.getApplicationContext(), KEY_QUALITY, value);
        quality = value;
        loaded = true;
        changed();
    }

    private static void changed() {
        version++;
        GlassBackdropRegistry.invalidateAll();
    }

    /** The hairline colour around a frosted or solid surface: white on dark, black on light. */
    public static int edge(boolean dark) { return dark ? EDGE_DARK : EDGE_LIGHT; }
}
