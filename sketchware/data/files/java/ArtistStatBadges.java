package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * DetailScreen's ArtistStatBadges: the artist's counts under Play ("180K subscribers", "3.75M monthly listeners").
 * A badge is up from the first frame with a moving squiggle for its number and stays: the number fades in over the
 * squiggle, or "Failed to fetch." takes the words' place (a tap looks again), and the pill eases to the width of what
 * it holds. Centred under Play and wrapping to a second line where both do not fit.
 */
public class ArtistStatBadges extends ViewGroup {
    public static final int NUMBER = 0, LOADING = 1, FAILED = 2, GONE = 3;

    private static final int FADE_IN_MS = 420;      // HEADER_FADE_MS
    private static final int FADE_OUT_MS = 210;     // HEADER_FADE_MS / 2
    private static final int MOVE_MS = 340;         // DETAIL_LATE_MOVE_MS
    private static final int INK = 0xE6FFFFFF;
    private static final PathInterpolator EASE = new PathInterpolator(0.4f, 0f, 0.2f, 1f);   // FastOutSlowInEasing

    private final float d;
    private final int gutter, hGap, vGap, bottomPad, pull, badgeH;
    private int shownH = -1, targetH = -1;
    private ValueAnimator hAnim;
    private int[] px = new int[8], py = new int[8];

    public ArtistStatBadges(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        gutter = Math.round(16 * d);       // ARTIST_CONTENT_GUTTER
        hGap = Math.round(8 * d);
        vGap = Math.round(6 * d);
        bottomPad = Math.round(14 * d);
        pull = Math.round(10 * d);         // STAT_ROW_PULL: closer under Play than the controls' own room
        badgeH = Math.round(26 * d);       // STAT_BADGE_HEIGHT
        setClipChildren(false);
        setClipToPadding(false);
    }

    private static boolean still() { return AppSettings.reduceNow; }

    /** One more pill: [iconRes], then [before] number [after] (the count's string around its number). */
    public Badge add(int iconRes, String before, String after) {
        Badge b = new Badge(getContext(), iconRes, before, after);
        addView(b, new LayoutParams(-2, badgeH));
        return b;
    }

