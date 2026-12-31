package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A glass bottom sheet with a title, a grey line under it and a list of rows that scrolls when it is long. It is the
 * frame the duplicate finder, the "Don't recommend" list and song recognition share, built like NewPlaylistSheet:
 * the menus' liquid glass, a handle, a rise from the bottom edge, a fall back on a tap outside.
 */
public final class ListSheet {
    private ListSheet() { }

    private static final int GREY = 0xFF8E8E93;

    /** The open sheet: add rows to [list], change the sub line, close it. */
    public static final class Sheet {
        public final LinearLayout list;
        final TextView sub;
        final Dialog dialog;
        final View glassSheet;
        Runnable onClose;

        Sheet(LinearLayout list, TextView sub, Dialog dialog, View glassSheet) {
            this.list = list; this.sub = sub; this.dialog = dialog; this.glassSheet = glassSheet;
        }

        public void setSub(String s) {
            sub.setText(s == null ? "" : s);
            sub.setVisibility(s == null || s.length() == 0 ? View.GONE : View.VISIBLE);
        }

        public void close() {
            glassSheet.animate().translationY(Math.max(glassSheet.getHeight(), 1)).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() {
                    try { dialog.dismiss(); } catch (Throwable ignored) { }
                    if (onClose != null) onClose.run();
                }
            }).start();
        }
    }

    /** A scroll view that never grows past [maxPx]. */
    private static final class CappedScroll extends ScrollView {
        private final int maxPx;
        CappedScroll(Context c, int maxPx) { super(c); this.maxPx = maxPx; }
        @Override protected void onMeasure(int w, int h) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxPx, MeasureSpec.AT_MOST));
        }
    }

    public static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    public static Sheet show(final Activity a, String title, String subLine, Runnable onClose) {
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final float r = dp(a, 24);

        LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);

        View handle = new View(a);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0x4DFFFFFF);
        hb.setCornerRadius(dp(a, 3));
        handle.setBackground(hb);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 5));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.topMargin = dp(a, 10);
        sheet.addView(handle, hp);

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(a, 20), dp(a, 14), dp(a, 20), dp(a, 12));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setTypeface(Fonts.of(a, 700));
        head.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView s = new TextView(a);
        s.setTextColor(GREY);
        s.setTextSize(14);
        s.setTypeface(Fonts.of(a, 400));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(a, 2);
        head.addView(s, sp);
        sheet.addView(head, new LinearLayout.LayoutParams(-1, -2));

        View rule = new View(a);
        rule.setBackgroundColor(0x1FFFFFFF);
        sheet.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(a, 1) / 2)));

        int screen = a.getResources().getDisplayMetrics().heightPixels;
        ScrollView scroll = new CappedScroll(a, Math.round(screen * 0.62f));
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(a, 4), 0, dp(a, 14));
        scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout host = new FrameLayout(a);
        final FrameLayout glassSheet = new FrameLayout(a);
        glassSheet.setClipToOutline(true);
        glassSheet.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight() + Math.round(r), r);
            }
        });
        View src = a.findViewById(R.id.dial_root);
        if (src != null) {
            LiquidGlassSurface glass = new LiquidGlassSurface(a);
            glass.setGlass(24f, 16f);
            glass.setMenu(true, GlassStyle.MENU_SCRIM_DARK);
            glass.setBackdropRoot(src);
            glassSheet.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        } else {
            glassSheet.setBackgroundColor(0xF01C1C1E);
        }
        glassSheet.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
        host.addView(glassSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        sheet.setClickable(true);
        Fonts.tree(host);
        dialog.setContentView(host);

        final Sheet out = new Sheet(list, s, dialog, glassSheet);
        out.onClose = onClose;
        out.setSub(subLine);
        host.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { out.close(); }
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams p = w.getAttributes();
            p.width = ViewGroup.LayoutParams.MATCH_PARENT;
            p.height = ViewGroup.LayoutParams.MATCH_PARENT;
            p.gravity = Gravity.BOTTOM;
            p.dimAmount = 0.45f;
            w.setAttributes(p);
        }
        dialog.show();
        glassSheet.setTranslationY(dp(a, 420));
        glassSheet.animate().translationY(0f).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
        return out;
    }

    // ------------------------------------------------------------ rows

    /** A row: a title and a grey line under it on the left, an optional word-button on the right. */
    public static View row(Context c, String title, String sub, String action, int actionColor, final Runnable onAction) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 10));
        row.setMinimumHeight(dp(c, 56));

        LinearLayout text = new LinearLayout(c);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title == null ? "" : title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setTypeface(Fonts.of(c, 600));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        text.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (sub != null && sub.length() > 0) {
            TextView s = new TextView(c);
            s.setText(sub);
            s.setTextColor(GREY);
            s.setTextSize(13);
            s.setTypeface(Fonts.of(c, 400));
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            text.addView(s, new LinearLayout.LayoutParams(-1, -2));
        }
        row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

        if (action != null && onAction != null) {
            TextView b = new TextView(c);
            b.setText(action);
            b.setTextColor(actionColor);
            b.setTextSize(15);
            b.setTypeface(Fonts.of(c, 600));
            b.setPadding(dp(c, 14), dp(c, 8), dp(c, 2), dp(c, 8));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); onAction.run(); }
            });
            row.addView(b, new LinearLayout.LayoutParams(-2, -2));
        }
        return row;
    }

    /** A full-width text button at the foot of a list. */
    public static View button(Context c, String label, int fill, int ink, final Runnable onTap) {
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextColor(ink);
        b.setTextSize(16);
        b.setTypeface(Fonts.of(c, 600));
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 24));
        g.setColor(fill);
        b.setBackground(g);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); onTap.run(); }
        });
        FrameLayout wrap = new FrameLayout(c);
        wrap.setPadding(dp(c, 20), dp(c, 8), dp(c, 20), dp(c, 4));
        wrap.addView(b, new FrameLayout.LayoutParams(-1, dp(c, 48)));
        return wrap;
    }

    public static View message(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(GREY);
        t.setTextSize(15);
        t.setTypeface(Fonts.of(c, 400));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 28), dp(c, 36), dp(c, 28), dp(c, 36));
        return t;
    }
}
