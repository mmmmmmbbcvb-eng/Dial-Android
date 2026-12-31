package com.my.dial;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.PowerManager;
import android.view.View;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Random;

/** The season the home page is dressed for, picked from the phone's date. */
final class Season {
    private Season() {}

    static final String KEY = "seasonal_themes";
    static final int NONE = 0, WINTER = 1, CHRISTMAS = 2, NEW_YEAR = 3, HALLOWEEN = 4, NOWRUZ = 5, RAMADAN = 6;
    private static final List<WeakReference<View>> VIEWS = new ArrayList<WeakReference<View>>();
    private static Drawable[] parts;
    private static int artFor = NONE;
    private static long began, drawn;

    static int now(Context c) {
        if (!AppSettings.flag(c, KEY, true)) return NONE;
        Calendar day = Calendar.getInstance();
        int m = day.get(Calendar.MONTH), d = day.get(Calendar.DAY_OF_MONTH);
        // the Hijri date comes from the phone (Android 7 and up) and can differ by a day from the sighting
        if (Build.VERSION.SDK_INT >= 24) {
            android.icu.util.IslamicCalendar hijri = new android.icu.util.IslamicCalendar();
            hijri.setCalculationType(android.icu.util.IslamicCalendar.CalculationType.ISLAMIC_UMALQURA);
            int hm = hijri.get(android.icu.util.Calendar.MONTH), hd = hijri.get(android.icu.util.Calendar.DAY_OF_MONTH);
            if (hm == 0) return NONE;                                    // Muharram: nothing festive
            if (hm == 8 || (hm == 9 && hd <= 3)) return RAMADAN;          // Ramadan and Eid al-Fitr
        }
        if ((m == Calendar.DECEMBER && d >= 27) || (m == Calendar.JANUARY && d <= 2)) return NEW_YEAR;
        if (m == Calendar.DECEMBER && d >= 20) return CHRISTMAS;
        if (m == Calendar.OCTOBER && d >= 25) return HALLOWEEN;
        if (m == Calendar.MARCH && d >= 15) return NOWRUZ;
        return m == Calendar.DECEMBER || m == Calendar.JANUARY || m == Calendar.FEBRUARY ? WINTER : NONE;
    }

    /** Seasons with something tall over the logo: the grid makes room for it. */
    static boolean tall(int season) { return season != NONE && season != WINTER && season != NOWRUZ; }

    static void watch(View v) { VIEWS.add(new WeakReference<View>(v)); }

    /** The setting changed: everything dressed draws again. */
    static void changed() {
        for (WeakReference<View> w : VIEWS) {
            View v = w.get();
            if (v != null) v.invalidate();
        }
    }

    /** Whether things may move: not under reduced motion or power saving. */
    static boolean lively(Context c) {
        if (AppSettings.reduceMotion(c)) return false;
        PowerManager power = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        return Build.VERSION.SDK_INT < 21 || power == null || !power.isPowerSaveMode();
    }

