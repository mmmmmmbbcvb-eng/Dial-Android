package com.my.dial;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

/**
 * Grey stand-ins for content still on the wire, laid out to the same metrics as the real rows and
 * cards so nothing jumps when the data lands. Every builder returns a plain view you add to a column
 * and remove again when the answer arrives (see {@link #remove}).
 */
public final class Skeletons {
    private Skeletons() { }

    // Ragged widths, so a run of rows reads as text rather than as a barcode.
    private static final float[] TITLE = {0.68f, 0.46f, 0.58f, 0.74f, 0.52f};
    private static final float[] SUB = {0.34f, 0.44f, 0.27f, 0.38f, 0.31f};

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    private static int screenW(Context c) {
        return c.getResources().getDisplayMetrics().widthPixels;
    }

    // ------------------------------------------------------------ pieces

    /** A placeholder for one line of text: [widthPx] wide, [heightDp] tall, 4dp corners. */
    public static View line(Context c, int widthPx, float heightDp) {
        View v = new ShimmerView(c).radius(dp(c, 4));
        v.setLayoutParams(new LinearLayout.LayoutParams(widthPx, dp(c, heightDp)));
        return v;
    }

    /** A square or round art block of [sizeDp]. */
    public static View art(Context c, float sizeDp, float radiusDp, boolean circle) {
        ShimmerView v = new ShimmerView(c);
        if (circle) v.circle(); else v.radius(dp(c, radiusDp));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    private static LinearLayout column(Context c) {
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClickable(false);
        col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        return col;
    }

    /** A section heading: one title line only, because most shelves come back without a subtitle. */
    public static View header(Context c, int index) {
        return header(c, index, 26, 10);
    }

    public static View header(Context c, int index, float topDp, float bottomDp) {
        LinearLayout box = new LinearLayout(c);
        View bar = line(c, Math.round(screenW(c) * TITLE[index % TITLE.length] * 0.55f), 18);
        box.addView(bar);
        box.setPadding(dp(c, 20), dp(c, topDp), dp(c, 20), dp(c, bottomDp));
        return box;
    }

    /** One search-style result row: 68dp tall, 58dp art, title and subtitle lines. */
    public static View songRow(Context c, int index, boolean circle) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 16), dp(c, 5), dp(c, 6), dp(c, 5));
        View a = art(c, 58, 9, circle);
        ((LinearLayout.LayoutParams) a.getLayoutParams()).rightMargin = dp(c, 14);
        row.addView(a);
        int textW = screenW(c) - dp(c, 16 + 58 + 14 + 54);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(line(c, Math.round(textW * TITLE[index % TITLE.length]), 15));
        View sub = line(c, Math.round(textW * SUB[index % SUB.length]), 12);
        ((LinearLayout.LayoutParams) sub.getLayoutParams()).topMargin = dp(c, 8);
        tx.addView(sub);
        row.addView(tx);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(c, 68)));
        return row;
    }

    /** The tighter 62dp row Home uses for list shelves: 48dp art. */
    public static View compactRow(Context c, int index) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(c, 20), 0, dp(c, 20), 0);
        View a = art(c, 48, 6, false);
        ((LinearLayout.LayoutParams) a.getLayoutParams()).rightMargin = dp(c, 12);
        row.addView(a);
        int textW = screenW(c) - dp(c, 20 + 48 + 12 + 20);
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(line(c, Math.round(textW * TITLE[index % TITLE.length]), 14));
        View sub = line(c, Math.round(textW * SUB[index % SUB.length]), 11);
        ((LinearLayout.LayoutParams) sub.getLayoutParams()).topMargin = dp(c, 7);
        tx.addView(sub);
        row.addView(tx);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(c, 62)));
        return row;
    }

    /** Explore's list rows (item_row.xml): 64dp tall, 48dp art, 16dp gutter. */
    public static View exploreRows(Context c, int count) {
        LinearLayout col = column(c);
        int textW = screenW(c) - dp(c, 16 + 48 + 14 + 52);
        for (int i = 0; i < count; i++) {
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(c, 16), 0, dp(c, 8), 0);
            View a = art(c, 48, 8, false);
            ((LinearLayout.LayoutParams) a.getLayoutParams()).rightMargin = dp(c, 14);
            row.addView(a);
            LinearLayout tx = new LinearLayout(c);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.addView(line(c, Math.round(textW * TITLE[i % TITLE.length]), 14));
            View sub = line(c, Math.round(textW * SUB[i % SUB.length]), 11);
            ((LinearLayout.LayoutParams) sub.getLayoutParams()).topMargin = dp(c, 7);
            tx.addView(sub);
            row.addView(tx);
            col.addView(row, new LinearLayout.LayoutParams(-1, dp(c, 64)));
        }
        return col;
    }

    /** A run of search-style rows. */
    public static View songRows(Context c, int count, boolean circle) {
        LinearLayout col = column(c);
        for (int i = 0; i < count; i++) col.addView(songRow(c, i, circle));
        return col;
    }

    /** A run of compact rows with a heading, e.g. an artist's top songs. */
    public static View compactRows(Context c, int count) {
        LinearLayout col = column(c);
        for (int i = 0; i < count; i++) col.addView(compactRow(c, i));
        return col;
    }

    /** Heading + a row of three 150dp square cards with a title and a subtitle line under each. */
    public static View shelf(Context c, int index) {
        LinearLayout col = column(c);
        col.addView(header(c, index));
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(c, 16), 0, dp(c, 16), 0);
        for (int i = 0; i < 3; i++) {
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.addView(art(c, 150, 10, false));
            View t = line(c, Math.round(dp(c, 150) * TITLE[(i + index) % TITLE.length]), 13);
            ((LinearLayout.LayoutParams) t.getLayoutParams()).topMargin = dp(c, 10);
            cell.addView(t);
            View s = line(c, Math.round(dp(c, 150) * SUB[(i + index) % SUB.length]), 11);
            ((LinearLayout.LayoutParams) s.getLayoutParams()).topMargin = dp(c, 6);
            cell.addView(s);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(c, 12);
            row.addView(cell, cp);
        }
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return col;
    }

    /** Heading + four compact rows. */
    public static View listShelf(Context c, int index) {
        LinearLayout col = column(c);
        col.addView(header(c, index));
        for (int i = 0; i < 4; i++) col.addView(compactRow(c, i + index));
        return col;
    }

    // ------------------------------------------------------------ whole pages

    /** The Search tab while results load: Artists (round art), then Songs, laid out like the real page. */
    public static View search(Context c) {
        LinearLayout col = column(c);
        col.addView(header(c, 0, 16, 6));
        for (int i = 0; i < 2; i++) col.addView(songRow(c, i, true));
        col.addView(header(c, 1, 16, 6));
        for (int i = 0; i < 6; i++) col.addView(songRow(c, i + 2, false));
        return col;
    }

    /** Home / a mood page while the first page of shelves loads. */
    public static View feed(Context c) {
        LinearLayout col = column(c);
        col.addView(shelf(c, 0));
        col.addView(listShelf(c, 1));
        col.addView(shelf(c, 2));
        return col;
    }

    /**
     * An artist page below its header, to the real page's metrics: Shuffle / Search / Play, the two count badges,
     * the newest release card, Top songs, then a shelf of releases.
     */
    public static View artist(Context c) {
        LinearLayout col = column(c);
        int width = screenW(c) - dp(c, 48), gap = dp(c, 12), circle = dp(c, 50);
        int playW = (width - gap) / 2;
        int shuffleW = Math.max(0, width - playW - circle - 2 * gap);

        LinearLayout controls = new LinearLayout(c);
        controls.setPadding(dp(c, 24), 0, dp(c, 24), dp(c, 12));
        controls.addView(block(c, shuffleW, circle, dp(c, 25), 0));
        controls.addView(block(c, circle, circle, dp(c, 25), gap));
        controls.addView(block(c, playW, circle, dp(c, 25), gap));
        col.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout counts = new LinearLayout(c);
        counts.setGravity(Gravity.CENTER_HORIZONTAL);
        counts.setPadding(0, 0, 0, dp(c, 14));
        counts.addView(block(c, dp(c, 142), dp(c, 26), dp(c, 13), 0));
        counts.addView(block(c, dp(c, 172), dp(c, 26), dp(c, 13), dp(c, 8)));
        col.addView(counts, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout card = new LinearLayout(c);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(c, 28));
        bg.setColor(0x0DFFFFFF);
        bg.setStroke(dp(c, 1), 0x14FFFFFF);
        card.setBackground(bg);
        card.addView(art(c, 88, 12, false));
        LinearLayout tx = new LinearLayout(c);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(c, 14), 0, 0, 0);
        tx.addView(line(c, dp(c, 92), 11));
        View title = line(c, dp(c, 156), 18);
        ((LinearLayout.LayoutParams) title.getLayoutParams()).topMargin = dp(c, 10);
        tx.addView(title);
        View label = line(c, dp(c, 76), 11);
        ((LinearLayout.LayoutParams) label.getLayoutParams()).topMargin = dp(c, 10);
        tx.addView(label);
        card.addView(tx);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.setMargins(dp(c, 16), 0, dp(c, 16), dp(c, 22));
        col.addView(card, cardLp);

        col.addView(header(c, 0, 10, 12));
        for (int i = 0; i < 4; i++) col.addView(compactRow(c, i), new LinearLayout.LayoutParams(-1, dp(c, 56)));
        col.addView(shelf(c, 2));
        return col;
    }

    /** A plain shimmer block of an exact size in pixels, [left] pixels after the one before it. */
    private static View block(Context c, int w, int h, float radiusPx, int left) {
        View v = new ShimmerView(c).radius(radiusPx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.leftMargin = left;
        v.setLayoutParams(lp);
        return v;
    }

    /** An album page below its header: one run of track rows. */
    public static View album(Context c) {
        LinearLayout col = column(c);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 24);
        col.setLayoutParams(lp);
        for (int i = 0; i < 8; i++) col.addView(songRow(c, i, false));
        return col;
    }

    // ------------------------------------------------------------ lifecycle

    /** Adds [skeleton] to [parent] and returns it, so the caller can [remove] it later. */
    public static View show(ViewGroup parent, View skeleton) {
        if (skeleton.getLayoutParams() == null) skeleton.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        parent.addView(skeleton);
        return skeleton;
    }

    /** Takes a skeleton out as the real content lands. Safe to call twice or with null. */
    public static void remove(ViewGroup parent, View skeleton) {
        if (skeleton == null || parent == null) return;
        parent.removeView(skeleton);
    }
}
