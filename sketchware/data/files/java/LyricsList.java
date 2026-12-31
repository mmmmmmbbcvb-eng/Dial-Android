package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The lyrics panel as the original Dial draws it (PlayerLyrics.kt), for the plain Java build.
 *
 * Every line is a row of its own. The line being sung is lit by a feathered sweep that runs across it (a bright
 * copy of the text over a dim one, clipped to what has been sung); the rows around it fall away in brightness and
 * blur by their distance (1, .8, .7, .58, .46 / 0, 1, 1, 1.7, 2.4dp); the playing row stands at full size and the
 * rest sit at .98, dipping to .96 under a finger. A handover scrolls the panel on one curve (.41, 0, .12, .99) for
 * as long as the run-up to the next line, with each row after the target setting off a little later than the one
 * before it. An instrumental break is three dots that light in turn. Reading by hand flattens the stack to one
 * brightness for five seconds, after which the panel finds its place again.
 *
 * Must sit directly inside a ScrollView.
 */
public class LyricsList extends LinearLayout {

    public interface Source { int position(); }
    public interface Listener { void onSeek(int ms); }

    /** Picking lines for a share card: the mode and what is chosen, and the card running out of room. */
    public interface PickListener {
        void onPickState(boolean picking, int count);
        void onCardFull();
    }

    /** First look at a tap on a row, with where it landed on screen; true keeps it from seeking. */
    public interface TapGate { boolean onRowTap(float rawY); }

    // ---- the original's numbers
    private static final float UNSUNG_ALPHA = 0.40f;
    private static final float GLOW_ALPHA = 0.62f, GLOW_RADIUS_DP = 8f, WORD_RISE_DP = 2f;
    private static final float INACTIVE_SCALE = 0.98f, PRESSED_SCALE = 0.96f, BROWSING_ALPHA = 0.8f;
    private static final float[] FALL_ALPHA = {1f, 0.8f, 0.7f, 0.58f, 0.46f};
    private static final float[] FALL_BLUR_DP = {0f, 1f, 1f, 1.7f, 2.4f};
    private static final int SETTLE_MS = 400, PRESS_MS = 120;
    private static final int STAGGER_STEPS = 7;
    private static final float STAGGER_FRACTION = 0.09f;
    private static final long LEAD_MIN = 350L, LEAD_MAX = 500L, BROWSE_IDLE_MS = 5000L;
    // the original's word style (Pop): the word being sung lights whole, grows and lifts a little, and glows faintly
    private static final float POP_GROWTH = 0.02f, POP_LIFT_DP = 1.5f, POP_PAST_ALPHA = 0.85f;
    private static final float POP_GLOW_ALPHA = 0.30f, POP_GLOW_DP = 5f, POP_OVERSHOOT = 1.70158f;
    private static final float POP_LIGHT_MS = 90f, POP_DIM_MS = 220f, POP_IN_MS = 160f, POP_OUT_MS = 220f;
    private static final float TRACK_SP = -0.7f, PLAIN_TRACK_SP = -0.4f;
    private static final float ROOM_DP = 10f, TOP_DP = 40f, SIDE_DP = 30f, FEATHER_DP = 30f;
    private static final float TEXT_SP = 34f, TEXT_LINE_SP = 41f, PLAIN_SP = 30f, PLAIN_LINE_SP = 38f;
    private static final float GAP_ROW_DP = 40f + 16f, DOT_DP = 13f, DOT_SPACE_DP = 5f, DOT_REST = 0.25f, DOT_REST_SCALE = 0.76f;
    private static final int GAP_DOTS = 3;
    private static final PathInterpolator EASE = new PathInterpolator(0.41f, 0f, 0.12f, 0.99f);

    private static final class Row {
        String text = "";
        long time = -1, end = -1;
        boolean gap, spacer;
        long[][] wordTimes;      // the source's own, when it has them
        int index;
        LineView view;
    }

    private final float d;
    private final int slop;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private final Shader unitFade = new LinearGradient(0f, 0f, 1f, 0f, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);

    private Row[] rows = new Row[0];
    private boolean synced;
    private int ink = 0xFFFFFFFF;
    private Source source;
    private Listener listener;
    private PickListener pickListener;
    private TapGate tapGate;
    private boolean picking;
    private final Set<Integer> picks = new HashSet<Integer>();
    private final Paint pickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float lastTouchRawY;

    private boolean active, placed, browsing, snapNext;
    private int curPos, lastPos = Integer.MIN_VALUE, lastActive = -2, lastFocus = -2;
    private long frameLead = LEAD_MIN;
    private float downY;
    private boolean frameQueued;

    private ValueAnimator run;
    private float runDelta, runY0, runDur;
    private int runFocus;

