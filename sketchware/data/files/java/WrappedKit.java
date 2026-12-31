package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The pieces of the "Wrapped" look of the monthly recap: a dark, slowly moving colour field, big chrome sparkles,
 * the glossy collectible cards (with their vertical side tab), a stack of cards that flip, and a paper receipt.
 * Everything is drawn in code, no images.
 */
public final class WrappedKit {
    private WrappedKit() { }

    // ------------------------------------------------------------ palettes

    public static final class Palette {
        public final String name;
        public final int bgTop, bgBottom;     // the dark field behind everything
        public final int[] blobs;             // three glows that drift through it
        public final int[] card;              // four stops of the card, light to deep
        public final int[] tab;               // three stops of the side tab
        public final int accent;              // the colour of titles on the dark field
        public final int glint;               // the colour of the sparkles' glow

        Palette(String name, int bgTop, int bgBottom, int[] blobs, int[] card, int[] tab, int accent, int glint) {
            this.name = name;
            this.bgTop = bgTop;
            this.bgBottom = bgBottom;
            this.blobs = blobs;
            this.card = card;
            this.tab = tab;
            this.accent = accent;
            this.glint = glint;
        }
    }

    public static final Palette[] PALETTES = {
            new Palette("Aurora", 0xFF0F0C24, 0xFF1B1242,
                    new int[]{0xFF5B3FD0, 0xFF2F6BFF, 0xFFB46BFF},
                    new int[]{0xFFF6D98B, 0xFFB9A6F2, 0xFF7457E6, 0xFF4B33BF},
                    new int[]{0xFF9C8CF5, 0xFFD9D2FF, 0xFFF3E3A6}, 0xFFC9BBFF, 0xFF8FB4FF),
            new Palette("Sunset", 0xFF1D0A16, 0xFF3A1128,
                    new int[]{0xFFFF5E7E, 0xFFFF9A3C, 0xFF9B3DFF},
                    new int[]{0xFFFFE08A, 0xFFFFA97A, 0xFFF0558B, 0xFF8E2DB5},
                    new int[]{0xFFFF8FA3, 0xFFFFD1B8, 0xFFFFEFA8}, 0xFFFFB48A, 0xFFFFB37A),
            new Palette("Ocean", 0xFF061520, 0xFF0A2C40,
                    new int[]{0xFF1E9BFF, 0xFF18D5C8, 0xFF5B6BFF},
                    new int[]{0xFFB9F3E8, 0xFF7CCBFF, 0xFF3F7BFF, 0xFF2A3FB0},
                    new int[]{0xFF6FD3FF, 0xFFC9F1FF, 0xFFE6FFF3}, 0xFF8FE3FF, 0xFF7FE8FF),
            new Palette("Forest", 0xFF07170F, 0xFF0F2C1D,
                    new int[]{0xFF2FD07A, 0xFFC5F548, 0xFF1B9E8C},
                    new int[]{0xFFF2F5A0, 0xFFA8EBA0, 0xFF3FBF7F, 0xFF1F7A5A},
                    new int[]{0xFF7CE0A0, 0xFFD5F7C0, 0xFFF4FFB0}, 0xFFB7F26A, 0xFFD2FF7A)
    };

    public static Palette palette(int i) {
        return PALETTES[Math.max(0, Math.min(PALETTES.length - 1, i))];
    }

    private static float clamp01(float v) { return v < 0f ? 0f : v > 1f ? 1f : v; }

    private static boolean still(Context c) { return AppSettings.reduceMotion(c); }

    // ------------------------------------------------------------ the dark, moving field

    /** A deep colour with three soft glows drifting through it. */
    public static class Aurora extends View {
        private Palette pal = PALETTES[0];
        private final Paint base = new Paint();
        private final Paint blob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final long t0 = System.nanoTime();
        private final boolean moving;
        private Shader[] glow = new Shader[3];
        private int lw, lh;
        private ValueAnimator fade;
        private float mix = 1f;

        public Aurora(Context c) {
            super(c);
            moving = !still(c);
        }

        public void setPalette(Palette p) {
            pal = p;
            lw = 0;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            lw = 0;
        }

