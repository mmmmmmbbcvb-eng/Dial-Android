package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The monthly recap, in the manner of Spotify Wrapped: flat, loud colour; huge type; the cover of the song
 * or the photo of the artist front and centre; and bold shapes (rings, stripes, a sunburst) that spring in.
 * No glow, no glass: each story is one colour and one idea.
 *
 * Tap the right side for the next story, the left for the one before, hold to pause, pull down to leave.
 * The last story (a poster of the month, with Share) waits for you.
 */
public class RecapStory {

    private static final int INTRO = 0, MINUTES = 1, SONG = 2, LIST = 3, ARTIST = 4, CLOCK = 5, DAYS = 6, OUTRO = 7;
    private static final int SONGSTAT = 8, RECEIPT = 9, W_SONG = 10, W_ARTIST = 11, W_ARTISTS = 12, W_STACK_SONGS = 13, W_STACK_ARTISTS = 14;

    /** The looks of the recap: four colourings of the dark, glossy "Wrapped" one, and the flat, loud "Classic". */
    public static final String[] STYLE_NAMES = {"Aurora", "Sunset", "Ocean", "Forest", "Classic"};
    public static final int STYLE_CLASSIC = 4;

    public static int savedStyle(Context c) {
        try {
            int v = Integer.parseInt(Prefs.getRaw(c, "recap_style", "0"));
            return v >= 0 && v < STYLE_NAMES.length ? v : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    public static void saveStyle(Context c, int style) { Prefs.putRaw(c, "recap_style", String.valueOf(style)); }
    private static final long SLIDE_MS = 7000L, INTRO_MS = 4200L;
    private static final int BLACK = 0xFF111111, LIME = 0xFFD6FF4F, LAVENDER = 0xFFB9A7FF, PINK = 0xFFFF7AB6, SUN = 0xFFFFD84D;

    private final Activity act;
    private final ViewGroup parent;
    private final float d;
    private final TimeZone tz = TimeZone.getDefault();

    private FrameLayout layer, stage;
    private FlatBg flat;
    private WrappedKit.Aurora aurora;
    private TextView styleChip;
    private int style;
    private List<StatsEngine.Play> allPlays = new ArrayList<StatsEngine.Play>();
    private Segs segs;
    private TextView brand;
    private View closeBtn;
    private ImageView closeIcon;
    private View current;
    private boolean open, sample;
    private int insetTop, insetBottom;
    private int gen;

    private StatsEngine.Result r;
    private String monthName = "", monthShort = "";
    private int year;
    private int[] types = new int[0];
    private int[][] theme = new int[0][];       // per story: background, ink, accent
    private int index;
    private int topColor;                       // the colour of the top song's cover, once it is known
    private GradientDrawable artistCard;

    private ValueAnimator timer;

    // touch
    private float downX, downY;
    private long downAt;
    private boolean moved;

    public RecapStory(Activity a, ViewGroup parent, View sceneRoot) {
        this.act = a;
        this.parent = parent;
        this.d = a.getResources().getDisplayMetrics().density;
    }

    public boolean isOpen() { return open; }
    public void setAccent(int c) { }
    public void setInsets(int top, int bottom) { insetTop = top; insetBottom = bottom; }

    private int dp(float v) { return Math.round(v * d); }

    // ------------------------------------------------------------ open / close

    public void show(List<StatsEngine.Play> all, long monthAnchor, boolean isSample) {
        if (open) return;
        long now = System.currentTimeMillis();
        StatsEngine.Result res = StatsEngine.compute(all, StatsEngine.MONTH, monthAnchor, now, tz);
        if (res.isEmpty()) {
            Notice.show(act, "Nothing to recap for this month yet");
            return;
        }
        r = res;
        allPlays = all;
        style = savedStyle(act);
        sample = isSample;
        open = true;
        gen++;
        topColor = 0;
        artistCard = null;
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(r.from);
        monthName = StatsEngine.MONTHS_LONG[c.get(Calendar.MONTH)];
        monthShort = StatsEngine.MONTHS[c.get(Calendar.MONTH)];
        year = c.get(Calendar.YEAR);
        planSlides();
        if (!r.topSongs.isEmpty()) {
            final int g0 = gen;
            ArtLoader.load(act, StatsUi.artSong(r.topSongs.get(0).sample), 512, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (b != null && g0 == gen && open) topColor = ColorUtil.dominant(b);
                }
            });
        }

        layer = new FrameLayout(act);
        layer.setBackgroundColor(theme[0][0]);
        layer.setClickable(true);
        flat = new FlatBg(act, theme[0][0]);
        layer.addView(flat, new FrameLayout.LayoutParams(-1, -1));
        aurora = new WrappedKit.Aurora(act);
        aurora.setPalette(pal());
        aurora.setVisibility(wrapped() ? View.VISIBLE : View.GONE);
        layer.addView(aurora, new FrameLayout.LayoutParams(-1, -1));

        stage = new FrameLayout(act);
        stage.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) { return touch(e); }
        });
        layer.addView(stage, new FrameLayout.LayoutParams(-1, -1));

        segs = null;
        buildSegs();

        closeBtn = new FrameLayout(act);
        StatsUi.circle(closeBtn);
        closeIcon = new ImageView(act);
        closeIcon.setImageResource(R.drawable.ic_close);
        int pad = dp(10);
        closeIcon.setPadding(pad, pad, pad, pad);
        ((FrameLayout) closeBtn).addView(closeIcon, new FrameLayout.LayoutParams(-1, -1));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                close();
            }
        });
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.TOP | Gravity.END);
        cp.topMargin = insetTop + dp(26);
        cp.rightMargin = dp(14);
        layer.addView(closeBtn, cp);

        styleChip = StatsUi.text(act, STYLE_NAMES[style], 12.5f, BLACK, 800);
        styleChip.setPadding(dp(13), dp(8), dp(13), dp(9));
        styleChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                switchStyle();
            }
        });
        FrameLayout.LayoutParams chp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        chp.topMargin = insetTop + dp(29);
        chp.rightMargin = dp(14 + 38 + 8);
        layer.addView(styleChip, chp);

        brand = StatsUi.text(act, sample ? "DIAL RECAP  ·  SAMPLE" : "DIAL RECAP", 12, BLACK, 800);
        brand.setLetterSpacing(0.14f);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        bp.topMargin = insetTop + dp(36);
        bp.leftMargin = dp(20);
        layer.addView(brand, bp);

        layer.setAlpha(0f);
        parent.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        layer.animate().alpha(1f).setDuration(220).start();
        index = 0;
        current = null;
        go(0);
    }

    public boolean back() {
        if (!open) return false;
        close();
        return true;
    }

    public void close() {
        if (!open) return;
        open = false;
        gen++;
        cancelTimer();
        final FrameLayout gone = layer;
        layer = null;
        stage = null;
        current = null;
        aurora = null;
        styleChip = null;
        gone.animate().alpha(0f).setDuration(200).withEndAction(new Runnable() {
            @Override public void run() { parent.removeView(gone); }
        }).start();
    }

    // ------------------------------------------------------------ which stories, which colours

    private boolean wrapped() { return style != STYLE_CLASSIC; }

    private WrappedKit.Palette pal() { return WrappedKit.palette(style); }

    private void planSlides() {
        boolean w = wrapped();
        List<Integer> t = new ArrayList<Integer>();
        t.add(Integer.valueOf(INTRO));
        t.add(Integer.valueOf(MINUTES));
        if (!r.topSongs.isEmpty()) {
            t.add(Integer.valueOf(w ? W_SONG : SONG));
            t.add(Integer.valueOf(SONGSTAT));
        }
        if (r.topSongs.size() >= 2) t.add(Integer.valueOf(w ? W_STACK_SONGS : LIST));
        if (!r.topArtists.isEmpty()) t.add(Integer.valueOf(w ? W_ARTIST : ARTIST));
        if (w && r.topArtists.size() >= 2) {
            t.add(Integer.valueOf(W_ARTISTS));
            t.add(Integer.valueOf(W_STACK_ARTISTS));
        }
        if (r.peakHour >= 0) t.add(Integer.valueOf(CLOCK));
        t.add(Integer.valueOf(DAYS));
        t.add(Integer.valueOf(RECEIPT));
        t.add(Integer.valueOf(OUTRO));
        types = new int[t.size()];
        theme = new int[t.size()][];
        for (int i = 0; i < types.length; i++) {
            types[i] = t.get(i).intValue();
            theme[i] = baseTheme(types[i]);
        }
    }

    /** Which story a slide is, whatever the look: so a change of look lands on the same one. */
    private int kindOf(int type) {
        switch (type) {
            case INTRO: return 0;
            case MINUTES: return 1;
            case SONG: case W_SONG: return 2;
            case SONGSTAT: return 3;
            case LIST: case W_STACK_SONGS: return 4;
            case ARTIST: case W_ARTIST: return 5;
            case W_ARTISTS: return 6;
            case W_STACK_ARTISTS: return 7;
            case CLOCK: return 8;
            case DAYS: return 9;
            case RECEIPT: return 10;
            default: return 11;
        }
    }

    private void buildSegs() {
        if (segs != null && layer != null) layer.removeView(segs);
        segs = new Segs(types.length);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, dp(4));
        sp.topMargin = insetTop + dp(12);
        sp.leftMargin = dp(14);
        sp.rightMargin = dp(14);
        layer.addView(segs, sp);
    }

    /** The chip beside the close button: next look, kept for the next time. */
    private void switchStyle() {
        if (!open || stage == null) return;
        int oldKind = kindOf(types[index]);
        style = (style + 1) % STYLE_NAMES.length;
        saveStyle(act, style);
        cancelTimer();
        planSlides();
        aurora.setPalette(pal());
        aurora.setVisibility(wrapped() ? View.VISIBLE : View.GONE);
        styleChip.setText(STYLE_NAMES[style]);
        buildSegs();
        int ni = types.length - 1;
        for (int i = 0; i < types.length; i++) {
            if (kindOf(types[i]) >= oldKind) { ni = i; break; }
        }
        stage.removeAllViews();
        current = null;
        go(ni);
    }

    private int[] solid(int bg, int accentIfDark) {
        int ink = StatsUi.ink(bg);
        return new int[]{bg, ink, ink == BLACK ? BLACK : accentIfDark};
    }

    private int[] baseTheme(int type) {
        if (wrapped()) return new int[]{pal().bgTop, 0xFFFFFFFF, pal().accent};
        switch (type) {
            case SONGSTAT: return solid(0xFF0F2D2A, LIME);
            case RECEIPT: return solid(0xFF161616, LIME);
            case INTRO: return solid(LIME, BLACK);
            case MINUTES: return solid(0xFF141414, LAVENDER);
            case SONG: return solid(0xFFFF7A59, BLACK);
            case LIST: return solid(0xFF121212, PINK);
            case ARTIST: return solid(0xFF1C1233, LAVENDER);
            case CLOCK: return solid(clockColor(r.peakHour), BLACK);
            case DAYS: return solid(SUN, BLACK);
            default: return solid(0xFF121212, LIME);
        }
    }

    private int clockColor(int h) {
        if (h >= 5 && h <= 8) return 0xFFFF9A5A;
        if (h >= 9 && h <= 11) return 0xFFFFC93C;
        if (h >= 12 && h <= 16) return 0xFF5AE0A0;
        if (h >= 17 && h <= 20) return 0xFFFF6B6B;
        return 0xFF8B7BFF;
    }

    /** A picture's colour arrived: the story it belongs to takes it as its background. */
    private void recolor(int slide, int picture) {
        if (wrapped()) return;
        if (slide < 0 || slide >= theme.length || picture == 0) return;
        int type = types[slide];
        if (type == SONG) {
            theme[slide] = solid(StatsUi.vivid(picture), BLACK);
        } else if (type == ARTIST) {
            theme[slide] = solid(ColorUtil.mix(picture, Color.BLACK, 0.8f), StatsUi.vivid(picture));
            if (artistCard != null) {
                int a = StatsUi.vivid(picture);
                artistCard.setColors(new int[]{ColorUtil.mix(a, Color.WHITE, 0.25f), a, ColorUtil.mix(a, 0xFF4B2CFF, 0.5f)});
            }
        } else {
            return;
        }
        if (open && index == slide) applyChrome(theme[slide], true);
    }

    private void applyChrome(int[] th, boolean animate) {
        flat.set(th[0], animate);
        segs.setInk(th[1]);
        brand.setTextColor(StatsUi.withAlpha(th[1], 0xB3));
        closeIcon.setColorFilter(th[1]);
        closeBtn.setBackground(StatsUi.rounded(act, StatsUi.withAlpha(th[1], 0x1F), 19));
        if (styleChip != null) {
            styleChip.setTextColor(th[1]);
            styleChip.setBackground(StatsUi.rounded(act, StatsUi.withAlpha(th[1], 0x1F), 16));
        }
    }

    // ------------------------------------------------------------ moving between stories

    private void go(int i) {
        if (!open) return;
        if (i >= types.length) {
            close();
            return;
        }
        if (i < 0) i = 0;
        index = i;
        artistCard = null;
        View next = buildSlide(types[i], i);
        final View old = current;
        current = next;
        stage.addView(next, new FrameLayout.LayoutParams(-1, -1));
        next.setAlpha(0f);
        next.animate().alpha(1f).setDuration(220).start();
        if (old != null) {
            old.animate().alpha(0f).setDuration(180).withEndAction(new Runnable() {
                @Override public void run() {
                    if (stage != null) stage.removeView(old);
                }
            }).start();
        }
        applyChrome(theme[i], true);
        segs.set(i, 0f);
        startTimer();
    }

    private void startTimer() {
        cancelTimer();
        if (index == types.length - 1) {
            segs.set(index, 1f);
            return;
        }
        if (types[index] == W_STACK_SONGS || types[index] == W_STACK_ARTISTS) {
            segs.set(index, 0.5f);       // these wait for you: tap to flip, swipe for the next card
            return;
        }
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(types[index] == INTRO ? INTRO_MS : SLIDE_MS);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) {
                if (segs != null) segs.set(index, (Float) v.getAnimatedValue());
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator an) { cancelled = true; }
            @Override public void onAnimationEnd(Animator an) {
                if (!cancelled && timer == a && open) go(index + 1);
            }
        });
        timer = a;
        a.start();
    }

    private void cancelTimer() {
        if (timer != null) {
            ValueAnimator t = timer;
            timer = null;
            t.cancel();
        }
    }

    private boolean touch(MotionEvent e) {
        if (!open || stage == null || layer == null) return true;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downAt = System.currentTimeMillis();
                moved = false;
                if (timer != null && timer.isRunning()) timer.pause();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dy = e.getY() - downY;
                if (!moved && (Math.abs(dy) > dp(10) || Math.abs(e.getX() - downX) > dp(10))) moved = true;
                if (moved && dy > 0) {
                    stage.setTranslationY(dy * 0.55f);
                    stage.setAlpha(1f - StatsUi.clamp01(dy / dp(420)));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                float dy = e.getY() - downY;
                boolean cancel = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                if (stage.getTranslationY() != 0f) {
                    if (!cancel && dy > dp(130)) {
                        close();
                        return true;
                    }
                    stage.animate().translationY(0f).alpha(1f).setDuration(220).start();
                }
                boolean tap = !cancel && !moved && System.currentTimeMillis() - downAt < 260;
                if (tap) {
                    cancelTimer();
                    if (downX < layer.getWidth() * 0.32f) go(index - 1);
                    else go(index + 1);
                } else if (timer != null && timer.isPaused()) {
                    timer.resume();
                }
                return true;
            }
            default:
                return true;
        }
    }

    // ------------------------------------------------------------ chrome views

    /** The flat colour behind everything; it changes colour from story to story. */
    private static class FlatBg extends View {
        private int color;
        private ValueAnimator anim;

        FlatBg(Activity a, int c) {
            super(a);
            color = c;
            setBackgroundColor(c);
        }

        void set(int c, boolean animate) {
            if (anim != null) anim.cancel();
            if (!animate) {
                color = c;
                setBackgroundColor(c);
                return;
            }
            anim = ValueAnimator.ofObject(new ArgbEvaluator(), Integer.valueOf(color), Integer.valueOf(c));
            anim.setDuration(380);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator v) {
                    color = (Integer) v.getAnimatedValue();
                    setBackgroundColor(color);
                }
            });
            anim.start();
        }
    }

    private class Segs extends View {
        private final int n;
        private int cur, ink = BLACK;
        private float frac;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        Segs(int n) {
            super(act);
            this.n = n;
        }

        void set(int i, float f) {
            cur = i;
            frac = f;
            invalidate();
        }

        void setInk(int c) {
            ink = c;
            invalidate();
        }

        @Override protected void onDraw(Canvas cv) {
            float gap = 4f * d;
            float w = (getWidth() - gap * (n - 1)) / n;
            float h = getHeight();
            for (int i = 0; i < n; i++) {
                float x = i * (w + gap);
                rect.set(x, 0, x + w, h);
                p.setColor(StatsUi.withAlpha(ink, 0x38));
                cv.drawRoundRect(rect, h / 2f, h / 2f, p);
                float f = i < cur ? 1f : i == cur ? frac : 0f;
                if (f > 0f) {
                    rect.set(x, 0, x + w * f, h);
                    p.setColor(ink);
                    cv.drawRoundRect(rect, h / 2f, h / 2f, p);
                }
            }
        }
    }

    // ------------------------------------------------------------ small helpers

    private TextView t(String s, float sp, int color, int weight) {
        return StatsUi.text(act, s, sp, color, weight);
    }

    private FrameLayout slideBox(int topDp) {
        FrameLayout f = new FrameLayout(act);
        f.setPadding(dp(26), insetTop + dp(topDp), dp(26), insetBottom + dp(30));
        return f;
    }

    private LinearLayout column(int gravity) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(gravity);
        return c;
    }

    private LinearLayout.LayoutParams lp(int w, int h, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(topDp);
        return p;
    }

    private TextView kicker(String s, int ink) {
        TextView k = t(s, 13, StatsUi.withAlpha(ink, 0xCC), 800);
        k.setLetterSpacing(0.14f);
        return k;
    }

    /** Springs [v] in from an offset (dp) and a tilt (degrees), landing at [toRot]. */
    private void fly(View v, long delay, float dx, float dy, float fromRot, float toRot) {
        v.setAlpha(0f);
        v.setTranslationX(dp(dx));
        v.setTranslationY(dp(dy));
        v.setRotation(fromRot);
        v.animate().alpha(1f).translationX(0f).translationY(0f).rotation(toRot)
                .setStartDelay(delay).setDuration(760)
                .setInterpolator(new SpringInterpolator(0.72f, 260f, 760)).start();
    }

    private void zoom(View v, long delay, float from) {
        v.setAlpha(0f);
        v.setScaleX(from);
        v.setScaleY(from);
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(700)
                .setInterpolator(new SpringInterpolator(0.62f, 300f, 700)).start();
    }

    private int screenW() { return act.getResources().getDisplayMetrics().widthPixels; }

    private TextView oneLine(TextView v) {
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    private String title(StatsEngine.Play p) { return ColorUtil.clean(p.title); }
    private String artistOf(StatsEngine.Play p) { return ColorUtil.clean(StatsEngine.primaryArtist(p.artist)); }

    // ------------------------------------------------------------ the stories

    private View buildSlide(int type, int slideIndex) {
        switch (type) {
            case INTRO: return introSlide(theme[slideIndex]);
            case MINUTES: return minutesSlide(theme[slideIndex]);
            case SONG: return songSlide(theme[slideIndex], slideIndex);
            case SONGSTAT: return songStatSlide(theme[slideIndex]);
            case RECEIPT: return receiptSlide(theme[slideIndex]);
            case W_SONG: return wSongSlide();
            case W_ARTIST: return wArtistSlide();
            case W_ARTISTS: return wArtistsSlide();
            case W_STACK_SONGS: return wStackSlide(true);
            case W_STACK_ARTISTS: return wStackSlide(false);
            case LIST: return listSlide(theme[slideIndex]);
            case ARTIST: return artistSlide(theme[slideIndex], slideIndex);
            case CLOCK: return clockSlide(theme[slideIndex]);
            case DAYS: return daysSlide(theme[slideIndex]);
            default: return outroSlide(theme[slideIndex]);
        }
    }

    // 1 ---- a target of rings, the month in huge type -----------------------

    private View introSlide(int[] th) {
        if (wrapped()) return wIntroSlide();
        int ink = th[1];
        FrameLayout box = new FrameLayout(act);
        StatsUi.PatternView rings = new StatsUi.PatternView(act);
        rings.setStyle(StatsUi.PatternView.RINGS, BLACK, th[0], 0.5f, 1.04f, 0.6f);
        box.addView(rings, new FrameLayout.LayoutParams(-1, -1));
        rings.animateIn(150);

        FrameLayout inner = slideBox(80);
        LinearLayout col = column(Gravity.START);
        TextView k = kicker("YOUR MONTH IN MUSIC", ink);
        col.addView(k, lp(-2, -2, 0));
        int len = monthName.length();
        TextView m = t(monthName, len <= 5 ? 88 : len <= 7 ? 72 : 58, ink, 800);
        m.setLetterSpacing(-0.03f);
        col.addView(m, lp(-2, -2, 10));
        TextView y = t(String.valueOf(year), 34, th[0], 800);
        y.setPadding(dp(14), dp(5), dp(14), dp(7));
        y.setBackground(StatsUi.rounded(act, BLACK, 10));
        col.addView(y, lp(-2, -2, 6));
        TextView s = t("Let's look back at what you played.", 19, ink, 700);
        col.addView(s, lp(-2, -2, 22));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 80, -30, 0, 0, 0);
        fly(m, 160, -40, 0, 0, 0);
        fly(y, 340, 0, 30, -8, -3);
        fly(s, 520, -30, 0, 0, 0);
        return box;
    }

    // 2 ---- the number ----------------------------------------------------

    private String fact(long min) {
        if (min >= 2880) return "That's about " + (min / 1440) + " days of music, nonstop.";
        if (min >= 1440) return "That's a whole day of music, nonstop.";
        if (min >= 90) return "About " + Math.max(1, min / 42) + " albums, back to back.";
        return "A gentle start. There's more to come.";
    }

    private View minutesSlide(int[] th) {
        int ink = th[1], acc = th[2];
        FrameLayout box = new FrameLayout(act);
        if (wrapped()) {
            addSparkles(box, 8, 11L);
        } else {
            StatsUi.PatternView rings = new StatsUi.PatternView(act);
            rings.setStyle(StatsUi.PatternView.RINGS, 0xFF1F1F1F, th[0], 1.0f, 0.0f, 0.55f);
            box.addView(rings, new FrameLayout.LayoutParams(-1, -1));
            rings.animateIn(100);
        }

        FrameLayout inner = slideBox(86);
        LinearLayout col = column(Gravity.START);
        TextView k = kicker("YOU LISTENED FOR", ink);
        col.addView(k, lp(-2, -2, 0));
        TextView big = t("0", 100, acc, 800);
        big.setLetterSpacing(-0.03f);
        col.addView(big, lp(-2, -2, 8));
        TextView unit = t(r.minutes() == 1 ? "minute" : "minutes", 38, ink, 800);
        col.addView(unit, lp(-2, -2, 0));
        TextView f = t(fact(r.minutes()), 19, StatsUi.withAlpha(ink, 0xCC), 600);
        f.setLineSpacing(dp(2), 1f);
        col.addView(f, lp(-1, -2, 16));
        String chg = StatsEngine.change(r.totalMs, r.prevTotalMs);
        String more = r.activeDays + (r.activeDays == 1 ? " day" : " days") + " with music  ·  " + StatsEngine.number(r.plays) + (r.plays == 1 ? " play" : " plays");
        if (chg != null) more = chg + " compared to the month before\n" + more;
        TextView cmp = t(more, 14.5f, StatsUi.withAlpha(ink, 0x99), 600);
        cmp.setLineSpacing(dp(2), 1f);
        col.addView(cmp, lp(-1, -2, 8));
        fly(cmp, 950, 0, 24, 0, 0);
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout low = column(Gravity.START);
        TextView lk = kicker("DAY BY DAY", ink);
        low.addView(lk, lp(-2, -2, 0));
        StatsUi.BarsView bars = new StatsUi.BarsView(act);
        String[] lab = new String[r.bucketLabel.length];
        for (int i = 0; i < lab.length; i++) lab[i] = (i == 0 || (i + 1) % 5 == 0) ? r.bucketLabel[i] : "";
        bars.setData(r.bucketMs, lab, r.bucketTip, 1, r.bestBucket, acc);
        low.addView(bars, lp(-1, dp(150), 8));
        inner.addView(low, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 60, -30, 0, 0, 0);
        StatsUi.countUp(big, r.minutes(), 1700, 200, "", "");
        fly(unit, 260, -30, 0, 0, 0);
        fly(f, 800, 0, 24, 0, 0);
        fly(low, 1000, 0, 50, 0, 0);
        bars.animateIn(1200);
        return box;
    }

    // 3 ---- the top song: its cover, big ---------------------------------

    private View songSlide(int[] th, final int slideIndex) {
        final StatsEngine.SongAgg top = r.topSongs.get(0);
        final int g0 = gen;
        int[] use = th;
        if (topColor != 0 && types[slideIndex] == SONG) {
            use = solid(StatsUi.vivid(topColor), BLACK);
            theme[slideIndex] = use;
            applyChrome(use, true);
        }
        int bg = use[0], ink = use[1];
        FrameLayout box = new FrameLayout(act);
        StatsUi.PatternView stripes = new StatsUi.PatternView(act);
        stripes.setStyle(StatsUi.PatternView.STRIPES, ColorUtil.mix(bg, ink, 0.14f), bg, 0.5f, 0.45f, 1f);
        box.addView(stripes, new FrameLayout.LayoutParams(-1, -1));
        stripes.animateIn(0);

        FrameLayout inner = slideBox(78);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = kicker("YOUR TOP SONG", ink);
        col.addView(k, lp(-2, -2, 0));

        int size = Math.min(dp(290), screenW() - dp(96));
        FrameLayout cw = new FrameLayout(act);
        ImageView cover = new ImageView(act);
        StatsUi.round(cover, dp(8));
        cw.addView(cover, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        StatsUi.cover(act, cover, top.sample, 512, new StatsUi.ArtCb() {
            @Override public void onColor(int c, Bitmap art) {
                if (art == null || !open || g0 != gen || c == 0) return;
                topColor = c;
                recolor(slideIndex, c);
            }
        });
        TextView no1 = t("No. 1", 20, bg, 800);
        no1.setPadding(dp(14), dp(6), dp(14), dp(8));
        no1.setBackground(StatsUi.rounded(act, ink, 12));
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        np.topMargin = dp(-6);
        np.leftMargin = dp(-4);
        cw.addView(no1, np);
        col.addView(cw, lp(size + dp(20), size + dp(20), 20));

        TextView name = t(title(top.sample), 32, ink, 800);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLetterSpacing(-0.02f);
        col.addView(name, lp(-1, -2, 24));
        TextView artist = oneLine(t(artistOf(top.sample), 19, StatsUi.withAlpha(ink, 0xCC), 700));
        artist.setGravity(Gravity.CENTER);
        col.addView(artist, lp(-1, -2, 4));
        TextView times = t("You played it " + top.plays + (top.plays == 1 ? " time." : " times."), 16, ink, 600);
        col.addView(times, lp(-2, -2, 12));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 60, 0, -20, 0, 0);
        fly(cover, 200, 220, 0, 14, -3);
        fly(no1, 760, -20, -20, -30, -9);
        fly(name, 650, 0, 30, 0, 0);
        fly(artist, 760, 0, 30, 0, 0);
        fly(times, 880, 0, 30, 0, 0);
        return box;
    }

    // 4 ---- the list -------------------------------------------------------

    private View listSlide(int[] th) {
        int ink = th[1], acc = th[2];
        FrameLayout box = new FrameLayout(act);
        StatsUi.PatternView stripes = new StatsUi.PatternView(act);
        stripes.setStyle(StatsUi.PatternView.STRIPES, 0xFFFFFFFF, th[0], 0.5f, 1.0f, 1f);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, dp(70), Gravity.BOTTOM);
        box.addView(stripes, sp);
        stripes.animateIn(500);

        FrameLayout inner = slideBox(80);
        LinearLayout col = column(Gravity.START);
        int n = Math.min(5, r.topSongs.size());
        TextView head = t("Your top songs", 30, th[0], 800);
        head.setPadding(dp(14), dp(6), dp(14), dp(9));
        head.setBackground(StatsUi.rounded(act, acc, 10));
        col.addView(head, lp(-2, -2, 0));

        for (int i = 0; i < n; i++) {
            StatsEngine.SongAgg a = r.topSongs.get(i);
            LinearLayout row = new LinearLayout(act);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView rank = t(String.valueOf(i + 1), 34, i == 0 ? acc : ink, 800);
            rank.setGravity(Gravity.CENTER);
            row.addView(rank, new LinearLayout.LayoutParams(dp(38), -2));
            ImageView iv = new ImageView(act);
            StatsUi.round(iv, dp(4));
            StatsUi.cover(act, iv, a.sample, 160, null);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(58), dp(58));
            ip.leftMargin = dp(8);
            row.addView(iv, ip);
            LinearLayout mid = column(Gravity.START);
            mid.addView(oneLine(t(title(a.sample), 18, ink, 800)), lp(-1, -2, 0));
            mid.addView(oneLine(t(artistOf(a.sample), 14, StatsUi.withAlpha(ink, 0xB3), 600)), lp(-1, -2, 2));
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1f);
            mp.leftMargin = dp(14);
            row.addView(mid, mp);
            TextView pl = t(a.plays + "x", 15, acc, 800);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, -2);
            pp.leftMargin = dp(8);
            row.addView(pl, pp);
            col.addView(row, lp(-1, -2, i == 0 ? 22 : 14));
            fly(row, 300 + i * 130L, -60, 0, 0, 0);
        }
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        fly(head, 60, -40, 0, 0, -2);
        return box;
    }

    // 5 ---- the top artist: a card with their picture ---------------------

    private View artistSlide(int[] th, final int slideIndex) {
        final StatsEngine.ArtistAgg a = r.topArtists.get(0);
        final int g0 = gen;
        int base = topColor != 0 ? topColor : 0xFF6B4CFF;
        int[] use = th;
        if (topColor != 0 && types[slideIndex] == ARTIST) {
            use = solid(ColorUtil.mix(base, Color.BLACK, 0.8f), StatsUi.vivid(base));
            theme[slideIndex] = use;
            applyChrome(use, true);
        }
        int ink = use[1];
        FrameLayout box = new FrameLayout(act);
        StatsUi.StarsView stars = new StatsUi.StarsView(act, 14, 7L, StatsUi.withAlpha(0xFFFFFF, 0xC0));
        box.addView(stars, new FrameLayout.LayoutParams(-1, -1));
        stars.animateIn(500);

        FrameLayout inner = slideBox(78);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = t("Your top artist", 26, use[2], 800);
        col.addView(k, lp(-2, -2, 0));

        int cw = Math.min(screenW() - dp(76), dp(310));
        final FrameLayout card = new FrameLayout(act);
        int av = StatsUi.vivid(base);
        artistCard = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{ColorUtil.mix(av, Color.WHITE, 0.25f), av, ColorUtil.mix(av, 0xFF4B2CFF, 0.5f)});
        artistCard.setCornerRadius(dp(26));
        card.setBackground(artistCard);
        LinearLayout cc = column(Gravity.START);
        cc.setPadding(dp(18), dp(18), dp(18), dp(18));
        int pic = cw - dp(36);
        pic = Math.min(pic, dp(220));
        final ImageView iv = new ImageView(act);
        StatsUi.circle(iv);
        FrameLayout picWrap = new FrameLayout(act);
        picWrap.addView(iv, new FrameLayout.LayoutParams(pic, pic, Gravity.CENTER_HORIZONTAL));
        StatsUi.cover(act, iv, a.sample, 512, new StatsUi.ArtCb() {
            @Override public void onColor(int c, Bitmap art) {
                if (art == null || !open || g0 != gen || c == 0) return;
                recolor(slideIndex, c);
            }
        });
        cc.addView(picWrap, new LinearLayout.LayoutParams(-1, pic));
        TextView name = t(ColorUtil.clean(a.name), 32, BLACK, 800);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setLetterSpacing(-0.02f);
        cc.addView(name, lp(-1, -2, 14));
        View rule = new View(act);
        rule.setBackgroundColor(StatsUi.withAlpha(BLACK, 0x40));
        cc.addView(rule, lp(-1, Math.max(1, dp(1)), 12));
        LinearLayout stats = new LinearLayout(act);
        stats.addView(statBlock("MINUTES", StatsEngine.number(Math.round(a.ms / 60000.0))), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(statBlock("PLAYS", StatsEngine.number(a.plays)), new LinearLayout.LayoutParams(0, -2, 1f));
        cc.addView(stats, lp(-1, -2, 10));
        card.addView(cc, new FrameLayout.LayoutParams(-1, -2));
        TextView tag = t("#1", 15, 0xFFFFFFFF, 800);
        tag.setGravity(Gravity.CENTER);
        tag.setBackground(StatsUi.rounded(act, BLACK, 15));
        card.addView(tag, new FrameLayout.LayoutParams(dp(44), dp(30), Gravity.TOP | Gravity.END));
        ((FrameLayout.LayoutParams) tag.getLayoutParams()).setMargins(0, dp(16), dp(16), 0);
        col.addView(card, lp(cw, -2, 18));

        TextView s = t("You spent " + StatsEngine.duration(a.ms) + " with them.", 17, StatsUi.withAlpha(ink, 0xE6), 700);
        s.setGravity(Gravity.CENTER);
        col.addView(s, lp(-1, -2, 20));
        if (r.topArtists.size() > 1) {
            StringBuilder b = new StringBuilder("Next up: ");
            int more = Math.min(3, r.topArtists.size() - 1);
            for (int i = 1; i <= more; i++) {
                if (i > 1) b.append(i == more ? " and " : ", ");
                b.append(ColorUtil.clean(r.topArtists.get(i).name));
            }
            TextView nx = t(b.toString(), 14, StatsUi.withAlpha(ink, 0x99), 600);
            nx.setGravity(Gravity.CENTER);
            nx.setMaxLines(2);
            col.addView(nx, lp(-1, -2, 6));
            fly(nx, 1100, 0, 20, 0, 0);
        }
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 60, 0, -20, 0, 0);
        // the card turns to face you
        card.setCameraDistance(d * 9000f);
        card.setAlpha(0f);
        card.setRotationY(-80f);
        card.setTranslationY(dp(40));
        card.animate().alpha(1f).rotationY(0f).translationY(0f).setStartDelay(200).setDuration(900)
                .setInterpolator(new SpringInterpolator(0.7f, 220f, 900)).start();
        zoom(iv, 600, 0.7f);
        fly(s, 900, 0, 24, 0, 0);
        return box;
    }

    private View statBlock(String label, String value) {
        LinearLayout c = column(Gravity.START);
        TextView l = t(label, 11, StatsUi.withAlpha(BLACK, 0xB3), 800);
        l.setLetterSpacing(0.1f);
        c.addView(l, lp(-2, -2, 0));
        c.addView(t(value, 26, BLACK, 800), lp(-2, -2, 2));
        return c;
    }

    // 6 ---- the day, as a ring round a record ------------------------------

    private String phrase(int h) {
        if (h >= 5 && h <= 8) return "First coffee, first chorus.";
        if (h >= 9 && h <= 11) return "Music to start the day with.";
        if (h >= 12 && h <= 16) return "Soundtracking the long middle of the day.";
        if (h >= 17 && h <= 20) return "Playing the sunset on loop.";
        return "Still going when the city sleeps.";
    }

    private View clockSlide(int[] th) {
        int bg = th[0], ink = th[1];
        FrameLayout box = slideBox(84);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = kicker("YOU LISTEN MOST AT", ink);
        col.addView(k, lp(-2, -2, 0));

        int size = Math.min(screenW() - dp(40), dp(350));
        FrameLayout dial = new FrameLayout(act);
        StatsUi.RadialHoursView ring = new StatsUi.RadialHoursView(act);
        ring.setData(r.byHour, r.peakHour, ink);
        ring.setInk(ink, false);
        dial.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        float outer = size / 2f - dp(14);
        int disc = Math.round(outer * 1.0f - dp(8));
        final ImageView rec = new ImageView(act);
        StatsUi.circle(rec);
        dial.addView(rec, new FrameLayout.LayoutParams(disc, disc, Gravity.CENTER));
        StatsEngine.Play art = !r.topSongs.isEmpty() ? r.topSongs.get(0).sample : (!r.topArtists.isEmpty() ? r.topArtists.get(0).sample : null);
        if (art != null) StatsUi.cover(act, rec, art, 400, null);
        TextView hour = t(StatsEngine.hourName(r.peakHour), 24, bg, 800);
        hour.setGravity(Gravity.CENTER);
        hour.setPadding(dp(12), dp(4), dp(12), dp(6));
        hour.setBackground(StatsUi.rounded(act, ink, 14));
        dial.addView(hour, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        col.addView(dial, lp(size, size, 10));

        TextView p = t(StatsEngine.persona(r.peakHour), 36, ink, 800);
        p.setGravity(Gravity.CENTER);
        p.setLetterSpacing(-0.02f);
        col.addView(p, lp(-1, -2, 14));
        TextView s = t(phrase(r.peakHour), 17, StatsUi.withAlpha(ink, 0xD9), 700);
        s.setGravity(Gravity.CENTER);
        col.addView(s, lp(-1, -2, 6));
        box.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        fly(k, 60, 0, -20, 0, 0);
        zoom(dial, 160, 0.8f);
        ring.animateIn(300);
        if (!AppSettings.reduceMotion(act)) {
            ValueAnimator spin = ValueAnimator.ofFloat(0f, 360f);
            spin.setDuration(14000);
            spin.setRepeatCount(ValueAnimator.INFINITE);
            spin.setInterpolator(new LinearInterpolator());
            spin.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) { rec.setRotation((Float) a.getAnimatedValue()); }
            });
            rec.addOnAttachStateChangeListener(spinStopper(spin));
            spin.start();
        }
        fly(p, 1300, 0, 30, 0, 0);
        fly(s, 1450, 0, 30, 0, 0);
        return box;
    }

    private View.OnAttachStateChangeListener spinStopper(final ValueAnimator a) {
        return new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { a.cancel(); }
        };
    }

    // 7 ---- the month's days ------------------------------------------------

    private View daysSlide(int[] th) {
        int bg = th[0], ink = th[1];
        FrameLayout box = slideBox(84);
        LinearLayout col = column(Gravity.START);
        TextView title = t("Your days", 44, ink, 800);
        title.setLetterSpacing(-0.03f);
        col.addView(title, lp(-2, -2, 0));
        TextView sub = t(r.activeDays + (r.activeDays == 1 ? " day" : " days") + " of " + monthName + " had music in them.", 18, StatsUi.withAlpha(ink, 0xD9), 700);
        sub.setLineSpacing(dp(2), 1f);
        col.addView(sub, lp(-1, -2, 6));

        StatsUi.HeatMonthView cal = new StatsUi.HeatMonthView(act);
        cal.setStyle(StatsUi.withAlpha(ink, 0x14), bg, StatsUi.withAlpha(ink, 0x99), StatsUi.withAlpha(ink, 0x99), ink);
        cal.setData(r.dayMs, r.firstDow, r.bestBucket, ink);
        col.addView(cal, lp(-1, -2, 22));

        LinearLayout facts = new LinearLayout(act);
        facts.addView(fact(String.valueOf(r.longestStreak), r.longestStreak == 1 ? "day in a row" : "days in a row", ink), new LinearLayout.LayoutParams(0, -2, 1f));
        String best = "-";
        String bestSub = "best day";
        if (r.bestDayMs > 0) {
            Calendar c = Calendar.getInstance(tz, Locale.US);
            c.setTimeInMillis(r.bestDayStart);
            best = StatsEngine.MONTHS[c.get(Calendar.MONTH)] + " " + c.get(Calendar.DAY_OF_MONTH);
            bestSub = "best day, " + StatsEngine.duration(r.bestDayMs);
        }
        facts.addView(fact(best, bestSub, ink), new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(facts, lp(-1, -2, 20));
        box.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        fly(title, 60, -40, 0, 0, 0);
        fly(sub, 160, -30, 0, 0, 0);
        cal.animateIn(400);
        fly(facts, 1300, 0, 30, 0, 0);
        return box;
    }

    private View fact(String big, String small, int ink) {
        LinearLayout c = column(Gravity.START);
        c.addView(t(big, 32, ink, 800), lp(-2, -2, 0));
        c.addView(t(small, 14, StatsUi.withAlpha(ink, 0xB3), 700), lp(-2, -2, 2));
        return c;
    }

    // 8 ---- the poster ------------------------------------------------------

    private View outroSlide(int[] th) {
        int ink = th[1];
        int poster = wrapped() ? pal().card[1] : StatsUi.vivid(topColor != 0 ? topColor : 0xFFD6FF4F);
        FrameLayout box = slideBox(66);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);

        final FrameLayout card = new FrameLayout(act);
        StatsUi.round(card, dp(26));
        card.setBackgroundColor(poster);
        StatsUi.PatternView rings = new StatsUi.PatternView(act);
        rings.setStyle(StatsUi.PatternView.RINGS, ColorUtil.mix(poster, Color.BLACK, 0.12f), poster, 0.5f, 0.2f, 0.42f);
        card.addView(rings, new FrameLayout.LayoutParams(-1, -1));
        rings.animateIn(500);

        LinearLayout cc = column(Gravity.CENTER_HORIZONTAL);
        int pic = dp(112);
        ImageView iv = new ImageView(act);
        StatsUi.circle(iv);
        // a month can have listening time and not one counted play (all skipped): then there is nothing to rank
        StatsEngine.Play art = !r.topArtists.isEmpty() ? r.topArtists.get(0).sample : (!r.topSongs.isEmpty() ? r.topSongs.get(0).sample : null);
        if (art != null) {
            StatsUi.cover(act, iv, art, 320, null);
            cc.addView(iv, lp(pic, pic, 20));
        }

        LinearLayout panel = column(Gravity.START);
        panel.setPadding(dp(16), dp(14), dp(16), dp(12));
        panel.setBackground(StatsUi.rounded(act, 0xFF161616, 18));
        LinearLayout lists = new LinearLayout(act);
        lists.addView(rankList("TOP ARTISTS", true, poster), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, -2, 1f);
        rp.leftMargin = dp(12);
        lists.addView(rankList("TOP SONGS", false, poster), rp);
        if (art != null) panel.addView(lists, lp(-1, -2, 0));
        LinearLayout nums = new LinearLayout(act);
        nums.addView(posterStat("MINUTES LISTENED", StatsEngine.number(r.minutes()), poster), new LinearLayout.LayoutParams(0, -2, 1f));
        nums.addView(posterStat("LISTENING STYLE", StatsEngine.persona(r.peakHour), poster), new LinearLayout.LayoutParams(0, -2, 1f));
        panel.addView(nums, lp(-1, -2, 14));
        LinearLayout foot = new LinearLayout(act);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView b1 = t("DIAL RECAP", 12, 0xFFFFFFFF, 800);
        b1.setLetterSpacing(0.12f);
        foot.addView(b1, new LinearLayout.LayoutParams(0, -2, 1f));
        foot.addView(t(monthShort.toUpperCase(Locale.US) + " " + year, 12, 0x99FFFFFF, 800), new LinearLayout.LayoutParams(-2, -2));
        panel.addView(foot, lp(-1, -2, 14));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.setMargins(dp(12), dp(16), dp(12), dp(12));
        cc.addView(panel, pp);
        card.addView(cc, new FrameLayout.LayoutParams(-1, -2));
        col.addView(card, lp(-1, -2, 0));

        LinearLayout buttons = new LinearLayout(act);
        buttons.setGravity(Gravity.CENTER);
        TextView share = t("Share", 17, BLACK, 800);
        share.setGravity(Gravity.CENTER);
        share.setPadding(dp(30), 0, dp(30), 0);
        share.setBackground(StatsUi.rounded(act, 0xFFFFFFFF, 25));
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                share();
            }
        });
        TextView done = t("Done", 17, 0xFFFFFFFF, 800);
        done.setGravity(Gravity.CENTER);
        done.setPadding(dp(30), 0, dp(30), 0);
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(0x00000000);
        outline.setCornerRadius(dp(25));
        outline.setStroke(dp(2), 0x66FFFFFF);
        done.setBackground(outline);
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                close();
            }
        });
        buttons.addView(share, new LinearLayout.LayoutParams(-2, dp(50)));
        LinearLayout.LayoutParams dpp = new LinearLayout.LayoutParams(-2, dp(50));
        dpp.leftMargin = dp(12);
        buttons.addView(done, dpp);
        col.addView(buttons, lp(-2, -2, 18));
        box.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        card.setCameraDistance(d * 9000f);
        card.setAlpha(0f);
        card.setTranslationY(dp(120));
        card.setRotation(4f);
        card.animate().alpha(1f).translationY(0f).rotation(-1.5f).setStartDelay(100).setDuration(850)
                .setInterpolator(new SpringInterpolator(0.72f, 240f, 850)).start();
        zoom(iv, 450, 0.6f);
        fly(buttons, 800, 0, 40, 0, 0);
        return box;
    }

    private View rankList(String head, boolean artists, int accent) {
        LinearLayout c = column(Gravity.START);
        TextView h = t(head, 10.5f, 0x99FFFFFF, 800);
        h.setLetterSpacing(0.1f);
        c.addView(h, lp(-2, -2, 0));
        int n = artists ? Math.min(5, r.topArtists.size()) : Math.min(5, r.topSongs.size());
        for (int i = 0; i < n; i++) {
            String s = artists ? ColorUtil.clean(r.topArtists.get(i).name) : title(r.topSongs.get(i).sample);
            TextView line = oneLine(t((i + 1) + "  " + s, 13.5f, accent, 800));
            c.addView(line, lp(-1, -2, i == 0 ? 8 : 5));
        }
        return c;
    }

    private View posterStat(String label, String value, int accent) {
        LinearLayout c = column(Gravity.START);
        TextView l = t(label, 10.5f, 0x99FFFFFF, 800);
        l.setLetterSpacing(0.1f);
        c.addView(l, lp(-2, -2, 0));
        c.addView(oneLine(t(value, 24, accent, 800)), lp(-1, -2, 3));
        return c;
    }

    // ============================================================ the "Wrapped" look

    private void addSparkles(FrameLayout box, int n, long seed) {
        WrappedKit.Sparkles sp = new WrappedKit.Sparkles(act, n, seed, pal().glint);
        box.addView(sp, new FrameLayout.LayoutParams(-1, -1));
        sp.animateIn(150);
    }

    private static String ordinal(int n) {
        if (n == 1) return "1ST";
        if (n == 2) return "2ND";
        if (n == 3) return "3RD";
        return n + "TH";
    }

    private String dateOf(long t) { return t <= 0 ? "-" : StatsEngine.dateShort(tz, t); }

    private String shareOf(long ms) { return r.totalMs > 0 ? StatsEngine.percent(ms / (double) r.totalMs) : "0%"; }

    /** {card width, photo size, card height} that fit the screen, leaving [below] dp under the card for words. */
    private int[] cardDims(int belowDp) {
        int cw = Math.min(screenW() - dp(76), dp(320));
        int availH = act.getResources().getDisplayMetrics().heightPixels - insetTop - insetBottom - dp(78 + 24 + 18) - dp(belowDp);
        int extra = dp(206);
        int pic = Math.min(Math.min(cw - dp(20 + 20 + 34 + 6), dp(214)), cw);
        if (pic + extra > availH) pic = Math.max(dp(104), availH - extra);
        return new int[]{cw, pic, pic + extra};
    }

    private TextView whiteT(String s, float sp, int alpha, int weight) {
        return t(s, sp, StatsUi.withAlpha(0xFFFFFF, alpha), weight);
    }

    private View statBlockW(String label, String value) {
        LinearLayout c = column(Gravity.START);
        TextView l = whiteT(label, 10.5f, 0xBF, 800);
        l.setLetterSpacing(0.1f);
        c.addView(l, lp(-2, -2, 0));
        c.addView(oneLine(whiteT(value, 24, 0xFF, 800)), lp(-1, -2, 2));
        return c;
    }

    /** The glossy card: a round photo, the name big at the bottom, two numbers. The photo is the card's tag "pic". */
    private WrappedKit.WrappedCard heroCard(int skin, int pic, int ch, String rank, String num, StatsEngine.Play art,
                                            String name, String l1, String v1, String l2, String v2) {
        WrappedKit.WrappedCard card = new WrappedKit.WrappedCard(act);
        card.set(pal(), skin, year + " RECAP", rank, num);
        LinearLayout cc = column(Gravity.START);
        cc.setPadding(dp(20), dp(22), dp(20) + dp(card.tabWidthDp()), dp(20));
        FrameLayout rim = new FrameLayout(act);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(0x00000000);
        ring.setStroke(dp(3), 0xFFE9E7F5);
        rim.setBackground(ring);
        rim.setPadding(dp(3), dp(3), dp(3), dp(3));
        ImageView iv = new ImageView(act);
        StatsUi.circle(iv);
        StatsUi.cover(act, iv, art, 512, null);
        rim.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        cc.addView(rim, new LinearLayout.LayoutParams(pic, pic));
        card.setTag(iv);
        cc.addView(new View(act), new LinearLayout.LayoutParams(-1, 0, 1f));
        String nm = ColorUtil.clean(name);
        TextView title = whiteT(nm, nm.length() <= 11 ? 40 : nm.length() <= 18 ? 32 : 25, 0xFF, 800);
        title.setTextScaleX(0.9f);
        title.setLetterSpacing(-0.03f);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLineSpacing(0f, 0.92f);
        cc.addView(title, lp(-1, -2, 10));
        View rule = new View(act);
        rule.setBackgroundColor(StatsUi.withAlpha(0xFFFFFF, 0x55));
        cc.addView(rule, lp(-1, Math.max(1, dp(1)), 12));
        LinearLayout stats = new LinearLayout(act);
        stats.addView(statBlockW(l1, v1), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(statBlockW(l2, v2), new LinearLayout.LayoutParams(0, -2, 1.2f));
        cc.addView(stats, lp(-1, -2, 10));
        card.addView(cc, new FrameLayout.LayoutParams(-1, -1));
        return card;
    }

    private void turnToFace(View card, long delay) {
        card.setCameraDistance(d * 9000f);
        card.setAlpha(0f);
        card.setRotationY(-80f);
        card.setTranslationY(dp(40));
        card.animate().alpha(1f).rotationY(0f).translationY(0f).setStartDelay(delay).setDuration(900)
                .setInterpolator(new SpringInterpolator(0.7f, 220f, 900)).start();
    }

    private void spinPhoto(View card) {
        Object o = card.getTag();
        if (!(o instanceof ImageView) || AppSettings.reduceMotion(act)) return;
        final ImageView iv = (ImageView) o;
        ValueAnimator spin = ValueAnimator.ofFloat(0f, 360f);
        spin.setDuration(18000);
        spin.setRepeatCount(ValueAnimator.INFINITE);
        spin.setInterpolator(new LinearInterpolator());
        spin.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { iv.setRotation((Float) a.getAnimatedValue()); }
        });
        iv.addOnAttachStateChangeListener(spinStopper(spin));
        spin.start();
    }

    // 1 ---- the month, shimmering -------------------------------------------

    private View wIntroSlide() {
        WrappedKit.Palette p = pal();
        FrameLayout box = new FrameLayout(act);
        addSparkles(box, 12, 3L);
        FrameLayout inner = slideBox(80);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = kicker("DIAL RECAP", 0xFFFFFFFF);
        col.addView(k, lp(-2, -2, 0));
        int len = monthName.length();
        TextView m = t(monthName, len <= 5 ? 84 : len <= 7 ? 68 : 54, 0xFFFFFFFF, 800);
        m.setLetterSpacing(-0.03f);
        m.setGravity(Gravity.CENTER);
        WrappedKit.shimmer(m, p.card[0], 0xFFFFFFFF, p.card[1]);
        col.addView(m, lp(-2, -2, 14));
        TextView y = t(year + " RECAP", 16, 0xFF14102A, 800);
        y.setLetterSpacing(0.12f);
        y.setPadding(dp(18), dp(8), dp(18), dp(9));
        GradientDrawable pill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{p.tab[0], p.tab[1], p.tab[2]});
        pill.setCornerRadius(dp(22));
        y.setBackground(pill);
        col.addView(y, lp(-2, -2, 16));
        TextView s = whiteT("Let's look back at what you played.", 18, 0xCC, 600);
        s.setGravity(Gravity.CENTER);
        col.addView(s, lp(-2, -2, 28));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        fly(k, 60, 0, -20, 0, 0);
        zoom(m, 160, 0.7f);
        fly(y, 420, 0, 30, -8, -3);
        fly(s, 640, 0, 24, 0, 0);
        return box;
    }

    // 2 ---- the most played song, on a card ---------------------------------

    private View wSongSlide() {
        StatsEngine.SongAgg top = r.topSongs.get(0);
        FrameLayout box = new FrameLayout(act);
        addSparkles(box, 10, 5L);
        FrameLayout inner = slideBox(76);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = t("Your most played song", 25, pal().accent, 800);
        col.addView(k, lp(-2, -2, 0));
        int[] dm = cardDims(70);
        WrappedKit.WrappedCard card = heroCard(WrappedKit.WrappedCard.HOLO, dm[1], dm[2], "1ST TOP SONG", String.valueOf(top.plays),
                top.sample, title(top.sample), "PLAYS", StatsEngine.number(top.plays), "TIME", StatsEngine.duration(top.ms));
        col.addView(card, lp(dm[0], dm[2], 16));
        String pct = shareOf(top.ms);
        TextView s = whiteT("You played it " + top.plays + (top.plays == 1 ? " time" : " times") + ", " + pct + " of all your listening.", 16, 0xE6, 700);
        s.setGravity(Gravity.CENTER);
        s.setLineSpacing(dp(2), 1f);
        col.addView(s, lp(dm[0], -2, 16));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        fly(k, 60, 0, -20, 0, 0);
        turnToFace(card, 200);
        spinPhoto(card);
        fly(s, 1000, 0, 24, 0, 0);
        return box;
    }

    // 3 ---- everything about that song --------------------------------------

    private View factBox(String label, String value, int ink) {
        LinearLayout c = column(Gravity.START);
        TextView l = t(label, 11, StatsUi.withAlpha(ink, 0x99), 800);
        l.setLetterSpacing(0.1f);
        c.addView(l, lp(-2, -2, 0));
        c.addView(oneLine(t(value, 21, ink, 800)), lp(-1, -2, 3));
        return c;
    }

    private View songStatSlide(int[] th) {
        final StatsEngine.SongAgg top = r.topSongs.get(0);
        StatsEngine.SongDetail sd = StatsEngine.songDetail(allPlays, r.from, r.to, top.sample.id, r.totalMs, tz);
        int ink = th[1], acc = th[2];
        FrameLayout box = new FrameLayout(act);
        if (wrapped()) addSparkles(box, 8, 9L);
        FrameLayout inner = slideBox(76);
        LinearLayout col = column(Gravity.START);
        TextView k = kicker("THE SONG YOU PLAYED MOST", ink);
        col.addView(k, lp(-2, -2, 0));

        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(act);
        StatsUi.round(iv, dp(12));
        StatsUi.cover(act, iv, top.sample, 200, null);
        head.addView(iv, new LinearLayout.LayoutParams(dp(62), dp(62)));
        LinearLayout nm = column(Gravity.START);
        TextView title = oneLine(t(title(top.sample), 22, ink, 800));
        nm.addView(title, lp(-1, -2, 0));
        nm.addView(oneLine(t(artistOf(top.sample), 15, StatsUi.withAlpha(ink, 0xB3), 600)), lp(-1, -2, 2));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1f);
        np.leftMargin = dp(14);
        head.addView(nm, np);
        col.addView(head, lp(-1, -2, 14));

        LinearLayout num = new LinearLayout(act);
        num.setGravity(Gravity.BOTTOM);
        TextView big = t("0", 78, acc, 800);
        big.setLetterSpacing(-0.03f);
        num.addView(big, new LinearLayout.LayoutParams(-2, -2));
        TextView unit = t(top.plays == 1 ? " play" : " plays", 26, ink, 800);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(-2, -2);
        up.leftMargin = dp(8);
        up.bottomMargin = dp(10);
        num.addView(unit, up);
        col.addView(num, lp(-1, -2, 10));

        LinearLayout g1 = new LinearLayout(act);
        g1.addView(factBox("TOTAL TIME", StatsEngine.duration(sd.ms), ink), new LinearLayout.LayoutParams(0, -2, 1f));
        g1.addView(factBox("DAYS PLAYED", sd.activeDays + (sd.activeDays == 1 ? " day" : " days"), ink), new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(g1, lp(-1, -2, 16));
        LinearLayout g2 = new LinearLayout(act);
        g2.addView(factBox("OF ALL LISTENING", StatsEngine.percent(sd.share), ink), new LinearLayout.LayoutParams(0, -2, 1f));
        g2.addView(factBox("PEAK HOUR", sd.peakHour < 0 ? "-" : StatsEngine.hourName(sd.peakHour), ink), new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(g2, lp(-1, -2, 14));
        LinearLayout g3 = new LinearLayout(act);
        g3.addView(factBox("FIRST > LAST", dateOf(sd.firstT) + " > " + dateOf(sd.lastT), ink), new LinearLayout.LayoutParams(0, -2, 1f));
        String bd = sd.bestDayPlays > 0 ? dateOf(sd.bestDayStart) + "  " + sd.bestDayPlays + "x" : "-";
        g3.addView(factBox("BEST DAY", bd, ink), new LinearLayout.LayoutParams(0, -2, 1f));
        col.addView(g3, lp(-1, -2, 14));

        TextView wk = kicker("WHEN YOU PLAY IT", ink);
        col.addView(wk, lp(-2, -2, 22));
        StatsUi.BarsView bars = new StatsUi.BarsView(act);
        String[] hl = new String[24], ht = new String[24];
        String[] marks = {"12a", "6a", "12p", "6p"};
        for (int h = 0; h < 24; h++) {
            hl[h] = h % 6 == 0 ? marks[h / 6] : "";
            ht[h] = StatsEngine.hourName(h);
        }
        bars.setData(sd.byHour, hl, ht, 1, sd.peakHour, acc);
        col.addView(bars, lp(-1, dp(104), 4));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 60, -30, 0, 0, 0);
        fly(head, 160, -40, 0, 0, 0);
        StatsUi.countUp(big, top.plays, 1300, 300, "", "");
        fly(unit, 400, -20, 0, 0, 0);
        fly(g1, 700, 0, 26, 0, 0);
        fly(g2, 820, 0, 26, 0, 0);
        fly(g3, 940, 0, 26, 0, 0);
        fly(wk, 1050, 0, 26, 0, 0);
        fly(bars, 1100, 0, 30, 0, 0);
        bars.animateIn(1250);
        return box;
    }

    // 4 ---- the top artist on a card -----------------------------------------

    private View wArtistSlide() {
        StatsEngine.ArtistAgg a = r.topArtists.get(0);
        FrameLayout box = new FrameLayout(act);
        addSparkles(box, 11, 7L);
        FrameLayout inner = slideBox(76);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = t("Your top artist", 25, pal().accent, 800);
        col.addView(k, lp(-2, -2, 0));
        int[] dm = cardDims(92);
        WrappedKit.WrappedCard card = heroCard(WrappedKit.WrappedCard.HOLO, dm[1], dm[2], "1ST TOP ARTIST", String.valueOf(a.plays),
                a.sample, a.name, "OF LISTENING", shareOf(a.ms), "PLAYS", StatsEngine.number(a.plays));
        col.addView(card, lp(dm[0], dm[2], 16));
        TextView s = whiteT("You spent " + StatsEngine.number(Math.round(a.ms / 60000.0)) + " minutes with them, "
                + shareOf(a.ms) + " of everything you played.", 16, 0xE6, 700);
        s.setGravity(Gravity.CENTER);
        s.setLineSpacing(dp(2), 1f);
        col.addView(s, lp(dm[0], -2, 16));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        fly(k, 60, 0, -20, 0, 0);
        turnToFace(card, 200);
        zoom((View) card.getTag(), 600, 0.7f);
        fly(s, 1000, 0, 24, 0, 0);
        return box;
    }

    // 5 ---- the top five artists, fanned out ---------------------------------

    private View miniCard(int rank, StatsEngine.ArtistAgg a, int w, int h) {
        WrappedKit.WrappedCard card = new WrappedKit.WrappedCard(act);
        card.setShape(14f, 18f);
        card.set(pal(), rank == 5 ? WrappedKit.WrappedCard.NOIR : WrappedKit.WrappedCard.HOLO, "", "", "");
        LinearLayout cc = column(Gravity.CENTER_HORIZONTAL);
        cc.setPadding(dp(8), dp(10), dp(8) + dp(14), dp(8));
        int pic = Math.min(w - dp(16 + 14), Math.round(h * 0.56f));
        ImageView iv = new ImageView(act);
        StatsUi.circle(iv);
        StatsUi.cover(act, iv, a.sample, 256, null);
        cc.addView(iv, new LinearLayout.LayoutParams(pic, pic));
        cc.addView(new View(act), new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView nm = oneLine(whiteT(ColorUtil.clean(a.name), w > dp(120) ? 17 : 13, 0xFF, 800));
        nm.setTextScaleX(0.92f);
        nm.setGravity(Gravity.START);
        cc.addView(nm, lp(-1, -2, 4));
        TextView sub = oneLine(whiteT(shareOf(a.ms) + " of listening", w > dp(120) ? 11 : 9, 0xB3, 700));
        cc.addView(sub, lp(-1, -2, 1));
        card.addView(cc, new FrameLayout.LayoutParams(-1, -1));
        return card;
    }

    private View wArtistsSlide() {
        FrameLayout box = new FrameLayout(act);
        addSparkles(box, 9, 13L);
        FrameLayout inner = slideBox(76);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = t("My top artists", 25, pal().accent, 800);
        col.addView(k, lp(-2, -2, 0));
        int n = Math.min(5, r.topArtists.size());
        int avail = screenW() - dp(52);
        int w1 = (avail - dp(12)) / 2, h1 = Math.round(w1 * 1.16f);
        int n2 = Math.max(0, n - 2);
        int w2 = n2 == 0 ? 0 : (avail - dp(8) * (n2 - 1)) / Math.max(3, n2), h2 = Math.round(w2 * 1.3f);
        float[] rot = {-3f, 3f, 3f, -2f, 2f};
        List<View> cards = new ArrayList<View>();

        LinearLayout row1 = new LinearLayout(act);
        row1.setGravity(Gravity.CENTER);
        for (int i = 0; i < Math.min(2, n); i++) {
            View c = miniCard(i + 1, r.topArtists.get(i), w1, h1);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w1, h1);
            if (i == 1) p.leftMargin = dp(12);
            row1.addView(c, p);
            cards.add(c);
        }
        col.addView(row1, lp(-1, -2, 16));
        if (n > 2) {
            LinearLayout row2 = new LinearLayout(act);
            row2.setGravity(Gravity.CENTER);
            for (int i = 2; i < n; i++) {
                View c = miniCard(i + 1, r.topArtists.get(i), w2, h2);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w2, h2);
                if (i > 2) p.leftMargin = dp(8);
                row2.addView(c, p);
                cards.add(c);
            }
            col.addView(row2, lp(-1, -2, 12));
        }
        int used = dp(76 + 30 + 16 + 12) + h1 + (n > 2 ? h2 : 0) + insetTop + insetBottom + dp(40);
        boolean room = act.getResources().getDisplayMetrics().heightPixels - used > dp(n * 27 + 60);
        if (room) {
            LinearLayout list = column(Gravity.CENTER_HORIZONTAL);
            for (int i = 0; i < n; i++) {
                LinearLayout line = new LinearLayout(act);
                line.setGravity(Gravity.CENTER_VERTICAL);
                TextView rk = whiteT(String.valueOf(i + 1), 15, 0x99, 800);
                line.addView(rk, new LinearLayout.LayoutParams(dp(22), -2));
                line.addView(oneLine(whiteT(ColorUtil.clean(r.topArtists.get(i).name), 18, 0xFF, 800)), new LinearLayout.LayoutParams(-2, -2));
                list.addView(line, lp(-2, -2, i == 0 ? 0 : 7));
                fly(line, 900 + i * 90L, 0, 16, 0, 0);
            }
            col.addView(list, lp(-2, -2, 22));
        }
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        TextView foot = whiteT("DIAL  ·  " + monthShort.toUpperCase(Locale.US) + " " + year, 12, 0x80, 800);
        foot.setLetterSpacing(0.14f);
        inner.addView(foot, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        fly(k, 60, 0, -20, 0, 0);
        float[][] from = {{-160, -40}, {160, -40}, {-170, 120}, {0, 180}, {170, 120}};
        for (int i = 0; i < cards.size(); i++) {
            fly(cards.get(i), 150 + i * 120L, from[i][0], from[i][1], rot[i] * 4f, rot[i]);
        }
        return box;
    }

    // 6 ---- cards you flip: tap to turn, swipe right for the next -------------

    private View detailBack(String title, String[][] rows) {
        FrameLayout f = new FrameLayout(act);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF1A1433, 0xFF0A0817});
        bg.setCornerRadius(dp(26));
        bg.setStroke(Math.max(1, dp(1.5f)), StatsUi.withAlpha(pal().accent, 0x99));
        f.setBackground(bg);
        LinearLayout col = column(Gravity.START);
        col.setPadding(dp(22), dp(24), dp(22), dp(20));
        TextView nm = whiteT(ColorUtil.clean(title), 26, 0xFF, 800);
        nm.setMaxLines(2);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        nm.setLetterSpacing(-0.02f);
        col.addView(nm, lp(-1, -2, 0));
        View rule = new View(act);
        rule.setBackgroundColor(StatsUi.withAlpha(pal().accent, 0x55));
        col.addView(rule, lp(-1, Math.max(1, dp(1)), 14));
        for (int i = 0; i < rows.length; i++) {
            LinearLayout line = new LinearLayout(act);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.addView(whiteT(rows[i][0], 14, 0x99, 600), new LinearLayout.LayoutParams(0, -2, 1f));
            TextView v = oneLine(t(rows[i][1], 16, pal().accent, 800));
            v.setGravity(Gravity.END);
            line.addView(v, new LinearLayout.LayoutParams(-2, -2));
            col.addView(line, lp(-1, -2, i == 0 ? 14 : 13));
        }
        col.addView(new View(act), new LinearLayout.LayoutParams(-1, 0, 1f));
        TextView hint = whiteT("Tap to flip back", 12, 0x80, 700);
        hint.setGravity(Gravity.CENTER);
        col.addView(hint, lp(-1, -2, 8));
        f.addView(col, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    private String[][] songRows(StatsEngine.SongAgg a) {
        StatsEngine.SongDetail sd = StatsEngine.songDetail(allPlays, r.from, r.to, a.sample.id, r.totalMs, tz);
        return new String[][]{
                {"Artist", artistOf(a.sample)},
                {"Plays", StatsEngine.number(a.plays)},
                {"Time", StatsEngine.duration(a.ms)},
                {"Days played", String.valueOf(sd.activeDays)},
                {"Of listening", shareOf(a.ms)},
                {"Peak hour", sd.peakHour < 0 ? "-" : StatsEngine.hourName(sd.peakHour)},
                {"First played", dateOf(sd.firstT)}
        };
    }

    private String[][] artistRows(StatsEngine.ArtistAgg a) {
        String topSong = "-";
        int best = 0;
        for (int i = 0; i < r.topSongs.size(); i++) {
            StatsEngine.SongAgg sa = r.topSongs.get(i);
            if (StatsEngine.primaryArtist(sa.sample.artist).equalsIgnoreCase(a.name) && sa.plays > best) {
                best = sa.plays;
                topSong = title(sa.sample) + " (" + sa.plays + "x)";
            }
        }
        return new String[][]{
                {"Plays", StatsEngine.number(a.plays)},
                {"Time", StatsEngine.duration(a.ms)},
                {"Songs played", String.valueOf(a.songs)},
                {"Of listening", shareOf(a.ms)},
                {"Top song", topSong}
        };
    }

    private View wStackSlide(final boolean songs) {
        FrameLayout box = new FrameLayout(act);
        addSparkles(box, 9, songs ? 21L : 22L);
        final int n = Math.min(5, songs ? r.topSongs.size() : r.topArtists.size());
        FrameLayout inner = slideBox(76);
        LinearLayout col = column(Gravity.CENTER_HORIZONTAL);
        TextView k = kicker(songs ? "YOUR TOP SONGS" : "YOUR TOP ARTISTS", 0xFFFFFFFF);
        col.addView(k, lp(-2, -2, 0));
        final TextView rankLabel = whiteT("#" + n, 44, 0xFF, 800);
        rankLabel.setTextColor(pal().accent);
        col.addView(rankLabel, lp(-2, -2, 4));
        int[] dm = cardDims(74);
        int cw = dm[0], pic = Math.max(dp(96), dm[1] - dp(36)), ch = pic + dp(206);
        final WrappedKit.CardStack stack = new WrappedKit.CardStack(act);
        List<WrappedKit.FlipCard> list = new ArrayList<WrappedKit.FlipCard>();
        for (int rank = n; rank >= 1; rank--) {
            int skin = rank == 5 ? WrappedKit.WrappedCard.NOIR : WrappedKit.WrappedCard.HOLO;
            View front;
            View back;
            if (songs) {
                StatsEngine.SongAgg a = r.topSongs.get(rank - 1);
                front = heroCard(skin, pic, ch, ordinal(rank) + " TOP SONG", String.valueOf(a.plays), a.sample, title(a.sample),
                        "PLAYS", StatsEngine.number(a.plays), "TIME", StatsEngine.duration(a.ms));
                back = detailBack(title(a.sample), songRows(a));
            } else {
                StatsEngine.ArtistAgg a = r.topArtists.get(rank - 1);
                front = heroCard(skin, pic, ch, ordinal(rank) + " TOP ARTIST", String.valueOf(a.plays), a.sample, a.name,
                        "OF LISTENING", shareOf(a.ms), "PLAYS", StatsEngine.number(a.plays));
                back = detailBack(a.name, artistRows(a));
            }
            list.add(new WrappedKit.FlipCard(act, front, back));
        }
        stack.setCards(list);
        stack.setListener(new WrappedKit.CardStack.Listener() {
            @Override public void onShown(int i) {
                rankLabel.setText("#" + (n - i));
            }
            @Override public void onFinished() {
                if (open) go(index + 1);
            }
            @Override public void onLeaveBack() {
                if (open && index > 0) go(index - 1);
            }
        });
        col.addView(stack, lp(cw, ch, 14));
        TextView hint = whiteT("Tap to flip\nSwipe right for next", 15, 0xE6, 700);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(2), 1f);
        col.addView(hint, lp(-2, -2, 22));
        inner.addView(col, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        fly(k, 60, 0, -20, 0, 0);
        fly(rankLabel, 120, 0, -20, 0, 0);
        stack.setAlpha(0f);
        stack.setTranslationY(dp(60));
        stack.animate().alpha(1f).translationY(0f).setStartDelay(200).setDuration(800)
                .setInterpolator(new SpringInterpolator(0.75f, 240f, 800)).start();
        fly(hint, 900, 0, 20, 0, 0);
        return box;
    }

    // 7 ---- the receipt --------------------------------------------------------

    private TextView mono(String s, float sp, int color, boolean bold) {
        TextView v = t(s, sp, color, 600);
        v.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return v;
    }

    private View receiptLine(String label, String value, boolean big) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        float sp = big ? 16 : 12;
        row.addView(mono(label, sp, 0xFF1A1A1A, big), new LinearLayout.LayoutParams(-2, -2));
        View dots = new View(act);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.LINE);
        g.setStroke(Math.max(1, dp(1)), 0x66000000, dp(2), dp(3));
        dots.setBackground(g);
        LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(0, dp(2), 1f);
        dp1.leftMargin = dp(6);
        dp1.rightMargin = dp(6);
        row.addView(dots, dp1);
        TextView v = oneLine(mono(value, sp, 0xFF1A1A1A, true));
        v.setGravity(Gravity.END);
        v.setMaxWidth(dp(150));
        row.addView(v, new LinearLayout.LayoutParams(-2, -2));
        return row;
    }

    private View dashed() {
        View v = new View(act);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.LINE);
        g.setStroke(Math.max(1, dp(1)), 0xFF1A1A1A, dp(5), dp(4));
        v.setBackground(g);
        return v;
    }

    private View receiptSlide(int[] th) {
        FrameLayout box = new FrameLayout(act);
        if (wrapped()) addSparkles(box, 7, 31L);
        FrameLayout inner = slideBox(70);
        boolean tight = act.getResources().getDisplayMetrics().heightPixels - insetTop - insetBottom < dp(660);
        LinearLayout paper = column(Gravity.START);
        paper.setBackground(new WrappedKit.PaperDrawable(dp(7), 0xFFF5F2EA));
        paper.setPadding(dp(20), dp(26), dp(20), dp(26));
        int pw = Math.min(screenW() - dp(60), dp(330));

        TextView head = mono("DIAL RECAP", 20, 0xFF1A1A1A, true);
        head.setGravity(Gravity.CENTER);
        paper.addView(head, lp(-1, -2, 0));
        TextView mo = mono(monthName.toUpperCase(Locale.US) + " " + year, 12, 0xFF6B675E, false);
        mo.setGravity(Gravity.CENTER);
        paper.addView(mo, lp(-1, -2, 4));
        paper.addView(dashed(), lp(-1, dp(2), 14));

        List<View> rows = new ArrayList<View>();
        List<String[]> items = new ArrayList<String[]>();
        items.add(new String[]{"MINUTES", StatsEngine.number(r.minutes())});
        items.add(new String[]{"PLAYS", StatsEngine.number(r.plays)});
        items.add(new String[]{"SONGS", StatsEngine.number(r.songs)});
        items.add(new String[]{"ARTISTS", StatsEngine.number(r.artists)});
        items.add(new String[]{"DAYS WITH MUSIC", String.valueOf(r.activeDays)});
        items.add(new String[]{"LONGEST STREAK", r.longestStreak + (r.longestStreak == 1 ? " DAY" : " DAYS")});
        if (r.peakHour >= 0) items.add(new String[]{"PEAK TIME", StatsEngine.hourName(r.peakHour)});
        if (r.bestDayMs > 0) items.add(new String[]{"BEST DAY", dateOf(r.bestDayStart).toUpperCase(Locale.US)});
        if (!r.topSongs.isEmpty()) items.add(new String[]{"TOP SONG", title(r.topSongs.get(0).sample).toUpperCase(Locale.US)});
        if (!r.topArtists.isEmpty()) items.add(new String[]{"TOP ARTIST", ColorUtil.clean(r.topArtists.get(0).name).toUpperCase(Locale.US)});
        if (!tight && !r.topAlbums.isEmpty()) items.add(new String[]{"TOP ALBUM", ColorUtil.clean(r.topAlbums.get(0).name).toUpperCase(Locale.US)});
        if (!tight && r.hasHistory) items.add(new String[]{"NEW ARTISTS", String.valueOf(r.newArtists)});
        if (!tight) items.add(new String[]{"SKIPPED", String.valueOf(r.skips)});
        for (int i = 0; i < items.size(); i++) {
            View line = receiptLine(items.get(i)[0], items.get(i)[1], false);
            paper.addView(line, lp(-1, -2, i == 0 ? 0 : 9));
            rows.add(line);
        }
        paper.addView(dashed(), lp(-1, dp(2), 16));
        View total = receiptLine("TOTAL", StatsEngine.duration(r.totalMs).toUpperCase(Locale.US), true);
        paper.addView(total, lp(-1, -2, 14));
        WrappedKit.BarcodeView bc = new WrappedKit.BarcodeView(act, r.from, 0xFF1A1A1A);
        paper.addView(bc, lp(-1, dp(tight ? 26 : 36), 16));
        TextView ty = mono("THANK YOU FOR LISTENING", 10, 0xFF6B675E, false);
        ty.setGravity(Gravity.CENTER);
        paper.addView(ty, lp(-1, -2, 8));

        inner.addView(paper, new FrameLayout.LayoutParams(pw, -2, Gravity.CENTER));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));

        paper.setAlpha(0f);
        paper.setTranslationY(dp(220));
        paper.setRotation(2f);
        paper.animate().alpha(1f).translationY(0f).rotation(-1f).setStartDelay(80).setDuration(1000)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        for (int i = 0; i < rows.size(); i++) fly(rows.get(i), 500 + i * 70L, 0, 10, 0, 0);
        fly(total, 500 + rows.size() * 70L, 0, 10, 0, 0);
        return box;
    }

    private void share() {
        StringBuilder b = new StringBuilder();
        b.append("My ").append(monthName).append(" on Dial\n");
        b.append(StatsEngine.number(r.minutes())).append(" minutes  ·  ").append(StatsEngine.number(r.plays)).append(" plays\n");
        if (!r.topSongs.isEmpty()) {
            b.append("Top song: ").append(title(r.topSongs.get(0).sample)).append(" - ")
                    .append(artistOf(r.topSongs.get(0).sample)).append('\n');
        }
        if (!r.topSongs.isEmpty()) b.append("Played ").append(r.topSongs.get(0).plays).append(" times\n");
        if (!r.topArtists.isEmpty()) b.append("Top artist: ").append(ColorUtil.clean(r.topArtists.get(0).name)).append('\n');
        if (r.peakHour >= 0) b.append("Listening style: ").append(StatsEngine.persona(r.peakHour)).append('\n');
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, b.toString().trim());
            act.startActivity(Intent.createChooser(i, "Share your " + monthName));
        } catch (Throwable e) {
            Notice.show(act, "Couldn't open sharing");
        }
    }
}
