package com.my.dial;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

/**
 * The home-screen icon choices, as the original has them: ten colours, each in a dark and a bright version. Every
 * choice is an {@code <activity-alias>} in the manifest that carries the launcher intent filter; exactly one is
 * enabled at a time, and {@link #apply} turns the picked one on before it turns the rest off, so there is never a
 * moment with no launcher entry.
 */
public final class AppIcon {
    /** The colours, in the order the picker shows them. */
    public static final String[] COLORS = {"Red", "Blue", "Green", "Pink", "Orange", "Purple", "Yellow", "Mono", "Glass", "Adaptive"};

    private static final String[] DARK_ALIAS = {"LauncherDark", "LauncherBlueDark", "LauncherGreenDark", "LauncherPinkDark",
            "LauncherOrangeDark", "LauncherPurpleDark", "LauncherYellowDark", "LauncherMonoDark", "LauncherGlassIconDark", "LauncherAdaptiveDark"};
    private static final String[] BRIGHT_ALIAS = {"LauncherDefault", "LauncherBlue", "LauncherGreen", "LauncherPink",
            "LauncherOrange", "LauncherPurple", "LauncherYellow", "LauncherMono", "LauncherGlassIcon", "LauncherAdaptive"};
    private static final int[] DARK_RES = {R.mipmap.ic_launcher_dark, R.mipmap.ic_launcher_blue_dark, R.mipmap.ic_launcher_green_dark,
            R.mipmap.ic_launcher_pink_dark, R.mipmap.ic_launcher_orange_dark, R.mipmap.ic_launcher_purple_dark,
            R.mipmap.ic_launcher_yellow_dark, R.mipmap.ic_launcher_mono_dark, R.mipmap.ic_launcher_glass_dark,
            R.mipmap.ic_launcher_adaptive_dark};
    private static final int[] BRIGHT_RES = {R.mipmap.ic_launcher_bright, R.mipmap.ic_launcher_blue, R.mipmap.ic_launcher_green,
            R.mipmap.ic_launcher_pink, R.mipmap.ic_launcher_orange, R.mipmap.ic_launcher_purple,
            R.mipmap.ic_launcher_yellow, R.mipmap.ic_launcher_mono, R.mipmap.ic_launcher_glass,
            R.mipmap.ic_launcher_adaptive};

    private static volatile int known = -1;

    private AppIcon() {}

    /** Adaptive icons, and so the aliases, need Android 8. */
    public static boolean supported() { return android.os.Build.VERSION.SDK_INT >= 26; }

    public static int count() { return COLORS.length * 2; }

    /** An icon is its colour times two; even is the dark version, odd the bright one. */
    public static int of(int color, boolean dark) { return color * 2 + (dark ? 0 : 1); }

    public static int colorOf(int icon) { return icon / 2; }

    public static boolean isDark(int icon) { return icon % 2 == 0; }

    public static int resOf(int icon) { return isDark(icon) ? DARK_RES[colorOf(icon)] : BRIGHT_RES[colorOf(icon)]; }

    private static String aliasOf(int icon) { return isDark(icon) ? DARK_ALIAS[colorOf(icon)] : BRIGHT_ALIAS[colorOf(icon)]; }

    private static ComponentName component(Context c, int icon) {
        return new ComponentName(c.getPackageName(), "com.my.dial." + aliasOf(icon));
    }

    /** Whichever alias the launcher is really showing, read from the package manager rather than from a setting. */
    public static int current(Context c) {
        if (known >= 0) return known;
        PackageManager pm = c.getPackageManager();
        for (int i = 0; i < count(); i++) {
            try {
                if (pm.getComponentEnabledSetting(component(c, i)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    known = i;
                    return i;
                }
            } catch (Throwable ignored) { }
        }
        known = 0;
        return 0;
    }

    /** Enables [icon] before disabling the rest. */
    public static void apply(Context c, int icon) {
        known = -1;
        PackageManager pm = c.getPackageManager();
        pm.setComponentEnabledSetting(component(c, icon), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
        for (int i = 0; i < count(); i++) {
            if (i == icon) continue;
            try {
                pm.setComponentEnabledSetting(component(c, i), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            } catch (Throwable ignored) { }
        }
        known = icon;
    }
}
