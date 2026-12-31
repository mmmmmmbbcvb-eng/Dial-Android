package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.view.WindowManager;

import java.util.Locale;

/**
 * Every setting of the Settings page that is not a download or a dial setting (those stay with
 * DownloadStore and HomeDialPanel), kept in Prefs as strings: "1" on, "0" off.
 * The few that the rest of the app reads on its own thread are cached in a static as well.
 */
public final class AppSettings {
    private AppSettings() {}

    public static final String REDUCE = "reduce_motion";      // Reduce animation: every move lands at once
    public static final String AMBIENT = "ambient_bg";        // the colour field behind the app
    public static final String STATIC = "static_colors";      // ...held still instead of drifting
    public static final String PIXEL_FONTS = "pixelated_fonts";   // Settings > Advanced & Experimental: shows the Pixel and Dial fonts (off)
    public static final String APP_FONT = "app_font";             // 0 Classic, 1 Pixel, 2 Dial
    public static final String BODY_FONT = "pixel_body_font";     // 0 off, 1 Dial Dot 8x8, 2 Silkscreen, 3 Pixel Arial, 4 Pixelbasel
    public static final String ARTIST_AMBIENT = "artist_ambient"; // artist pages: a colour field from the artist's Apple Music photo, apart from the song's
    public static final String ACCENT_ART = "accent_art";     // accents follow the playing song's artwork
    public static final String REFRESH = "refresh_rate";      // "0" auto, else Hz
    public static final String START = "start_tab";           // 0 Home, 1 Playlists, 2 Podcasts, 3 Library
    public static final String STOP_CLOSE = "stop_on_close";  // stop playing when swiped from recents
    public static final String COUNTRY = "country";           // two letters; "" = the phone's
    public static final String HIDE_USER = "hide_user";       // placeholders for name and photo
    public static final String AUTOPLAY = "autoplay";         // lives in the player's own prefs
    public static final String ARTIST_MOTION = "artist_motion";           // artists' moving covers (Apple Music)
    public static final String ARTIST_MOTION_CELL = "artist_motion_cell";  // ... also over mobile data

    private static volatile String gl = "";
    /** "Reduce animation" as the animation code reads it: no preference lookups on a frame. */
    public static volatile boolean reduceNow;

    /** [def] is what the setting is until somebody changes it. */
    public static boolean flag(Context c, String key, boolean def) {
        String v = Prefs.getRaw(c, key, def ? "1" : "0");
        return !"0".equals(v);
    }

    public static void setFlag(Context c, String key, boolean on) { Prefs.putRaw(c, key, on ? "1" : "0"); }

    public static int number(Context c, String key, int def) {
        try { return Integer.parseInt(Prefs.getRaw(c, key, String.valueOf(def))); } catch (Exception e) { return def; }
    }

    public static void setNumber(Context c, String key, int v) { Prefs.putRaw(c, key, String.valueOf(v)); }

    public static boolean reduceMotion(Context c) { return flag(c, REDUCE, false); }
    public static void setReduce(Context c, boolean on) { setFlag(c, REDUCE, on); reduceNow = on; }
    public static boolean hideUser(Context c) { return flag(c, HIDE_USER, false); }

    // ------------------------------------------------------------------ country

    /** The country content is asked for: the one chosen, else the phone's, else the US. */
    public static String gl() {
        String g = gl;
        if (g != null && g.length() == 2) return g;
        String s = Locale.getDefault().getCountry();
        return s == null || s.length() != 2 ? "US" : s;
    }

    public static void setCountry(Context c, String code) {
        Prefs.putRaw(c, COUNTRY, code == null ? "" : code);
        gl = code == null ? "" : code;
    }

    public static String country(Context c) { return Prefs.getRaw(c, COUNTRY, ""); }

    /** Name of a country code in English. */
    public static String countryName(String code) {
        if (code == null || code.length() != 2) return "Automatic";
        return new Locale("", code).getDisplayCountry(Locale.ENGLISH);
    }

    public static final String[] COUNTRIES = {
            "US", "GB", "CA", "AU", "NZ", "IE", "DE", "AT", "CH", "FR", "BE", "NL", "LU", "ES", "PT", "IT", "SE", "NO", "DK", "FI",
            "IS", "PL", "CZ", "SK", "HU", "RO", "BG", "GR", "TR", "RU", "UA", "BR", "AR", "CL", "CO", "PE", "MX", "IN", "PK", "BD",
            "ID", "MY", "SG", "TH", "VN", "PH", "JP", "KR", "TW", "HK", "IQ", "SA", "AE", "KW", "QA", "BH", "OM", "JO", "LB", "EG",
            "MA", "DZ", "TN", "ZA", "NG", "KE", "IL"
    };

    // ------------------------------------------------------------------ startup

    /** Reads what other threads need and applies the settings that act on the whole app. Call once from onCreate. */
    public static void load(Activity a) {
        gl = country(a);
        reduceNow = reduceMotion(a);
        GlassStyle.load(a);   // an import or a restored backup may carry other glass choices
        applyRefresh(a);
    }

    /** "Refresh rate": 0 lets the system choose; otherwise the display is asked for that rate. */
    /** "Reset settings": everything on the Settings page back to what it was at install. Data is left alone. */
    public static void resetAll(Context c) {
        String[] keys = {REDUCE, AMBIENT, ARTIST_AMBIENT, PIXEL_FONTS, APP_FONT, BODY_FONT, STATIC, ACCENT_ART, REFRESH, START, STOP_CLOSE, COUNTRY, HIDE_USER,
                HomeDialPanel.K_DIALS, HomeDialPanel.K_SOURCE, HomeDialPanel.K_ROWS, HomeDialPanel.K_ARTISTS, HomeDialPanel.K_MIXES,
                HomeDialPanel.K_LUCKY, HomeDialPanel.K_LABELS, HomeDialPanel.K_PIN, HomeDialPanel.K_STYLE, "filter_short", "offline_only",
                GlassStyle.KEY_BLUR, GlassStyle.KEY_SATURATION, GlassStyle.KEY_TINT, GlassStyle.KEY_LENS};
        for (int i = 0; i < keys.length; i++) Prefs.remove(c, keys[i]);
        GlassStyle.load(c);
        gl = "";
        DownloadStore.setWifiOnly(c, false);
        DownloadStore.setSaver(c, false);
        DownloadStore.setLimitMb(c, 0);
        DownloadStore.setSort(c, 0);
        Haptics.setEnabled(c, true);
        c.getApplicationContext().getSharedPreferences("dial_player", Context.MODE_PRIVATE).edit().remove(AUTOPLAY).apply();
    }

    public static void applyRefresh(Activity a) {
        int hz = number(a, REFRESH, 0);
        WindowManager.LayoutParams lp = a.getWindow().getAttributes();
        lp.preferredRefreshRate = hz;
        a.getWindow().setAttributes(lp);
    }
}
