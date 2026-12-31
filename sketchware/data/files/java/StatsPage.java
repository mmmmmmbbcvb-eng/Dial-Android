package com.my.dial;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Stats: how long, what, who and when you listened. A week, a month, a year or all of it; the month can be
 * walked back one at a time, and opens into the monthly recap.
 *
 * Laid over the app like DownloadsPage and built the same way, in code. On solid black, four pages side by side:
 * the top songs, albums and artists as shelves of cassettes (CassetteShelf), then everything else as cards.
 */
public class StatsPage {

    public interface Host {
        void play(List<Song> list, int index);
    }

    private static final int TAPES = 30, MORE = 3;
    private static final String[] TITLES = {"Top songs", "Top albums", "Top artists", "Stats"};
    private static final int INK = 0xFFFFFFFF, INK2 = 0x99FFFFFF, INK3 = 0x66FFFFFF;
    private static final String[] WEEKDAYS = {"Mondays", "Tuesdays", "Wednesdays", "Thursdays", "Fridays", "Saturdays", "Sundays"};
    private static final String[] WEEKDAYS_FULL = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};

    private final Activity act;
    private final ViewGroup parent;
    private final View sceneRoot;
    private final int insertIndex;
    private final float d;
    private final Host host;
    private final RecapStory recap;
    private final TimeZone tz = TimeZone.getDefault();

    private FrameLayout layer;
    private ScrollView scroll;
    private LinearLayout content, body, periodRow;
    private View topSpacer, prevBtn, nextBtn, recapBtn;
    private TextView barTitle;
    private TextView periodLabel;
    private TextView headTitle, bigNumber, bigUnit, bigNote, demoNote;
    private LinearLayout header, bigBlock, controls, dotRow;
    private View homeBtn, flipBtn, bottomBar;
    private ShelfPager pager;
    private final CassetteShelf[] shelves = new CassetteShelf[MORE];
    private CassetteArt art;
    private CassetteDetail detail;
    private StatsEngine.Result result;
    private float shelfMode;
    private int controlsBottom;
    private GlassSegmented seg;

    private boolean open, demo;
    private int mode = StatsEngine.MONTH;
    private long anchor;
    private List<StatsEngine.Play> data = new ArrayList<StatsEngine.Play>();
    private int insetTop, insetBottom;
    private int accent = 0xFF0A84FF;

    public StatsPage(Activity a, ViewGroup parent, View sceneRoot, int insertIndex, Host host) {
        this.act = a;
        this.parent = parent;
        this.sceneRoot = sceneRoot;
        this.insertIndex = insertIndex;
        this.host = host;
        this.d = a.getResources().getDisplayMetrics().density;
        this.recap = new RecapStory(a, parent, sceneRoot);
        this.motion = new OverlayMotion(a, OverlayMotion.PUSH);
    }

    /** Slides in and out like the original's Stats page: pushed sideways with a little depth, and the swipe seeks it. */
    private final OverlayMotion motion;

    private final OverlayMotion.BackSwipe swipeCb = new OverlayMotion.BackSwipe() {
        @Override public void swipeMove(float p) { if (layer != null) motion.swipe(layer, p); }
        @Override public void swipeCommit() { close(true); }
        @Override public void swipeCancel() { if (layer != null) motion.cancel(layer); }
    };

    public boolean isOpen() { return open; }

    /** The swipe that closes this page (not while the recap story is what Back closes). */
    public OverlayMotion.BackSwipe backSwipe() { return open && layer != null && detail == null && !recap.isOpen() ? swipeCb : null; }

    public void setAccent(int c) {
        accent = c;
        recap.setAccent(c);
        if (open) rebuildBody(false);
    }

    public void setInsets(int top, int bottom) {
        insetTop = top;
        insetBottom = bottom;
        recap.setInsets(top, bottom);
        applyInsets();
    }

    private int dp(float v) { return Math.round(v * d); }

    private void applyInsets() {
        if (layer == null) return;
        // how far the nav bar and the mini player reach up from the bottom
        int reach = 0;
        if (bottomBar != null && bottomBar.getHeight() > 0 && layer.getHeight() > 0) {
            int[] a = new int[2], b = new int[2];
            layer.getLocationOnScreen(a);
            bottomBar.getLocationOnScreen(b);
            reach = a[1] + layer.getHeight() - b[1];
        }
        if (reach <= 0 || reach > dp(260)) {
            View mini = act.findViewById(R.id.mini);
            boolean miniVisible = mini != null && mini.getVisibility() == View.VISIBLE;
            reach = insetBottom + dp(miniVisible ? 146 : 82);
        }
        controlsBottom = reach + dp(4);
        content.setPadding(dp(16), 0, dp(16), controlsBottom + dp(72));
        FrameLayout.LayoutParams cp = (FrameLayout.LayoutParams) controls.getLayoutParams();
        if (cp.bottomMargin != controlsBottom) {
            cp.bottomMargin = controlsBottom;
            controls.setLayoutParams(cp);
        }
        header.setPadding(dp(16), insetTop + dp(60), dp(16), 0);
        frame();
    }

    /** Tells the pages how tall the header over them is. */
    private void frame() {
        if (layer == null || header.getHeight() == 0) return;
        for (int i = 0; i < MORE; i++) shelves[i].setFrame(header.getHeight(), controlsBottom + dp(62));
        int top = bigBlock.getTop();
        if (topSpacer.getLayoutParams().height != top) {
            topSpacer.getLayoutParams().height = top;
            topSpacer.requestLayout();
        }
        follow();
    }

    private final View.OnLayoutChangeListener reframe = new View.OnLayoutChangeListener() {
        @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
            v.post(new Runnable() {
                @Override public void run() { applyInsets(); }
            });
        }
    };

    // ------------------------------------------------------------ open / close

    public void open() {
        if (open) return;
        open = true;
        demo = false;
        mode = StatsEngine.MONTH;
        shelfMode = 0f;
        loadData();

        layer = new FrameLayout(act);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);

        art = new CassetteArt(act);
        pager = new ShelfPager(act, new ShelfPager.Listener() {
            @Override public void moved(float pos) {
                if (layer == null) return;
                follow();
                paintControls();
            }
            @Override public void settling(int page) {
                if (layer == null) return;
                headline(page);
                if (page < MORE) {
                    shelves[page].setMode(shelfMode, false);
                    shelves[page].appear();
                }
            }
        });
        for (int i = 0; i < MORE; i++) {
            shelves[i] = new CassetteShelf(act, art, new CassetteShelf.Listener() {
                @Override public void open(CassetteShelf shelf, int index, float centerY, float m) { openTape(shelf, index); }
                @Override public void scrolled(CassetteShelf shelf) { follow(); }
            });
            pager.addView(shelves[i], new FrameLayout.LayoutParams(-1, -1));
        }

        scroll = new IosScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(false);
        content = new LinearLayout(act);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        pager.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        layer.addView(pager, new FrameLayout.LayoutParams(-1, -1));

        topSpacer = new View(act);
        content.addView(topSpacer, new LinearLayout.LayoutParams(-1, dp(64)));
        body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        content.addView(body, new LinearLayout.LayoutParams(-1, -2));
        buildHeader();

        // black under the status bar and the back button, so what scrolls up goes away behind it
        View scrim = new View(act);
        GradientDrawable sg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF000000, 0xB3000000, 0x00000000});
        scrim.setBackground(sg);
        layer.addView(scrim, new FrameLayout.LayoutParams(-1, insetTop + dp(70)));

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), insetTop + dp(8), dp(14), dp(8));
        View back = StatsUi.glassButton(act, sceneRoot, R.drawable.ic_back, 44, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                back();
            }
        });
        bar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
        barTitle = StatsUi.text(act, "Stats", 20, INK, 600);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(12);
        bar.addView(barTitle, tp);
        barTitle.setAlpha(0f);
        layer.addView(bar, new FrameLayout.LayoutParams(-1, -2));

        buildControls();

        scroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int sx, int sy, int ox, int oy) { follow(); }
        });
        header.addOnLayoutChangeListener(reframe);
        bottomBar = act.findViewById(R.id.bottom_bar);
        if (bottomBar != null) bottomBar.addOnLayoutChangeListener(reframe);

        applyInsets();
        rebuildBody(true);

        parent.addView(layer, Math.min(parent.getChildCount(), insertIndex), new FrameLayout.LayoutParams(-1, -1));
        motion.in(layer);
    }

    public boolean back() { return close(false); }

    private boolean close(boolean swiped) {
        if (!swiped && recap.back()) return true;
        if (!open) return false;
        if (!swiped && detail != null) {
            detail.close();
            return true;
        }
        dropDetail();
        if (bottomBar != null) bottomBar.removeOnLayoutChangeListener(reframe);
        open = false;
        final FrameLayout gone = layer;
        layer = null;
        scroll = null;
        content = null;
        body = null;
        pager = null;
        art = null;
        Runnable remove = new Runnable() {
            @Override public void run() { parent.removeView(gone); }
        };
        if (swiped) motion.commit(gone, remove); else motion.out(gone, remove);
        return true;
    }

    /** The menu's "Monthly recap": straight into the story for this month (or the latest one with something in it). */
    public void openRecap() {
        List<StatsEngine.Play> all = PlayLog.all(act);
        if (all.isEmpty()) {
            open();
            return;
        }
        recap.show(all, anchorFor(all), false);
    }

    private long anchorFor(List<StatsEngine.Play> all) {
        long now = System.currentTimeMillis();
        long ms = StatsEngine.monthStart(tz, now);
        for (int i = 0; i < all.size(); i++) if (all.get(i).t >= ms) return now;
        long last = StatsEngine.lastPlay(all);
        return last > 0 ? last : now;
    }

    private void loadData() {
        dropDetail();
        long now = System.currentTimeMillis();
        data = demo ? PlayLog.sample(now) : PlayLog.all(act);
        anchor = anchorFor(data);
    }

    // ------------------------------------------------------------ header (title, range, month)

    private void buildHeader() {
        header = new LinearLayout(act);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), insetTop + dp(60), dp(16), 0);

        headTitle = StatsUi.text(act, TITLES[0], 32, INK, 800);
        header.addView(headTitle, new LinearLayout.LayoutParams(-2, -2));

        demoNote = StatsUi.text(act, "Sample data, not your listening  \u00b7  Exit", 13, INK2, 500);
        demoNote.setPadding(0, dp(8), 0, dp(2));
        demoNote.setVisibility(View.GONE);
        demoNote.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                demo = false;
                loadData();
                rebuildBody(true);
            }
        });
        header.addView(demoNote, new LinearLayout.LayoutParams(-2, -2));

        seg = new GlassSegmented(act, new String[]{"Week", "Month", "Year", "All time"}, mode, null, new GlassSegmented.OnSelect() {
            @Override public void onSelect(int index) {
                mode = index;
                rebuildBody(true);
            }
        });
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, dp(42));
        gp.topMargin = dp(12);
        header.addView(seg, gp);

        periodRow = new LinearLayout(act);
        periodRow.setOrientation(LinearLayout.HORIZONTAL);
        periodRow.setGravity(Gravity.CENTER_VERTICAL);
        prevBtn = StatsUi.glassButton(act, sceneRoot, R.drawable.ic_chevron_back, 36, new View.OnClickListener() {
            @Override public void onClick(View v) { step(-1); }
        });
        nextBtn = StatsUi.glassButton(act, sceneRoot, R.drawable.ic_chevron_right, 36, new View.OnClickListener() {
            @Override public void onClick(View v) { step(1); }
        });
        periodLabel = StatsUi.text(act, "", 19, INK, 600);
        periodRow.addView(prevBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(12);
        lp.rightMargin = dp(12);
        periodRow.addView(periodLabel, lp);
        periodRow.addView(nextBtn, new LinearLayout.LayoutParams(dp(36), dp(36)));
        View fill = new View(act);
        periodRow.addView(fill, new LinearLayout.LayoutParams(0, 1, 1f));
        recapBtn = StatsUi.glassLabel(act, sceneRoot, "Recap", R.drawable.ic_sparkle, 36, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                recap.show(data, anchor, demo);
            }
        });
        periodRow.addView(recapBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.topMargin = dp(12);
        header.addView(periodRow, pp);

        bigBlock = new LinearLayout(act);
        bigBlock.setOrientation(LinearLayout.VERTICAL);
        bigBlock.setPadding(0, dp(12), 0, 0);
        LinearLayout num = new LinearLayout(act);
        num.setGravity(Gravity.BOTTOM);
        bigNumber = StatsUi.text(act, "0", 50, INK, 800);
        num.addView(bigNumber, new LinearLayout.LayoutParams(-2, -2));
        bigUnit = StatsUi.text(act, "", 17, INK2, 600);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-2, -2);
        up.leftMargin = dp(7);
        up.bottomMargin = dp(7);
        num.addView(bigUnit, up);
        bigBlock.addView(num, new LinearLayout.LayoutParams(-1, -2));
        bigNote = StatsUi.text(act, "", 13.5f, INK2, 400);
        bigNote.setSingleLine(true);
        bigNote.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = dp(4);
        bigBlock.addView(bigNote, np);
        header.addView(bigBlock, new LinearLayout.LayoutParams(-1, -2));

        layer.addView(header, new FrameLayout.LayoutParams(-1, -2));
    }

    /** The title and the big number for the page in view. */
    private void headline(int page) {
        headTitle.setText(TITLES[page]);
        barTitle.setText(TITLES[page]);
        boolean show = page < MORE && result != null && !result.isEmpty() && !data.isEmpty();
        bigBlock.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        if (!show) return;
        StatsEngine.Result r = result;
        if (page == 0) {
            bigNumber.setText(StatsEngine.number(r.minutes()));
            bigUnit.setText(r.minutes() == 1 ? "minute" : "minutes");
            bigNote.setText(StatsEngine.duration(r.totalMs) + " of listening");
        } else if (page == 1) {
            int n = r.topAlbums.size();
            bigNumber.setText(StatsEngine.number(n));
            bigUnit.setText(n == 1 ? "album" : "albums");
            bigNote.setText(n == 0 ? "" : "Most played: " + ColorUtil.clean(r.topAlbums.get(0).name));
        } else {
            int n = r.artists;
            bigNumber.setText(StatsEngine.number(n));
            bigUnit.setText(n == 1 ? "artist" : "artists");
            bigNote.setText(r.topArtists.isEmpty() ? "" : "Most played: " + ColorUtil.clean(r.topArtists.get(0).name));
        }
    }

    private float pageScroll(int i) {
        return i < MORE ? shelves[i].scrollAmount() : scroll.getScrollY();
    }

    /** The header goes up with the page under it and fades; the small title takes its place in the bar. */
    private void follow() {
        if (layer == null || header == null || barTitle == null || pager == null || pager.getChildCount() <= MORE) return;
        int page = pager.page();
        float x = pager.getChildAt(0).getTranslationX();
        float pos = pager.getWidth() > 0 ? StatsUi.clamp01(-x / (pager.getWidth() * (float) MORE)) * MORE : page;
        int a = (int) Math.floor(pos), b = Math.min(MORE, a + 1);
        float sy = pageScroll(a) + (pageScroll(b) - pageScroll(a)) * (pos - a);
        header.setTranslationY(-sy);
        float fade = 1f - StatsUi.clamp01((sy - dp(30)) / (float) dp(120));
        header.setAlpha(fade);
        header.setVisibility(fade > 0.02f ? View.VISIBLE : View.INVISIBLE);
        barTitle.setAlpha(StatsUi.clamp01((sy - dp(60)) / (float) dp(50)));
    }

    // ------------------------------------------------------------ the buttons and page marks at the bottom

    private View roundButton(final boolean home) {
        View v = new View(act) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path path = new android.graphics.Path();
            @Override protected void onDraw(Canvas c) {
                float c0 = getWidth() / 2f, u = getWidth() / 48f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(0xC4FFFFFF);
                c.drawCircle(c0, c0, c0, p);
                p.setColor(0xFF141416);
                c.save();
                c.translate(c0 - 11 * u, c0 - 11 * u);
                c.scale(u * 22 / 24f, u * 22 / 24f);
                if (home) {
                    path.rewind();
                    path.moveTo(12, 3); path.lineTo(3, 10.5f); path.lineTo(3, 21); path.lineTo(9, 21);
                    path.lineTo(9, 15); path.lineTo(15, 15); path.lineTo(15, 21); path.lineTo(21, 21);
                    path.lineTo(21, 10.5f); path.close();
                    c.drawPath(path, p);
                } else {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2);
                    p.setStrokeCap(Paint.Cap.ROUND);
                    if (shelfMode < 0.5f) {
                        c.drawRoundRect(new android.graphics.RectF(3, 3, 21, 10), 1.5f, 1.5f, p);
                        c.drawRoundRect(new android.graphics.RectF(3, 14, 21, 21), 1.5f, 1.5f, p);
                    } else {
                        c.drawLine(4, 6, 20, 6, p);
                        c.drawLine(4, 12, 20, 12, p);
                        c.drawLine(4, 18, 20, 18, p);
                    }
                }
                c.restore();
            }
        };
        v.setContentDescription(home ? "Back to the top" : "Change how the cassettes are shown");
        return v;
    }

    private void buildControls() {
        controls = new LinearLayout(act);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setPadding(dp(20), 0, dp(20), 0);

        homeBtn = roundButton(true);
        homeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                int page = pager.page();
                if (page < MORE) shelves[page].toTop(); else scroll.smoothScrollTo(0, 0);
            }
        });
        controls.addView(homeBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        dotRow = new LinearLayout(act);
        dotRow.setGravity(Gravity.CENTER);
        for (int i = 0; i <= MORE; i++) {
            final int idx = i;
            FrameLayout touch = new FrameLayout(act);
            View line = new View(act);
            line.setBackgroundColor(0xFFFFFFFF);
            touch.addView(line, new FrameLayout.LayoutParams(dp(30), dp(2), Gravity.CENTER));
            touch.setContentDescription(TITLES[i]);
            touch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!data.isEmpty()) pager.go(idx, true);
                }
            });
            dotRow.addView(touch, new LinearLayout.LayoutParams(dp(36), dp(32)));
        }
        controls.addView(dotRow, new LinearLayout.LayoutParams(0, -2, 1f));

        flipBtn = roundButton(false);
        flipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                int page = pager.page();
                if (page >= MORE) return;
                shelfMode = shelfMode < 0.5f ? 1f : 0f;
                shelves[page].setMode(shelfMode, true);
                v.invalidate();
            }
        });
        controls.addView(flipBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        layer.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    private void paintControls() {
        if (dotRow == null) return;
        int page = pager.page();
        for (int i = 0; i < dotRow.getChildCount(); i++) {
            ((FrameLayout) dotRow.getChildAt(i)).getChildAt(0).setAlpha(i == page ? 1f : 0.28f);
        }
        flipBtn.setVisibility(page < MORE ? View.VISIBLE : View.INVISIBLE);
    }

    private void step(int dir) {
        Haptics.play(prevBtn, Haptics.Haptic.TAP);
        if (mode == StatsEngine.MONTH) anchor = StatsEngine.addMonths(tz, StatsEngine.monthStart(tz, anchor), dir);
        else if (mode == StatsEngine.YEAR) anchor = StatsEngine.addMonths(tz, StatsEngine.monthStart(tz, anchor), 12 * dir);
        rebuildBody(true);
    }

    private void updatePeriodRow() {
        boolean nav = mode == StatsEngine.MONTH || mode == StatsEngine.YEAR;
        periodRow.setVisibility(nav ? View.VISIBLE : View.GONE);
        if (!nav) return;
        long now = System.currentTimeMillis();
        long first = StatsEngine.firstPlay(data);
        java.util.Calendar c = java.util.Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(anchor);
        boolean month = mode == StatsEngine.MONTH;
        periodLabel.setText(month ? StatsEngine.MONTHS_LONG[c.get(java.util.Calendar.MONTH)] + " " + c.get(java.util.Calendar.YEAR)
                : String.valueOf(c.get(java.util.Calendar.YEAR)));
        boolean canPrev, canNext;
        if (month) {
            long ms = StatsEngine.monthStart(tz, anchor);
            canPrev = first > 0 && ms > StatsEngine.monthStart(tz, first);
            canNext = ms < StatsEngine.monthStart(tz, now);
        } else {
            java.util.Calendar f = java.util.Calendar.getInstance(tz, Locale.US);
            f.setTimeInMillis(first > 0 ? first : now);
            java.util.Calendar n = java.util.Calendar.getInstance(tz, Locale.US);
            n.setTimeInMillis(now);
            canPrev = first > 0 && c.get(java.util.Calendar.YEAR) > f.get(java.util.Calendar.YEAR);
            canNext = c.get(java.util.Calendar.YEAR) < n.get(java.util.Calendar.YEAR);
        }
        prevBtn.setAlpha(canPrev ? 1f : 0.3f);
        prevBtn.setEnabled(canPrev);
        nextBtn.setAlpha(canNext ? 1f : 0.3f);
        nextBtn.setEnabled(canNext);
        recapBtn.setVisibility(month && !data.isEmpty() ? View.VISIBLE : View.GONE);
    }

    // ------------------------------------------------------------ the body

    private int delay;

    private void put(View v, int topDp, boolean animate) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        body.addView(v, lp);
        if (animate) {
            StatsUi.rise(v, delay);
            delay += 70;
        }
    }

    private void rebuildBody(boolean animate) {
        if (body == null) return;
        body.removeAllViews();
        delay = 40;
        demoNote.setVisibility(demo ? View.VISIBLE : View.GONE);
        boolean none = data.isEmpty();
        boolean wasLocked = controls.getVisibility() != View.VISIBLE;
        long now = System.currentTimeMillis();
        result = none ? null : StatsEngine.compute(data, mode, anchor, now, tz);
        if (none) periodRow.setVisibility(View.GONE); else updatePeriodRow();
        controls.setVisibility(none ? View.GONE : View.VISIBLE);
        pager.setLocked(none);

        String when = mode == StatsEngine.WEEK ? "this week" : mode == StatsEngine.MONTH ? "this month" : mode == StatsEngine.YEAR ? "this year" : "yet";
        List<List<CassetteArt.Tape>> tapes = shelfData(result);
        String[] quiet = {"Nothing played " + when, "No albums " + when, "No artists " + when};
        for (int i = 0; i < MORE; i++) shelves[i].setTapes(tapes.get(i), quiet[i], animate);

        if (none) pager.go(MORE, false);
        else if (wasLocked) pager.go(0, false);
        headline(pager.page());
        paintControls();
        follow();

        if (none) {
            put(emptyCard(), 22, animate);
            return;
        }
        StatsEngine.Result r = result;
        if (r.isEmpty()) {
            put(quietCard(), 18, animate);
            return;
        }
        put(hero(r, animate), 16, animate);
        put(tiles(r, animate), 12, animate);
        if (mode == StatsEngine.MONTH) put(recapCard(r), 12, animate);
        if (!r.topSongs.isEmpty()) {
            put(sectionHead("Most played song", null), 30, animate);
            put(topSongCard(r, animate), 12, animate);
        }
        put(sectionHead("When you listen", null), 30, animate);
        put(peakCard(r, animate), 12, animate);
        put(sectionHead("More details", null), 30, animate);
        put(detailTiles(r, animate), 12, animate);
        put(footer(), 28, animate);
    }

    // ------------------------------------------------------------ the shelves

    private CassetteArt.Tape tape(int kind, int rank, String title, String by, String key, int plays, long ms, StatsEngine.Play sample) {
        CassetteArt.Tape t = new CassetteArt.Tape();
        t.kind = kind;
        t.rank = rank;
        t.title = ColorUtil.clean(title);
        t.by = ColorUtil.clean(by);
        t.key = key;
        t.plays = plays;
        t.ms = ms;
        t.sample = sample;
        return t;
    }

    private List<List<CassetteArt.Tape>> shelfData(StatsEngine.Result r) {
        List<CassetteArt.Tape> songs = new ArrayList<CassetteArt.Tape>();
        List<CassetteArt.Tape> albums = new ArrayList<CassetteArt.Tape>();
        List<CassetteArt.Tape> artists = new ArrayList<CassetteArt.Tape>();
        if (r != null) {
            for (int i = 0; i < Math.min(TAPES, r.topSongs.size()); i++) {
                StatsEngine.SongAgg a = r.topSongs.get(i);
                CassetteArt.Tape t = tape(CassetteArt.Tape.SONG, i + 1, a.sample.title, StatsEngine.primaryArtist(a.sample.artist),
                        String.valueOf(a.sample.id), a.plays, a.ms, a.sample);
                t.songs.add(a);
                songs.add(t);
            }
            for (int i = 0; i < Math.min(TAPES, r.topAlbums.size()); i++) {
                StatsEngine.AlbumAgg a = r.topAlbums.get(i);
                CassetteArt.Tape t = tape(CassetteArt.Tape.ALBUM, i + 1, a.name, a.artist, a.name + "|" + a.artist, a.plays, a.ms, a.sample);
                for (StatsEngine.SongAgg s : r.topSongs) {
                    if (s.sample.album != null && s.sample.album.trim().equalsIgnoreCase(a.name)
                            && StatsEngine.primaryArtist(s.sample.artist).equalsIgnoreCase(a.artist)) t.songs.add(s);
                }
                albums.add(t);
            }
            for (int i = 0; i < Math.min(TAPES, r.topArtists.size()); i++) {
                StatsEngine.ArtistAgg a = r.topArtists.get(i);
                CassetteArt.Tape t = tape(CassetteArt.Tape.ARTIST, i + 1, a.name, a.songs + (a.songs == 1 ? " song" : " songs"),
                        a.name, a.plays, a.ms, a.sample);
                for (StatsEngine.SongAgg s : r.topSongs) {
                    if (StatsEngine.primaryArtist(s.sample.artist).equalsIgnoreCase(a.name)) t.songs.add(s);
                }
                artists.add(t);
            }
        }
        List<List<CassetteArt.Tape>> out = new ArrayList<List<CassetteArt.Tape>>();
        out.add(songs);
        out.add(albums);
        out.add(artists);
        return out;
    }

    private void dropDetail() {
        if (detail == null) return;
        parent.removeView(detail);
        detail = null;
        for (int i = 0; i < MORE; i++) shelves[i].setHidden(-1);
    }

    private void openTape(final CassetteShelf shelf, final int index) {
        if (layer == null || detail != null || result == null || index >= shelf.tapes().size()) return;
        Haptics.play(shelf, Haptics.Haptic.TAP);
        CassetteArt.Tape t = shelf.tapes().get(index);
        shelf.setHidden(index);
        detail = new CassetteDetail(act, art, t, shelf, new CassetteDetail.Host() {
            @Override public float[] source() {
                int[] a = new int[2], b = new int[2];
                shelf.getLocationOnScreen(a);
                if (detail != null) detail.getLocationOnScreen(b);
                return new float[]{shelf.centerY(index) + a[1] - b[1], shelf.mode()};
            }
            @Override public void closed() { dropDetail(); }
        });
        parent.addView(detail, new FrameLayout.LayoutParams(-1, -1));
        detail.show(insetTop, insetBottom + dp(6), detailBody(t));
    }

    private void playSongs(List<StatsEngine.SongAgg> from, StatsEngine.SongAgg start) {
        List<Song> queue = new ArrayList<Song>();
        int at = 0;
        boolean found = start == null;
        for (StatsEngine.SongAgg a : from) {
            Song s = PlayLog.songOf(a.sample);
            if (s == null) continue;
            if (a == start) {
                at = queue.size();
                found = true;
            }
            queue.add(s);
        }
        if (queue.isEmpty() || !found) {
            Notice.show(act, "This song can't be played from here any more");
            return;
        }
        host.play(queue, at);
    }

    private View statLine(String left, String mid, String right, View.OnClickListener click) {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        View rule = new View(act);
        rule.setBackgroundColor(0x1FFFFFFF);
        col.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f))));
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(StatsUi.text(act, left, 12, INK3, 500), new LinearLayout.LayoutParams(dp(26), -2));
        TextView m = StatsUi.text(act, mid, 14.5f, INK, 500);
        m.setSingleLine(true);
        m.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(m, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView v = StatsUi.text(act, right, 14.5f, INK2, 500);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
        vp.leftMargin = dp(10);
        row.addView(v, vp);
        col.addView(row, new LinearLayout.LayoutParams(-1, dp(42)));
        if (click != null) col.setOnClickListener(click);
        return col;
    }

    private ScrollView detailPage(LinearLayout col) {
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), 0, dp(24), dp(12));
        ScrollView s = new IosScrollView(act);
        s.setVerticalScrollBarEnabled(false);
        s.setOverScrollMode(View.OVER_SCROLL_NEVER);
        s.addView(col, new FrameLayout.LayoutParams(-1, -2));
        return s;
    }

    /** What is written under the cassette: name, a play button, then two pages of numbers. */
    private View detailBody(final CassetteArt.Tape t) {
        StatsEngine.Result r = result;
        LinearLayout out = new LinearLayout(act);
        out.setOrientation(LinearLayout.VERTICAL);
        out.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView title = StatsUi.text(act, t.title, 23, INK, 800);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(26), 0, dp(26), 0);
        out.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView by = StatsUi.text(act, t.by, 15, INK2, 400);
        by.setSingleLine(true);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = dp(5);
        out.addView(by, bp);
        TextView meta = StatsUi.text(act, t.plays + (t.plays == 1 ? " play" : " plays") + "  \u00b7  " + StatsEngine.duration(t.ms), 12.5f, INK3, 500);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
        mp.topMargin = dp(6);
        out.addView(meta, mp);

        TextView play = StatsUi.text(act, "Play", 15, 0xFF000000, 700);
        play.setGravity(Gravity.CENTER);
        play.setBackground(StatsUi.rounded(act, 0xFFFFFFFF, 19));
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                playSongs(t.songs, null);
                if (detail != null) detail.close();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(132), dp(38));
        lp.topMargin = dp(12);
        lp.bottomMargin = dp(12);
        out.addView(play, lp);

        long[] byHour = new long[24];
        int peak = -1;
        LinearLayout first = new LinearLayout(act);
        if (t.kind == CassetteArt.Tape.SONG && !t.songs.isEmpty()) {
            StatsEngine.SongDetail sd = StatsEngine.songDetail(data, r.from, r.to, t.sample.id, r.totalMs, tz);
            byHour = sd.byHour;
            peak = sd.peakHour;
            String[][] lines = {
                    {"Plays", String.valueOf(t.plays)},
                    {"Listening time", StatsEngine.duration(t.ms)},
                    {"Share of listening", StatsEngine.percent(sd.share)},
                    {"Days played", String.valueOf(sd.activeDays)},
                    {"Peak hour", peak < 0 ? "-" : StatsEngine.hourName(peak)},
                    {"First played", sd.firstT > 0 ? StatsEngine.dateShort(tz, sd.firstT) : "-"},
                    {"Best day", sd.bestDayPlays > 0 ? StatsEngine.dateShort(tz, sd.bestDayStart) + " (" + sd.bestDayPlays + "x)" : "-"}};
            for (int i = 0; i < lines.length; i++) first.addView(statLine(String.valueOf(i + 1), lines[i][0], lines[i][1], null));
        } else {
            java.util.Set<Long> ids = new java.util.HashSet<Long>();
            for (int i = 0; i < t.songs.size(); i++) {
                final StatsEngine.SongAgg a = t.songs.get(i);
                ids.add(Long.valueOf(a.sample.id));
                first.addView(statLine(String.valueOf(i + 1), ColorUtil.clean(a.sample.title), a.plays + "\u00d7", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Haptics.play(v, Haptics.Haptic.TAP);
                        playSongs(t.songs, a);
                    }
                }));
            }
            java.util.Calendar c = java.util.Calendar.getInstance(tz, Locale.US);
            for (StatsEngine.Play p : data) {
                if (p.t < r.from || p.t >= r.to || !ids.contains(Long.valueOf(p.id))) continue;
                c.setTimeInMillis(p.t);
                byHour[c.get(java.util.Calendar.HOUR_OF_DAY)] += p.ms;
            }
            long best = 0;
            for (int h = 0; h < 24; h++) if (byHour[h] > best) { best = byHour[h]; peak = h; }
        }

        LinearLayout second = new LinearLayout(act);
        TextView k = StatsUi.text(act, "WHEN YOU PLAY IT", 11.5f, INK2, 700);
        k.setLetterSpacing(0.1f);
        second.addView(k, new LinearLayout.LayoutParams(-2, -2));
        String[] hl = new String[24], ht = new String[24];
        String[] marks = {"12a", "6a", "12p", "6p"};
        for (int h = 0; h < 24; h++) {
            hl[h] = h % 6 == 0 ? marks[h / 6] : "";
            ht[h] = StatsEngine.hourName(h);
        }
        StatsUi.BarsView hours = new StatsUi.BarsView(act);
        hours.setData(byHour, hl, ht, 1, peak, accent);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(150));
        hp.topMargin = dp(6);
        second.addView(hours, hp);
        hours.animateIn(500);
        if (peak >= 0) second.addView(StatsUi.text(act, "Mostly around " + StatsEngine.hourName(peak) + ".", 14, INK2, 400),
                new LinearLayout.LayoutParams(-2, -2));

        final LinearLayout marksRow = new LinearLayout(act);
        marksRow.setGravity(Gravity.CENTER);
        final ShelfPager pages = new ShelfPager(act, new ShelfPager.Listener() {
            @Override public void moved(float pos) {
                for (int i = 0; i < marksRow.getChildCount(); i++) marksRow.getChildAt(i).setAlpha(i == Math.round(pos) ? 1f : 0.28f);
            }
            @Override public void settling(int page) { }
        });
        pages.addView(detailPage(first), new FrameLayout.LayoutParams(-1, -1));
        pages.addView(detailPage(second), new FrameLayout.LayoutParams(-1, -1));
        out.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1f));
        for (int i = 0; i < 2; i++) {
            View line = new View(act);
            line.setBackgroundColor(0xFFFFFFFF);
            line.setAlpha(i == 0 ? 1f : 0.28f);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(30), dp(2));
            ip.leftMargin = ip.rightMargin = dp(3);
            marksRow.addView(line, ip);
        }
        out.addView(marksRow, new LinearLayout.LayoutParams(-1, dp(22)));
        return out;
    }

    // ---- small cards

    private View card(float radiusDp) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(StatsUi.film(act, radiusDp));
        return c;
    }

    private View emptyCard() {
        LinearLayout c = (LinearLayout) card(26);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(24), dp(34), dp(24), dp(28));
        ImageView ic = new ImageView(act);
        ic.setImageResource(R.drawable.ic_stats);
        ic.setColorFilter(accent);
        c.addView(ic, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView t = StatsUi.text(act, "No stats yet", 22, INK, 700);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = dp(16);
        c.addView(t, tp);
        TextView m = StatsUi.text(act, "Play some music and this page fills in: your listening time, top songs and artists, the hours you listen at, and a recap at the end of every month.",
                14.5f, INK2, 400);
        m.setGravity(Gravity.CENTER);
        m.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
        mp.topMargin = dp(8);
        c.addView(m, mp);
        View b = StatsUi.glassLabel(act, sceneRoot, "Preview with sample data", R.drawable.ic_sparkle, 44, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                demo = true;
                loadData();
                rebuildBody(true);
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, dp(44));
        bp.topMargin = dp(22);
        c.addView(b, bp);
        return c;
    }

    private View quietCard() {
        LinearLayout c = (LinearLayout) card(22);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(22), dp(28), dp(22), dp(28));
        String when = mode == StatsEngine.WEEK ? "this week" : mode == StatsEngine.MONTH ? "this month" : mode == StatsEngine.YEAR ? "this year" : "yet";
        c.addView(StatsUi.text(act, "Nothing played " + when, 19, INK, 600), new LinearLayout.LayoutParams(-2, -2));
        TextView m = StatsUi.text(act, "Pick another period above, or put something on.", 14, INK2, 400);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, -2);
        mp.topMargin = dp(6);
        c.addView(m, mp);
        return c;
    }

    // ---- headline

    private String vsLabel(StatsEngine.Result r) {
        if (mode == StatsEngine.WEEK) return "vs the week before";
        if (mode == StatsEngine.YEAR) return "vs last year";
        java.util.Calendar c = java.util.Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(StatsEngine.addMonths(tz, r.from, -1));
        return "vs " + StatsEngine.MONTHS[c.get(java.util.Calendar.MONTH)];
    }

    private View hero(StatsEngine.Result r, boolean animate) {
        FrameLayout g = StatsUi.glass(act, sceneRoot, 28);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(18), dp(20), dp(14));
        g.addView(col, new FrameLayout.LayoutParams(-1, -2));

        LinearLayout top = new LinearLayout(act);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView kicker = StatsUi.text(act, "LISTENING TIME", 12, INK2, 700);
        kicker.setLetterSpacing(0.1f);
        top.addView(kicker, new LinearLayout.LayoutParams(0, -2, 1f));
        String chg = StatsEngine.change(r.totalMs, r.prevTotalMs);
        if (chg != null) {
            boolean up = r.totalMs >= r.prevTotalMs;
            int tone = up ? 0xFF30D158 : 0xFFFF6961;
            TextView pill = StatsUi.text(act, chg + " " + vsLabel(r), 12.5f, tone, 600);
            pill.setPadding(dp(10), dp(5), dp(10), dp(5));
            pill.setBackground(StatsUi.rounded(act, StatsUi.withAlpha(tone, 0x26), 12));
            top.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        }
        col.addView(top, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout num = new LinearLayout(act);
        num.setGravity(Gravity.BOTTOM);
        TextView big = StatsUi.text(act, "0", 60, INK, 800);
        num.addView(big, new LinearLayout.LayoutParams(-2, -2));
        TextView unit = StatsUi.text(act, r.minutes() == 1 ? " minute" : " minutes", 18, INK2, 600);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-2, -2);
        up.leftMargin = dp(6);
        up.bottomMargin = dp(9);
        num.addView(unit, up);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, -2);
        np.topMargin = dp(8);
        col.addView(num, np);
        if (animate) StatsUi.countUp(big, r.minutes(), 1100, 200, "", "");
        else big.setText(StatsEngine.number(r.minutes()));

        String line = StatsEngine.duration(r.totalMs) + " in total  ·  " + r.activeDays + (r.activeDays == 1 ? " day" : " days") + " with music";
        TextView sub = StatsUi.text(act, line, 14, INK2, 500);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = dp(2);
        col.addView(sub, sp);

        StatsUi.BarsView bars = new StatsUi.BarsView(act);
        int every = r.bucketMs.length > 24 ? 5 : (r.bucketMs.length > 12 ? 2 : 1);
        if (mode == StatsEngine.MONTH) every = 5;
        bars.setData(r.bucketMs, labelsFor(r, every), r.bucketTip, 1, r.bestBucket, accent);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(150));
        bp.topMargin = dp(12);
        col.addView(bars, bp);
        if (animate) bars.animateIn(300);
        return g;
    }

    /** Labels with only every [every]th one kept (the month shows 1, 5, 10 ... so the days do not crowd). */
    private String[] labelsFor(StatsEngine.Result r, int every) {
        String[] out = new String[r.bucketLabel.length];
        for (int i = 0; i < out.length; i++) {
            boolean keep = mode == StatsEngine.MONTH ? (i == 0 || (i + 1) % 5 == 0) : i % every == 0;
            out[i] = keep ? r.bucketLabel[i] : "";
        }
        return out;
    }

    private View tiles(StatsEngine.Result r, boolean animate) {
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);
        int perDay = r.activeDays > 0 ? Math.round(r.plays / (float) r.activeDays) : 0;
        LinearLayout row1 = new LinearLayout(act);
        row1.addView(tile("PLAYS", r.plays, "", perDay + " a day when you listen", animate), tileParams(0));
        row1.addView(tile("SONGS", r.songs, "", "different songs", animate), tileParams(1));
        LinearLayout row2 = new LinearLayout(act);
        row2.addView(tile("ARTISTS", r.artists, "", "different artists", animate), tileParams(0));
        row2.addView(tile("STREAK", r.longestStreak, r.longestStreak == 1 ? " day" : " days", "longest in a row", animate), tileParams(1));
        grid.addView(row1, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(-1, -2);
        p2.topMargin = dp(10);
        grid.addView(row2, p2);
        return grid;
    }

    private LinearLayout.LayoutParams tileParams(int col) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        if (col == 0) lp.rightMargin = dp(5); else lp.leftMargin = dp(5);
        return lp;
    }

    private View tile(String label, long value, String suffix, String note, boolean animate) {
        FrameLayout g = StatsUi.glass(act, sceneRoot, 24);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(14), dp(14));
        g.addView(col, new FrameLayout.LayoutParams(-1, -2));
        TextView k = StatsUi.text(act, label, 11.5f, INK2, 700);
        k.setLetterSpacing(0.1f);
        col.addView(k, new LinearLayout.LayoutParams(-2, -2));
        TextView v = StatsUi.text(act, StatsEngine.number(value) + suffix, 32, INK, 700);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
        vp.topMargin = dp(6);
        col.addView(v, vp);
        TextView n = StatsUi.text(act, note, 12.5f, INK3, 500);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams npp = new LinearLayout.LayoutParams(-1, -2);
        npp.topMargin = dp(3);
        col.addView(n, npp);
        if (animate) StatsUi.countUp(v, value, 900, 250, "", suffix);
        return g;
    }

    // ---- recap card

    private View recapCard(final StatsEngine.Result r) {
        java.util.Calendar c = java.util.Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(r.from);
        String month = StatsEngine.MONTHS_LONG[c.get(java.util.Calendar.MONTH)];
        FrameLayout f = new FrameLayout(act);
        int c1 = ColorUtil.mix(accent, 0xFF6A2BFF, 0.5f);
        int c2 = ColorUtil.mix(accent, 0xFFFF3D81, 0.6f);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        bg.setCornerRadius(dp(26));
        f.setBackground(bg);
        f.addView(new View(act) {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas cv) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.5f));
                float cx = getWidth() * 0.92f, cy = getHeight() * 0.18f;
                for (int i = 1; i <= 5; i++) {
                    p.setColor(StatsUi.withAlpha(0xFFFFFF, 0x30 - i * 5));
                    cv.drawCircle(cx, cy, dp(i * 30), p);
                }
            }
        }, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(20), dp(20), dp(20));
        f.addView(col, new FrameLayout.LayoutParams(-1, -2));
        TextView k = StatsUi.text(act, "MONTHLY RECAP", 12, 0xCCFFFFFF, 700);
        k.setLetterSpacing(0.12f);
        col.addView(k, new LinearLayout.LayoutParams(-2, -2));
        TextView t = StatsUi.text(act, "Your " + month, 32, INK, 800);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = dp(6);
        col.addView(t, tp);
        String who = r.topArtists.isEmpty() ? "" : "Mostly " + r.topArtists.get(0).name + ". ";
        TextView s = StatsUi.text(act, who + "Relive it in a few quick stories.", 14.5f, 0xE6FFFFFF, 500);
        s.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(4);
        sp.rightMargin = dp(70);
        col.addView(s, sp);
        View b = StatsUi.glassLabel(act, sceneRoot, "Play recap", R.drawable.ic_play, 40, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                recap.show(data, anchor, demo);
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, dp(40));
        bp.topMargin = dp(16);
        col.addView(b, bp);
        TextView lk = StatsUi.text(act, "LOOK", 11, 0xB3FFFFFF, 700);
        lk.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams lkp = new LinearLayout.LayoutParams(-2, -2);
        lkp.topMargin = dp(16);
        col.addView(lk, lkp);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
        chp.topMargin = dp(8);
        col.addView(styleChips(), chp);
        f.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                recap.show(data, anchor, demo);
            }
        });
        return f;
    }

    // ---- recap looks

    private View styleChips() {
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < RecapStory.STYLE_NAMES.length; i++) {
            final int idx = i;
            TextView chip = StatsUi.text(act, RecapStory.STYLE_NAMES[i], 13, INK, 700);
            chip.setPadding(dp(14), dp(8), dp(14), dp(9));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    RecapStory.saveStyle(act, idx);
                    paintChips(row);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            row.addView(chip, lp);
        }
        paintChips(row);
        hs.addView(row, new FrameLayout.LayoutParams(-2, -2));
        return hs;
    }

    private void paintChips(LinearLayout row) {
        int sel = RecapStory.savedStyle(act);
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView c = (TextView) row.getChildAt(i);
            boolean on = i == sel;
            c.setTextColor(on ? 0xFF14102A : 0xFFFFFFFF);
            c.setBackground(StatsUi.rounded(act, on ? 0xFFFFFFFF : 0x33FFFFFF, 18));
        }
    }

    // ---- most played song

    private View fact(String label, String value) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        TextView k = StatsUi.text(act, label, 10.5f, INK3, 700);
        k.setLetterSpacing(0.1f);
        c.addView(k, new LinearLayout.LayoutParams(-2, -2));
        TextView v = StatsUi.text(act, value, 16.5f, INK, 700);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
        vp.topMargin = dp(3);
        c.addView(v, vp);
        return c;
    }

    private View factRow(View a, View b, View c) {
        LinearLayout row = new LinearLayout(act);
        row.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(c, new LinearLayout.LayoutParams(0, -2, 1f));
        return row;
    }

    private View topSongCard(final StatsEngine.Result r, boolean animate) {
        final StatsEngine.SongAgg a = r.topSongs.get(0);
        StatsEngine.SongDetail sd = StatsEngine.songDetail(data, r.from, r.to, a.sample.id, r.totalMs, tz);
        LinearLayout c = (LinearLayout) card(26);
        c.setPadding(dp(18), dp(18), dp(18), dp(16));

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView cover = new ImageView(act);
        StatsUi.round(cover, dp(18));
        StatsUi.cover(act, cover, a.sample, 300, null);
        head.addView(cover, new LinearLayout.LayoutParams(dp(92), dp(92)));
        LinearLayout mid = new LinearLayout(act);
        mid.setOrientation(LinearLayout.VERTICAL);
        TextView title = StatsUi.text(act, ColorUtil.clean(a.sample.title), 20, INK, 700);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView artist = StatsUi.text(act, ColorUtil.clean(StatsEngine.primaryArtist(a.sample.artist)), 14, INK2, 400);
        artist.setSingleLine(true);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, -2);
        ap.topMargin = dp(2);
        mid.addView(artist, ap);
        TextView pill = StatsUi.text(act, a.plays + (a.plays == 1 ? " play" : " plays"), 13.5f, accent, 700);
        pill.setPadding(dp(11), dp(5), dp(11), dp(6));
        pill.setBackground(StatsUi.rounded(act, StatsUi.withAlpha(accent, 0x2B), 12));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
        pp.topMargin = dp(8);
        mid.addView(pill, pp);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1f);
        mp.leftMargin = dp(14);
        head.addView(mid, mp);
        c.addView(head, new LinearLayout.LayoutParams(-1, -2));

        View rule = new View(act);
        rule.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        rp.topMargin = dp(16);
        c.addView(rule, rp);

        LinearLayout.LayoutParams f1 = new LinearLayout.LayoutParams(-1, -2);
        f1.topMargin = dp(14);
        c.addView(factRow(fact("TIME", StatsEngine.duration(a.ms)),
                fact("DAYS PLAYED", sd.activeDays + (sd.activeDays == 1 ? " day" : " days")),
                fact("OF LISTENING", StatsEngine.percent(sd.share))), f1);
        LinearLayout.LayoutParams f2 = new LinearLayout.LayoutParams(-1, -2);
        f2.topMargin = dp(14);
        String best = sd.bestDayPlays > 0 ? StatsEngine.dateShort(tz, sd.bestDayStart) + " (" + sd.bestDayPlays + "x)" : "-";
        c.addView(factRow(fact("PEAK HOUR", sd.peakHour < 0 ? "-" : StatsEngine.hourName(sd.peakHour)),
                fact("FIRST PLAYED", sd.firstT > 0 ? StatsEngine.dateShort(tz, sd.firstT) : "-"),
                fact("BEST DAY", best)), f2);

        TextView k = StatsUi.text(act, "WHEN YOU PLAY IT", 11.5f, INK2, 700);
        k.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-2, -2);
        kp.topMargin = dp(18);
        c.addView(k, kp);
        String[] hl = new String[24], ht = new String[24];
        String[] marks = {"12a", "6a", "12p", "6p"};
        for (int h = 0; h < 24; h++) {
            hl[h] = h % 6 == 0 ? marks[h / 6] : "";
            ht[h] = StatsEngine.hourName(h);
        }
        StatsUi.BarsView hours = new StatsUi.BarsView(act);
        hours.setData(sd.byHour, hl, ht, 1, sd.peakHour, accent);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(110));
        hp.topMargin = dp(4);
        c.addView(hours, hp);
        if (animate) hours.animateIn(450);

        c.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                Song s = PlayLog.songOf(a.sample);
                if (s == null) {
                    Notice.show(act, "This song can't be played from here any more");
                    return;
                }
                List<Song> one = new ArrayList<Song>();
                one.add(s);
                host.play(one, 0);
            }
        });
        return c;
    }

    // ---- the small numbers

    private View detailTiles(StatsEngine.Result r, boolean animate) {
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);
        String perDay = r.activeDays > 0 ? StatsEngine.duration(r.totalMs / r.activeDays) : "-";
        LinearLayout row1 = new LinearLayout(act);
        row1.addView(tileText("A DAY", perDay, "on days you listen"), tileParams(0));
        row1.addView(tileText("SKIPPED", StatsEngine.number(r.skips), "cut short, under 30 s"), tileParams(1));
        grid.addView(row1, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row2 = new LinearLayout(act);
        if (r.hasHistory && mode != StatsEngine.ALL) {
            row2.addView(tileText("NEW ARTISTS", StatsEngine.number(r.newArtists), "first time in this period"), tileParams(0));
            row2.addView(tileText("NEW SONGS", StatsEngine.number(r.newSongs), "first time in this period"), tileParams(1));
        } else {
            String per = r.songs > 0 ? String.format(Locale.US, "%.1f", r.plays / (float) r.songs) : "-";
            row2.addView(tileText("PER SONG", per, "plays of each song"), tileParams(0));
            String best = r.bestDayMs > 0 ? StatsEngine.dateShort(tz, r.bestDayStart) : "-";
            row2.addView(tileText("BEST DAY", best, r.bestDayMs > 0 ? StatsEngine.duration(r.bestDayMs) + " of music" : "no music yet"), tileParams(1));
        }
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(-1, -2);
        p2.topMargin = dp(10);
        grid.addView(row2, p2);
        return grid;
    }

    private View tileText(String label, String value, String note) {
        FrameLayout g = StatsUi.glass(act, sceneRoot, 24);
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(14), dp(14));
        g.addView(col, new FrameLayout.LayoutParams(-1, -2));
        TextView k = StatsUi.text(act, label, 11.5f, INK2, 700);
        k.setLetterSpacing(0.1f);
        col.addView(k, new LinearLayout.LayoutParams(-2, -2));
        TextView v = StatsUi.text(act, value, 28, INK, 700);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, -2);
        vp.topMargin = dp(6);
        col.addView(v, vp);
        TextView n = StatsUi.text(act, note, 12.5f, INK3, 500);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams npp = new LinearLayout.LayoutParams(-1, -2);
        npp.topMargin = dp(3);
        col.addView(n, npp);
        return g;
    }

    private View sectionHead(String title, String right) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL | Gravity.BOTTOM);
        row.addView(StatsUi.text(act, title, 22, INK, 700), new LinearLayout.LayoutParams(0, -2, 1f));
        if (right != null) row.addView(StatsUi.text(act, right, 14, INK3, 500), new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    // ---- when

    private View peakCard(StatsEngine.Result r, boolean animate) {
        LinearLayout c = (LinearLayout) card(24);
        c.setPadding(dp(18), dp(18), dp(18), dp(16));

        TextView k = StatsUi.text(act, "PEAK TIME", 11.5f, INK2, 700);
        k.setLetterSpacing(0.1f);
        c.addView(k, new LinearLayout.LayoutParams(-2, -2));
        TextView persona = StatsUi.text(act, StatsEngine.persona(r.peakHour), 26, INK, 700);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
        pp.topMargin = dp(4);
        c.addView(persona, pp);
        String when = r.peakHour < 0 ? "" : "Most of your music plays around " + StatsEngine.hourName(r.peakHour) + ".";
        TextView sub = StatsUi.text(act, when, 14, INK2, 400);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = dp(2);
        c.addView(sub, sp);

        String[] hl = new String[24], ht = new String[24];
        String[] marks = {"12a", "6a", "12p", "6p"};
        for (int h = 0; h < 24; h++) {
            hl[h] = h % 6 == 0 ? marks[h / 6] : "";
            ht[h] = StatsEngine.hourName(h);
        }
        StatsUi.BarsView hours = new StatsUi.BarsView(act);
        hours.setData(r.byHour, hl, ht, 1, r.peakHour, accent);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, dp(130));
        hp.topMargin = dp(12);
        c.addView(hours, hp);
        if (animate) hours.animateIn(500);

        View rule = new View(act);
        rule.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        rp.topMargin = dp(18);
        c.addView(rule, rp);

        TextView k2 = StatsUi.text(act, "BEST DAY", 11.5f, INK2, 700);
        k2.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams k2p = new LinearLayout.LayoutParams(-2, -2);
        k2p.topMargin = dp(16);
        c.addView(k2, k2p);
        if (r.peakWeekday >= 0 && r.totalMs > 0) {
            long pct = Math.round(r.byWeekday[r.peakWeekday] * 100.0 / r.totalMs);
            TextView day = StatsUi.text(act, WEEKDAYS[r.peakWeekday], 26, INK, 700);
            LinearLayout.LayoutParams dpp = new LinearLayout.LayoutParams(-2, -2);
            dpp.topMargin = dp(4);
            c.addView(day, dpp);
            TextView ds = StatsUi.text(act, pct + "% of your listening happens on " + WEEKDAYS[r.peakWeekday] + ".", 14, INK2, 400);
            LinearLayout.LayoutParams dsp = new LinearLayout.LayoutParams(-2, -2);
            dsp.topMargin = dp(2);
            c.addView(ds, dsp);
        }
        String[] wl = {"M", "T", "W", "T", "F", "S", "S"};
        StatsUi.BarsView week = new StatsUi.BarsView(act);
        week.setData(r.byWeekday, wl, WEEKDAYS_FULL, 1, r.peakWeekday, accent);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, dp(120));
        wp.topMargin = dp(12);
        c.addView(week, wp);
        if (animate) week.animateIn(650);
        return c;
    }

    // ---- footer

    private View footer() {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView t = StatsUi.text(act, demo ? "This is sample data." : "Stats are kept only on this device and count from the day this page arrived.", 12.5f, INK3, 400);
        t.setGravity(Gravity.CENTER);
        c.addView(t, new LinearLayout.LayoutParams(-2, -2));
        if (!demo) {
            TextView reset = StatsUi.text(act, "Reset stats", 14.5f, 0xFFFF6961, 600);
            reset.setPadding(dp(16), dp(12), dp(16), dp(12));
            reset.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    DialOriginalDialog.confirm(act, "Reset stats?", "Your listening history on this device will be deleted. Playlists, favourites and downloads stay.",
                            "Reset", new Runnable() {
                                @Override public void run() {
                                    PlayLog.clear(act);
                                    loadData();
                                    rebuildBody(true);
                                    Notice.show(act, "Stats reset");
                                }
                            });
                }
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
            rp.topMargin = dp(6);
            c.addView(reset, rp);
        }
        return c;
    }
}