    /** The ornaments over the logo's grid; [ox], [oy] is its first square and [unit] one point of its 180 x 240 design. */
    static void dress(View logo, Canvas canvas, float ox, float oy, float unit) {
        int season = now(logo.getContext());
        if (season == NONE) return;
        if (season != artFor) {
            int[] ids = season == WINTER ? new int[]{R.drawable.season_winter}
                    : season == HALLOWEEN ? new int[]{R.drawable.season_halloween, R.drawable.season_bat}
                    : season == NOWRUZ ? new int[]{R.drawable.season_nowruz}
                    : season == RAMADAN ? new int[]{R.drawable.season_ramadan, R.drawable.season_lantern}
                    : season == NEW_YEAR ? new int[]{R.drawable.season_christmas, R.drawable.season_newyear,
                            R.drawable.season_newyear2, R.drawable.season_newyear3}
                    : new int[]{R.drawable.season_christmas};
            parts = new Drawable[ids.length];
            for (int i = 0; i < ids.length; i++) parts[i] = logo.getResources().getDrawable(ids[i]).mutate();
            artFor = season;
            began = 0;
        }
        long clock = android.os.SystemClock.uptimeMillis();
        // the entrance plays again after the logo has been away
        if (began == 0 || clock - drawn > 1000) began = clock;
        drawn = clock;
        boolean move = lively(logo.getContext());
        float since = move ? (clock - began) / 1000f : 10f;
        float t = move ? (clock % 3600000L) / 1000f : 0f;
        float p = Math.min(1f, since / .8f) - 1f;
        float landed = 1f + 2.4f * p * p * p + 1.4f * p * p;       // a soft overshoot

        // the art's canvas is 240 x 320, with its first square at (40, 50)
        float left = ox - 40f * unit, top = oy - 50f * unit;
        for (int i = 0; i < parts.length; i++) {
            Drawable d = parts[i];
            d.setBounds(Math.round(left), Math.round(top), Math.round(left + 240f * unit), Math.round(top + 320f * unit));
            int alpha = 255;
            canvas.save();
            if ((season == CHRISTMAS || season == NEW_YEAR || season == HALLOWEEN) && i == 0) {
                // the hat drops on, then sways
                canvas.translate(0, (landed - 1f) * 45f * unit);
                if (move) canvas.rotate((float) Math.sin(t * 1.7f) * 2.2f, left + 120f * unit, top + 110f * unit);
                alpha = (int) (255 * Math.min(1f, since / .3f));
            } else if (season == NEW_YEAR) {
                // the three fireworks burst one after another
                float[][] at = {{50, 86}, {212, 40}, {210, 196}};
                float life = move ? (t * .55f + i * .33f) % 1f : .5f;
                float grow = .35f + .75f * (1f - (1f - life) * (1f - life));
                canvas.scale(grow, grow, left + at[i - 1][0] * unit, top + at[i - 1][1] * unit);
                alpha = (int) (255 * Math.min(1f, (1f - life) * 2.2f));
            } else if (season == HALLOWEEN) {
                // the bat circles the hat
                canvas.translate((float) Math.sin(t * 1.1f) * 28f * unit, (float) Math.sin(t * 2.2f) * 10f * unit);
                canvas.scale(1f, 1f - .3f * Math.abs((float) Math.sin(t * 9f)), left + 43f * unit, top + 44f * unit);
            } else if (season == RAMADAN) {
                if (i == 1) canvas.rotate((float) Math.sin(t * 1.5f) * 6f, left + 30f * unit, top + 2f * unit);
                else alpha = (int) (215 + 40 * Math.sin(t * 2f));
            } else if (season == NOWRUZ) {
                canvas.rotate((float) Math.sin(t * 1.3f) * 2.5f, left + 30f * unit, top + 128f * unit);
                alpha = (int) (255 * Math.min(1f, since / .5f));
            } else {
                canvas.translate(0, (landed - 1f) * 18f * unit);
            }
            d.setAlpha(Math.max(0, Math.min(255, alpha)));
            d.draw(canvas);
            canvas.restore();
        }
        if (move) logo.postInvalidateDelayed(33);
    }

    /** Falling snow, or sparks for the new year. Never takes a touch; stops on power saving and reduced motion. */
    static class Sky extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[][] flakes = new float[34][4];
        private final float density;

        Sky(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            Random r = new Random(7);
            for (float[] f : flakes) {
                f[0] = r.nextFloat();
                f[1] = r.nextFloat();
                f[2] = 1f + r.nextFloat() * 2.2f;
                f[3] = .5f + r.nextFloat();
            }
            watch(this);
        }

        @Override protected void onDraw(Canvas c) {
            int season = now(getContext());
            if (season == NONE || AppSettings.reduceMotion(getContext())) return;
            PowerManager power = (PowerManager) getContext().getSystemService(Context.POWER_SERVICE);
            if (Build.VERSION.SDK_INT >= 21 && power != null && power.isPowerSaveMode()) return;
            float t = (android.os.SystemClock.uptimeMillis() % 3600000L) / 1000f;
            float h = getHeight(), w = getWidth();
            for (int i = 0; i < flakes.length; i++) {
                float[] f = flakes[i];
                float y = ((f[1] + t * .035f * f[3]) % 1f) * h;
                float x = f[0] * w + (float) Math.sin(t * f[3] + i) * 12f * density;
                boolean twinkle = season == NEW_YEAR || season == RAMADAN;
                int tint = season == NEW_YEAR ? (i % 3 == 0 ? 0xFFFFCE5C : i % 3 == 1 ? 0xFF64C8FF : 0xFFFF7AA8)
                        : season == RAMADAN ? 0xFFFFDC8A
                        : season == HALLOWEEN ? (i % 2 == 0 ? 0xFFFF8A2A : 0xFF9B6BE0)
                        : season == NOWRUZ ? (i % 2 == 0 ? 0xFFFF9FC4 : 0xFF6DD47E) : 0xFFEAF6FF;
                paint.setColor(tint);
                paint.setAlpha(twinkle ? (int) (50 + 130 * Math.abs(Math.sin(t * 1.6f * f[3] + i))) : (int) (60 + 45 * f[2]));
                // Ramadan's stars stay where they are; everything else falls
                if (season == RAMADAN) y = f[1] * h;
                if (season == NOWRUZ) {
                    c.save();
                    c.rotate((t * 40f * f[3] + i * 37) % 360f, x, y);
                    c.drawOval(x - f[2] * 2f * density, y - f[2] * density, x + f[2] * 2f * density, y + f[2] * density, paint);
                    c.restore();
                } else c.drawCircle(x, y, f[2] * density, paint);
            }
            postInvalidateDelayed(33);
        }
    }
}