        private void build() {
            int w = getWidth(), h = getHeight();
            lw = w;
            lh = h;
            base.setShader(new LinearGradient(0, 0, 0, h, new int[]{pal.bgTop, pal.bgBottom}, null, Shader.TileMode.CLAMP));
            float rad = Math.max(w, h) * 0.62f;
            for (int i = 0; i < 3; i++) {
                int c = pal.blobs[i];
                glow[i] = new RadialGradient(0f, 0f, rad, new int[]{StatsUi.withAlpha(c, 0x70), StatsUi.withAlpha(c, 0x00)}, null, Shader.TileMode.CLAMP);
            }
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            if (lw != w || lh != h || glow[0] == null) build();
            cv.drawRect(0, 0, w, h, base);
            double t = moving ? (System.nanoTime() - t0) / 1e9 : 0.0;
            for (int i = 0; i < 3; i++) {
                float cx = (float) (w * (0.5 + 0.42 * Math.sin(t * (0.21 + i * 0.07) + i * 2.1)));
                float cy = (float) (h * (0.5 + 0.40 * Math.cos(t * (0.17 + i * 0.05) + i * 1.3)));
                m.setTranslate(cx, cy);
                glow[i].setLocalMatrix(m);
                blob.setShader(glow[i]);
                cv.drawRect(0, 0, w, h, blob);
            }
            if (moving && isShown()) postInvalidateOnAnimation();
        }
    }

    // ------------------------------------------------------------ chrome sparkles

    /** Four-point stars that swell, shrink and drift a little. Big ones have a coloured glow. */
    public static class Sparkles extends View {
        private final float[] x, y, s, ph, sp;
        private final Paint star = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final long t0 = System.nanoTime();
        private final boolean moving;
        private final float d;
        private float prog;
        private ValueAnimator anim;

        public Sparkles(Context c, int n, long seed, int tint) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            moving = !still(c);
            java.util.Random r = new java.util.Random(seed);
            x = new float[n];
            y = new float[n];
            s = new float[n];
            ph = new float[n];
            sp = new float[n];
            for (int i = 0; i < n; i++) {
                x[i] = 0.04f + r.nextFloat() * 0.92f;
                y[i] = 0.04f + r.nextFloat() * 0.92f;
                s[i] = i % 4 == 0 ? 20f + r.nextFloat() * 14f : 6f + r.nextFloat() * 10f;
                ph[i] = r.nextFloat() * 6.28f;
                sp[i] = 0.9f + r.nextFloat() * 1.3f;
            }
            star.setColor(0xFFFFFFFF);
            glow.setColor(StatsUi.withAlpha(tint, 0x55));
            if (!moving) prog = 1f;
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

        private void drawStar(Canvas cv, float cx, float cy, float r, Paint p) {
            path.reset();
            path.moveTo(cx, cy - r);
            path.quadTo(cx, cy, cx + r, cy);
            path.quadTo(cx, cy, cx, cy + r);
            path.quadTo(cx, cy, cx - r, cy);
            path.quadTo(cx, cy, cx, cy - r);
            path.close();
            cv.drawPath(path, p);
        }

        @Override protected void onDraw(Canvas cv) {
            double t = moving ? (System.nanoTime() - t0) / 1e9 : 0.0;
            for (int i = 0; i < x.length; i++) {
                float k = 0.6f + 0.4f * (float) Math.sin(t * sp[i] + ph[i]);
                float r = s[i] * d * k * prog;
                float cx = x[i] * getWidth() + (float) Math.sin(t * 0.3 + ph[i]) * 5f * d;
                float cy = y[i] * getHeight() + (float) Math.cos(t * 0.25 + ph[i]) * 5f * d;
                if (s[i] > 15f) drawStar(cv, cx, cy, r * 1.55f, glow);
                drawStar(cv, cx, cy, r, star);
            }
            if (moving && isShown()) postInvalidateOnAnimation();
        }
    }

    // ------------------------------------------------------------ text shimmer

