package com.my.dial;

import android.animation.ValueAnimator;
import android.graphics.Outline;
import android.view.MotionEvent;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.text.TextUtils;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;

/**
 * Dial's glass toast (DialToast.kt's GlassToast): a pill of menu glass, a mark for what happened, the words in
 * 13sp semibold, 16dp above the mini player / tab bar, or under the status bar while the player is open. It grows
 * in on a spring, stays 2.5 seconds (3 for a long one) and can be flicked away. A newer one replaces it at once.
 */
public final class Notice {
    private Notice() { }

    private static final long SHORT_MS = 2500L, LONG_MS = 3000L;
    private static final long ANIM_MS = 220L;
    private static final double STIFFNESS = 224, DAMPING = 0.78;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static WeakReference<Activity> host;
    private static View card;
    private static Runnable dismiss;

    /** Called once by the main activity; notices are drawn over its root. */
    public static void attach(Activity a) {
        host = new WeakReference<Activity>(a);
    }

    public static void show(final Context ctx, final String message) {
        if (message == null || message.length() == 0) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            UI.post(new Runnable() { @Override public void run() { show(ctx, message); } });
            return;
        }
        Activity a = host == null ? null : host.get();
        if (a == null) a = activityOf(ctx);
        View rootView = a == null ? null : a.findViewById(R.id.dial_root);
        if (a == null || a.isFinishing() || !(rootView instanceof FrameLayout)) {
            if (ctx != null) Toast.makeText(ctx.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
            return;
        }
        final FrameLayout root = (FrameLayout) rootView;
        final float d = a.getResources().getDisplayMetrics().density;

        removeNow();
        final long lifetime = message.length() > 40 ? LONG_MS : SHORT_MS;
        final int glyph = ToastMark.of(message);
        final LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (10 * d));
        int max = Math.min((int) (336 * d), root.getWidth() > 0 ? root.getWidth() - (int) (32 * d) : (int) (320 * d));
        int markRoom = 0;
        if (glyph != ToastMark.NONE) {
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams((int) (18 * d), (int) (18 * d));
            mp.rightMargin = (int) (8 * d);
            row.addView(new ToastMark(a, glyph), mp);
            markRoom = mp.width + mp.rightMargin;
        }
        TextView t = new TextView(a);
        t.setText(message);
        t.setTextColor(Color.WHITE);
        t.setTextSize(13);
        t.setTypeface(Fonts.of(a, 600));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setMaxWidth(max - (int) (36 * d) - markRoom);
        row.addView(t, new LinearLayout.LayoutParams(-2, -2));
        row.measure(View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED);
        final int w = row.getMeasuredWidth();
        final int h = row.getMeasuredHeight();
        final float radius = h / 2f;

        final FrameLayout box = new FrameLayout(a);
        LiquidGlassSurface glass = new LiquidGlassSurface(a);
        glass.setGlass(radius / d, 10f);
        glass.setClearBlur(10f);
        glass.setMenu(true, 0);           // menu glass (words are read off it), with no scrim under it
        glass.setBackdropRoot(root);
        box.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        box.addView(row, new FrameLayout.LayoutParams(-1, -1));
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
        });
        box.setClipToOutline(true);
        box.setElevation(14 * d);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            box.setOutlineSpotShadowColor(0x8C000000);       // black 55%
            box.setOutlineAmbientShadowColor(0x8C000000);
        }
        box.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        // over the open player it comes down from the top; otherwise it rises above the bars
        final boolean atTop = a instanceof DialActivity && ((DialActivity) a).playerOpen();
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h,
                (atTop ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL);
        if (atTop) {
            int id = a.getResources().getIdentifier("status_bar_height", "dimen", "android");
            lp.topMargin = (id > 0 ? a.getResources().getDimensionPixelSize(id) : (int) (24 * d)) + (int) (12 * d);
        } else {
            View bar = root.findViewById(R.id.bottom_bar);
            int above = bar != null && bar.getHeight() > 0 ? root.getHeight() - bar.getTop() : (int) (120 * d);
            lp.bottomMargin = above + (int) (16 * d);
        }
        root.addView(box, lp);
        card = box;
        enter(box, d, atTop);

        dismiss = new Runnable() {
            @Override public void run() { leave(box, d); }
        };
        UI.postDelayed(dismiss, lifetime);
        box.setOnTouchListener(new View.OnTouchListener() {
            float x0, y0;
            @Override public boolean onTouch(View v, MotionEvent e) {
                float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x0 = e.getRawX(); y0 = e.getRawY();
                        UI.removeCallbacks(dismiss);       // held: the clock stops
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        v.setTranslationX(dx);
                        v.setTranslationY(dy < 0f ? dy * 0.22f : dy);      // upwards it only gives a little
                        v.setAlpha(1f - Math.min(0.6f, Math.abs(dx) / (195 * d)));
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (Math.abs(dx) > 65 * d || dy > 34 * d) { leave(v, d); return true; }
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(ANIM_MS).start();
                        UI.postDelayed(dismiss, lifetime);
                        return true;
                }
                return false;
            }
        });
    }

    /** In on a spring (0.78, 224): grows from 0.84 and travels 22dp, down from the top or up from the foot. */
    private static void enter(final View v, final float d, final boolean atTop) {
        final boolean still = BackMotion.reduced();
        final long ms = still ? 180L : 700L;
        ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        va.setDuration(ms);
        va.setInterpolator(new LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator anim) {
                if (v.getTag() != null) { anim.cancel(); return; }   // already leaving
                float f = anim.getAnimatedFraction();
                double s = f * ms / 1000.0, w = Math.sqrt(STIFFNESS), wd = w * Math.sqrt(1 - DAMPING * DAMPING);
                float p = still || f >= 1f ? f : (float) (1 - Math.exp(-DAMPING * w * s)
                        * (Math.cos(wd * s) + DAMPING * w / wd * Math.sin(wd * s)));
                v.setAlpha(Math.min(1f, p));
                if (still) return;
                v.setScaleX(0.84f + 0.16f * p); v.setScaleY(0.84f + 0.16f * p);
                v.setTranslationY((atTop ? -22 : 22) * d * (1f - p));
            }
        });
        v.setAlpha(0f);
        va.start();
    }

    /** Out in 220ms: fades, shrinks to 0.9 and drops 12dp. */
    private static void leave(final View v, float d) {
        if (v.getTag() != null) return;
        v.setTag(Boolean.TRUE);
        v.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f).translationY(v.getTranslationY() + 12 * d).setDuration(ANIM_MS)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
                        if (card == v) card = null;
                    }
                }).start();
    }

    private static void removeNow() {
        if (dismiss != null) UI.removeCallbacks(dismiss);
        dismiss = null;
        if (card != null) {
            card.animate().cancel();
            card.setTag(Boolean.TRUE);
            if (card.getParent() instanceof ViewGroup) ((ViewGroup) card.getParent()).removeView(card);
            card = null;
        }
    }

    private static Activity activityOf(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }
}
