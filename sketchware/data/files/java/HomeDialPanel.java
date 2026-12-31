package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * What Home's "..." button opens, as the original has it (HomeDialMenu): whether Home has dials at all, then
 * the dial's own settings, applied as they are touched: where its tiles come from, its grid, the artists'
 * dial, the Mixes dial, the die, tile names, pin badges and how the tiles are edged.
 *
 * It sits on the same glass as every other menu and grows out of the "..." button (GlassMenu.showPanel). The
 * rows under the first switch fold away and back with it: they fade and the card changes height with them.
 */
public final class HomeDialPanel {
    // Pref keys (strings, as Prefs keeps them) and their defaults.
    public static final String K_DIALS = "speed_dials";     // "1" on
    public static final String K_SOURCE = "dial_source";    // "0" History, "1" YT Music, "2" Spotify
    public static final String K_ROWS = "dial_rows";        // "3" or "4"
    public static final String K_ARTISTS = "artist_dial";   // "1" on
    public static final String K_MIXES = "mixes_dial";      // "1" on
    public static final String K_LUCKY = "feeling_lucky";   // "1" on
    public static final String K_LABELS = "dial_labels";    // "1" on
    public static final String K_PIN = "dial_pin";          // "1" on
    public static final String K_STYLE = "dial_style";      // "0" None, "1" Edge, "2" Glass

    public static final String K_SEEDS = "spotify_seeds"; // "0" plays in Dial, "1" top on Spotify
    public static final String K_DIE = "die_style";        // "0" classic, "1" accent

    public static final int SOURCE_HISTORY = 0, SOURCE_YT = 1, SOURCE_SPOTIFY = 2;

    private static final int WIDTH_DP = 340;
    private static final long FOLD_MS = 320;

    private HomeDialPanel() {}

    public static boolean flag(Context c, String key) { return !"0".equals(Prefs.getRaw(c, key, "1")); }

    public static int source(Context c) {
        String v = Prefs.getRaw(c, K_SOURCE, "1");
        return "0".equals(v) ? SOURCE_HISTORY : "2".equals(v) ? SOURCE_SPOTIFY : SOURCE_YT;
    }

    /** [anchor] is the "..." button; [apply] re-reads the settings and updates Home. */
    public static void show(final Context ctx, View anchor, final int accent, final Runnable applyRaw) {
        GlassMenu.showPanel(ctx, anchor, WIDTH_DP, new GlassMenu.PanelContent() {
            @Override public void build(final Context c, final LinearLayout box, final GlassMenu.PanelHost host) {
                fill(c, box, host, accent, applyRaw);
            }
        });
    }

    /** The panel's rows, put into [box]: the profile menu's Dials tab holds the same rows. */
    public static void fill(final Context c, final LinearLayout box, final GlassMenu.PanelHost host, final int accent, final Runnable applyRaw) {
        // Home is rebuilt a beat after a choice, so the switch's spring and the card's fold start on a clean frame.
        final android.os.Handler later = new android.os.Handler(android.os.Looper.getMainLooper());
        final Runnable apply = new Runnable() {
            @Override public void run() {
                later.removeCallbacks(applyRaw);
                later.postDelayed(applyRaw, 90);
            }
        };
                final float d = c.getResources().getDisplayMetrics().density;
                final int tint = accent;
                box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);      // the original's order, whatever the phone's language

                // 1. the master switch
                final boolean dialsOn = flag(c, K_DIALS);
                box.addView(switchRow(c, d, "Speed dials", K_DIALS, tint, apply, new Toggled() {
                    @Override public void on(boolean on) { fold(box, host, on); }
                }));

                // 2. everything that only means something while there are dials
                final LinearLayout group = new LinearLayout(c);
                group.setTag("group");
                group.setOrientation(LinearLayout.VERTICAL);
                box.addView(group, new LinearLayout.LayoutParams(-1, -2));

