package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.RectF;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.graphics.drawable.ColorDrawable;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

/**
 * A menu that opens by turning the button it was opened from into it (Dial's MenuMorph).
 *
 * The card is laid out at its full size, glass and all, at a place that covers its anchor, and is shown
 * through a rounded window that starts as exactly the anchor's bounds and springs out to the whole card.
 * The window's corners keep the card's radius, clamped to half the window's height, so a pill's round
 * ends turn into the card's corners as it grows. The card's rows fade in once it has room for them; the
 * anchor fades away under it; closing plays it all back into the anchor.
 */
public class GlassMenu {
    public interface Pick { void onPick(int index); }

    /** Set around a long press: the menu built meanwhile lifts the pressed item, as Dial's held menu does. */
    public static boolean holdNext;

    /** What a custom panel can ask of the card that holds it. */
    public interface PanelHost {
        /** Fold the panel away into its button. */
        void close();
        /** The card's height as it was first laid out, in px. */
        int fullHeight();
        /** Make the card this tall (px), e.g. while a group of rows folds in or out. */
        void setHeight(int px);
    }

    /** Fills the card (a vertical LinearLayout) with its own rows, as the original's settings menus do. */
    public interface PanelContent { void build(Context ctx, LinearLayout box, PanelHost host); }

    /**
     * Opens a panel of the caller's own rows (switches, selectors) from [anchor], on the same glass and the
     * same morph as the list menus: the card grows out of the button, its rows come in one after another.
     */
    /** Pass as the width for a card that spans the page, keeping the anchor's own distance from the edge on both sides. */
    public static final int FULL_WIDTH = -1;

    public static void showPanel(final Context ctx, final View anchor, int widthDp, PanelContent content) {
        final Activity act = activityOf(ctx);
        View sourceRoot = act == null ? null : act.findViewById(R.id.dial_root);
        build(ctx, anchor, new Spec(), null, sourceRoot, content, widthDp);
    }

