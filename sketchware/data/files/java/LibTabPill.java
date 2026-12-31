package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * A library folder's Songs / Artists / Albums switch, as one glass pill of icons up in the top bar beside the
 * back button (the original's LibraryFolderTabPill). The picked tab's segment swells and the others give it the
 * room, and the picked tab spells out its name beside its icon, on an accent wash.
 */
public class LibTabPill extends FrameLayout {

    public interface OnSelect { void onSelect(int index); }

    private static final float SELECTED_WEIGHT = 2.4f;
    private static final int[] ICONS = {R.drawable.ic_music_note, R.drawable.ic_person, R.drawable.ic_album};
    private static final String[] NAMES = {"Songs", "Artists", "Albums"};

    private final LinearLayout row;
    private final LiquidGlassSurface pane;
    private final FrameLayout[] cells = new FrameLayout[3];
    private final ImageView[] icons = new ImageView[3];
    private final TextView[] labels = new TextView[3];
    private final View[] washes = new View[3];
    private final float[] weights = {1f, 1f, 1f};
    private final OnSelect listener;
    private int accent;
    private int selected = -1;
    private ValueAnimator anim;

    void setLiveScene(LiveGlassScene scene) { pane.setLiveScene(scene); }

    public LibTabPill(Context c, View sceneRoot, int accent, OnSelect listener) {
        super(c);
        this.accent = accent | 0xFF000000;
        this.listener = listener;
        float d = c.getResources().getDisplayMetrics().density;

        LiquidGlassSurface glass = new LiquidGlassSurface(c);
        pane = glass;
        glass.setGlass(22f, 10f);
        glass.setBackdropRoot(sceneRoot);
        addView(glass, new LayoutParams(-1, -1));

        row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(Math.round(4 * d), Math.round(4 * d), Math.round(4 * d), Math.round(4 * d));
        addView(row, new LayoutParams(-1, -1));

        for (int i = 0; i < 3; i++) {
            final int index = i;
            FrameLayout cell = new FrameLayout(c);
            View wash = new View(c);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(Math.round(18 * d));
            wash.setBackground(g);
            wash.setAlpha(0f);
            cell.addView(wash, new LayoutParams(-1, -1));

            LinearLayout inner = new LinearLayout(c);
            inner.setOrientation(LinearLayout.HORIZONTAL);
            inner.setGravity(Gravity.CENTER);
            ImageView icon = new ImageView(c);
            icon.setImageResource(ICONS[i]);
            inner.addView(icon, new LinearLayout.LayoutParams(Math.round(20 * d), Math.round(20 * d)));
            TextView label = new TextView(c);
            label.setText(NAMES[i]);
            label.setTextSize(14);
            label.setTypeface(Fonts.of(c, 600));
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = Math.round(6 * d);
            inner.addView(label, lp);
            cell.addView(inner, new LayoutParams(-1, -1));
            cell.setClipChildren(true);
            cell.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (index == selected) return;
                    Haptics.play(v, Haptics.Haptic.SELECT);
                    select(index, true);
                    if (LibTabPill.this.listener != null) LibTabPill.this.listener.onSelect(index);
                }
            });
            cells[i] = cell;
            icons[i] = icon;
            labels[i] = label;
            washes[i] = wash;
            row.addView(cell, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        select(0, false);
    }

    public void setAccent(int c) {
        accent = c | 0xFF000000;
        paint(1f);
    }

    public void select(int index, boolean animate) {
        if (index == selected) return;
        final int from = selected;
        selected = index;
        final float[] start = weights.clone();
        final float[] end = new float[3];
        for (int i = 0; i < 3; i++) end[i] = i == index ? SELECTED_WEIGHT : 1f;
        if (anim != null) anim.cancel();
        if (!animate || from < 0) {
            for (int i = 0; i < 3; i++) weights[i] = end[i];
            apply();
            paint(1f);
            return;
        }
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(260);
        anim.setInterpolator(new DecelerateInterpolator(1.6f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float t = (Float) a.getAnimatedValue();
                for (int i = 0; i < 3; i++) weights[i] = start[i] + (end[i] - start[i]) * t;
                apply();
                paint(t);
            }
        });
        anim.start();
    }

    private void apply() {
        for (int i = 0; i < 3; i++) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) cells[i].getLayoutParams();
            lp.weight = weights[i];
            cells[i].setLayoutParams(lp);
        }
    }

    /** [t] is how far the change has gone: the washes and the labels cross-fade on it. */
    private void paint(float t) {
        for (int i = 0; i < 3; i++) {
            boolean on = i == selected;
            float fill = on ? t : (weights[i] > 1.05f ? 1f - t : 0f);
            ((GradientDrawable) washes[i].getBackground()).setColor((accent & 0x00FFFFFF) | 0x33000000);
            washes[i].setAlpha(fill);
            icons[i].setColorFilter(blend(0xB3FFFFFF, accent, fill));
            labels[i].setTextColor(accent);
            labels[i].setAlpha(fill);
            labels[i].setVisibility(fill > 0.02f ? View.VISIBLE : View.GONE);
        }
    }

    private static int blend(int a, int b, float t) {
        int ar = Color.alpha(a), br = Color.alpha(b);
        return Color.argb(Math.round(ar + (br - ar) * t), Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
}
