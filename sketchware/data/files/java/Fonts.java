package com.my.dial;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Font setting (Settings > Appearance > Font): 0 SF Pro (iOS, the default), 3 System (the device's own face), 1 Pixel, 2 Dial.
 * Every text follows it, open pages at once and later pages as they are built.
 *
 * Dial's typeface, SF Pro Display, in the five weights its theme ships (W400 regular, W500 medium, W600
 * semibold, W700 bold, W800 heavy). Loaded once from assets/fonts; a weight that fails to load falls back to
 * the system face of about that weight, so nothing breaks on a device where an asset is missing.
 *
 * Pixelated Fonts (Settings > Advanced & Experimental) add the original's pixel faces. With the switch on:
 *  - Appearance > Font: Pixel (Pixelbasel) or Dial (Tiny5 LCD capitals, the logo's face) sets the headers: the
 *    bold and heavy weights, and the titles of dialogs and sheets ([title]). A header is set larger than its own
 *    size (Pixel 1.25x, Dial 1.24x with the letters a little closer) and a small one is first raised (16sp / 13sp).
 *  - Appearance > Pixel body font: Dogica (Dial Dot 8x8), Silkscreen, Pixel Arial or Pixelbasel for the rest of
 *    the text, each drawn at the scale its own proportions need.
 * A pixel face never holds every character, so each is chained in front of SF Pro (Android 10 and up): a letter
 * it lacks is drawn by SF Pro, one character at a time. Languages written in letters no pixel face has (Hebrew,
 * Hindi, Japanese, Korean, Russian, Thai, Ukrainian, Chinese) keep the normal font; Dial keeps Cyrillic.
 */
public final class Fonts {
    private Fonts() { }

    private static final int ROLE_SF = 0, ROLE_HEADER = 1, ROLE_BODY = 2;

    /** Every face this class made, with its role and weight bucket: how a text's face is told apart from one chosen elsewhere. */
    private static final Map<Typeface, int[]> ROLES = new HashMap<Typeface, int[]>();
    private static final Map<String, Typeface> FACES = new HashMap<String, Typeface>();

    // ---- the settings in force
    private static boolean loaded;
    private static boolean headerOn, bodyOn, systemOn;
    private static String headerFile, bodyRegular, bodyBold;
    private static float headerScale = 1f, headerTracking = 0f, headerMinSp = 0f, bodyScale = 1f;

    private static final String[] NON_LATIN = {"he", "iw", "hi", "ja", "ko", "ru", "th", "uk", "zh"};

    private static boolean nonLatin(String lang) {
        for (String l : NON_LATIN) if (l.equals(lang)) return true;
        return false;
    }

    /** Reads Settings again: call after the switch or either font choice changes. */
    public static synchronized void reload(Context c) {
        loaded = true;
        headerOn = false; bodyOn = false;
        headerScale = 1f; headerTracking = 0f; headerMinSp = 0f; bodyScale = 1f;
        int pick = AppSettings.number(c, AppSettings.APP_FONT, 0);
        systemOn = pick == 3;
        if (pick != 1 && pick != 2) return;
        String lang = Locale.getDefault().getLanguage();
        boolean plain = nonLatin(lang);
        boolean dial = pick == 2;
        // the words the normal font draws are not enlarged, and Dial keeps Cyrillic of its own
        if (!plain || (dial && ("ru".equals(lang) || "uk".equals(lang)))) {
            headerOn = true;
            headerFile = !dial ? "fonts/pixelbasel.ttf" : "tr".equals(lang) ? "fonts/tiny5_lcd_caps_tr.ttf" : "fonts/tiny5_lcd_caps.ttf";
            headerScale = dial ? 1.24f : 1.25f;
            headerTracking = dial ? -0.025f : 0f;
            headerMinSp = dial ? 13f : 16f;
        }
        int body = AppSettings.number(c, AppSettings.BODY_FONT, 0);
        if (body >= 1 && body <= 4) {
            bodyOn = true;
            switch (body) {
                case 1: bodyRegular = bodyBold = "fonts/pixel_body.ttf"; bodyScale = 1f; break;
                case 2: bodyRegular = "fonts/silkscreen_regular.ttf"; bodyBold = "fonts/silkscreen_bold.ttf"; bodyScale = 0.85f; break;
                case 3: bodyRegular = "fonts/pixel_arial_regular.ttf"; bodyBold = "fonts/pixel_arial_bold.ttf"; bodyScale = 0.72f; break;
                default: bodyRegular = bodyBold = "fonts/pixelbasel.ttf"; bodyScale = 1.2f + 2f / 14f; break;
            }
            if (plain) bodyScale = 1f;
        }
    }

    private static synchronized void ensure(Context c) { if (!loaded) reload(c); }

    /** The text sizes this class changed, so a later switch can set them back (px as the layout set them). */
    private static final java.util.WeakHashMap<TextView, Float> BASE = new java.util.WeakHashMap<TextView, Float>();
    /** Texts that are a dialog's or sheet's title: they take the header face whatever their weight. */
    private static final java.util.WeakHashMap<TextView, Integer> TITLES = new java.util.WeakHashMap<TextView, Integer>();

    private static String file(int w) {
        if (w >= 800) return "fonts/sf_pro_display_heavy.otf";
        if (w >= 700) return "fonts/sf_pro_display_bold.otf";
        if (w >= 600) return "fonts/sf_pro_display_semibold.otf";
        if (w >= 500) return "fonts/sf_pro_display_medium.otf";
        return "fonts/sf_pro_display_regular.otf";
    }

    private static int bucket(int w) { return w >= 800 ? 800 : w >= 700 ? 700 : w >= 600 ? 600 : w >= 500 ? 500 : 400; }

    private static Typeface sf(Context c, int k) {
        String key = (systemOn ? "sys|" : "sf|") + k;
        Typeface t = FACES.get(key);
        if (t != null) return t;
        try {
            if (systemOn) throw new RuntimeException("system face chosen in Settings");
            t = Typeface.createFromAsset(c.getApplicationContext().getAssets(), file(k));
        } catch (Throwable e) {
            t = android.os.Build.VERSION.SDK_INT >= 28 ? Typeface.create(Typeface.DEFAULT, k, false)
                    : (k >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        FACES.put(key, t);
        ROLES.put(t, new int[]{ROLE_SF, k});
        return t;
    }

    /** [pixel] with SF Pro of weight [k] behind it for the characters it lacks (Android 10 up); [pixel] alone before that. */
    private static Typeface chained(Context c, String pixel, int k) {
        android.content.res.AssetManager am = c.getApplicationContext().getAssets();
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            try {
                android.graphics.fonts.Font pf = new android.graphics.fonts.Font.Builder(am, pixel).setWeight(k).build();
                android.graphics.fonts.Font nf = new android.graphics.fonts.Font.Builder(am, file(k)).setWeight(k).build();
                return new Typeface.CustomFallbackBuilder(new android.graphics.fonts.FontFamily.Builder(pf).build())
                        .addCustomFallback(new android.graphics.fonts.FontFamily.Builder(nf).build())
                        .setStyle(new android.graphics.fonts.FontStyle(k, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
                        .build();
            } catch (Throwable ignored) { }
        }
        try { return Typeface.createFromAsset(am, pixel); } catch (Throwable e) { return null; }
    }

    private static Typeface pixel(Context c, int role, int k) {
        String asset = role == ROLE_HEADER ? headerFile : (k >= 600 ? bodyBold : bodyRegular);
        String key = role + "|" + asset + "|" + k;
        Typeface t = FACES.get(key);
        if (t != null) return t;
        t = chained(c, asset, k);
        if (t == null) return null;
        FACES.put(key, t);
        ROLES.put(t, new int[]{role, k});
        return t;
    }

    public static synchronized Typeface of(Context c, int weight) {
        ensure(c);
        int k = bucket(weight);
        if (k >= 700 && headerOn) { Typeface h = pixel(c, ROLE_HEADER, k); if (h != null) return h; }
        if (k < 700 && bodyOn) { Typeface b = pixel(c, ROLE_BODY, k); if (b != null) return b; }
        return sf(c, k);
    }

    /** The face of a dialog's or sheet's title: the header face where Pixel or Dial is on, else SF Pro of [plainWeight]. */
    public static synchronized Typeface titleOf(Context c, int plainWeight) {
        ensure(c);
        if (headerOn) { Typeface h = pixel(c, ROLE_HEADER, 700); if (h != null) return h; }
        return of(c, plainWeight);
    }

    /** Marks [tv] a title (of a dialog, a sheet, the update card) and sets its face: it follows the header font. */
    public static void title(TextView tv, int plainWeight) {
        if (tv == null) return;
        synchronized (Fonts.class) { TITLES.put(tv, Integer.valueOf(plainWeight)); }
        Typeface t = titleOf(tv.getContext(), plainWeight);
        tv.setTypeface(t);
        sizeFor(tv, t);
    }

    /** The face of the large page titles ("Library", "Podcasts"): Metropolis, or the header face where Pixel or Dial is on. */
    public static synchronized Typeface pageTitle(Context c) {
        ensure(c);
        if (headerOn) { Typeface h = pixel(c, ROLE_HEADER, 800); if (h != null) return h; }
        if (systemOn) return sf(c, 800);
        return HomeTitle.metropolis(c);
    }

    /** Sets [face] on [tv] and sizes it the way its role asks (a page title that takes the header face is set larger). */
    public static void apply(TextView tv, Typeface face) {
        if (tv == null) return;
        tv.setTypeface(face);
        sizeFor(tv, face);
    }

    private static synchronized int[] roleOf(Typeface t) { return t == null ? null : ROLES.get(t); }

    /** Faces that are part of the look on purpose (the Metropolis wordmark, monospace debug text): never replaced. */
    private static final java.util.List<Typeface> KEEP = new java.util.ArrayList<Typeface>();

    public static synchronized void keep(Typeface t) { if (t != null && !KEEP.contains(t)) KEEP.add(t); }

    private static synchronized boolean kept(Typeface t) {
        if (t == Typeface.MONOSPACE) return true;
        return KEEP.contains(t);
    }

    /** Puts SF Pro on every text in [root] now and on every view that is added under it later. */
    public static void cover(View root) {
        if (root == null) return;
        tree(root);
        watch(root);
    }

    private static final ViewGroup.OnHierarchyChangeListener WATCH = new ViewGroup.OnHierarchyChangeListener() {
        @Override public void onChildViewAdded(View parent, View child) { tree(child); watch(child); }
        @Override public void onChildViewRemoved(View parent, View child) { }
    };

    private static void watch(View v) {
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        g.setOnHierarchyChangeListener(WATCH);
        for (int i = 0; i < g.getChildCount(); i++) watch(g.getChildAt(i));
    }

    /** Every text in [v]'s tree, by the size rule the main screen uses: 16sp up medium, 26sp up semibold. */
    public static void tree(View v) {
        if (v == null) return;
        Context c = v.getContext();
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            Typeface old = tv.getTypeface();
            // a weight somebody chose on purpose (our own SF Pro faces) is left alone
            boolean ours = roleOf(old) != null;
            if (ours) sizeFor(tv, old);
            if (!ours && !kept(old)) {
                int w = guessWeight(tv, old);
                Typeface nt = of(c, w);
                tv.setTypeface(nt);
                sizeFor(tv, nt);
                track(tv, w);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tree(g.getChildAt(i));
        }
    }

    /**
     * The weight a text with a face that is not ours should have, read off the original theme's type scale:
     * 28sp up heavy (displayLarge, headlineLarge), 20sp up bold (headlineMedium, titleLarge), a bright 15sp up
     * title semibold (titleMedium), 12sp and under semibold (labels), everything else regular (body).
     * A heavier weight the layout asked for is kept.
     */
    private static int guessWeight(TextView tv, Typeface old) {
        float sp = tv.getTextSize() / tv.getContext().getResources().getDisplayMetrics().scaledDensity;
        int color = tv.getCurrentTextColor();
        boolean bright = (color >>> 24) >= 0xE6 && ((color >> 8) & 0xFF) >= 0xD0;
        int w;
        if (tv instanceof android.widget.EditText) w = 400;
        else if (sp >= 27.5f) w = 800;
        else if (sp >= 19.5f) w = 700;
        else if (sp >= 14.5f) w = bright ? 600 : 400;
        else if (sp <= 11.5f) w = 600;               // labelSmall
        else if (sp <= 12.5f) w = bright ? 600 : 400; // labelMedium against bodySmall
        else w = 400;
        if (old != null) {
            if (android.os.Build.VERSION.SDK_INT >= 28 && old.getWeight() >= 500) w = Math.max(w, old.getWeight());
            if (old.getStyle() >= Typeface.BOLD) w = Math.max(w, 700);
        }
        return w;
    }

    /** The original theme's letter spacing for SF Pro at this size and weight, where the layout set none. */
    private static void track(TextView tv, int weight) {
        if (headerOn || bodyOn || systemOn || tv.getLetterSpacing() != 0f) return;
        float sp = tv.getTextSize() / tv.getContext().getResources().getDisplayMetrics().scaledDensity;
        float t = sp >= 33.5f ? -0.8f : sp >= 27.5f ? -0.7f : sp >= 21.5f ? -0.4f : sp >= 19.5f ? -0.3f
                : sp >= 14.5f && weight >= 600 ? -0.2f : 0f;
        if (t != 0f) tv.setLetterSpacing(t / sp);
    }

    /**
     * A pixel face is drawn low in the em, so a header in it is set larger (Dial's with its letters a little closer), a small
     * header first raised to the least size a header has; body text is set at its face's own scale with no tracking.
     */
    private static synchronized void sizeFor(TextView tv, Typeface face) {
        int[] r = roleOf(face);
        int role = r == null ? ROLE_SF : r[0];
        Float base = BASE.get(tv);
        if (role == ROLE_HEADER || (role == ROLE_BODY && bodyScale != 1f)) {
            if (base == null) { base = tv.getTextSize(); BASE.put(tv, base); }
            float size = base;
            if (role == ROLE_HEADER) {
                float min = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, headerMinSp, tv.getResources().getDisplayMetrics());
                if (size < min && size >= min * 0.8f) size = min;
                size *= headerScale;
                tv.setLetterSpacing(headerTracking);
            } else {
                size *= bodyScale;
                tv.setLetterSpacing(0f);
            }
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        } else {
            if (base != null) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, base);
                tv.setLetterSpacing(0f);
                BASE.remove(tv);
            }
        }
    }

    /** Puts every text in [root] in the face the current setting gives its weight (after the font changes). */
    public static void refresh(View root) {
        if (root == null) return;
        if (root instanceof TextView) {
            TextView tv = (TextView) root;
            Typeface old = tv.getTypeface();
            int[] r = roleOf(old);
            Integer title;
            synchronized (Fonts.class) { title = TITLES.get(tv); }
            if (r != null || title != null) {
                int w = r != null ? r[1] : 400;
                Typeface nt = title != null ? titleOf(root.getContext(), title.intValue()) : of(root.getContext(), w);
                tv.setTypeface(nt);
                sizeFor(tv, nt);
            } else if (!kept(old) && old != HomeTitle.metropolisOrNull()) {
                // a face some other class chose: it follows the setting like the rest
                Typeface nt = of(root.getContext(), guessWeight(tv, old));
                tv.setTypeface(nt);
                sizeFor(tv, nt);
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) refresh(g.getChildAt(i));
        }
    }
}
