package com.my.dial;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Shared pieces of the Stats page and the monthly recap: text, glass panes, covers, and the few custom
 * views (bars, the hour ring, the month calendar, the drifting colour backdrop).
 */
public final class StatsUi {
    private StatsUi() { }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    // ------------------------------------------------------------ basics

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static TextView text(Context c, String t, float sp, int color, int weight) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        try {
            v.setTypeface(Fonts.of(c, weight));
        } catch (Throwable ignored) {
            v.setTypeface(weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        return v;
    }

    public static GradientDrawable rounded(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        return g;
    }

    public static float clamp01(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }

    public static float easeOut(float t) {
        t = clamp01(t);
        float u = 1f - t;
        return 1f - u * u * u;
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    /** A see-through film with a hairline rim and a sheen across the top: the cheap cousin of the glass pane. */
    public static Drawable film(Context c, float radiusDp) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(0x14FFFFFF);
        base.setCornerRadius(dp(c, radiusDp));
        base.setStroke(Math.max(1, dp(c, 0.75f)), 0x26FFFFFF);
        GradientDrawable sheen = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x26FFFFFF, 0x08FFFFFF, 0x00FFFFFF});
        sheen.setCornerRadius(dp(c, radiusDp));
        return new LayerDrawable(new Drawable[]{base, sheen});
    }

    /** A real Liquid Glass pane with room for content on top. Content goes in from index 1. */
    public static FrameLayout glass(Activity a, View sceneRoot, float radiusDp) {
        FrameLayout f = new FrameLayout(a);
        LiquidGlassSurface g = new LiquidGlassSurface(a);
        g.setGlass(radiusDp, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    public static View glassButton(Activity a, View sceneRoot, int icon, int sizeDp, View.OnClickListener click) {
        FrameLayout f = glass(a, sceneRoot, sizeDp / 2f);
        ImageView iv = new ImageView(a);
        iv.setImageResource(icon);
        int pad = dp(a, sizeDp * 0.26f);
        iv.setPadding(pad, pad, pad, pad);
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        f.setOnClickListener(click);
        f.setLayoutParams(new FrameLayout.LayoutParams(dp(a, sizeDp), dp(a, sizeDp)));
        return f;
    }

    /** A pill-shaped glass button with a label (and an icon, if [icon] is not 0). */
    public static View glassLabel(Activity a, View sceneRoot, String label, int icon, int heightDp, View.OnClickListener click) {
        FrameLayout f = glass(a, sceneRoot, heightDp / 2f);
        android.widget.LinearLayout row = new android.widget.LinearLayout(a);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(a, 18), 0, dp(a, 18), 0);
        if (icon != 0) {
            ImageView iv = new ImageView(a);
            iv.setImageResource(icon);
            row.addView(iv, new android.widget.LinearLayout.LayoutParams(dp(a, 18), dp(a, 18)));
        }
        TextView t = text(a, label, 15, 0xFFFFFFFF, 600);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = icon != 0 ? dp(a, 8) : 0;
        row.addView(t, lp);
        f.addView(row, new FrameLayout.LayoutParams(-2, -1, Gravity.CENTER));
        f.setOnClickListener(click);
        f.setLayoutParams(new FrameLayout.LayoutParams(-2, dp(a, heightDp)));
        return f;
    }

    public static void round(View v, final float radiusPx) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        v.setClipToOutline(true);
    }

    public static void circle(View v) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        v.setClipToOutline(true);
    }

    // ------------------------------------------------------------ animation

    /** Slides [v] up into place with a fade, after [delay]. */
    public static void rise(View v, long delay) {
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 22));
        v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(520)
                .setInterpolator(new DecelerateInterpolator(1.8f)).start();
    }

    public static void pop(View v, long delay) {
        v.setAlpha(0f);
        v.setScaleX(0.86f);
        v.setScaleY(0.86f);
        v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(delay).setDuration(620)
                .setInterpolator(new SpringInterpolator(0.62f, 380f, 620)).start();
    }

    /** Counts [tv] up from 0 to [to]. */
    public static ValueAnimator countUp(final TextView tv, final long to, long durMs, long delay,
                                        final String prefix, final String suffix) {
        tv.setText(prefix + "0" + suffix);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(durMs);
        a.setStartDelay(delay);
        a.setInterpolator(new DecelerateInterpolator(2.2f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) {
                float f = (Float) v.getAnimatedValue();
                tv.setText(prefix + StatsEngine.number(Math.round(to * f)) + suffix);
            }
        });
        a.start();
        return a;
    }

    // ------------------------------------------------------------ covers

    /** What ArtLoader needs to find the picture of a logged song. */
    public static Song artSong(StatsEngine.Play p) {
        Song s = new Song();
        s.id = p.id;
        s.title = p.title;
        s.artist = p.artist;
        s.album = p.album;
        s.albumId = p.albumId;
        s.duration = p.dur;
        s.remote = p.remote;
        s.videoId = p.videoId;
        s.webUrl = p.web;
        s.thumbUrl = p.thumb;
        if (!p.remote && p.uri != null && p.uri.length() > 0) s.uri = android.net.Uri.parse(p.uri);
        return s;
    }

    /** Two colours for a song that has no picture, the same two every time. */
    public static int[] fallbackColors(String seed) {
        int h = seed == null ? 0 : seed.hashCode();
        float hue = (h & 0x7FFFFFFF) % 360;
        return new int[]{Color.HSVToColor(new float[]{hue, 0.55f, 0.78f}),
                Color.HSVToColor(new float[]{(hue + 38f) % 360f, 0.7f, 0.42f})};
    }

    public interface ArtCb { void onColor(int dominant, Bitmap art); }

    /** Fills [iv] with the song's picture. A gradient with a note shows until it arrives (or when there is none). */
    public static void cover(final Context c, final ImageView iv, final StatsEngine.Play p, int px, final ArtCb cb) {
        final String tag = "cv" + p.id + ":" + px;
        iv.setTag(tag);
        int[] col = fallbackColors(p.title + p.artist);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, col);
        iv.setBackground(g);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setImageResource(R.drawable.ic_music_note);
        iv.setImageAlpha(120);
        int pad = Math.max(1, px / 4);
        iv.setPadding(pad, pad, pad, pad);
        if (cb != null) cb.onColor(col[0], null);
        Song s = artSong(p);
        if (!s.remote && s.uri == null) return;
        if (s.remote && (s.thumbUrl == null || s.thumbUrl.length() == 0)) return;
        ArtLoader.load(c, s, px, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null || !tag.equals(iv.getTag())) return;
                iv.setBackground(null);
                iv.setPadding(0, 0, 0, 0);
                iv.setImageAlpha(255);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setImageBitmap(b);
                if (cb != null) cb.onColor(ColorUtil.dominant(b), b);
            }
        });
    }

    // ------------------------------------------------------------ bars

    /** Bars with labels underneath; touch a bar and a bubble tells what it is. */
    public static class BarsView extends View {
        private long[] vals = new long[0];
        private String[] labels = new String[0], tips = new String[0];
        private int labelEvery = 1, hi = -1, sel = -1;
        private int accent = 0xFF0A84FF;
        private float prog = 1f;
        private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubble = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bubbleRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;
        private ValueAnimator anim;
        private final int slop;
        private float downX;
        private boolean dragging;

        public BarsView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTextSize(10.5f * d);
            txt.setTypeface(Fonts.of(c, 500));
            bubbleRim.setStyle(Paint.Style.STROKE);
            bubbleRim.setStrokeWidth(0.75f * d);
            bubbleRim.setColor(0x33FFFFFF);
            bubble.setColor(0xF0242428);
        }

        public void setData(long[] v, String[] lab, String[] tip, int every, int highlight, int accentColor) {
            vals = v;
            labels = lab;
            tips = tip;
            labelEvery = Math.max(1, every);
            hi = highlight;
            accent = accentColor;
            sel = -1;
            invalidate();
        }

        public void setAccent(int c) { accent = c; invalidate(); }

        public void animateIn(long delay) {
            if (anim != null) anim.cancel();
            prog = 0f;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1100);
            anim.setStartDelay(delay);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    prog = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            int n = vals.length;
            if (n == 0) return;
            float w = getWidth(), h = getHeight();
            float top = 30f * d, bottom = h - 20f * d;
            float chartH = bottom - top;
            long max = 1;
            for (int i = 0; i < n; i++) if (vals[i] > max) max = vals[i];
            float slot = w / n;
            float bw = Math.min(slot * 0.66f, 22f * d);
            for (int i = 0; i < n; i++) {
                float cx = slot * (i + 0.5f);
                float stag = clamp01(prog * 1.6f - (i / (float) n) * 0.6f);
                float frac = easeOut(stag) * (vals[i] / (float) max);
                float bh = Math.max(frac * chartH, vals[i] > 0 ? 3f * d : 2f * d);
                r.set(cx - bw / 2f, bottom - bh, cx + bw / 2f, bottom);
                boolean on = i == sel || (sel < 0 && i == hi);
                if (vals[i] <= 0) {
                    bar.setShader(null);
                    bar.setColor(0x1AFFFFFF);
                } else if (on) {
                    bar.setShader(new LinearGradient(0, r.top, 0, r.bottom, accent, withAlpha(accent, 0x99), Shader.TileMode.CLAMP));
                } else {
                    bar.setShader(null);
                    bar.setColor(0x38FFFFFF);
                }
                float rad = Math.min(bw / 2f, 7f * d);
                cv.drawRoundRect(r, rad, rad, bar);
                if (i % labelEvery == 0 && i < labels.length) {
                    txt.setColor(on ? 0xFFFFFFFF : 0x80FFFFFF);
                    cv.drawText(labels[i], cx, h - 4f * d, txt);
                }
            }
            bar.setShader(null);
            if (sel >= 0 && sel < n) drawBubble(cv, slot * (sel + 0.5f), w);
        }

        private void drawBubble(Canvas cv, float cx, float w) {
            String a = sel < tips.length ? tips[sel] : "";
            String b = StatsEngine.duration(vals[sel]);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setTextSize(11.5f * d);
            p.setTypeface(Fonts.of(getContext(), 500));
            float tw = p.measureText(a), vw = p.measureText(b);
            float bwid = tw + vw + 28f * d;
            float left = Math.max(2f * d, Math.min(w - bwid - 2f * d, cx - bwid / 2f));
            r.set(left, 2f * d, left + bwid, 26f * d);
            cv.drawRoundRect(r, 12f * d, 12f * d, bubble);
            cv.drawRoundRect(r, 12f * d, 12f * d, bubbleRim);
            p.setColor(0xB3FFFFFF);
            cv.drawText(a, left + 10f * d, 18f * d, p);
            p.setColor(0xFFFFFFFF);
            p.setFakeBoldText(true);
            cv.drawText(b, left + 18f * d + tw, 18f * d, p);
        }

        private int indexAt(float x) {
            int n = vals.length;
            if (n == 0) return -1;
            int i = (int) (x / (getWidth() / (float) n));
            return Math.max(0, Math.min(n - 1, i));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    dragging = false;
                    sel = indexAt(e.getX());
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging && Math.abs(e.getX() - downX) > slop) {
                        dragging = true;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging) {
                        int i = indexAt(e.getX());
                        if (i != sel) {
                            sel = i;
                            Haptics.play(this, Haptics.Haptic.TICK);
                            invalidate();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    final int keep = sel;
                    UI.postDelayed(new Runnable() {
                        @Override public void run() { if (sel == keep) { sel = -1; invalidate(); } }
                    }, 1600);
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }
    }

    // ------------------------------------------------------------ the day as a ring

    /** 24 ticks round a circle, midnight at the top; the hour you listen most is white and longest. */
    public static class RadialHoursView extends View {
        private double[] v = new double[24];
        private int peak = -1;
        private float prog = 1f;
        private int accent = Color.WHITE;
        private int ink = 0xFFFFFFFF;
        private boolean labels = true;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private ValueAnimator anim;

        public RadialHoursView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStyle(Paint.Style.STROKE);
            t.setTextAlign(Paint.Align.CENTER);
            t.setTextSize(11f * d);
            t.setTypeface(Fonts.of(c, 600));
            t.setColor(0x88FFFFFF);
        }

        public void setData(long[] hours, int peakHour, int accentColor) {
            v = new double[24];
            for (int i = 0; i < 24; i++) v[i] = hours[i];
            peak = peakHour;
            accent = accentColor;
            invalidate();
        }

        public void setInk(int c, boolean showLabels) { ink = c; labels = showLabels; t.setColor(withAlpha(c, 0x88)); invalidate(); }

        public void animateIn(long delay) {
            if (anim != null) anim.cancel();
            prog = 0f;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1500);
            anim.setStartDelay(delay);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    prog = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f;
            float outer = Math.min(w, h) / 2f - 14f * d;
            float inner = outer * 0.5f;
            double max = 1;
            for (int i = 0; i < 24; i++) if (v[i] > max) max = v[i];
            p.setStrokeWidth(Math.max(3f * d, (float) (2 * Math.PI * inner / 24 * 0.46)));
            for (int i = 0; i < 24; i++) {
                double ang = -Math.PI / 2 + i * (Math.PI * 2 / 24);
                float stag = clamp01(prog * 1.7f - (i / 24f) * 0.7f);
                float len = (float) ((outer - inner) * (0.1 + 0.9 * (v[i] / max))) * easeOut(stag);
                float x0 = cx + (float) Math.cos(ang) * inner, y0 = cy + (float) Math.sin(ang) * inner;
                float x1 = cx + (float) Math.cos(ang) * (inner + len), y1 = cy + (float) Math.sin(ang) * (inner + len);
                p.setColor(i == peak ? ink : (v[i] <= 0 ? withAlpha(ink, 0x1A) : withAlpha(ink, 0x59)));
                cv.drawLine(x0, y0, x1, y1, p);
            }
            if (!labels) return;
            String[] lab = {"12a", "6a", "12p", "6p"};
            for (int k = 0; k < 4; k++) {
                double ang = -Math.PI / 2 + k * (Math.PI / 2);
                float rr = inner - 14f * d;
                cv.drawText(lab[k], cx + (float) Math.cos(ang) * rr, cy + (float) Math.sin(ang) * rr + 4f * d, t);
            }
        }
    }

    // ------------------------------------------------------------ the month

    /** A month as a grid of days, each lit by how long you listened that day. */
    public static class HeatMonthView extends View {
        private long[] days = new long[0];
        private int firstDow;
        private int best = -1;
        private int accent = Color.WHITE;
        private float prog = 1f;
        private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float d;
        private ValueAnimator anim;
        private int emptyColor = 0x14FFFFFF, numOn = 0xFF000000, numOff = 0x99FFFFFF;

        public void setStyle(int empty, int textOn, int textOff, int headColor, int ringColor) {
            emptyColor = empty; numOn = textOn; numOff = textOff;
            head.setColor(headColor); ring.setColor(ringColor);
            invalidate();
        }

        public HeatMonthView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            num.setTextAlign(Paint.Align.CENTER);
            num.setTextSize(11f * d);
            num.setTypeface(Fonts.of(c, 600));
            head.setTextAlign(Paint.Align.CENTER);
            head.setTextSize(10.5f * d);
            head.setTypeface(Fonts.of(c, 600));
            head.setColor(0x80FFFFFF);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(2f * d);
            ring.setColor(0xFFFFFFFF);
        }

        public void setData(long[] dayMs, int firstWeekday, int bestDayIndex, int accentColor) {
            days = dayMs;
            firstDow = firstWeekday;
            best = bestDayIndex;
            accent = accentColor;
            requestLayout();
            invalidate();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int rows = (days.length + firstDow + 6) / 7;
            float slot = w / 7f;
            setMeasuredDimension(w, Math.round(18f * d + Math.max(1, rows) * slot));
        }

        public void animateIn(long delay) {
            if (anim != null) anim.cancel();
            prog = 0f;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1300);
            anim.setStartDelay(delay);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    prog = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth();
            float slot = w / 7f;
            String[] hd = {"M", "T", "W", "T", "F", "S", "S"};
            for (int i = 0; i < 7; i++) cv.drawText(hd[i], slot * (i + 0.5f), 11f * d, head);
            long max = 1;
            for (int i = 0; i < days.length; i++) if (days[i] > max) max = days[i];
            float gap = 4f * d;
            for (int i = 0; i < days.length; i++) {
                int pos = i + firstDow;
                int col = pos % 7, row = pos / 7;
                float x = col * slot, y = 18f * d + row * slot;
                float stag = clamp01(prog * 2.2f - (i / (float) days.length) * 1.2f);
                float s = easeOut(stag);
                float inset = gap / 2f + (1f - s) * slot * 0.3f;
                r.set(x + inset, y + inset, x + slot - inset, y + slot - inset);
                float f = days[i] <= 0 ? 0f : 0.22f + 0.78f * (days[i] / (float) max);
                int fill = days[i] <= 0 ? emptyColor : withAlpha(accent, Math.round(255 * f));
                cell.setColor(withAlpha(fill, Math.round(Color.alpha(fill) * s)));
                float rad = slot * 0.26f;
                cv.drawRoundRect(r, rad, rad, cell);
                if (i == best && s > 0.9f) cv.drawRoundRect(r, rad, rad, ring);
                num.setColor(days[i] > 0 && f > 0.55f ? numOn : numOff);
                num.setAlpha(Math.round(Color.alpha(num.getColor()) * s));
                cv.drawText(String.valueOf(i + 1), r.centerX(), r.centerY() + 4f * d, num);
            }
        }
        }

    // ------------------------------------------------------------ flat colour helpers

    /** Dark ink on a light colour, white on a dark one. */
    public static int ink(int bg) {
        double l = (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) / 255.0;
        return l > 0.6 ? 0xFF111111 : 0xFFFFFFFF;
    }

    /** A loud, flat version of a picture's colour: same hue, strong and bright. */
    public static int vivid(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(hsv[1], 0.55f);
        hsv[2] = Math.max(hsv[2], 0.92f);
        return Color.HSVToColor(hsv);
    }

    // ------------------------------------------------------------ flat patterns

    /** Bold flat shapes that move a little: a target of rings, zebra stripes, or a turning sunburst. */
    public static class PatternView extends View {
        public static final int RINGS = 0, STRIPES = 1, BURST = 2;
        private int mode = RINGS, c1 = 0xFF000000, c2 = 0x00000000;
        private float fx = 0.5f, fy = 0.5f, radiusFrac = 0.6f, prog = 1f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final long t0 = System.nanoTime();
        private final boolean moving;
        private final float d;
        private ValueAnimator anim;

        public PatternView(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            moving = !AppSettings.reduceMotion(c);
        }

        public void setStyle(int m, int color1, int color2, float cxFrac, float cyFrac, float radius) {
            mode = m; c1 = color1; c2 = color2; fx = cxFrac; fy = cyFrac; radiusFrac = radius;
            invalidate();
        }

        public void animateIn(long delay) {
            if (anim != null) anim.cancel();
            prog = 0f;
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1000);
            anim.setStartDelay(delay);
            anim.setInterpolator(new SpringInterpolator(0.85f, 240f, 1000));
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    prog = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            float cx = w * fx, cy = h * fy;
            double t = moving ? (System.nanoTime() - t0) / 1e9 : 0.0;
            p.setStyle(Paint.Style.FILL);
            if (mode == RINGS) {
                float big = Math.max(w, h) * radiusFrac * Math.max(0f, prog);
                int n = 8;
                for (int i = 0; i < n; i++) {
                    float r = big * (1f - i / (float) n);
                    r += (float) Math.sin(t * 1.5 - i * 0.7) * big * 0.012f;
                    p.setColor(i % 2 == 0 ? c1 : c2);
                    cv.drawCircle(cx, cy, Math.max(0f, r), p);
                }
            } else if (mode == STRIPES) {
                cv.save();
                cv.clipRect(0, 0, w, h);
                cv.rotate(-28f, cx, cy);
                float bw = w / 6f;
                float off = (float) ((t * 34f * d) % (2 * bw));
                float len = (w + h) * 1.6f;
                p.setColor(c1);
                for (int i = -8; i < 14; i++) {
                    float x = i * 2 * bw + off;
                    float grow = clamp01(prog * 1.5f - (i + 8) / 22f * 0.5f);
                    cv.drawRect(x, cy - len / 2f * grow, x + bw, cy + len / 2f * grow, p);
                }
                cv.restore();
            } else {
                cv.save();
                cv.translate(cx, cy);
                cv.rotate((float) (t * 7.0));
                float R = Math.max(w, h) * radiusFrac * Math.max(0f, prog);
                int n = 22;
                float step = 360f / n;
                p.setColor(c1);
                for (int i = 0; i < n; i++) {
                    double a0 = Math.toRadians(i * step), a1 = Math.toRadians(i * step + step / 2f);
                    path.reset();
                    path.moveTo(0, 0);
                    path.lineTo((float) Math.cos(a0) * R, (float) Math.sin(a0) * R);
                    path.lineTo((float) Math.cos(a1) * R, (float) Math.sin(a1) * R);
                    path.close();
                    cv.drawPath(path, p);
                }
                cv.restore();
            }
            if (moving && isShown()) postInvalidateOnAnimation();
        }
    }

    /** A scatter of small flat four-point stars that swell and shrink. */
    public static class StarsView extends View {
        private final float[] x, y, s, ph;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final long t0 = System.nanoTime();
        private final boolean moving;
        private final float d;
        private float prog = 0f;
        private ValueAnimator anim;

        public StarsView(Context c, int n, long seed, int color) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            moving = !AppSettings.reduceMotion(c);
            java.util.Random r = new java.util.Random(seed);
            x = new float[n]; y = new float[n]; s = new float[n]; ph = new float[n];
            for (int i = 0; i < n; i++) {
                x[i] = r.nextFloat();
                y[i] = r.nextFloat();
                s[i] = 4f + r.nextFloat() * 9f;
                ph[i] = r.nextFloat() * 6.28f;
            }
            p.setColor(color);
        }

        public void animateIn(long delay) {
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(900);
            anim.setStartDelay(delay);
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    prog = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas cv) {
            double t = moving ? (System.nanoTime() - t0) / 1e9 : 0.0;
            for (int i = 0; i < x.length; i++) {
                float k = 0.55f + 0.45f * (float) Math.sin(t * 1.7 + ph[i]);
                float r = s[i] * d * k * prog;
                float cx = x[i] * getWidth(), cy = y[i] * getHeight();
                path.reset();
                path.moveTo(cx, cy - r);
                path.quadTo(cx, cy, cx + r, cy);
                path.quadTo(cx, cy, cx, cy + r);
                path.quadTo(cx, cy, cx - r, cy);
                path.quadTo(cx, cy, cx, cy - r);
                path.close();
                cv.drawPath(path, p);
            }
            if (moving && isShown()) postInvalidateOnAnimation();
        }
    }
}