                // Spotify is a choice only while a Spotify account is connected; without one it reads as YT Music.
                final boolean spotify = SpotifyAuth.signedIn(c);
                int pick = source(c);
                if (pick == SOURCE_SPOTIFY && !spotify) pick = SOURCE_YT;
                group.addView(heading(c, d, "Speed Dial Picks"));
                group.addView(selector(c, d, spotify ? new String[]{"History", "YouTube Music", "Spotify"} : new String[]{"History", "YouTube Music"}, pick, new GlassSegmented.OnSelect() {
                    @Override public void onSelect(int i) {
                        Prefs.putRaw(c, K_SOURCE, String.valueOf(i));
                        unfold(box, host, "seeds", i == SOURCE_SPOTIFY);
                        apply.run();
                    }
                }));

                final LinearLayout seeds = new LinearLayout(c);
                seeds.setTag("seeds");
                seeds.setOrientation(LinearLayout.VERTICAL);
                seeds.addView(heading(c, d, "Spotify Picks Source"));
                seeds.addView(selector(c, d, new String[]{"Plays in Dial", "Top on Spotify"}, "1".equals(Prefs.getRaw(c, K_SEEDS, "0")) ? 1 : 0,
                        new GlassSegmented.OnSelect() {
                            @Override public void onSelect(int i) {
                                Prefs.putRaw(c, K_SEEDS, String.valueOf(i));
                                SpotifyRecs.invalidate();
                                apply.run();
                            }
                        }));
                seeds.setVisibility(pick == SOURCE_SPOTIFY ? View.VISIBLE : View.GONE);
                group.addView(seeds);

                group.addView(heading(c, d, "Speed Dial Grid"));
                group.addView(selector(c, d, new String[]{"3 \u00d7 3", "3 \u00d7 4"}, "3".equals(Prefs.getRaw(c, K_ROWS, "4")) ? 0 : 1,
                        new GlassSegmented.OnSelect() {
                            @Override public void onSelect(int i) { Prefs.putRaw(c, K_ROWS, i == 0 ? "3" : "4"); apply.run(); }
                        }));

                group.addView(switchRow(c, d, "Artist Dial", K_ARTISTS, tint, apply, null));
                group.addView(switchRow(c, d, "Mixes Dial", K_MIXES, tint, apply, null));
                group.addView(switchRow(c, d, "Feeling Lucky", K_LUCKY, tint, apply, new Toggled() {
                    @Override public void on(boolean on) { unfold(box, host, "die", on); }
                }));
                final LinearLayout die = new LinearLayout(c);
                die.setTag("die");
                die.setOrientation(LinearLayout.VERTICAL);
                die.addView(heading(c, d, "Die style"));
                die.addView(selector(c, d, new String[]{"Classic", "Accent"}, "1".equals(Prefs.getRaw(c, K_DIE, "0")) ? 1 : 0,
                        new GlassSegmented.OnSelect() {
                            @Override public void onSelect(int i) { Prefs.putRaw(c, K_DIE, String.valueOf(i)); apply.run(); }
                        }));
                die.setVisibility(flag(c, K_LUCKY) ? View.VISIBLE : View.GONE);
                group.addView(die);
                group.addView(switchRow(c, d, "Show tile names", K_LABELS, tint, apply, null));
                group.addView(switchRow(c, d, "Pin icon on pinned tiles", K_PIN, tint, apply, null));

                group.addView(heading(c, d, "Tile style"));
                String style = Prefs.getRaw(c, K_STYLE, "2");
                group.addView(selector(c, d, new String[]{"None", "Edge", "Glass"}, "0".equals(style) ? 0 : "1".equals(style) ? 1 : 2,
                        new GlassSegmented.OnSelect() {
                            @Override public void onSelect(int i) { Prefs.putRaw(c, K_STYLE, String.valueOf(i)); apply.run(); }
                        }));

                if (!dialsOn) group.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ the fold

