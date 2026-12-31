package com.my.dial;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The original's selector for a handful of choices (Speed dial picks, Speed dial grid, Tile style).
 *
 * One thumb marks the choice. A tap sends it to the option tapped: it lifts, travels on a spring,
 * stretches as it sets off and gathers itself as it brakes, and comes down where it lands, with the
 * labels magnified and bent under it while it is lifted. A finger can also pick it up and drag it.
 * It is Dial's own GlassPill (the tab bar's motion), set to the segmented control's lens
 * (0.14 / 8 / 10, lifts 6dp) and a rounded-rectangle thumb (track 10dp, thumb 8dp, 4dp padding, 2dp gaps).
 *
 * A label is dark on the white thumb and grey off it; the change of colour follows the thumb frame by
 * frame, and waits for the glass to land (a lifted thumb is clear, so its label keeps the grey).
 */
public class GlassSegmented extends FrameLayout {
    public interface OnSelect { void onSelect(int index); }

    private static final int IDLE = 0x99FFFFFF;           // the grey off the thumb
    private static final int ON_THUMB = 0xDE000000;       // dark on the white thumb
    private static final int THUMB_FILL = 0xD6FFFFFF;     // white at .84, the original's resting thumb

    private final float d;
    private final TextView[] labels;
    private final LinearLayout row;
    private GlassPill pill;
    private int selected;
    private float heightDp = 42f;
    private final OnSelect listener;

    public GlassSegmented(Context c, String[] options, int selectedIndex, View sceneRoot, OnSelect listener) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        this.listener = listener;
        selected = Math.max(0, Math.min(options.length - 1, selectedIndex));

        // the track: lightweightLiquidGlass (TrackShape 10dp): the lightweight fill, the glass rim and the 0.5dp hairline
        View film = new View(c);
        film.setBackground(new ChipGlassDrawable(c, 10f));
        addView(film, new LayoutParams(-1, -1));

        row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int pad = Math.round(4f * d);
        LayoutParams rp = new LayoutParams(-1, -1);
        rp.setMargins(pad, pad, pad, pad);
        addView(row, rp);

        labels = new TextView[options.length];
        for (int i = 0; i < options.length; i++) {
            final int index = i;
            TextView t = new TextView(c);
            t.setText(options[i]);
            t.setTextSize(14.5f);
            t.setTypeface(Fonts.of(c, 500));
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setTextColor(IDLE);
            // no vertical padding: a TextView clips its text to the area inside its padding, and 9dp each side
            // left less room than one line needs in the 34dp row, which cut the bottom of every label
            t.setPadding(0, 0, 0, 0);
            t.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i > 0) lp.leftMargin = Math.round(2f * d);
            row.addView(t, lp);
            labels[i] = t;
            t.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (index == selected) return;
                    Haptics.play(v, Haptics.Haptic.SELECT);
                    choose(index, true, true);
                }
            });
        }
        colour(selected, 0f);

        // the pill needs the laid-out row: attach it once the control has a size
        post(new Runnable() {
            @Override public void run() {
                pill = GlassPill.attach(GlassSegmented.this, null, row, labels, null, THUMB_FILL,
                        new GlassPill.OnSelect() {
                            @Override public void onSelect(int index) { choose(index, false, true); }
                        }).lensStyle(0.14f, 8f, 10f, 6f).thumb(8f, true).onFrame(new GlassPill.OnFrame() {
                            @Override public void onFrame(float position, float material) { colour(position, material); }
                        });
                pill.select(selected, false);
            }
        });
        setClipChildren(false);
        setClipToPadding(false);
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(heightDp * d), MeasureSpec.EXACTLY));
    }

    /** The control's height; the settings' selectors keep 42dp, the search page's switcher is 40dp. */
    public void setHeightDp(float dp) { heightDp = dp; requestLayout(); }

    /** The labels' size and weight: 14.5 / 500 by default, the search switcher's are the original's 12 / 600. */
    public void setLabelStyle(float sp, int weight) {
        for (TextView t : labels) {
            t.setTextSize(sp);
            t.setTypeface(Fonts.of(getContext(), weight));
        }
    }

    public int getSelected() { return selected; }

    /** The choice changed from outside (a different set of options, or a stored value read back). */
    public void select(int index, boolean animate) {
        index = Math.max(0, Math.min(labels.length - 1, index));
        if (index == selected) return;
        choose(index, animate, false);
    }

    private void choose(int index, boolean travel, boolean notify) {
        selected = index;
        if (pill != null) {
            if (travel) pill.select(index, true);
            // a drag already moved the pill itself; only keep the colours honest
        } else colour(index, 0f);
        if (notify && listener != null) listener.onSelect(index);
    }

    /** How much of the white thumb is under each label: dark on it, grey off it. */
    private void colour(float position, float material) {
        float glass = Math.max(0f, Math.min(1f, material));
        for (int i = 0; i < labels.length; i++) {
            float cover = Math.max(0f, Math.min(1f, 1f - Math.abs(position - i))) * (1f - glass);
            labels[i].setTextColor(mix(IDLE, ON_THUMB, cover));
        }
    }

    private static int mix(int a, int b, float t) {
        int aa = Color.alpha(a), ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int ba = Color.alpha(b), br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.argb(Math.round(aa + (ba - aa) * t), Math.round(ar + (br - ar) * t),
                Math.round(ag + (bg - ag) * t), Math.round(ab + (bb - ab) * t));
    }

    @Override protected void onDetachedFromWindow() {
        if (pill != null) pill.release();
        super.onDetachedFromWindow();
    }
}