    /**
     * A short list of choices with a tick on the one in force (IosMenuChoiceRow): a 236dp panel, rows of 48dp,
     * the label at 16sp in white (heavier on the chosen one), the tick at the far end and invisible on the
     * others so the labels never shift. Each row comes in as the growing window reaches it.
     */
    public static void showChoice(Context ctx, View anchor, final String[] items, final int selected, final Pick pick) {
        showPanel(ctx, anchor, 236, new PanelContent() {
            @Override public void build(final Context c, LinearLayout box, final PanelHost host) {
                final float dn = c.getResources().getDisplayMetrics().density;
                box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                box.setPadding(0, Math.round(6 * dn), 0, Math.round(6 * dn));
                for (int i = 0; i < items.length; i++) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(Math.round(20 * dn), 0, Math.round(18 * dn), 0);
                    TextView t = new TextView(c);
                    t.setText(items[i]);
                    t.setTextSize(16);
                    t.setTextColor(Color.WHITE);
                    t.setTypeface(Fonts.of(c, i == selected ? 600 : 400));
                    t.setIncludeFontPadding(false);
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                    ImageView ck = new ImageView(c);
                    ck.setImageResource(R.drawable.ic_check);
                    ck.setVisibility(i == selected ? View.VISIBLE : View.INVISIBLE);
                    row.addView(ck, new LinearLayout.LayoutParams(Math.round(18 * dn), Math.round(18 * dn)));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SELECT); host.close(); pick.onPick(idx); }
                    });
                    box.addView(row, new LinearLayout.LayoutParams(-1, Math.round(48 * dn)));
                }
            }
        });
    }

    /**
     * What a menu shows, in Dial's own layout: the item's picture beside its name on top, then up to three
     * quick tiles (like, share), then the rows, with a hairline wherever a group changes. A pick's index counts
     * the quick tiles first, then the rows.
     */
    public static class Spec {
        public String title, sub;
        /** Non-zero: the player's clearer card, rounder, with an edge of this colour. */
        public int rim;
        public Song art;                 // picture beside the name; null for a plain list
        public boolean round;            // artists are shown in a circle
        public String[] quickLabels = new String[0];
        public int[] quickIcons = new int[0];
        public String[] labels = new String[0];
        public int[] icons = new int[0];
        public String[] descs;           // optional line under a row's label
        public boolean[] gapBefore;      // hairline above this row
        /** A held item: the view is lifted onto a glass plate as it was drawn and the menu hangs off it (Dial's HeldContextMenu). */
        public View held;
        /** A back arrow in front of the title: the menu is a page of another (Dial's Song fixes page). */
        public boolean back;
        public Runnable onBack;
        /** Text at a row's right edge (a choice's current value). */
        public String[] values;
        /** A small heading above a row. */
        public String[] headings;
        /** Rows that do not close the menu: they change in place and their value is read again from [valueOf]. */
        public boolean[] keepOpen;
        public ValueOf valueOf;
    }

    public interface ValueOf { String value(int row); }

    public static void show(final Context ctx, final View anchor, Spec spec, final Pick pick) {
        final Activity act = activityOf(ctx);
        View sourceRoot = act == null ? null : act.findViewById(R.id.dial_root);
        build(ctx, anchor, spec, pick, sourceRoot, null, 0);
    }

    private static final float CARD_RADIUS_DP = 26f;      // IosMenuShape: 26dp, as the original's panel
    private static final float MORPH_FADE = 0.12f;       // menuMorph: the card fades in over the first 12%
    private static final float MORPH_SWELL = 0.6f;
    private static final double OPEN_STIFFNESS = 420.0, OPEN_DAMPING = 2.0 * 0.78 * Math.sqrt(420.0);   // spring(0.78, 420)
    private static final double CLOSE_STIFFNESS = 700.0, CLOSE_DAMPING = 2.0 * 1.0 * Math.sqrt(700.0);   // spring(1.0, 700)
    // HeldContextMenu: opens on spring(0.72, 420) (the small overshoot is the "pop"), closes on a 230ms FastOutSlowIn tween.
    private static final double HELD_STIFFNESS = 420.0, HELD_DAMPING = 2.0 * 0.72 * Math.sqrt(420.0);
    private static final long HELD_CLOSE_MS = 230L;
    private static final float HELD_BACK_TRAVEL = 0.35f;   // BACK_SWIPE_TRAVEL: how much of the lift a full back swipe undoes
    private static final float MENU_BACK_FOLD = 0.75f;     // a popup menu folds this far toward its button over a full back swipe
    private static final float BACKDROP_BLUR_DP = 14f;     // MENU_BACKDROP_BLUR
    private static final float MENU_READABLE_BLUR_DP = 30f;
    private static final int MENU_READABLE_SCRIM = 0x99000000;   // black 60%

    /** The list menu for a held item: the item itself lifts, the rows hang off it. */
    public static void show(final Context ctx, final View anchor, View held, String[] labels, int[] icons, final Pick pick) {
        Spec spec = new Spec();
        spec.labels = labels;
        spec.icons = icons;
        spec.held = held;
        show(ctx, anchor, spec, pick);
    }

    private static View recedeNext;
    private static long recedeAsked;

    /** The next menu to open pushes this view back (smaller and dimmer) until it closes. */
    static void recedeWith(View v) {
        recedeNext = v;
        recedeAsked = android.os.SystemClock.uptimeMillis();
    }

    private static void recede(View v, boolean back) {
        if (v == null) return;
        float s = back && !BackMotion.reduced() ? 0.92f : 1f;
        v.animate().scaleX(s).scaleY(s).alpha(back ? 0.7f : 1f).setDuration(back ? 340L : 230L)
                .setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)).start();
    }

    private static final float PLATE_RADIUS_DP = 20f, PLATE_PAD_DP = 8f, PLATE_GAP_DP = 10f, PLATE_LIFT = 0.04f;

    /** What a held item looks like right now, or null when it cannot be drawn. */
    private static Bitmap snapshot(View v) {
        try {
            int w = v.getWidth(), h = v.getHeight();
            if (w < 8 || h < 8) return null;
            v.setPressed(false);
            v.jumpDrawablesToCurrentState();
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            v.draw(new android.graphics.Canvas(b));
            return b;
        } catch (Throwable t) { return null; }
    }

    /** Ends a press animation at rest, so the menu reads the item's real place and returns to it exactly. */
    private static void settle(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setScaleX(1f);
        v.setScaleY(1f);
    }

    private static Activity activityOf(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    public static void show(final Context ctx, final View anchor, final String[] labels, final int[] icons, final Pick pick) {
        final Activity act = activityOf(ctx);
        View sourceRoot = act == null ? null : act.findViewById(R.id.dial_root);
        Spec spec = new Spec();
        spec.labels = labels;
        spec.icons = icons;
        build(ctx, anchor, spec, pick, sourceRoot, null, 0);
    }

    /** The card: full-size content shown through a window that grows from the anchor's bounds. */
    private static final class MorphCard extends FrameLayout {
        private final RectF from = new RectF();
        private final RectF win = new RectF();
        private final float radius, elevation;
        private final GlassShaders.Rim rim = new GlassShaders.Rim();
        private final float density;
        private float progress;
        private float offX, offY;     // how far the button lies outside the card
        private ViewGroup rows;
        private View headerArt, headerText;
        private float slide;
        private boolean lift;
        private float liftPx, liftPy, liftDx, liftDy;

        /** The held item's menu: no growing window; the whole card scales from 0.55 about its corner next to the item. */
        void setLift(float pivotX, float pivotY, float fromDx, float fromDy) {
            lift = true; liftPx = pivotX; liftPy = pivotY; liftDx = fromDx; liftDy = fromDy;
            setPivotX(pivotX); setPivotY(pivotY);
        }

        MorphCard(Context c, float radiusPx, float elevationPx) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            radius = radiusPx;
            elevation = elevationPx;
            setClipToOutline(true);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    window(win);
                    if (win.width() < 1f || win.height() < 1f) { o.setEmpty(); return; }
                    float r = Math.min(radius, Math.min(win.width(), win.height()) / 2f);
                    o.setRoundRect(Math.round(win.left), Math.round(win.top), Math.round(win.right), Math.round(win.bottom), r);
                    o.setAlpha(1f);
                }
            });
        }

        void setSource(float l, float t, float r, float b, int cardW, int cardH) {
            float fw = Math.min(r - l, cardW), fh = Math.min(b - t, cardH);
            float cl = Math.max(0f, Math.min(cardW - fw, l)), ct = Math.max(0f, Math.min(cardH - fh, t));
            offX = l - cl;
            offY = t - ct;
            from.set(cl, ct, cl + fw, ct + fh);
        }

        void window(RectF out) {
            float w = getWidth(), h = getHeight();
            if (lift) { out.set(0f, 0f, w, h); return; }
            float p = Math.max(0f, Math.min(1f, progress));
            float l = Math.max(0f, Math.min(w, from.left)), t = Math.max(0f, Math.min(h, from.top));
            float r = Math.max(0f, Math.min(w, from.right)), b = Math.max(0f, Math.min(h, from.bottom));
            out.set(l + (0f - l) * p, t + (0f - t) * p, r + (w - r) * p, b + (h - b) * p);
        }

        void setProgress(float p) {
            progress = p;
            float clamped = Math.max(0f, Math.min(1f, p));
            if (lift) {
                setAlpha(Math.max(0f, Math.min(1f, (p - 0.1f) / 0.9f)));
                setElevation(elevation * clamped);
                if (BackMotion.reduced()) {   // reduced motion: a fade only, no growing or moving
                    setAlpha(clamped);
                    setScaleX(1f); setScaleY(1f);
                    setTranslationX(0f); setTranslationY(0f);
                    invalidateOutline();
                    return;
                }
                float sc = 0.55f + 0.45f * p;
                setPivotX(liftPx); setPivotY(liftPy);
                setScaleX(sc); setScaleY(sc);
                setTranslationX(liftDx * (1f - p));
                setTranslationY(liftDy * (1f - p));
                invalidateOutline();
                return;
            }
            setAlpha(Math.min(1f, p / MORPH_FADE));
            setElevation(elevation * clamped);
            float swell = Math.max(0f, p - 1f) * MORPH_SWELL;
            setPivotX((from.left + from.right) / 2f);
            setPivotY((from.top + from.bottom) / 2f);
            setScaleX(1f + swell);
            setScaleY(1f + swell);
            setTranslationX(offX * (1f - clamped));
            setTranslationY(offY * (1f - clamped));
            if (headerArt != null) {
                // The picture comes off the page first: it grows from half size and overshoots a little with the
                // card's spring, then the name slides in beside it.
                float q = (p - 0.08f) / 0.80f;
                float sc = 0.5f + 0.5f * Math.max(0f, q);
                headerArt.setScaleX(sc);
                headerArt.setScaleY(sc);
                headerArt.setAlpha(Math.max(0f, Math.min(1f, (p - 0.06f) / 0.26f)));
                if (headerText != null) {
                    float t = Math.max(0f, Math.min(1f, (p - 0.22f) / 0.38f));
                    headerText.setAlpha(t);
                    headerText.setTranslationX(slide * (1f - t));
                }
            }
            if (rows != null) {
                int n = 0;
                for (int i = 0; i < rows.getChildCount(); i++) {
                    View ch = rows.getChildAt(i);
                    if (ch.getTag() != null && "header".equals(ch.getTag())) continue;
                    // menuMorphContent: in once the window has room (35%), fully in 10% short of the end.
                    n++;
                    float a = Math.max(0f, Math.min(1f, (p - 0.35f) / 0.55f));
                    // A row shows only once the growing window holds all of it, so no row is ever seen half cut off.
                    if (rows.getParent() == this) {
                        window(win);
                        a *= Math.max(0f, Math.min(1f, (win.bottom - ch.getBottom()) / (10f * density) + 1f));
                    }
                    ch.setAlpha(a);
                }
            }
            invalidateOutline();
            invalidate();
        }

        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            super.dispatchDraw(canvas);
            // The anchor's rim along the growing window, until the card's own takes over.
            if (progress < 1f && !lift) {
                window(win);
                float r = Math.min(radius, Math.min(win.width(), win.height()) / 2f);
                float a = 1f - Math.max(0f, Math.min(1f, progress));
                rim.draw(canvas, win.left, win.top, win.right, win.bottom, r, density, .5f, Math.round(128f * a));
            }
        }
    }

    private static final class PanelHostImpl implements PanelHost {
        Driver[] drv;
        MorphCard card;
        int full;
        @Override public void close() { if (drv != null && drv[0] != null) drv[0].close(); }
        @Override public int fullHeight() { return full; }
        int max;
        @Override public void setHeight(int px) {
            if (card == null) return;
            if (max > 0) px = Math.min(px, max);
            ViewGroup.LayoutParams lp = card.getLayoutParams();
            if (lp == null || lp.height == px) return;
            lp.height = Math.max(1, px);
            card.setLayoutParams(lp);
            card.invalidateOutline();
        }
    }

    /** One spring on [0,1], overshooting; drives the card. */
    private static final class Driver implements Choreographer.FrameCallback {
        interface Listener { void onProgress(float p); void onSettled(boolean closed); }
        private double x, v, target;
        private double k = OPEN_STIFFNESS, c = OPEN_DAMPING;
        private long last = -1L;
        private boolean running;
        private final Listener l;
        private boolean held, timed, closing;
        private double timedFrom;
        private long timedStart = -1L;
        private final android.view.animation.PathInterpolator fastOutSlowIn = new android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f);

        Driver(Listener l) { this.l = l; }

        /** A held item's menu: the lift springs open and closes on a short tween, as HeldContextMenu does. */
        void setHeld(boolean h) { held = h; }
        boolean closing() { return closing; }
        double value() { return x; }
        void jumpTo(double to) { x = to; v = 0.0; }
        void refresh() { l.onProgress((float) x); }

        void open() {
            target = 1.0; closing = false; timed = false;
            if (held && BackMotion.reduced()) { timed = true; timedFrom = x; timedStart = -1L; kick(); return; }
            if (held) { k = HELD_STIFFNESS; c = HELD_DAMPING; } else { k = OPEN_STIFFNESS; c = OPEN_DAMPING; }
            kick();
        }
        void close() {
            if (closing) return;
            closing = true; target = 0.0;
            if (held || BackMotion.reduced()) {
                timed = true; timedFrom = x; timedStart = -1L; v = 0.0;
            } else {
                timed = false; k = CLOSE_STIFFNESS; c = CLOSE_DAMPING;     // spring(1.0, 700)
            }
            kick();
        }
        void cancel() { running = false; Choreographer.getInstance().removeFrameCallback(this); }

        private void kick() {
            if (running) return;
            running = true; last = -1L;
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override public void doFrame(long nanos) {
            if (!running) return;
            if (timed) {
                if (timedStart < 0L) timedStart = nanos;
                boolean still = held && BackMotion.reduced();
                float ms = still ? (closing ? 110f : 140f) : held ? HELD_CLOSE_MS : 340f;
                float f = Math.min(1f, (nanos - timedStart) / 1e6f / ms);
                float e = still ? f : held ? BackMotion.ease(f) : fastOutSlowIn.getInterpolation(f);
                x = timedFrom + (target - timedFrom) * e;
                if (f >= 1f) { x = target; running = false; timed = false; l.onProgress((float) x); l.onSettled(closing); return; }
                l.onProgress((float) x);
                Choreographer.getInstance().postFrameCallback(this);
                return;
            }
            double dt = last < 0 ? 0.0 : Math.min(0.05, (nanos - last) / 1e9);
            last = nanos;
            double t = dt;
            while (t > 0) {
                double step = t > 1.0 / 240.0 ? 1.0 / 240.0 : t;
                double a = -k * (x - target) - c * v;
                v += a * step; x += v * step; t -= step;
            }
            boolean settled = Math.abs(x - target) < 0.002 && Math.abs(v) < 0.02;
            if (settled) { x = target; v = 0.0; }
            l.onProgress((float) x);
            if (settled) { running = false; l.onSettled(target == 0.0); }
            else Choreographer.getInstance().postFrameCallback(this);
        }
    }

    private static View rule(Context c, float d) {
        View v = new View(c);
        v.setBackgroundColor(0x1AFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
        lp.setMargins((int) (18 * d), (int) (8 * d), (int) (18 * d), (int) (8 * d));
        v.setLayoutParams(lp);
        return v;
    }

    /**
     * Compose's Text has no font padding; an Android TextView has it by default, and SF Pro's box is tall
     * (about 10dp extra on a 17sp line), so every row grew from Dial's 44dp to ~53dp once the font was
     * applied and the card, sized before that, cut the last rows off. Taken off every text in the menu.
     */
    private static void noFontPadding(View v) {
        if (v instanceof TextView) ((TextView) v).setIncludeFontPadding(false);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) noFontPadding(g.getChildAt(i));
        }
    }

    private static void build(final Context ctx, final View anchor, final Spec spec, final Pick pickIn, View sourceRoot,
                              final PanelContent panel, int panelWidthDp) {
        // Whatever a pick opens grows out of the item the menu came from (the menu's own window never sees the tap).
        final Pick pick = pickIn == null ? null : new Pick() {
            @Override public void onPick(int index) {
                DetailPage.noteTap(anchor);
                pickIn.onPick(index);
            }
        };
        settle(anchor);
        if (spec.held != null) settle(spec.held);
        final float d = ctx.getResources().getDisplayMetrics().density;
        final int sw = ctx.getResources().getDisplayMetrics().widthPixels;
        // The real screen height: heightPixels stops above the navigation bar, which left the bar's
        // strip outside the blurred backdrop (sharp labels under a half-blurred pill).
        int realH = ctx.getResources().getDisplayMetrics().heightPixels;
        try {
            android.util.DisplayMetrics real = new android.util.DisplayMetrics();
            ((android.view.WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(real);
            realH = Math.max(realH, real.heightPixels);
        } catch (Throwable ignored) { }
        final int sh = realH;

        final FrameLayout root = new FrameLayout(ctx);
        final Driver[] drv = new Driver[1];
        final boolean[] realDismiss = new boolean[1];
        final PopupWindow pw = new PopupWindow(root, sw, sh, true) {
            // Back (or a tap outside) closes the menu the way it opened, rather than cutting it off.
            @Override public void dismiss() {
                if (!realDismiss[0] && drv[0] != null) { drv[0].close(); return; }
                super.dismiss();
            }
        };
        pw.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        pw.setClippingEnabled(false);
        pw.setOutsideTouchable(true);

        final View backdrop;
        if (sourceRoot != null) backdrop = new GlassMenuBackdropView(ctx, sourceRoot);
        else { backdrop = new View(ctx); backdrop.setBackgroundColor(0xCC000000); }
        root.addView(backdrop, new FrameLayout.LayoutParams(-1, -1));
        backdrop.setAlpha(0f);

        final Bitmap heldBmp = panel == null && spec.held != null ? snapshot(spec.held) : null;
        final boolean heldMode = heldBmp != null;

        // Header, quick tiles and rows.
        final LinearLayout box = (LinearLayout) LayoutInflater.from(ctx).inflate(R.drawable.menu_glass, null);
        box.setBackground(null);
        // A full-width card (the account selector) keeps the anchor's distance from the edge on both sides, at most a quarter of the page.
        final boolean full = panel != null && panelWidthDp < 0;
        int pillTop = 0;
        if (full) {
            View pill = anchor;
            while (pill.getParent() instanceof View && !(pill.getParent() instanceof TopBlurBar)) pill = (View) pill.getParent();
            if (!(pill.getParent() instanceof TopBlurBar)) pill = anchor;
            int[] a0 = new int[2];
            pill.getLocationOnScreen(a0);
            pillTop = a0[1];
        }
        final int side = (int) (16 * d), fullW = Math.min(sw - 2 * side, (int) (340 * d));
        box.setMinimumWidth(full ? fullW : (int) ((panel != null ? panelWidthDp : 256) * d));      // IosMenuWidth
        if (panel != null && !full) box.setPadding(0, (int) (8 * d), 0, (int) (8 * d));
        final View[] art = new View[1];
        final View[] titles = new View[1];
        if (panel == null) {
        if (spec.title != null && !heldMode) {
            LinearLayout head = new LinearLayout(ctx);
            head.setTag("header");
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPadding((int) (8 * d), (int) (6 * d), (int) (8 * d), (int) (6 * d));
            final ImageView img = new ImageView(ctx);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            final boolean round = spec.round;
            final float cr = 8 * d;
            GradientDrawable ph = new GradientDrawable();
            ph.setColor(0x22FFFFFF);
            if (round) ph.setShape(GradientDrawable.OVAL); else ph.setCornerRadius(cr);
            img.setBackground(ph);
            img.setClipToOutline(true);
            img.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    if (round) o.setOval(0, 0, v.getWidth(), v.getHeight());
                    else o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), cr);
                }
            });
            if (spec.back) {
                img.setScaleType(ImageView.ScaleType.CENTER);
                img.setBackground(null);
                img.setClipToOutline(false);
                img.setImageResource(R.drawable.ic_chevron_back);
                img.setColorFilter(Color.WHITE);
                img.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Haptics.play(v, Haptics.Haptic.TAP);
                        if (drv[0] != null) drv[0].close();
                        if (spec.onBack != null) spec.onBack.run();
                    }
                });
                head.addView(img, new LinearLayout.LayoutParams((int) (40 * d), (int) (44 * d)));
            } else {
                head.addView(img, new LinearLayout.LayoutParams((int) (52 * d), (int) (52 * d)));
            }
            if (spec.art != null) {
                ArtLoader.load(ctx, spec.art, ArtLoader.S_ROW, new ArtLoader.Callback() {
                    @Override public void onArt(Bitmap b) {
                        if (b != null) img.setImageBitmap(b);
                    }
                });
            }
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(ctx);
            t.setText(spec.title);
            t.setTextColor(Color.WHITE);
            t.setTextSize(16);
            t.setTypeface(Fonts.of(t.getContext(), 500));
            t.setMaxLines(2);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setMaxWidth((int) (168 * d));
            texts.addView(t);
            if (spec.sub != null && spec.sub.length() > 0) {
                TextView st = new TextView(ctx);
                st.setText(spec.sub);
                st.setTextColor(0xB3FFFFFF);
                st.setTextSize(13);
                st.setMaxLines(2);
                st.setEllipsize(TextUtils.TruncateAt.END);
                st.setMaxWidth((int) (168 * d));
                texts.addView(st);
            }
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
            tp.leftMargin = (int) (12 * d);
            head.addView(texts, tp);
            box.addView(head);
            art[0] = img;
            titles[0] = texts;
            box.addView(rule(ctx, d));
        }
        if (spec.quickLabels.length > 0) {
            LinearLayout quick = new LinearLayout(ctx);
            quick.setOrientation(LinearLayout.HORIZONTAL);
            quick.setPadding((int) (10 * d), 0, (int) (10 * d), 0);
            for (int i = 0; i < spec.quickLabels.length; i++) {
                final int index = i;
                LinearLayout tile = new LinearLayout(ctx);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding((int) (4 * d), (int) (8 * d), (int) (4 * d), (int) (8 * d));
                final ImageView ic = new ImageView(ctx);
                ic.setImageResource(spec.quickIcons[i]);
                tile.addView(ic, new LinearLayout.LayoutParams((int) (23 * d), (int) (23 * d)));
                TextView lb = new TextView(ctx);
                lb.setText(spec.quickLabels[i]);
                lb.setTextColor(Color.WHITE);
                lb.setTextSize(12);
                lb.setTypeface(Fonts.of(lb.getContext(), 500));
                lb.setSingleLine(true);
                lb.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(-2, -2);
                lbp.topMargin = (int) (6 * d);
                tile.addView(lb, lbp);
                tile.setOnTouchListener(new View.OnTouchListener() {
                    @Override public boolean onTouch(View v, MotionEvent e) {
                        int a = e.getActionMasked();
                        if (a == MotionEvent.ACTION_DOWN) {
                            GradientDrawable g = new GradientDrawable();
                            g.setCornerRadius(16 * d);
                            g.setColor(0x1AFFFFFF);
                            v.setBackground(g);
                        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                            v.setBackground(null);
                        }
                        return false;
                    }
                });
                tile.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Haptics.play(v, Haptics.Haptic.SELECT);
                        // The glyph pops, then the menu folds away.
                        ic.animate().scaleX(1.35f).scaleY(1.35f).setDuration(110).withEndAction(new Runnable() {
                            @Override public void run() { ic.animate().scaleX(1f).scaleY(1f).setDuration(120).start(); }
                        }).start();
                        if (drv[0] != null) drv[0].close();
                        pick.onPick(index);
                    }
                });
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, (int) (66 * d), 1f);
                tp.leftMargin = (int) (2 * d); tp.rightMargin = (int) (2 * d);
                quick.addView(tile, tp);
            }
            box.addView(quick);
            if (spec.labels.length > 0) box.addView(rule(ctx, d));
        }
        for (int i = 0; i < spec.labels.length; i++) {
            if (i > 0 && spec.gapBefore != null && spec.gapBefore[i]) box.addView(rule(ctx, d));
            if (spec.headings != null && spec.headings[i] != null) {
                TextView hd = new TextView(ctx);
                hd.setText(spec.headings[i]);
                hd.setTextColor(0xB3FFFFFF);
                hd.setTextSize(13);
                hd.setTypeface(Fonts.of(ctx, 500));
                hd.setPadding((int) (20 * d), (int) (12 * d), (int) (20 * d), (int) (4 * d));
                box.addView(hd);
            }
            View row = LayoutInflater.from(ctx).inflate(R.drawable.menu_row, box, false);
            TextView label = (TextView) row.findViewById(R.id.menu_label);
            label.setText(spec.labels[i]);
            label.setTextSize(17);
            label.setLetterSpacing(-0.3f / 17f);
            label.setSingleLine(false);
            label.setMaxLines(Integer.MAX_VALUE);
            row.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent e) {
                    int act = e.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        GradientDrawable g = new GradientDrawable();
                        g.setCornerRadius(14 * d);
                        g.setColor(0x1AFFFFFF);
                        v.setBackground(g);
                    } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                        v.setBackground(null);
                    }
                    return false;
                }
            });
            ((ImageView) row.findViewById(R.id.menu_icon)).setImageResource(spec.icons[i]);
            String desc = spec.descs == null ? null : spec.descs[i];
            if (desc != null && desc.length() > 0) {
                ViewGroup rp = (ViewGroup) label.getParent();
                int at = rp.indexOfChild(label);
                rp.removeView(label);
                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(label);
                TextView dv = new TextView(ctx);
                dv.setText(desc);
                dv.setTextColor(0xB3FFFFFF);
                dv.setTextSize(14);
                dv.setSingleLine(false);
                dv.setMaxLines(Integer.MAX_VALUE);
                dv.setMaxWidth((int) (170 * d));
                col.addView(dv, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.leftMargin = (int) (10 * d);
                label.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
                rp.addView(col, at, cp);
                ViewGroup.LayoutParams rlp = row.getLayoutParams();
                rlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                row.setLayoutParams(rlp);
            }
            final int index = spec.quickLabels.length + i;
            final int rowNo = i;
            final TextView valueView;
            if (spec.values != null && spec.values[i] != null) {
                valueView = new TextView(ctx);
                valueView.setText(spec.values[i]);
                valueView.setTextColor(0xB3FFFFFF);
                valueView.setTextSize(15);
                valueView.setGravity(Gravity.END);
                LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(0, -2, 1f);
                vp.leftMargin = (int) (12 * d);
                ((LinearLayout) row).addView(valueView, vp);
            } else {
                valueView = null;
            }
            final boolean stay = spec.keepOpen != null && spec.keepOpen[i];
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.SELECT);
                    if (stay) {
                        pick.onPick(index);
                        if (valueView != null && spec.valueOf != null) valueView.setText(spec.valueOf.value(rowNo));
                        return;
                    }
                    if (drv[0] != null) drv[0].close();
                    pick.onPick(index);
                }
            });
            box.addView(row);
        }
        }
        final PanelHostImpl host = new PanelHostImpl();
        host.drv = drv;
        if (panel != null) panel.build(ctx, box, host);
        // The font goes on BEFORE the card is measured: measured in the system font and drawn in SF Pro,
        // the rows came out taller than the card and the last ones were clipped / ran into each other.
        noFontPadding(box);
        Fonts.tree(box);
        box.measure(View.MeasureSpec.makeMeasureSpec(full ? fullW : panel != null ? 0 : (int) (256 * d),
                panel != null && !full ? View.MeasureSpec.UNSPECIFIED : View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        final int w = box.getMeasuredWidth(), fullH = box.getMeasuredHeight(), pad = (int) (12 * d);
        // A menu taller than the screen keeps every row: the card stops at the screen and its rows scroll.
        // A held item: the plate is the item plus its margin, scaled down only as far as it needs to clear the screen's edges.
        final int hMargin = (int) (12 * d), hGap = (int) (PLATE_GAP_DP * d), hPad = (int) (PLATE_PAD_DP * d);
        final int hAw = heldMode ? spec.held.getWidth() : 0, hAh = heldMode ? spec.held.getHeight() : 0;
        final float liftScale = heldMode ? Math.min(1f, (sw - 2f * hMargin) / (hAw + 2 * hPad)) : 1f;
        final float visualW = (hAw + 2 * hPad) * liftScale, visualH = (hAh + 2 * hPad) * liftScale;
        int sbar = 0, nbar = 0;
        {
            try {
                int r1 = ctx.getResources().getIdentifier("status_bar_height", "dimen", "android");
                if (r1 > 0) sbar = ctx.getResources().getDimensionPixelSize(r1);
                int r2 = ctx.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
                if (r2 > 0) nbar = ctx.getResources().getDimensionPixelSize(r2);
            } catch (Throwable ignored) { }
        }
        final int hTop = sbar + (int) (8 * d), hBottom = sh - nbar - (int) (8 * d);
        final int maxH = heldMode ? Math.max((int) (120 * d), Math.round(hBottom - hTop - visualH - hGap)) : sh - sbar - nbar - (int) (16 * d);
        // a full panel can grow after it opens (a row unfolds), so it always sits in a scroller under a height limit
        final int fullTop = Math.max(sbar + (int) (8 * d), pillTop);
        final int limit = full ? sh - nbar - (int) (8 * d) - fullTop : maxH;
        final boolean scrolls = full || (panel == null && fullH > maxH);
        final int h = scrolls ? Math.min(fullH, limit) : fullH;
        final int hostMax = full ? limit : 0;
        host.full = h;
        host.max = hostMax;

        // The card covers its anchor: it grows out of the anchor's near corner. A held item instead lifts onto
        // a plate in place and the card hangs off the plate, under it or over it, whichever has the room.
        int[] loc = new int[2];
        (heldMode ? spec.held : anchor).getLocationOnScreen(loc);
        final int ax = loc[0], ay = loc[1], aw = heldMode ? spec.held.getWidth() : anchor.getWidth(), ah = heldMode ? spec.held.getHeight() : anchor.getHeight();
        int x, y;
        final int plateW = aw + 2 * hPad, plateH = ah + 2 * hPad;
        int plateX = 0, plateY = 0;
        boolean below = true, alignEnd = false;
        float heldDx = 0f, heldDy = 0f;
        if (heldMode) {
            // Where the lifted item rests: where it was held, unless the card needs the room.
            float cx = ax + aw / 2f, cy = ay + ah / 2f;
            float vLeft = Math.max(hMargin, Math.min(cx - visualW / 2f, Math.max(hMargin, sw - hMargin - visualW)));
            float vTop = Math.max(hTop, Math.min(cy - visualH / 2f, Math.max(hTop, hBottom - visualH)));
            if (vTop + visualH + hGap + h <= hBottom) below = true;
            else if (vTop - hGap - h >= hTop) below = false;
            else { below = true; vTop = Math.max(hTop, hBottom - h - hGap - visualH); }
            float vcx = vLeft + visualW / 2f, vcy = vTop + visualH / 2f;
            // The card hangs off the item's nearer edge.
            alignEnd = vcx > sw / 2f;
            x = Math.round(alignEnd ? vLeft + visualW - w : vLeft);
            x = Math.max(hMargin, Math.min(x, Math.max(hMargin, sw - hMargin - w)));
            y = Math.round(below ? vTop + visualH + hGap : vTop - hGap - h);
            // The plate is laid out at its natural size, centred where the lifted item rests, and scaled about its centre.
            plateX = Math.round(vcx - plateW / 2f);
            plateY = Math.round(vcy - plateH / 2f);
            heldDx = cx - vcx;
            heldDy = cy - vcy;
        } else {
            x = (ax + aw / 2 > sw / 2) ? ax + aw - w : ax;
            x = Math.max(pad, Math.min(x, sw - w - pad));
            y = (ay + ah / 2 < sh * 0.6f) ? ay : ay + ah - h;
            y = Math.max(sbar + (int) (8 * d), Math.min(y, sh - nbar - h - (int) (8 * d)));
            if (full) {
                x = (ax + aw / 2 > sw / 2) ? sw - side - w : side;
                y = fullTop;
            }
        }

        final MorphCard card = new MorphCard(ctx, (spec.rim != 0 ? 30f : CARD_RADIUS_DP) * d, 24f * d);
        final LiquidGlassSurface glass = new LiquidGlassSurface(ctx);
        glass.setGlass(spec.rim != 0 ? 30f : CARD_RADIUS_DP, heldMode ? BACKDROP_BLUR_DP : spec.rim != 0 ? 22f : 10f);
        glass.setMenu(true, spec.rim != 0 ? 0x24000000 : GlassStyle.MENU_SCRIM_DARK);   // glassMenu(): the legible fill laid over the menu scrim
        if (spec.rim == 0) {   // the rows must read over any cover art: a soft, darker ground under them
            glass.setReadableBlur(MENU_READABLE_BLUR_DP);
            glass.setMenu(true, MENU_READABLE_SCRIM);
        }
        if (spec.rim != 0 && android.os.Build.VERSION.SDK_INT >= 23) {
            GradientDrawable edge = new GradientDrawable();
            edge.setCornerRadius(30f * d);
            edge.setColor(0);
            edge.setStroke(Math.max(1, (int) (1.5f * d)), spec.rim);
            glass.setForeground(edge);
        }
        if (sourceRoot != null) glass.setBackdropRoot(sourceRoot);
        card.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        if (scrolls) {
            android.widget.ScrollView sv = new IosScrollView(ctx);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(box, new FrameLayout.LayoutParams(-1, -2));
            card.addView(sv, new FrameLayout.LayoutParams(-1, -1));
            card.setClickable(true);
        } else {
            card.addView(box, new FrameLayout.LayoutParams(-1, -1));
        }
        card.rows = box;
        card.headerArt = art[0];
        card.headerText = titles[0];
        card.slide = 14 * d;
        if (heldMode) {
            // The card grows out of its corner nearest the item (scale 0.55 -> 1) and travels with the item.
            card.setLift(alignEnd ? w : 0f, below ? 0f : h, heldDx, heldDy);
        } else card.setSource(ax - x, ay - y, ax + aw - x, ay + ah - y, w, h);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = x; lp.topMargin = y;
        if (panel != null) card.setClickable(true);          // a tap between the rows must not fold the panel
        final FrameLayout plate;
        if (heldMode) {
            plate = new FrameLayout(ctx);
            final float pr = PLATE_RADIUS_DP * d;
            plate.setClipToOutline(true);
            plate.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), pr); o.setAlpha(1f); }
            });
            LiquidGlassSurface pg = new LiquidGlassSurface(ctx);
            pg.setGlass(PLATE_RADIUS_DP, BACKDROP_BLUR_DP);
            pg.setMenu(true, GlassStyle.MENU_SCRIM_DARK);
            if (sourceRoot != null) pg.setBackdropRoot(sourceRoot);
            plate.addView(pg, new FrameLayout.LayoutParams(-1, -1));
            ImageView pic = new ImageView(ctx);
            pic.setImageBitmap(heldBmp);
            pic.setScaleType(ImageView.ScaleType.FIT_XY);
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(aw, ah);
            pl.leftMargin = pl.topMargin = (int) (PLATE_PAD_DP * d);
            plate.addView(pic, pl);
            FrameLayout.LayoutParams ppl = new FrameLayout.LayoutParams(plateW, plateH);
            ppl.leftMargin = plateX; ppl.topMargin = plateY;
            root.addView(plate, ppl);
            // The glass and its tint are the plate's ground; the picture is already there, so only they fade in.
            plate.getChildAt(0).setAlpha(0f);
            plate.getChildAt(1).setAlpha(0f);
            plate.setTranslationX(heldDx);
            plate.setTranslationY(heldDy);
        } else plate = null;
        root.addView(card, lp);
        host.card = card;
        card.setProgress(0f);

        final View hide = heldMode ? spec.held : anchor;
        final boolean fadesAnchor = heldMode || (aw < 96 * d && ah < 96 * d);
        final float anchorAlpha = hide.getAlpha();
        final float plateDx = heldDx, plateDy = heldDy;
        if (heldMode && backdrop instanceof GlassMenuBackdropView) ((GlassMenuBackdropView) backdrop).setBlurDp(BACKDROP_BLUR_DP);
        final float[] swipe = new float[1];                // a predictive back swipe held on the menu, 0..1
        final float travel = heldMode ? HELD_BACK_TRAVEL : MENU_BACK_FOLD;
        final Driver driver = new Driver(new Driver.Listener() {
            @Override public void onProgress(float raw) {
                float p = raw * (1f - travel * swipe[0]);
                card.setProgress(p);
                // The page behind follows the lift; a plain menu's veil comes in a little ahead of it.
                backdrop.setAlpha(Math.max(0f, Math.min(1f, heldMode ? p : p * 1.5f)));
                if (fadesAnchor) hide.setAlpha(anchorAlpha * (1f - Math.max(0f, Math.min(1f, p * 12f))));
                if (plate != null) {
                    float c = Math.max(0f, Math.min(1f, p * 3f));      // quick: it starts over the very item it copies
                    plate.getChildAt(0).setAlpha(c);
                    plate.getChildAt(1).setAlpha(c);
                    plate.setTranslationX(plateDx * (1f - p));
                    plate.setTranslationY(plateDy * (1f - p));
                    float sc = 1f + (liftScale - 1f) * p;
                    plate.setScaleX(sc);
                    plate.setScaleY(sc);
                    plate.setElevation(20f * d * Math.max(0f, Math.min(1f, p)));
                }
            }
            @Override public void onSettled(boolean closed) { if (closed) { realDismiss[0] = true; try { pw.dismiss(); } catch (Throwable ignored) { } } }
        });
        driver.setHeld(heldMode);
        drv[0] = driver;
        MenuBackHook.attach(root, new MenuBackHook.Cb() {
            @Override public void progress(float p) { if (driver.closing()) return; swipe[0] = Math.max(0f, Math.min(1f, p)); driver.refresh(); }
            @Override public void commit() {
                // The exit carries on from where the swipe left the menu.
                if (swipe[0] > 0f) { driver.jumpTo(driver.value() * (1f - travel * swipe[0])); swipe[0] = 0f; }
                driver.close();
            }
            @Override public void cancel() {
                if (swipe[0] <= 0f) return;
                android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(swipe[0], 0f);
                if (heldMode) {
                    va.setDuration(350);
                    va.setInterpolator(new SpringInterpolator(1f, 1500f, 350));    // spring()
                } else {
                    va.setDuration(600);
                    va.setInterpolator(new SpringInterpolator(0.78f, 420f, 600));  // menuMorphOpenSpec
                }
                va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                        if (driver.closing()) return;
                        swipe[0] = (Float) an.getAnimatedValue();
                        driver.refresh();
                    }
                });
                va.start();
            }
        });

        final View behind = android.os.SystemClock.uptimeMillis() - recedeAsked < 600L ? recedeNext : null;
        recedeNext = null;
        recede(behind, true);
        pw.setOnDismissListener(new PopupWindow.OnDismissListener() {
            @Override public void onDismiss() {
                driver.cancel();
                recede(behind, false);
                if (fadesAnchor) hide.setAlpha(anchorAlpha);
            }
        });
        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_UP) driver.close();
                return true;
            }
        });

        root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                int[] origin = new int[2];
                root.getLocationOnScreen(origin);
                root.setTranslationX(-origin[0]);
                root.setTranslationY(-origin[1]);
                return true;
            }
        });

        Fonts.tree(root);
        pw.showAtLocation(anchor, Gravity.NO_GRAVITY, 0, 0);
        driver.open();
    }
}