    /** Shows or hides the rows tagged [tag] and lets the card follow. */
    private static void unfold(final LinearLayout box, final GlassMenu.PanelHost host, String tag, boolean show) {
        View rows = box.findViewWithTag(tag);
        if (rows == null || (rows.getVisibility() == View.VISIBLE) == show) return;
        rows.setVisibility(show ? View.VISIBLE : View.GONE);
        box.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, box.getWidth()), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        host.setHeight(box.getMeasuredHeight());
    }

    /** The rows under the master switch fade and the card follows their height, as AnimatedVisibility does. */
    private static void fold(final LinearLayout box, final GlassMenu.PanelHost host, final boolean show) {
        final View group = box.findViewWithTag("group");
        if (group == null) return;
        final int width = Math.max(1, box.getWidth() > 0 ? box.getWidth() : group.getWidth());
        final int exactW = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
        final int anyH = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);

        // how tall the group is when all of it shows, and how tall the card is without it
        final ViewGroup.LayoutParams lp = group.getLayoutParams();
        final int shownBefore = group.getVisibility() == View.VISIBLE ? (lp.height >= 0 ? lp.height : -1) : 0;
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        group.setVisibility(View.VISIBLE);
        group.measure(exactW, anyH);
        final int full = group.getMeasuredHeight();
        group.setVisibility(View.GONE);
        box.measure(exactW, anyH);
        final int closed = box.getMeasuredHeight();       // card height with the group folded away

        final int startH = shownBefore < 0 ? full : shownBefore;
        final float startAlpha = group.getVisibility() == View.VISIBLE ? group.getAlpha() : (shownBefore == 0 ? 0f : 1f);
        final int from = show ? startH : Math.min(startH, full), to = show ? full : 0;
        lp.height = from;
        group.setLayoutParams(lp);
        group.setAlpha(show ? startAlpha : 1f);
        group.setVisibility(View.VISIBLE);

        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(FOLD_MS);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                int h = Math.round(from + (to - from) * t);
                lp.height = h;
                group.setLayoutParams(lp);
                group.setAlpha(show ? Math.min(1f, startAlpha + (1f - startAlpha) * Math.min(1f, t * 1.4f))
                                    : 1f - Math.min(1f, t * 1.6f));
                host.setHeight(closed + h);
            }
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                group.setLayoutParams(lp);
                if (show) { group.setAlpha(1f); host.setHeight(closed + full); }
                else group.setVisibility(View.GONE);
            }
        });
        va.start();
    }

    // ------------------------------------------------------------------ rows

    private interface Toggled { void on(boolean on); }

    private static View switchRow(final Context c, float d, String label, final String key, int tint,
                                  final Runnable apply, final Toggled toggled) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Math.round(52f * d));
        row.setPadding(Math.round(20f * d), Math.round(2f * d), Math.round(16f * d), Math.round(2f * d));
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Color.WHITE);
        t.setTextSize(17f);
        t.setTypeface(Fonts.of(c, 400));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.rightMargin = Math.round(12f * d);
        row.addView(t, tp);
        final IosSwitchView sw = new IosSwitchView(c);
        sw.setOnTint(tint);
        sw.setChecked(flag(c, key), false);
        sw.setOnChange(new IosSwitchView.OnChange() {
            @Override public void onChange(boolean on) {
                Prefs.putRaw(c, key, on ? "1" : "0");
                if (toggled != null) toggled.on(on);
                apply.run();
            }
        });
        row.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sw.toggle(); }
        });
        return row;
    }

    private static View heading(Context c, float d, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(0x99FFFFFF);
        t.setTextSize(12f);      // labelMedium
        t.setTypeface(Fonts.of(c, 600));
        t.setPadding(Math.round(20f * d), Math.round(6f * d), Math.round(20f * d), Math.round(4f * d));
        return t;
    }

    private static View selector(Context c, float d, String[] options, int selected, GlassSegmented.OnSelect on) {
        GlassSegmented seg = new GlassSegmented(c, options, selected, null, on);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.round(42f * d));
        lp.setMargins(Math.round(16f * d), Math.round(4f * d), Math.round(16f * d), Math.round(8f * d));
        seg.setLayoutParams(lp);
        return seg;
    }
}