    // ------------------------------------------------------------ the row

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int avail = Math.max(0, w - 2 * gutter);
        int n = getChildCount();
        if (px.length < n) { px = new int[n]; py = new int[n]; }
        boolean any = false;
        for (int i = 0; i < n; i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            c.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(badgeH, MeasureSpec.EXACTLY));
            any = true;
        }
        int y = 0, i = 0;
        while (i < n) {
            int j = i, rowW = 0, count = 0;
            while (j < n) {
                View c = getChildAt(j);
                if (c.getVisibility() == GONE) { j++; continue; }
                int next = count == 0 ? c.getMeasuredWidth() : rowW + hGap + c.getMeasuredWidth();
                if (count > 0 && next > avail) break;
                rowW = next; count++; j++;
            }
            if (count == 0) break;
            int x = gutter + Math.max(0, (avail - rowW) / 2);      // centred under Play, as the controls are
            for (int k = i; k < j; k++) {
                View c = getChildAt(k);
                if (c.getVisibility() == GONE) continue;
                px[k] = x; py[k] = y;
                x += c.getMeasuredWidth() + hGap;
            }
            y += badgeH + vGap;
            i = j;
        }
        int natural = any ? y - vGap + bottomPad : 0;
        if (shownH < 0 || still() || getWindowToken() == null) {
            shownH = natural; targetH = natural;
        } else if (natural != targetH) {
            targetH = natural;
            animateHeightTo(natural);       // animateContentSize(tween(340, FastOutSlowIn))
        }
        setMeasuredDimension(w, Math.max(0, shownH - Math.min(pull, shownH)));
    }

    private void animateHeightTo(int to) {
        if (hAnim != null) hAnim.cancel();
        final ValueAnimator a = ValueAnimator.ofInt(shownH, to);
        a.setDuration(MOVE_MS);
        a.setInterpolator(EASE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator an) { shownH = (Integer) an.getAnimatedValue(); requestLayout(); invalidate(); }
        });
        hAnim = a;
        a.start();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int up = Math.min(pull, Math.max(0, shownH));
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            c.layout(px[i], py[i] - up, px[i] + c.getMeasuredWidth(), py[i] - up + c.getMeasuredHeight());
        }
    }

    /** The row's room is clipped to its animated size, the lifted part above its own top included. */
    @Override protected void dispatchDraw(Canvas canvas) {
        int up = Math.min(pull, Math.max(0, shownH));
        canvas.save();
        canvas.clipRect(0, -up, getWidth(), shownH - up);
        super.dispatchDraw(canvas);
        canvas.restore();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (hAnim != null) hAnim.cancel();
    }

    // ------------------------------------------------------------ a badge

    /** One count's badge in the page's light glass pill. */
    public static final class Badge extends LinearLayout {
        private final float d;
        private final TextView numberTv, failedTv;
        private final Squiggle squiggle;
        private final SwapFrame numberSlot, content;
        private final LinearLayout words;
        private int state = LOADING;
        private String number;
        private boolean up;
        private Runnable retry;
        private int shownW = -1, targetW = -1;
        private ValueAnimator wAnim;
        private ValueAnimator vis;

        Badge(Context c, int iconRes, String before, String after) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setClipChildren(true);
            setPadding(Math.round(12 * d), 0, Math.round(12 * d), 0);
            setBackground(new ChipGlassDrawable(c, 13));     // lightweightLiquidGlass(CircleShape)
            ImageView ic = new ImageView(c);
            ic.setImageResource(iconRes);
            ic.setColorFilter(INK);
            addView(ic, new LinearLayout.LayoutParams(Math.round(14 * d), Math.round(14 * d)));

            numberTv = label(c, "");
            squiggle = new Squiggle(c, INK);
            numberSlot = new SwapFrame(c, true);
            numberSlot.addView(numberTv, new FrameLayout.LayoutParams(-2, -2));
            numberSlot.addView(squiggle, new FrameLayout.LayoutParams(-2, -2));
            numberSlot.setTarget(squiggle, false);

            words = new LinearLayout(c);
            words.setOrientation(HORIZONTAL);
            words.setGravity(Gravity.CENTER_VERTICAL);
            if (before.length() > 0) words.addView(label(c, before));
            words.addView(numberSlot);
            if (after.length() > 0) words.addView(label(c, after));

            failedTv = label(c, "Failed to fetch.");
            content = new SwapFrame(c, false);
            content.addView(words, new FrameLayout.LayoutParams(-2, -2));
            content.addView(failedTv, new FrameLayout.LayoutParams(-2, -2));
            content.setTarget(words, false);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.leftMargin = Math.round(6 * d);
            addView(content, cp);

            setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (state == FAILED && retry != null) retry.run(); }
            });
            setClickable(false);
            squiggle.setRunning(true);
        }

        private TextView label(Context c, String t) {
            TextView v = new TextView(c);
            v.setText(t);
            v.setTextSize(12);
            v.setTextColor(INK);
            v.setTypeface(Fonts.of(c, 500));
            v.setLetterSpacing(0.5f / 12f);         // labelMedium
            v.setIncludeFontPadding(false);
            v.setSingleLine(true);
            return v;
        }

        /** A failed count looks again on a tap; taps while it looks do nothing. */
        public void setOnRetry(Runnable r) { retry = r; }

        public int state() { return state; }

        /** The badge as it is now: [st] (NUMBER, LOADING, FAILED or GONE) and, for NUMBER, its [num]. */
        public void set(int st, String num) { apply(st, num, true); }

        /** The badge's state as the page opens on it: up from the first frame, nothing fading in. */
        public void init(int st, String num) { apply(st, num, false); }

        private void apply(int st, String num, boolean animated) {
            if (num != null) number = num;
            int old = state;
            state = st;
            setClickable(st == FAILED);
            boolean animate = animated && isAttachedToWindow() && !still();
            // the number's slot: the squiggle while it is looked for, the number faded in over it
            String shown = st == NUMBER ? number : null;
            if (shown != null) numberTv.setText(shown);
            numberSlot.setTarget(shown != null ? numberTv : squiggle, animate);
            squiggle.setRunning(shown == null);
            // the count's words, or in their place "Failed to fetch."
            content.setTarget(st == FAILED ? failedTv : words, animate);
            // a badge that is up never goes: GONE is only where the count is not offered at all
            setShown(st != GONE, animate && old != st);
        }

        private void setShown(boolean show, boolean animate) {
            if (vis != null) vis.cancel();
            if (show == up && (getVisibility() == VISIBLE) == show) return;
            boolean wasUp = up;
            up = show;
            if (!animate) {
                setAlpha(1f);
                setVisibility(show ? VISIBLE : GONE);
                return;
            }
            final boolean in = show;
            if (in) { setVisibility(VISIBLE); if (!wasUp) setAlpha(0f); }
            vis = ValueAnimator.ofFloat(getAlpha(), in ? 1f : 0f);
            vis.setDuration(in ? FADE_IN_MS : FADE_OUT_MS);      // AnimatedVisibility: fadeIn(420) / fadeOut(210)
            vis.setInterpolator(EASE);
            vis.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator an) { setAlpha((Float) an.getAnimatedValue()); }
            });
            vis.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(Animator an) { cancelled = true; }
                @Override public void onAnimationEnd(Animator an) { if (!in && !cancelled) { setVisibility(GONE); setAlpha(1f); } }
            });
            vis.start();
        }

        /** animateContentSize(tween(340, FastOutSlowIn)): the pill eases to the width of what it holds. */
        @Override protected void onMeasure(int ws, int hs) {
            super.onMeasure(ws, hs);
            int nat = getMeasuredWidth();
            if (shownW < 0 || still() || getWindowToken() == null) {
                shownW = nat; targetW = nat;
            } else if (nat != targetW) {
                targetW = nat;
                if (wAnim != null) wAnim.cancel();
                final ValueAnimator a = ValueAnimator.ofInt(shownW, nat);
                a.setDuration(MOVE_MS);
                a.setInterpolator(EASE);
                a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(ValueAnimator an) { shownW = (Integer) an.getAnimatedValue(); requestLayout(); }
                });
                wAnim = a;
                a.start();
            }
            setMeasuredDimension(Math.max(1, shownW), getMeasuredHeight());
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (wAnim != null) wAnim.cancel();
            if (vis != null) vis.cancel();
        }
    }

    // ------------------------------------------------------------ one thing giving way to another

    /** AnimatedContent: the old child fades out (210ms) as the new one fades in (420ms); the room is the new one's. */
    static final class SwapFrame extends ViewGroup {
        private View target;
        private final boolean center;

        SwapFrame(Context c, boolean center) { super(c); this.center = center; setClipChildren(false); }

        void setTarget(final View t, boolean animate) {
            if (t == target) return;
            View old = target;
            target = t;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                c.animate().cancel();
                if (c == t) {
                    if (animate) {
                        c.setVisibility(VISIBLE);
                        c.animate().alpha(1f).setDuration(FADE_IN_MS).setInterpolator(EASE).start();
                    } else { c.setAlpha(1f); c.setVisibility(VISIBLE); }
                } else if (animate && c == old) {
                    final View o = c;
                    o.animate().alpha(0f).setDuration(FADE_OUT_MS).setInterpolator(EASE).withEndAction(new Runnable() {
                        @Override public void run() { if (o != target) o.setVisibility(INVISIBLE); }
                    }).start();
                } else { c.setAlpha(0f); c.setVisibility(INVISIBLE); }
            }
            requestLayout();
        }

        @Override protected void onMeasure(int ws, int hs) {
            int tw = 0, th = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                c.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                if (c == target) { tw = c.getMeasuredWidth(); th = c.getMeasuredHeight(); }
            }
            setMeasuredDimension(tw, th);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, h = b - t;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                int cw = c.getMeasuredWidth(), ch = c.getMeasuredHeight();
                int x = center ? (w - cw) / 2 : 0;       // Alignment.Center for the number, CenterStart for the words
                int y = (h - ch) / 2;
                c.layout(x, y, x + cw, y + ch);
            }
        }
    }

    // ------------------------------------------------------------ the loading wave

    /** CountLoadingSquiggle: a short wave in the ink, 22 x 14dp, 2dp round stroke, one run every 900ms. */
    static final class Squiggle extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float d;
        private float phase = 0.25f;
        private ValueAnimator run;
        private boolean wanted = true;

        Squiggle(Context c, int ink) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            p.setColor(ink);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeWidth(2 * d);
        }

        void setRunning(boolean on) {
            wanted = on;
            if (on) start(); else stop();
        }

        private void start() {
            if (run != null || still() || !isAttachedToWindow()) return;
            run = ValueAnimator.ofFloat(0f, 1f);
            run.setDuration(900);
            run.setRepeatCount(ValueAnimator.INFINITE);
            run.setInterpolator(new LinearInterpolator());
            run.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator an) { phase = (Float) an.getAnimatedValue(); invalidate(); }
            });
            run.start();
        }

        private void stop() {
            // the wave keeps running while it fades out, and rests once it is gone
            postDelayed(new Runnable() {
                @Override public void run() { if (!wanted && Squiggle.this.run != null) { Squiggle.this.run.cancel(); Squiggle.this.run = null; } }
            }, FADE_OUT_MS + 60);
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); if (wanted) start(); }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (run != null) { run.cancel(); run = null; }
        }

        @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(Math.round(22 * d), Math.round(14 * d)); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float stroke = 2 * d, amp = 2.5f * d, wave = w / 1.5f, mid = h / 2f;
            path.reset();
            int steps = 24;
            for (int i = 0; i <= steps; i++) {
                float x = stroke / 2f + (w - stroke) * i / steps;
                float y = mid + amp * (float) Math.sin(2 * Math.PI * (x / wave - phase));
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            c.drawPath(path, p);
        }
    }
}