    /** A band of light running through the letters of [tv]. Stops itself when the view goes away. */
    public static ValueAnimator shimmer(final TextView tv, int c1, int c2, int c3) {
        final float w = Math.max(40f, tv.getPaint().measureText(tv.getText().toString()));
        final LinearGradient g = new LinearGradient(0, 0, w, 0, new int[]{c1, c2, c3, c2, c1}, null, Shader.TileMode.MIRROR);
        final Matrix m = new Matrix();
        tv.getPaint().setShader(g);
        if (still(tv.getContext())) return null;
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(3600);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) {
                m.setTranslate((Float) v.getAnimatedValue() * w * 2f, 0f);
                g.setLocalMatrix(m);
                tv.invalidate();
            }
        });
        tv.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { }
            @Override public void onViewDetachedFromWindow(View v) { a.cancel(); }
        });
        a.start();
        return a;
    }

    // ------------------------------------------------------------ the collectible card

    /**
     * A glossy card: a gradient body, a tab down the right edge with turned text, and a band of light that
     * sweeps over it now and then. Put the content (photo, name, numbers) in it as ordinary children, and keep
     * [tabWidthDp] free on the right.
     */
    public static class WrappedCard extends FrameLayout {
        public static final int HOLO = 0, NOIR = 1;
        private final float d;
        private Palette pal = PALETTES[0];
        private int skin = HOLO;
        private String tabBrand = "", tabRank = "", tabNum = "";
        private float tabDp = 34f, radiusDp = 26f;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clip = new Path();
        private final Matrix mat = new Matrix();
        private Shader sheenShader;
        private final long t0 = System.nanoTime();
        private final boolean moving;

        public WrappedCard(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            moving = !still(c);
            setWillNotDraw(false);
            text.setTypeface(Fonts.of(c, 800));
            text.setLetterSpacing(0.04f);
        }

        public void set(Palette p, int skinKind, String brand, String rank, String num) {
            pal = p;
            skin = skinKind;
            tabBrand = brand == null ? "" : brand;
            tabRank = rank == null ? "" : rank;
            tabNum = num == null ? "" : num;
            rebuild();
            invalidate();
        }

        public void setShape(float tabWidthDp, float cornerDp) {
            tabDp = tabWidthDp;
            radiusDp = cornerDp;
            rebuild();
            invalidate();
        }

        public float tabWidthDp() { return tabDp; }

        private Shader bodyShader, glowShader, tabShader, noirShader;
        private int[] stripe;

        private void rebuild() {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            clip.reset();
            float rad = radiusDp * d;
            rect.set(0, 0, w, h);
            clip.addRoundRect(rect, rad, rad, Path.Direction.CW);
            sheenShader = new LinearGradient(0, 0, w * 0.42f, w * 0.42f,
                    new int[]{0x00FFFFFF, 0x38FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
            sheen.setShader(sheenShader);
            if (skin == HOLO) {
                bodyShader = new LinearGradient(0, 0, w * 0.6f, h, pal.card, new float[]{0f, 0.3f, 0.62f, 1f}, Shader.TileMode.CLAMP);
                glowShader = new RadialGradient(w * 0.18f, h * 0.1f, w * 0.75f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
                tabShader = new LinearGradient(0, 0, 0, h, pal.tab, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            } else {
                bodyShader = new LinearGradient(0, 0, 0, h, 0xFF101014, 0xFF040406, Shader.TileMode.CLAMP);
                glowShader = new RadialGradient(w * 0.3f, h * 0.12f, w * 0.7f, StatsUi.withAlpha(pal.card[2], 0x40), 0x00000000, Shader.TileMode.CLAMP);
                tabShader = null;
                stripe = new int[]{pal.card[2], pal.tab[0], pal.tab[2], pal.card[1]};
            }
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            rebuild();
        }

        @Override protected void onDraw(Canvas cv) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (bodyShader == null) rebuild();
            cv.save();
            cv.clipPath(clip);
            fill.setShader(bodyShader);
            cv.drawRect(0, 0, w, h, fill);
            fill.setShader(glowShader);
            cv.drawRect(0, 0, w, h, fill);
            fill.setShader(null);

            // the tab
            float tw = tabDp * d;
            float rad = radiusDp * d;
            if (skin == HOLO) {
                fill.setShader(tabShader);
                cv.drawRoundRect(w - tw, 0, w + rad, h, rad, rad, fill);
                fill.setShader(null);
            } else {
                float seg = h / stripe.length;
                for (int i = 0; i < stripe.length; i++) {
                    fill.setColor(stripe[i]);
                    cv.drawRect(w - tw, i * seg, w, (i + 1) * seg + 1f, fill);
                }
                fill.setShader(bodyShader);
                cv.drawRoundRect(w - tw - rad, -rad, w - tw + rad, h + rad, rad, rad, fill);
                fill.setShader(null);
            }
            if (tw > 20f * d) {
                text.setColor(0xE614102A);
                float cx = w - tw / 2f;
                text.setTextSize(15f * d);
                turned(cv, tabBrand, cx, 20f * d, false);
                text.setTextSize(11f * d);
                turned(cv, tabRank, cx, h * 0.5f, false);
                turned(cv, tabNum, cx, h - 20f * d, true);
            }
            cv.restore();
        }

        /** Text turned a quarter, reading downwards, centred on the tab at [cx]; from [pos] down, or ending at [pos]. */
        private void turned(Canvas cv, String s, float cx, float pos, boolean endAt) {
            if (s == null || s.length() == 0) return;
            float len = text.measureText(s);
            cv.save();
            cv.translate(cx, endAt ? pos - len : pos);
            cv.rotate(90f);
            cv.drawText(s, 0f, text.getTextSize() * 0.36f, text);
            cv.restore();
        }

        @Override protected void dispatchDraw(Canvas cv) {
            super.dispatchDraw(cv);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || sheenShader == null) return;
            double t = moving ? (System.nanoTime() - t0) / 1e9 : 0.0;
            float ph = (float) ((t % 5.5) / 5.5);
            float x = -w * 0.7f + ph * (w * 1.9f);
            mat.setTranslate(x, 0f);
            sheenShader.setLocalMatrix(mat);
            cv.save();
            cv.clipPath(clip);
            cv.drawRect(0, 0, w, h, sheen);
            cv.restore();
            if (moving && isShown()) postInvalidateOnAnimation();
        }
    }

    // ------------------------------------------------------------ a card that turns over

    public static class FlipCard extends FrameLayout {
        private final View front, back;
        private boolean backUp, busy;

        public FlipCard(Context c, View front, View back) {
            super(c);
            this.front = front;
            this.back = back;
            addView(front, new FrameLayout.LayoutParams(-1, -1));
            addView(back, new FrameLayout.LayoutParams(-1, -1));
            back.setVisibility(View.GONE);
            setCameraDistance(c.getResources().getDisplayMetrics().density * 9000f);
        }

        public boolean showingBack() { return backUp; }

        /** Shows the front again at once (a card that came back to the top of the stack). */
        public void faceFront() {
            backUp = false;
            busy = false;
            animate().cancel();
            setRotationY(0f);
            front.setVisibility(View.VISIBLE);
            back.setVisibility(View.GONE);
        }

        public void flip() {
            if (busy) return;
            busy = true;
            final boolean toBack = !backUp;
            animate().rotationY(toBack ? 90f : -90f).setDuration(150).setStartDelay(0)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator()).withEndAction(new Runnable() {
                        @Override public void run() {
                            backUp = toBack;
                            front.setVisibility(toBack ? View.GONE : View.VISIBLE);
                            back.setVisibility(toBack ? View.VISIBLE : View.GONE);
                            setRotationY(toBack ? -90f : 90f);
                            animate().rotationY(0f).setDuration(420)
                                    .setInterpolator(new SpringInterpolator(0.7f, 260f, 420)).withEndAction(new Runnable() {
                                        @Override public void run() { busy = false; }
                                    }).start();
                        }
                    }).start();
        }
    }

    /** Cards piled on top of each other: tap the top one to turn it over, swipe it right for the next. */
    public static class CardStack extends FrameLayout {
        public interface Listener {
            void onShown(int index);       // the card now on top
            void onFinished();             // swiped past the last card
            void onLeaveBack();            // swiped back from the first card
        }

        private final List<FlipCard> cards = new ArrayList<FlipCard>();
        private int top;
        private Listener listener;
        private float downX, downY;
        private long downAt;
        private boolean dragging;
        private final float d;
        private final int slop;

        public CardStack(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            setClickable(true);
            setClipChildren(false);
            setClipToPadding(false);
        }

        public void setListener(Listener l) { listener = l; }

        public int shown() { return top; }

        public void setCards(List<FlipCard> list) {
            removeAllViews();
            cards.clear();
            cards.addAll(list);
            top = 0;
            for (int i = list.size() - 1; i >= 0; i--) addView(list.get(i), new FrameLayout.LayoutParams(-1, -1));
            settle(false);
        }

        /** Every card to where it belongs given which one is on top. */
        private void settle(boolean animate) {
            for (int i = 0; i < cards.size(); i++) {
                FlipCard c = cards.get(i);
                int depth = i - top;
                if (depth < 0) {
                    float tx = getWidth() * 1.25f;
                    if (animate) c.animate().translationX(tx).rotation(16f).alpha(0f).setDuration(260).start();
                    else {
                        c.setTranslationX(tx);
                        c.setRotation(16f);
                        c.setAlpha(0f);
                    }
                    continue;
                }
                float sc = 1f - 0.05f * depth;
                float ty = 15f * d * depth;
                float rot = depth == 0 ? 0f : (depth == 1 ? -2.4f : 2f);
                float al = depth <= 2 ? 1f : 0f;
                if (animate) {
                    c.animate().translationX(0f).translationY(ty).scaleX(sc).scaleY(sc).rotation(rot).alpha(al)
                            .setDuration(420).setInterpolator(new SpringInterpolator(0.72f, 300f, 420)).start();
                } else {
                    c.setTranslationX(0f);
                    c.setTranslationY(ty);
                    c.setScaleX(sc);
                    c.setScaleY(sc);
                    c.setRotation(rot);
                    c.setAlpha(al);
                }
            }
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            settle(false);
        }

        public void next() {
            if (top >= cards.size()) return;
            top++;
            Haptics.play(this, Haptics.Haptic.TICK);
            if (top >= cards.size()) {
                settle(true);
                if (listener != null) {
                    postDelayed(new Runnable() {
                        @Override public void run() { if (listener != null) listener.onFinished(); }
                    }, 220);
                }
                return;
            }
            settle(true);
            if (listener != null) listener.onShown(top);
        }

        public void previous() {
            if (top <= 0) {
                if (top < cards.size()) cards.get(top).animate().translationX(0f).rotation(0f).setDuration(200).start();
                if (listener != null) listener.onLeaveBack();
                return;
            }
            top--;
            Haptics.play(this, Haptics.Haptic.TICK);
            FlipCard c = cards.get(top);
            c.faceFront();
            settle(true);
            if (listener != null) listener.onShown(top);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (top >= cards.size()) return true;
            FlipCard c = cards.get(top);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    downAt = System.currentTimeMillis();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - downX;
                    if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - downY)) {
                        dragging = true;
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    if (dragging) {
                        c.setTranslationX(dx);
                        c.setRotation(dx * 0.03f);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float dx = e.getX() - downX;
                    boolean cancel = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                    if (dragging && !cancel) {
                        if (dx > 70f * d) next();
                        else if (dx < -70f * d) previous();
                        else c.animate().translationX(0f).rotation(0f).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
                    } else if (dragging) {
                        c.animate().translationX(0f).rotation(0f).setDuration(220).start();
                    } else if (!cancel && System.currentTimeMillis() - downAt < 320) {
                        Haptics.play(this, Haptics.Haptic.TAP);
                        c.flip();
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    // ------------------------------------------------------------ the receipt paper

    /** White paper with a torn, zig-zag top and bottom edge. */
    public static class PaperDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final float tooth;

        public PaperDrawable(float toothPx, int color) {
            tooth = toothPx;
            p.setColor(color);
        }

        @Override public void draw(Canvas cv) {
            float w = getBounds().width(), h = getBounds().height();
            path.reset();
            path.moveTo(0, tooth);
            int n = Math.max(2, Math.round(w / (tooth * 1.6f)));
            float step = w / n;
            for (int i = 0; i < n; i++) {
                path.lineTo(step * (i + 0.5f), 0);
                path.lineTo(step * (i + 1), tooth);
            }
            path.lineTo(w, h - tooth);
            for (int i = n - 1; i >= 0; i--) {
                path.lineTo(step * (i + 0.5f), h);
                path.lineTo(step * i, h - tooth);
            }
            path.close();
            cv.save();
            cv.translate(getBounds().left, getBounds().top);
            cv.drawPath(path, p);
            cv.restore();
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A little barcode, the same every time for the same seed. */
    public static class BarcodeView extends View {
        private final Paint p = new Paint();
        private final float[] widths;

        public BarcodeView(Context c, long seed, int color) {
            super(c);
            p.setColor(color);
            java.util.Random r = new java.util.Random(seed);
            widths = new float[46];
            for (int i = 0; i < widths.length; i++) widths[i] = 1f + r.nextInt(3);
        }

        @Override protected void onDraw(Canvas cv) {
            float total = 0f;
            for (int i = 0; i < widths.length; i++) total += widths[i] * 2f;
            float u = getWidth() / total;
            float x = 0f;
            for (int i = 0; i < widths.length; i++) {
                cv.drawRect(x, 0, x + widths[i] * u, getHeight(), p);
                x += widths[i] * u * 2f;
            }
        }
    }

    /** Fades a colour towards another, for tints made from a palette. */
    public static int tint(int a, int b, float t) {
        t = clamp01(t);
        return Color.argb(
                Math.round(Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}