    private final Runnable idle = new Runnable() {
        @Override public void run() {
            if (picking) return;
            browsing = false;
            applyTargets(false);
            lastFocus = -2;      // the next frame hands the panel back to the playing line
        }
    };

    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long nanos) {
            frameQueued = false;
            if (!active) return;
            tickFrame();
            queueFrame();
        }
    };

    private final View.OnLayoutChangeListener parentWatch = new View.OnLayoutChangeListener() {
        @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
            if (b - t != ob - ot) fitPadding();
        }
    };

    public LyricsList(Context c) { this(c, null); }

    public LyricsList(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setOrientation(VERTICAL);
        setClipChildren(false);
        paint.setTypeface(Fonts.of(c, 800));
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        fitPadding();
    }

    // ------------------------------------------------------------ the panel's API

    public void setSource(Source s) { source = s; }
    public void setListener(Listener l) { listener = l; }
    public void setPickListener(PickListener l) { pickListener = l; }
    public void setTapGate(TapGate g) { tapGate = g; }

    // ------------------------------------------------------------ picking lines for a share card

    public boolean isPicking() { return picking; }

    public int pickedCount() { return picks.size(); }

    private static boolean pickable(Row r) { return !r.gap && !r.spacer && r.text.length() > 0; }

    private int pickedChars() {
        int n = 0;
        for (Integer i : picks) n += rows[i].text.length();
        return n;
    }

    private void repaintRows() {
        for (int i = 0; i < rows.length; i++) if (rows[i].view != null) rows[i].view.invalidate();
    }

    private void notifyPick() {
        if (pickListener != null) pickListener.onPickState(picking, picks.size());
    }

    /** Adds or drops a row; a row that would push the card past its character budget is refused. */
    private void togglePick(int index) {
        if (index < 0 || index >= rows.length || !pickable(rows[index])) return;
        Integer key = Integer.valueOf(index);
        if (picks.contains(key)) {
            picks.remove(key);
        } else if (pickedChars() + rows[index].text.length() <= LyricsShare.CARD_CHAR_BUDGET) {
            picks.add(key);
        } else {
            if (pickListener != null) pickListener.onCardFull();
            return;
        }
        notifyPick();
        repaintRows();
    }

    /** The way in: a long press on a row opens the mode with that row chosen; once open it works like a tap. */
    private void pickFrom(int index) {
        if (picking) { togglePick(index); return; }
        if (index < 0 || index >= rows.length || !pickable(rows[index])) return;
        picking = true;
        picks.clear();
        // the panel stands still for the reader: no following, no blur
        browsing = true;
        main.removeCallbacks(idle);
        cancelRun();
        applyTargets(false);
        togglePick(index);
        notifyPick();
        repaintRows();
    }

    /** Leaves the mode; the panel finds the playing line again. */
    public void cancelPick() {
        if (!picking) return;
        picking = false;
        picks.clear();
        browsing = false;
        main.removeCallbacks(idle);
        lastFocus = -2;
        applyTargets(false);
        notifyPick();
        repaintRows();
    }

    /** The chosen lines in song order, with a gap marker wherever lines were skipped between two of them. */
    public List<LyricsShare.Line> pickedLines() {
        List<LyricsShare.Line> out = new ArrayList<LyricsShare.Line>();
        int ordinal = -1, prev = -1;
        for (int i = 0; i < rows.length; i++) {
            if (!pickable(rows[i])) continue;
            ordinal++;
            if (!picks.contains(Integer.valueOf(i))) continue;
            if (prev >= 0 && ordinal > prev + 1) out.add(LyricsShare.Line.gap());
            out.add(LyricsShare.Line.of(rows[i].text));
            prev = ordinal;
        }
        return out;
    }

    public void setInk(int color) {
        ink = color | 0xFF000000;
        for (int i = 0; i < rows.length; i++) if (rows[i].view != null) rows[i].view.invalidate();
    }

    public void clear() {
        cancelRun();
        main.removeCallbacks(idle);
        removeAllViews();
        rows = new Row[0];
        placed = false;
        browsing = false;
        if (picking || !picks.isEmpty()) {
            picking = false;
            picks.clear();
            notifyPick();
        }
        lastActive = lastFocus = -2;
        lastPos = Integer.MIN_VALUE;
    }

    private static Row gapRow(long from, long to) {
        Row g = new Row();
        g.gap = true;
        g.time = from;
        g.end = to;
        return g;
    }

    public void setLyrics(Lyrics l, int inkColor) {
        clear();
        ink = inkColor | 0xFF000000;
        if (l == null || l.lines == null) return;
        synced = l.timed();
        List<Row> out = new ArrayList<Row>();
        int n = l.lines.length;
        for (int i = 0; i < n; i++) {
            String t = l.lines[i] == null ? "" : l.lines[i].trim();
            Row r = new Row();
            if (synced) {
                long time = l.times[i];
                long next = i + 1 < n ? l.times[i + 1] : time + 5000L;
                r.time = time;
                r.end = next;
                if (t.length() == 0) {
                    r.gap = true;
                } else {
                    r.text = t;
                    if (l.words != null) {
                        r.wordTimes = l.words[i];
                        r.end = l.ends[i];
                        // the intro, and any long silence after a line, are breaks counted out in dots
                        if (i == 0 && time > 6000L) out.add(gapRow(0L, time));
                        out.add(r);
                        if (i + 1 < n && next - r.end > 6000L) out.add(gapRow(r.end, next));
                        continue;
                    }
                    // a long silence after a line is a break of its own: the line ends where its words
                    // plausibly do and the break counts the rest out
                    long natural = Math.max(2500L, t.length() * 120L);
                    if (i + 1 < n && next - time > natural + 6000L) {
                        r.end = time + natural;
                        out.add(r);
                        Row g = new Row();
                        g.gap = true;
                        g.time = r.end;
                        g.end = next;
                        out.add(g);
                        continue;
                    }
                }
            } else {
                if (t.length() == 0) r.spacer = true; else r.text = t;
            }
            out.add(r);
        }
        rows = out.toArray(new Row[out.size()]);
        for (int i = 0; i < rows.length; i++) {
            final Row r = rows[i];
            r.index = i;
            LineView v = new LineView(getContext(), r);
            r.view = v;
            addView(v, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        fitPadding();
        placed = false;
        lastActive = lastFocus = -2;
        snapNext = true;
        applyTargets(true);
        if (active) tickFrame();
    }

    /** Run the clock only while the panel can be seen. Opening it again drops straight onto the playing line. */
    public void setActive(boolean on) {
        if (active == on) return;
        active = on;
        if (on) {
            placed = false;
            lastActive = lastFocus = -2;
            lastPos = Integer.MIN_VALUE;
            snapNext = true;
            queueFrame();
        } else {
            cancelRun();
        }
    }

    /** Hand the ScrollView's touches here (return false from the listener): a drag is reading by hand. */
    public void onUserTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downY = e.getY();
                cancelRun();
                main.removeCallbacks(idle);
                break;
            case MotionEvent.ACTION_MOVE:
                if (!browsing && Math.abs(e.getY() - downY) > slop && synced) {
                    browsing = true;
                    main.removeCallbacks(idle);
                    applyTargets(false);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (browsing) {
                    main.removeCallbacks(idle);
                    main.postDelayed(idle, BROWSE_IDLE_MS);
                }
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------ plumbing

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        View p = (View) getParent();
        if (p != null) p.addOnLayoutChangeListener(parentWatch);
        fitPadding();
        if (active) queueFrame();
    }

    @Override protected void onDetachedFromWindow() {
        View p = (View) getParent();
        if (p != null) p.removeOnLayoutChangeListener(parentWatch);
        main.removeCallbacks(idle);
        cancelRun();
        super.onDetachedFromWindow();
    }

    private void queueFrame() {
        if (frameQueued || !active) return;
        frameQueued = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    /** Each row carries ROOM of its own inset; the list gives that back, and leaves most of a screen under the end. */
    private void fitPadding() {
        View p = getParent() instanceof View ? (View) getParent() : null;
        int vh = p == null ? 0 : p.getHeight();
        int side = Math.round((SIDE_DP - ROOM_DP) * d), top = Math.round((TOP_DP - ROOM_DP) * d);
        int bottom = Math.round(vh * 0.8f);
        if (getPaddingLeft() != side || getPaddingTop() != top || getPaddingBottom() != bottom) {
            setPadding(side, top, side, bottom);
        }
    }

    private ScrollView scroller() {
        return getParent() instanceof ScrollView ? (ScrollView) getParent() : null;
    }

    // ------------------------------------------------------------ the clock

    private int rowAt(long t) {
        int idx = -1;
        for (int i = 0; i < rows.length; i++) { if (rows[i].time <= t) idx = i; else break; }
        return idx;
    }

    /** How long before a line lands the panel starts to move to it, and how long the move takes. */
    private long scrollLead(int cur) {
        if (cur < 0 || cur + 1 >= rows.length) return LEAD_MIN;
        long gap = rows[cur + 1].time - rows[cur].end;
        return Math.max(LEAD_MIN, Math.min(LEAD_MAX, gap));
    }

    private void tickFrame() {
        if (rows.length == 0 || source == null) return;
        int pos = source.position();
        curPos = pos;
        if (!synced) {
            if (lastActive == -2) { lastActive = -1; lastFocus = -1; applyTargets(true); }
            return;
        }
        int activeRow = rowAt(pos + 120L);
        long lead = scrollLead(activeRow);
        int focus = rowAt(pos + lead);
        boolean changed = activeRow != lastActive || focus != lastFocus;
        if (changed) {
            int prev = lastActive;
            lastActive = activeRow;
            boolean focusMoved = focus != lastFocus;
            lastFocus = focus;
            applyTargets(snapNext);
            snapNext = false;
            if (prev >= 0 && prev < rows.length) rows[prev].view.invalidate();
            if (focusMoved && !browsing && focus >= 0) {
                frameLead = lead;
                if (!followTo(focus)) lastFocus = -2;      // not measured yet: try again next frame
            }
        }
        if (pos != lastPos || changed) {
            lastPos = pos;
            if (activeRow >= 0) rows[activeRow].view.invalidate();
            // a held note keeps moving a little after its line is done
            for (int k = Math.max(0, activeRow - 2); k < activeRow && k < rows.length; k++) {
                if (rows[k].view != null && rows[k].view.growingNow(pos)) rows[k].view.invalidate();
            }
        }
    }

    // ------------------------------------------------------------ one row's look, by its distance from the line

    private void applyTargets(boolean snap) {
        int activeRow = lastActive < 0 ? -1 : lastActive;
        int focus = lastFocus < 0 ? -1 : lastFocus;
        for (int i = 0; i < rows.length; i++) {
            Row r = rows[i];
            if (r.view == null) continue;
            if (r.gap) {
                r.view.setSwellTarget(i == activeRow && synced ? 1f : 0f, snap);
            }
            int offset = focus < 0 ? 0 : i - focus;
            int step = Math.min(Math.abs(offset), FALL_ALPHA.length - 1);
            boolean isActive = synced && i == activeRow;
            float a, blur;
            if (!synced) {
                a = 0.95f;
                blur = 0f;
            } else {
                a = isActive ? 1f : browsing ? BROWSING_ALPHA : FALL_ALPHA[step];
                blur = (browsing || isActive) ? 0f : FALL_BLUR_DP[step];
            }
            float s = isActive || !synced ? 1f : INACTIVE_SCALE;
            r.view.retarget(a, blur * d, s, snap);
        }
    }

    // ------------------------------------------------------------ the handover scroll

    private int heightAbove(int focus) {
        int y = 0;
        for (int j = 0; j < focus; j++) {
            Row r = rows[j];
            if (r.gap) continue;            // a break closes as the song leaves it
            y += r.view.getMeasuredHeight();
        }
        return y;
    }

    private boolean followTo(int focus) {
        ScrollView sv = scroller();
        if (sv == null || focus < 0 || focus >= rows.length) return false;
        if (getHeight() <= 0 || rows[focus].view.getMeasuredHeight() <= 0 && !rows[focus].gap) return false;
        int target = Math.max(0, heightAbove(focus));
        int cur = sv.getScrollY();
        if (!placed) {
            cancelRun();
            sv.scrollTo(0, target);
            placed = true;
            return true;
        }
        float delta = target - cur;
        if (Math.abs(delta) < 1f) return true;
        startRun(sv, focus, cur, delta, frameLead);
        return true;
    }

    private void startRun(final ScrollView sv, int focus, float y0, float delta, long lead) {
        cancelRun();
        runFocus = focus;
        runDelta = delta;
        runY0 = y0;
        runDur = Math.max(1L, lead);
        float total = runDur * (1f + STAGGER_FRACTION * STAGGER_STEPS);
        run = ValueAnimator.ofFloat(0f, total);
        run.setInterpolator(new LinearInterpolator());
        run.setDuration((long) total);
        run.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float e = (Float) a.getAnimatedValue();
                float p = EASE.getInterpolation(Math.min(1f, e / runDur));
                sv.scrollTo(0, Math.round(runY0 + runDelta * p));
                stagger(e);
            }
        });
        run.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { clearStagger(); }
            @Override public void onAnimationCancel(Animator a) { clearStagger(); }
        });
        run.start();
    }

    /** Rows after the one being scrolled to set off a little later than the one before, up to STAGGER_STEPS back. */
    private void stagger(float elapsed) {
        for (int i = 0; i < rows.length; i++) {
            int behind = runDelta >= 0f ? i - runFocus : runFocus - i;
            behind = Math.max(0, Math.min(STAGGER_STEPS, behind));
            float tr = 0f;
            if (behind > 0) {
                float delay = behind * STAGGER_FRACTION * runDur;
                float a = EASE.getInterpolation(Math.max(0f, Math.min(1f, elapsed / runDur)));
                float b = EASE.getInterpolation(Math.max(0f, Math.min(1f, (elapsed - delay) / runDur)));
                tr = runDelta * (a - b);
            }
            if (rows[i].view != null) rows[i].view.setTranslationY(tr);
        }
    }

    private void clearStagger() {
        for (int i = 0; i < rows.length; i++) if (rows[i].view != null) rows[i].view.setTranslationY(0f);
    }

    private void cancelRun() {
        if (run != null) {
            ValueAnimator r = run;
            run = null;
            r.cancel();
        }
    }

    // ------------------------------------------------------------ a row

    private final class LineView extends View {
        private final Row row;
        private StaticLayout layout;
        private int builtWidth = -1;
        private float curA = 1f, curS = INACTIVE_SCALE, curB;
        private float fromA, fromS, fromB, toA = 1f, toS = INACTIVE_SCALE, toB;
        private boolean pressedNow, started;
        private ValueAnimator anim, swellAnim;
        private float swell;

        LineView(Context c, Row r) {
            super(c);
            row = r;
            if (!r.gap && !r.spacer) {
                setClickable(true);
                setLongClickable(true);
                setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { tapped(); }
                });
                setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        if (!pickable(row)) return false;
                        pickFrom(row.index);
                        return true;
                    }
                });
            } else if (r.gap) {
                setClickable(true);
                setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { tapped(); }
                });
            }
        }

        /** A tap: chooses the row while picking, otherwise seeks to it (unless the tap belongs to the player's controls). */
        private void tapped() {
            if (picking) {
                if (pickable(row)) togglePick(row.index);
                return;
            }
            if (tapGate != null && tapGate.onRowTap(lastTouchRawY)) return;
            if (!synced || listener == null) return;
            browsing = false;
            main.removeCallbacks(idle);
            lastFocus = -2;
            listener.onSeek((int) Math.max(0L, row.time));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) lastTouchRawY = e.getRawY();
            return super.onTouchEvent(e);
        }

        // ---- layout

        private float room() { return ROOM_DP * d; }

        private void build(int width) {
            int textW = Math.max(1, width - Math.round(2f * room()));
            if (layout != null && builtWidth == textW) return;
            builtWidth = textW;
            TextPaint p = new TextPaint(paint);
            p.setTextSize((synced ? TEXT_SP : PLAIN_SP) * getResources().getDisplayMetrics().scaledDensity);
            p.setLetterSpacing(synced ? TRACK_SP / TEXT_SP : PLAIN_TRACK_SP / PLAIN_SP);
            if (arabicScript(row.text)) {
                // the original draws Persian and Arabic lines in Vazirmatn, emboldened to the line's weight
                p.setTypeface(arabicFace(getContext()));
                p.setFakeBoldText(true);
                p.setLetterSpacing(0f);      // spacing would pull joined letters apart
            }
            float lineH = (synced ? TEXT_LINE_SP : PLAIN_LINE_SP) * getResources().getDisplayMetrics().scaledDensity;
            Paint.FontMetrics fm = p.getFontMetrics();
            float natural = fm.descent - fm.ascent + fm.leading;
            textPaint = p;
            layout = StaticLayout.Builder.obtain(row.text, 0, row.text.length(), p, textW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setIncludePad(false)
                    .setLineSpacing(lineH - natural, 1f)
                    .build();
            rtl = layout.getParagraphDirection(0) == Layout.DIR_RIGHT_TO_LEFT;
            words = !synced || row.end <= row.time ? null
                    : row.wordTimes != null ? LyricWords.timed(row.text, row.wordTimes, p)
                    : LyricWords.build(row.text, row.time, row.end, p);
            setPivotX(rtl ? width : 0f);
        }

        private TextPaint textPaint;
        private LyricWords words;
        private boolean rtl;
        private final TextPaint letterPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF hole = new android.graphics.RectF();
        private final float[] gs = new float[4];
        private final Path wordPath = new Path(), sungPath = new Path();

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h;
            if (row.gap) {
                h = Math.round(GAP_ROW_DP * d * swell);
            } else if (row.spacer) {
                h = Math.round(18f * d);
            } else {
                build(w);
                h = layout.getHeight() + Math.round(2f * room());
            }
            setMeasuredDimension(w, h);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (row.gap) setPivotX(0f);
            setPivotY(h / 2f);
        }

        // ---- the row's own look: brightness, blur and size, eased together on one curve

        void retarget(float a, float blurPx, float s, boolean snap) {
            boolean wasPressed = pressedNow;
            float ts = pressedNow && !row.gap ? PRESSED_SCALE : s;
            if (snap || !started) {
                started = true;
                curA = toA = a; curB = toB = blurPx; curS = toS = ts;
                apply();
                return;
            }
            if (Math.abs(a - toA) < 0.001f && Math.abs(blurPx - toB) < 0.01f && Math.abs(ts - toS) < 0.0005f) return;
            fromA = curA; fromB = curB; fromS = curS;
            toA = a; toB = blurPx; toS = ts;
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(wasPressed || pressedNow ? PRESS_MS : SETTLE_MS);
            anim.setInterpolator(EASE);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator va) {
                    float f = (Float) va.getAnimatedValue();
                    curA = fromA + (toA - fromA) * f;
                    curB = fromB + (toB - fromB) * f;
                    curS = fromS + (toS - fromS) * f;
                    apply();
                }
            });
            anim.start();
        }

        private float baseScale() {
            return !synced ? 1f : (row.view != null && lastActive >= 0 && lastActive < rows.length && rows[lastActive] == row) ? 1f : INACTIVE_SCALE;
        }

        @Override public void setPressed(boolean p) {
            super.setPressed(p);
            if (pressedNow == p) return;
            pressedNow = p;
            if (row.gap || !synced) return;
            retarget(toA, toB, baseScale(), false);
        }

        private void apply() {
            setAlpha(row.gap ? curA * swell : curA);
            float s = row.gap ? DOT_REST_SCALE + (1f - DOT_REST_SCALE) * swell : curS;
            setScaleX(s);
            setScaleY(s);
            if (Build.VERSION.SDK_INT >= 31) {
                if (curB <= 0.05f) setRenderEffect(null);
                else setRenderEffect(RenderEffect.createBlurEffect(curB, curB, Shader.TileMode.DECAL));
            }
        }

        /** A break's row opens as the singing stops and closes as it comes back, so the list carries no dead air. */
        void setSwellTarget(float t, boolean snap) {
            if (!row.gap) return;
            if (snap) {
                if (swellAnim != null) swellAnim.cancel();
                swell = t;
                apply();
                requestLayout();
                return;
            }
            final float target = t;
            if (swellAnim != null && swellAnim.isRunning() && Math.abs(lastSwellTarget - target) < 0.001f) return;
            if (swellAnim == null && Math.abs(swell - target) < 0.001f) return;
            lastSwellTarget = target;
            if (swellAnim != null) swellAnim.cancel();
            swellAnim = ValueAnimator.ofFloat(swell, target);
            swellAnim.setDuration(target > 0f ? 400 : 350);
            swellAnim.setInterpolator(EASE);
            swellAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator va) {
                    swell = (Float) va.getAnimatedValue();
                    apply();
                    requestLayout();
                    invalidate();
                }
            });
            swellAnim.start();
        }

        private float lastSwellTarget = -1f;

        // ---- drawing

        @Override protected void onDraw(Canvas canvas) {
            if (row.gap) { drawDots(canvas); return; }
            if (row.spacer || layout == null) return;
            if (picking && pickable(row)) {
                // chosen rows are marked on the row itself; the rest dim a little so the choice reads against them
                pickPaint.setColor(withAlpha(ink, picks.contains(Integer.valueOf(row.index)) ? 0.16f : 0.05f));
                float rad = ROOM_DP * d;
                canvas.drawRoundRect(0f, 0f, getWidth(), getHeight(), rad, rad, pickPaint);
            }
            float room = room();
            canvas.save();
            canvas.translate(room, room);
            if (Build.VERSION.SDK_INT >= 26 && synced && words != null && words.words.length > 0 && popping()) {
                drawPop(canvas);
                canvas.restore();
                return;
            }
            boolean grow = false;      // the letter-by-letter swell belongs to the sweep, which Pop replaces
            int base = canvas.save();
            if (grow) {
                // a word being carried is drawn letter by letter below, so its plain copy is cut out of the line
                for (int i = 0; i < words.growing.size(); i++) {
                    LyricWords.Grow g = words.growing.get(i);
                    if (g.active(curPos) && oneLine(g) && holeFor(g)) canvas.clipOutRect(hole);
                }
            }
            textPaint.setColor(synced ? withAlpha(ink, UNSUNG_ALPHA) : ink);
            layout.draw(canvas);
            if (synced) drawLit(canvas);
            canvas.restoreToCount(base);
            if (grow) drawGrowth(canvas);
            canvas.restore();
        }

        /** The line is being sung, or its last word is still going down. */
        private boolean popping() {
            if (picking) return false;
            boolean current = lastActive >= 0 && lastActive < rows.length && rows[lastActive] == row;
            return current || (curPos > row.time && curPos < words.words[words.words.length - 1].endMs + POP_OUT_MS);
        }

        /** The box, or boxes, the characters [from, to) are drawn in; right to left and wrapped text included. */
        private void boxOf(int from, int to, Path out) {
            out.reset();
            layout.getSelectionPath(from, to, out);
        }

        private float popOf(int i) {
            LyricWords.Word w = words.words[i];
            if (curPos <= w.startMs) return 0f;
            float out = 1f - smooth(clamp((curPos - popEnd(i)) / POP_OUT_MS));
            if (out <= 0f) return 0f;
            float t = clamp((curPos - w.startMs) / POP_IN_MS) - 1f;
            return (1f + (POP_OVERSHOOT + 1f) * t * t * t + POP_OVERSHOOT * t * t) * out;
        }

        private long popEnd(int i) {
            LyricWords.Word w = words.words[i];
            return i + 1 < words.words.length ? Math.max(w.endMs, words.words[i + 1].startMs) : w.endMs;
        }

        private void drawPart(Canvas canvas, Path clip, float alpha) {
            canvas.save();
            canvas.clipPath(clip);
            textPaint.setColor(withAlpha(ink, alpha));
            layout.draw(canvas);
            canvas.restore();
        }

        private void drawPop(Canvas canvas) {
            int n = words.words.length, idx = -1;
            for (int i = 0; i < n; i++) { if (words.words[i].startMs <= curPos) idx = i; else break; }
            textPaint.setColor(withAlpha(ink, UNSUNG_ALPHA));
            if (idx < 0) { layout.draw(canvas); return; }

            LyricWords.Word w = words.words[idx];
            boolean current = lastActive >= 0 && lastActive < rows.length && rows[lastActive] == row;
            // the last word of the line stays lit and grown until the next line takes over
            boolean held = current && idx == n - 1;
            float dimmed = held ? 0f : clamp((curPos - popEnd(idx)) / POP_DIM_MS);
            float light = clamp((curPos - w.startMs) / POP_LIGHT_MS);
            float alpha = UNSUNG_ALPHA + (1f - (1f - POP_PAST_ALPHA) * dimmed - UNSUNG_ALPHA) * light;
            float pop = held ? Math.max(popOf(idx), 1f) : popOf(idx);

            int end = w.tokenEnd;
            while (end > w.tokenStart + 1 && Character.isWhitespace(layout.getText().charAt(end - 1))) end--;
            boxOf(w.tokenStart, end, wordPath);
            wordPath.computeBounds(hole, true);
            int line = layout.getLineForOffset(w.tokenStart);
            boolean whole = line == layout.getLineForOffset(end - 1);

            // the words still to come: everything but what has been reached
            canvas.save();
            boxOf(0, w.tokenEnd, sungPath);
            canvas.clipOutPath(sungPath);
            textPaint.setColor(withAlpha(ink, UNSUNG_ALPHA));
            layout.draw(canvas);
            canvas.restore();

            if (idx > 1) {
                boxOf(0, words.words[idx - 1].tokenStart, sungPath);
                drawPart(canvas, sungPath, POP_PAST_ALPHA);
            }
            if (idx > 0) {
                // the one before, on its way down
                LyricWords.Word before = words.words[idx - 1];
                float gone = clamp((curPos - popEnd(idx - 1)) / POP_DIM_MS);
                boxOf(idx > 1 ? before.tokenStart : 0, before.tokenEnd, sungPath);
                drawPart(canvas, sungPath, 1f - (1f - POP_PAST_ALPHA) * gone);
            }

            float grown = 1f + POP_GROWTH * pop;
            canvas.save();
            canvas.translate(0f, -POP_LIFT_DP * d * clamp(pop));
            canvas.scale(grown, grown, hole.centerX(), hole.centerY());
            float glow = POP_GLOW_ALPHA * clamp(pop);
            if (whole) {
                // drawn as a run of its own, so the glow is not cut off at the word's box
                textPaint.setColor(withAlpha(ink, alpha));
                if (glow > 0.01f) textPaint.setShadowLayer(POP_GLOW_DP * d, 0f, 0f, withAlpha(ink, glow));
                canvas.drawTextRun(layout.getText(), w.tokenStart, end, w.tokenStart, end, hole.left,
                        layout.getLineBaseline(line), layout.isRtlCharAt(w.tokenStart), textPaint);
                textPaint.clearShadowLayer();
            } else {
                drawPart(canvas, wordPath, alpha);       // one long word broken over two lines
            }
            canvas.restore();
        }

        /** True while a held word of this row is still moving (the row keeps redrawing after its line is done). */
        boolean growingNow(long pos) {
            if (words == null || words.words.length == 0) return false;
            // the last word goes down a moment after its line hands over
            if (pos >= row.time && pos < words.words[words.words.length - 1].endMs + POP_OUT_MS + 100) return true;
            for (int i = 0; i < words.growing.size(); i++) if (words.growing.get(i).active(pos)) return true;
            return false;
        }

        private boolean oneLine(LyricWords.Grow g) {
            return layout != null && layout.getLineForOffset(g.from) == layout.getLineForOffset(Math.max(g.from, g.to - 1));
        }

        private float letterRight(int c, int line) {
            return c + 1 >= layout.getLineEnd(line) ? layout.getLineRight(line) : layout.getPrimaryHorizontal(c + 1);
        }

        private boolean holeFor(LyricWords.Grow g) {
            int line = layout.getLineForOffset(g.from);
            float x0 = layout.getPrimaryHorizontal(g.from), x1 = letterRight(g.to - 1, line);
            if (x1 <= x0) return false;
            hole.set(x0 - 0.5f, layout.getLineTop(line), x1 + 0.5f, layout.getLineBottom(line));
            return true;
        }

        /**
         * The held words of the playing line, a letter at a time (the original's GrowingWord): each letter swells, leans
         * away from the middle of the word, lifts and lights, and gives off a bloom of its own brightness, a beat after
         * the letter before it. A line of quick words has none of this, which is the whole point of it.
         */
        private void drawGrowth(Canvas canvas) {
            float em = textPaint.getTextSize(), rise = WORD_RISE_DP * d;
            for (int k = 0; k < words.growing.size(); k++) {
                LyricWords.Grow g = words.growing.get(k);
                if (!g.active(curPos) || !oneLine(g)) continue;
                int line = layout.getLineForOffset(g.from);
                float baseline = layout.getLineBaseline(line);
                float cy = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f;
                long span = Math.max(1L, g.endMs - g.startMs);
                for (int c = g.from; c < g.to; c++) {
                    int ci = c - g.from;
                    g.sample(ci, curPos, gs);
                    float x0 = layout.getPrimaryHorizontal(c), x1 = letterRight(c, line);
                    long letterStart = g.startMs + span * ci / g.chars;
                    float lit = Math.max(0f, Math.min(1f, (curPos - letterStart) / (float) Math.max(80L, span / g.chars)));
                    letterPaint.set(textPaint);
                    letterPaint.setColor(withAlpha(ink, UNSUNG_ALPHA + (1f - UNSUNG_ALPHA) * lit));
                    float bloom = gs[3] * lit;
                    if (bloom > 0.01f) letterPaint.setShadowLayer(GLOW_RADIUS_DP * d, 0f, 0f, withAlpha(ink, GLOW_ALPHA * bloom));
                    else letterPaint.clearShadowLayer();
                    canvas.save();
                    canvas.translate(gs[1] * em, -gs[2] * rise);
                    canvas.scale(gs[0], gs[0], (x0 + x1) / 2f, cy);
                    canvas.drawText(layout.getText(), c, c + 1, x0, baseline, letterPaint);
                    canvas.restore();
                }
            }
        }

        private void drawLit(Canvas canvas) {
            long now = curPos;
            float p;
            if (now >= row.end) p = 1f;
            else if (now <= row.time) return;
            else p = words != null ? words.progress(now) : (now - row.time) / (float) Math.max(1L, row.end - row.time);
            textPaint.setColor(ink);
            if (p >= 1f) { layout.draw(canvas); return; }

            float feather = FEATHER_DP * d;
            int n = layout.getLineCount();
            float total = 0f;
            for (int i = 0; i < n; i++) total += layout.getLineWidth(i);
            float reveal = p * (total + feather);
            float start = 0f;
            int w = layout.getWidth();
            for (int i = 0; i < n; i++) {
                float lw = layout.getLineWidth(i);
                float local = reveal - start;
                start += lw;
                if (local <= 0f) break;
                float top = layout.getLineTop(i), bottom = layout.getLineBottom(i);
                if (local >= lw + feather) {
                    canvas.save();
                    canvas.clipRect(0f, top, w, bottom);
                    layout.draw(canvas);
                    canvas.restore();
                    continue;
                }
                boolean rtl = layout.getParagraphDirection(i) == Layout.DIR_RIGHT_TO_LEFT;
                float edge = rtl ? layout.getLineRight(i) - local : layout.getLineLeft(i) + local;
                int save = canvas.saveLayer(0f, top, w, bottom, null);
                canvas.clipRect(0f, top, w, bottom);
                layout.draw(canvas);
                shaderMatrix.reset();
                if (rtl) { shaderMatrix.setScale(-feather, 1f); shaderMatrix.postTranslate(edge + feather, 0f); }
                else { shaderMatrix.setScale(feather, 1f); shaderMatrix.postTranslate(edge - feather, 0f); }
                unitFade.setLocalMatrix(shaderMatrix);
                maskPaint.setShader(unitFade);
                canvas.drawRect(0f, top, w, bottom, maskPaint);
                canvas.restoreToCount(save);
            }
        }

        private void drawDots(Canvas canvas) {
            if (swell <= 0.01f) return;
            int idx = -1;
            for (int i = 0; i < rows.length; i++) if (rows[i] == row) { idx = i; break; }
            long until = idx >= 0 && idx + 1 < rows.length ? rows[idx + 1].time : row.end;
            long span = Math.max(1L, until - row.time);
            float through = Math.max(0f, Math.min(1f, (curPos - row.time) / (float) span));
            float radius = DOT_DP * d / 2f, stride = (DOT_DP + DOT_SPACE_DP) * d;
            float cy = getHeight() / 2f, x0 = ROOM_DP * d;
            for (int k = 0; k < GAP_DOTS; k++) {
                float lit = Math.max(0f, Math.min(1f, through * GAP_DOTS - k));
                dotPaint.setColor(withAlpha(ink, DOT_REST + (1f - DOT_REST) * lit));
                canvas.drawCircle(x0 + radius + k * stride, cy, radius, dotPaint);
            }
        }
    }

    private static float clamp(float f) { return Math.max(0f, Math.min(1f, f)); }

    private static float smooth(float f) { return f * f * (3f - 2f * f); }

    private static boolean arabicScript(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '\u0600' && c <= '\u06FF') || (c >= '\u0750' && c <= '\u077F') || (c >= '\u08A0' && c <= '\u08FF')
                    || (c >= '\uFB50' && c <= '\uFDFF') || (c >= '\uFE70' && c <= '\uFEFF')) return true;
        }
        return false;
    }

    private static Typeface arabic;

    private static Typeface arabicFace(Context c) {
        if (arabic == null) {
            try { arabic = Typeface.createFromAsset(c.getApplicationContext().getAssets(), "fonts/vazirmatn_regular.ttf"); }
            catch (Throwable e) { arabic = Typeface.DEFAULT; }
        }
        return arabic;
    }

    private static int withAlpha(int color, float a) {
        int alpha = Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, a)));
        return (color & 0x00FFFFFF) | (alpha << 24);
    }
}
