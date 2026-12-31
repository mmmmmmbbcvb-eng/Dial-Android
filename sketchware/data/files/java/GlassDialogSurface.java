package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

import java.util.WeakHashMap;

/**
 * The frame every UIAlertController-style dialog sits in (the original's AlertScaffold + popupSurface):
 *
 * - a full-screen scrim at 28% black, a tap on which closes the dialog;
 * - a card made of the same liquid glass the menus are made of (LiquidGlassSurface over the page, with the
 *   menus' dim on top so the text reads), clipped to the alert's 14dp corners;
 * - the pop the original plays: the card starts 12% large and clear, and a spring (damping 0.85, stiffness
 *   400) settles it to size while the scrim fades in with it. Closing is that run backwards in 180ms.
 *
 * Use create() for the Dialog, build the card, then show(); close() plays the way out.
 */
public final class GlassDialogSurface {
    private GlassDialogSurface() { }

    public static final float SCRIM = 0.28f;
    private static final float SCALE_FROM = 1.12f;
    private static final int OPEN_MS = 700;
    private static final int EXIT_MS = 180;
    /** The dim laid over the glass so text reads off it: the same one the glass menus use. */
    private static final int DIM = 0x3D000000;


    /**
     * The card's frame. The glass and tint layers are match_parent Views, and a plain FrameLayout asked to wrap
     * its content lets them claim the whole available height, so the dialog stretched to the full screen.
     * Here the card (the last child) is measured first and the layers are then laid at exactly its size.
     */
    private static final class CardHost extends FrameLayout {
        CardHost(Context c) { super(c); }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int n = getChildCount();
            if (n == 0) { super.onMeasure(wSpec, hSpec); return; }
            View card = getChildAt(n - 1);
            int maxH = getResources().getDisplayMetrics().heightPixels;
            int hMode = MeasureSpec.getMode(hSpec);
            int hLimit = hMode == MeasureSpec.UNSPECIFIED ? maxH : Math.min(maxH, MeasureSpec.getSize(hSpec));
            hLimit = Math.max(0, hLimit - Math.round(48 * getResources().getDisplayMetrics().density));
            measureChild(card, wSpec, MeasureSpec.makeMeasureSpec(hLimit, MeasureSpec.AT_MOST));
            int w = resolveSize(card.getMeasuredWidth(), wSpec);
            int h = card.getMeasuredHeight();
            card.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            for (int i = 0; i < n - 1; i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }
    }

    private static final class State {
        FrameLayout host;
        float p;
        ValueAnimator anim;
        boolean closing;
    }

    private static final WeakHashMap<Dialog, State> STATES = new WeakHashMap<Dialog, State>();

    public static Dialog create(Context ctx) {
        Dialog dlg = new Dialog(ctx);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        return dlg;
    }

    private static View sourceRoot(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return ((Activity) c).findViewById(R.id.dial_root);
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    /** A soft wash under a row while a finger is on it (iOS washes the whole row rather than ripple). */
    public static void wash(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) view.setBackgroundColor(0x17FFFFFF);
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) view.setBackgroundColor(Color.TRANSPARENT);
                return false;
            }
        });
    }

    /** Puts [card] in glass, centres it [widthDp] wide on the scrim, and pops it in. */
    public static void show(final Dialog dlg, View card, final float cornerDp, float widthDp) {
        show(dlg, card, cornerDp, widthDp, true);
    }

    /** As above; with [cancelable] false a tap on the scrim and the back key do nothing (the card's own buttons close it). */
    public static void show(final Dialog dlg, View card, final float cornerDp, float widthDp, final boolean cancelable) {
        show(dlg, card, cornerDp, widthDp, cancelable, DIM);
    }

    /** As above with the dim laid over the glass chosen by the caller (0x3D000000 is the menus' own). */
    public static void show(final Dialog dlg, View card, final float cornerDp, float widthDp, final boolean cancelable, final int dim) {
        show(dlg, card, cornerDp, widthDp, cancelable, dim, null);
    }

    /** The same card over another window: [page] is what the glass blurs (a full-screen dialog's own root). */
    public static void show(final Dialog dlg, View card, final float cornerDp, float widthDp, View page) {
        show(dlg, card, cornerDp, widthDp, true, DIM, page);
    }

    private static void show(final Dialog dlg, View card, final float cornerDp, float widthDp, final boolean cancelable, final int dim, View page) {
        final Context ctx = dlg.getContext();
        final float d = ctx.getResources().getDisplayMetrics().density;
        final State st = new State();
        STATES.put(dlg, st);

        final float r = cornerDp * d;
        final FrameLayout host = new CardHost(ctx);
        host.setClipToOutline(true);
        host.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r);
            }
        });
        View src = page != null ? page : sourceRoot(ctx);
        if (src != null) {
            LiquidGlassSurface glass = new LiquidGlassSurface(ctx);
            glass.setGlass(cornerDp, 10f);
            // popupSurface -> glassMenu: the legible fill over the alert's scrim (SCRIM_COLOR, black 28%)
            glass.setMenu(true, 0x47000000);
            glass.setBackdropRoot(src);
            host.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        } else {
            host.setBackgroundColor(0xF01C1C1E);
        }
        card.setBackground(null);
        host.addView(card, new FrameLayout.LayoutParams(-1, -2));
        host.setClickable(true);
        st.host = host;

        FrameLayout root = new FrameLayout(ctx);
        root.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (cancelable) close(dlg, null); }
        });
        root.addView(host, new FrameLayout.LayoutParams(Math.round(widthDp * d), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(root);
        dlg.setCanceledOnTouchOutside(false);
        dlg.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface di, int code, KeyEvent e) {
                if (code == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP && cancelable) { close(dlg, null); return true; }
                return code == KeyEvent.KEYCODE_BACK;
            }
        });

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setDimAmount(0f);
        }
        apply(dlg, st, 0f);
        Fonts.tree(root);
        dlg.show();
        if (w != null) w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);

        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(OPEN_MS);
        a.setInterpolator(new SpringInterpolator(0.85f, 400f, OPEN_MS));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                if (st.closing) return;
                apply(dlg, st, (Float) x.getAnimatedValue());
            }
        });
        st.anim = a;
        a.start();
    }

    private static void apply(Dialog dlg, State st, float p) {
        st.p = p;
        float c = Math.max(0f, Math.min(1f, p));
        float sc = SCALE_FROM - (SCALE_FROM - 1f) * p;
        st.host.setAlpha(c);
        st.host.setScaleX(sc);
        st.host.setScaleY(sc);
        Window w = dlg.getWindow();
        if (w != null) w.setDimAmount(SCRIM * c);
    }

    public static void close(Dialog dlg) { close(dlg, null); }

    /** The entrance run backwards, then the dialog goes and [after] runs. */
    public static void close(final Dialog dlg, final Runnable after) {
        final State st = STATES.get(dlg);
        if (st == null) {
            try { dlg.dismiss(); } catch (Throwable ignored) { }
            if (after != null) after.run();
            return;
        }
        if (st.closing) return;
        st.closing = true;
        if (st.anim != null) st.anim.cancel();
        final float from = st.p;
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(EXIT_MS);
        a.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                apply(dlg, st, from * (1f - (Float) x.getAnimatedValue()));
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator x) {
                try { dlg.dismiss(); } catch (Throwable ignored) { }
                STATES.remove(dlg);
                if (after != null) after.run();
            }
        });
        a.start();
    }

    /** A rounded hairline for places that still need one (kept for callers drawing their own edge). */
    public static GradientDrawable hairline(float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(radiusPx);
        g.setStroke(1, 0x1AFFFFFF);
        return g;
    }
}
