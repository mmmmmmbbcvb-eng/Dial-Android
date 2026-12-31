package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * The glass pieces of "Upcoming concerts": one show as a pane of Liquid Glass (a date badge, the venue, the
 * place, the time), the empty / set-up / loading cards, and the two small sheets that take the person's
 * Ticketmaster key and Bandsintown app id. Used by the artist page's shelf and by the concerts page.
 */
public final class ConcertsUi {
    private ConcertsUi() { }

    public static final int INK = 0xFFFFFFFF, INK2 = 0x99FFFFFF, INK3 = 0x66FFFFFF;
    /** The colour of the "concerts" page itself: a warm pink, as Apple Music's. */
    public static final int BRAND = 0xFFFF4D6A;

    private static int dp(Activity a, float v) { return StatsUi.dp(a, v); }

    // ------------------------------------------------------------ one show

    /**
     * A show as a glass card. [width] is in dp (a shelf wants a fixed one), or -1 for the page's width.
     * The date badge sits on the left, the venue and the place beside it; the card opens the ticket page.
     */
    public static View card(final Activity a, View sceneRoot, final Concerts.Concert c, int accent, boolean showArtist, int width) {
        FrameLayout f = StatsUi.glass(a, sceneRoot, 22);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 14), dp(a, 13), dp(a, 14), dp(a, 13));
        row.setMinimumHeight(dp(a, 84));

        // the date badge: MONTH over the day, a hairline after it
        LinearLayout badge = new LinearLayout(a);
        badge.setOrientation(LinearLayout.VERTICAL);
        badge.setGravity(Gravity.CENTER);
        TextView mo = StatsUi.text(a, StatsEngine.MONTHS[Concerts.month(c)].toUpperCase(), 11.5f, accent, 700);
        mo.setLetterSpacing(0.08f);
        badge.addView(mo, new LinearLayout.LayoutParams(-2, -2));
        TextView dy = StatsUi.text(a, String.valueOf(Concerts.day(c)), 28, INK, 700);
        LinearLayout.LayoutParams dp0 = new LinearLayout.LayoutParams(-2, -2);
        dp0.topMargin = dp(a, 2);
        badge.addView(dy, dp0);
        row.addView(badge, new LinearLayout.LayoutParams(dp(a, 48), -2));

        View rule = new View(a);
        rule.setBackgroundColor(0x24FFFFFF);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(Math.max(1, dp(a, 0.75f)), dp(a, 46));
        rp.leftMargin = dp(a, 12);
        row.addView(rule, rp);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        if (showArtist) {
            TextView who = StatsUi.text(a, c.artist, 12.5f, accent, 600);
            who.setSingleLine(true);
            who.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(who, new LinearLayout.LayoutParams(-1, -2));
        }
        TextView venue = StatsUi.text(a, c.venue.length() > 0 ? c.venue : "Venue to be announced", 16.5f, INK, 600);
        venue.setSingleLine(true);
        venue.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
        vp.topMargin = showArtist ? dp(a, 2) : 0;
        col.addView(venue, vp);
        String place = c.place();
        if (place.length() > 0) {
            TextView pl = StatsUi.text(a, place, 14, INK2, 400);
            pl.setSingleLine(true);
            pl.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
            pp.topMargin = dp(a, 3);
            col.addView(pl, pp);
        }
        TextView when = StatsUi.text(a, whenLine(c), 13, INK3, 500);
        when.setSingleLine(true);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2);
        wp.topMargin = dp(a, 3);
        col.addView(when, wp);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
        cp.leftMargin = dp(a, 12);
        row.addView(col, cp);

        ImageView go = new ImageView(a);
        go.setImageResource(R.drawable.ic_ticket);
        go.setAlpha(0.7f);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(a, 22), dp(a, 22));
        gp.leftMargin = dp(a, 8);
        row.addView(go, gp);

        f.addView(row, new FrameLayout.LayoutParams(-1, -2));
        f.setLayoutParams(new LinearLayout.LayoutParams(width < 0 ? -1 : dp(a, width), -2));
        f.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                open(a, c);
            }
        });
        // the card gives a little under the finger, as the rest of the page's glass does
        f.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int m = e.getActionMasked();
                if (m == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(120).start();
                else if (m == MotionEvent.ACTION_UP || m == MotionEvent.ACTION_CANCEL) v.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
                return false;
            }
        });
        return f;
    }

    /** "Sat 20:00" (or just "Sat" when the time is not known). */
    public static String whenLine(Concerts.Concert c) {
        String[] dow = StatsEngine.DOW;
        String s = dow[Concerts.weekday(c)];
        if (c.localTime.length() > 0) s += " • " + c.localTime;
        s += " • " + Concerts.year(c);
        return s;
    }

    private static void open(Activity a, Concerts.Concert c) {
        if (c.url == null || c.url.length() == 0) { Notice.show(a, "No ticket page for this show"); return; }
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(c.url)));
        } catch (Throwable e) {
            Notice.show(a, "Couldn't open the ticket page");
        }
    }

    // ------------------------------------------------------------ cards that say something

    /** A glass card with a title, a few lines under it and, optionally, a glass button. */
    public static View message(final Activity a, View sceneRoot, String title, String sub, String action, View.OnClickListener click) {
        FrameLayout f = StatsUi.glass(a, sceneRoot, 24);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(a, 20), dp(a, 20), dp(a, 20), dp(a, 20));
        ImageView ic = new ImageView(a);
        ic.setImageResource(R.drawable.ic_ticket);
        ic.setAlpha(0.9f);
        col.addView(ic, new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)));
        TextView t = StatsUi.text(a, title, 20, INK, 700);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(a, 12);
        col.addView(t, tp);
        TextView s = StatsUi.text(a, sub, 14.5f, INK2, 400);
        s.setLineSpacing(0f, 1.12f);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(a, 6);
        col.addView(s, sp);
        if (action != null) {
            View b = StatsUi.glassLabel(a, sceneRoot, action, 0, 40, click);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, dp(a, 40));
            bp.topMargin = dp(a, 16);
            col.addView(b, bp);
        }
        f.addView(col, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }

    /** "Looking for concerts..." with the count of artists asked so far. */
    public static View loading(Activity a, View sceneRoot, String text) {
        FrameLayout f = StatsUi.glass(a, sceneRoot, 20);
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        ProgressBar p = new ProgressBar(a);
        p.setIndeterminate(true);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        row.addView(p, new LinearLayout.LayoutParams(dp(a, 20), dp(a, 20)));
        TextView t = StatsUi.text(a, text, 14.5f, INK2, 500);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(a, 12);
        row.addView(t, tp);
        f.addView(row, new FrameLayout.LayoutParams(-1, -2));
        return f;
    }

    /** A month's name over its shows. */
    public static TextView monthHeader(Activity a, Concerts.Concert c) {
        String[] longNames = StatsEngine.MONTHS_LONG;
        return StatsUi.text(a, longNames[Concerts.month(c)] + " " + Concerts.year(c), 19, INK, 700);
    }

    /** A soft blob of colour behind the page, so the glass has something to bend. */
    public static View blob(Activity a, int color, int sizeDp) {
        View v = new View(a);
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(a, sizeDp) / 2f);
        g.setColors(new int[]{StatsUi.withAlpha(color, 0x66), StatsUi.withAlpha(color, 0x00)});
        v.setBackground(g);
        v.setLayoutParams(new FrameLayout.LayoutParams(dp(a, sizeDp), dp(a, sizeDp)));
        return v;
    }

    // ------------------------------------------------------------ the person's keys

    /**
     * Asks for the Ticketmaster key, then the Bandsintown app id, each on the app's own input sheet. A line
     * left as "-" clears that one; [done] runs after the second.
     */
    public static void askKeys(final Activity a, final int accent, final Runnable done) {
        NewPlaylistSheet.show(a, accent, "Ticketmaster key",
                "Free at developer.ticketmaster.com (Consumer Key). Send - to remove it.",
                Concerts.tmKey(a), "Next", "Consumer Key", true, new NewPlaylistSheet.Done() {
                    @Override public void onName(String name) {
                        Concerts.setTmKey(a, "-".equals(name) ? "" : name);
                        NewPlaylistSheet.show(a, accent, "Bandsintown app id",
                                "Optional, adds more shows. Send - to remove it.",
                                Concerts.bitId(a), "Save", "App id", true, new NewPlaylistSheet.Done() {
                                    @Override public void onName(String n2) {
                                        Concerts.setBitId(a, "-".equals(n2) ? "" : n2);
                                        if (done != null) done.run();
                                    }
                                });
                    }
                });
    }
}
