package com.my.dial;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The pieces a Settings page is made of, drawn the way the original does it (iOS inset-grouped lists on black):
 * a rounded card per group with an uppercase header over it and a plain-language footer under it, a 22dp glyph and
 * a title and a grey subtitle per row, hairlines inset to where the text starts, and on the right a glass switch,
 * a value and a chevron, a slider, or a selector under the title.
 */
public final class SettingsUi {
    public interface Cond { boolean ok(); }
    public interface Bool { boolean get(); void set(boolean on); }
    public interface Num { int get(); void set(int v); }

    static final int CARD_FILL = 0xFF1A1A1C;
    static final int HAIRLINE = 0x1FFFFFFF;
    static final int GREY = 0x99FFFFFF;
    static final int RED = 0xFFFF453A;

    private static final float GROUP_INSET = 16f, ROW_INSET = 16f, ICON = 22f, ICON_GAP = 14f;

    /** One searchable row. [box] holds its hairline and its content; both come and go with the search and the conditions. */
    public static final class Row {
        public final LinearLayout box;
        public final View divider;
        public String[] keys = new String[0];
        public Cond when;
        public boolean divided = true;
        public TextView valueView;                 // a value row's right-hand text, updated by the page
        public IosSwitchView toggle;               // a switch row's switch
        public GlassSegmented segmented;
        public IosSliderView slider;               // a slider row's slider
        Row(LinearLayout box, View divider) { this.box = box; this.divider = divider; }
        public Row keys(String... k) {
            String[] all = new String[keys.length + k.length];
            System.arraycopy(keys, 0, all, 0, keys.length);
            System.arraycopy(k, 0, all, keys.length, k.length);
            keys = all;
            return this;
        }
        public Row when(Cond c) { when = c; return this; }
        public Row tight() { divided = false; return this; }
    }

    /** A card of rows with its header and footer. */
    public static final class Group {
        public final String section;               // which page it belongs to; null for the top of the main page
        public final String header;
        public final LinearLayout wrap;
        public final LinearLayout card;
        public final List<Row> rows = new ArrayList<Row>();
        public boolean searchable = true;
        Group(String section, String header, LinearLayout wrap, LinearLayout card) {
            this.section = section; this.header = header; this.wrap = wrap; this.card = card;
        }
        public Group add(Row r) { rows.add(r); card.addView(r.box, new LinearLayout.LayoutParams(-1, -2)); return this; }
    }

    private final Context c;
    private final float d;
    private int accent = 0xFF0A84FF;

    public SettingsUi(Context c) { this.c = c; this.d = c.getResources().getDisplayMetrics().density; }

    public void setAccent(int a) { accent = a | 0xFF000000; }
    public int dp(float v) { return Math.round(v * d); }

    // ------------------------------------------------------------------ text

    public TextView text(String t, float sp, int color, int weight) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setTypeface(Fonts.of(c, weight));
        v.setIncludeFontPadding(false);
        return v;
    }

    private GradientDrawable round(int color, float rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(rDp * d);
        return g;
    }

    // ------------------------------------------------------------------ groups

    public Group group(String section, String header, String footer) {
        LinearLayout wrap = new LinearLayout(c);
        wrap.setOrientation(LinearLayout.VERTICAL);
        if (header != null) {
            TextView h = text(header.toUpperCase(Locale.ROOT), 12.5f, GREY, 500);
            h.setLetterSpacing(0.04f);
            h.setPadding(dp(GROUP_INSET + 4), dp(26), dp(GROUP_INSET), dp(8));
            wrap.addView(h, new LinearLayout.LayoutParams(-1, -2));
        } else {
            wrap.addView(new View(c), new LinearLayout.LayoutParams(-1, dp(26)));
        }
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(CARD_FILL, 14));
        card.setClipToOutline(true);
        card.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.setMargins(dp(GROUP_INSET), 0, dp(GROUP_INSET), 0);
        wrap.addView(card, cp);
        if (footer != null) {
            TextView f = text(footer, 13.5f, GREY, 400);
            f.setLineSpacing(0f, 1.1f);
            f.setPadding(dp(GROUP_INSET + 4), dp(8), dp(GROUP_INSET + 4), 0);
            wrap.addView(f, new LinearLayout.LayoutParams(-1, -2));
        }
        return new Group(section, header, wrap, card);
    }

    // ------------------------------------------------------------------ rows

    private Row shell(LinearLayout content) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        View hair = new View(c);
        hair.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(0.5f * d)));
        hp.leftMargin = dp(ROW_INSET + ICON + ICON_GAP);
        box.addView(hair, hp);
        box.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return new Row(box, hair);
    }

    private LinearLayout line(int icon, String title, String subtitle, boolean danger, TextView[] titleOut) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(52));
        row.setPadding(dp(ROW_INSET), dp(11), dp(ROW_INSET), dp(11));
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        iv.setColorFilter(danger ? RED : Color.WHITE);
        row.addView(iv, new LinearLayout.LayoutParams(dp(ICON), dp(ICON)));
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 16.5f, danger ? RED : Color.WHITE, 400);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t, new LinearLayout.LayoutParams(-2, -2));
        if (subtitle != null) {
            TextView s = text(subtitle, 13.5f, GREY, 400);
            s.setLineSpacing(0f, 1.1f);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
            sp.topMargin = dp(3);
            col.addView(s, sp);
        }
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
        cp.leftMargin = dp(ICON_GAP);
        cp.rightMargin = dp(12);
        row.addView(col, cp);
        if (titleOut != null) titleOut[0] = t;
        return row;
    }

    private void press(final View v, final Runnable click) {
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) { Haptics.play(x, Haptics.Haptic.TAP); click.run(); }
        });
        v.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x14FFFFFF), null, new android.graphics.drawable.ColorDrawable(Color.WHITE)));
    }

    private ImageView chevron() {
        ImageView ch = new ImageView(c);
        ch.setImageResource(R.drawable.ic_chevron_right);
        ch.setColorFilter(Color.WHITE);
        ch.setAlpha(0.45f);
        return ch;
    }

    /** A row that opens something: a page, a menu, a dialog. [value] is the current choice shown on the right. */
    public Row nav(int icon, String title, String subtitle, String value, Runnable click) {
        LinearLayout line = line(icon, title, subtitle, false, null);
        final Row r;
        TextView val = null;
        if (value != null) {
            val = text(value, 16f, GREY, 400);
            val.setSingleLine(true);
            LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-2, -2);
            vp.rightMargin = dp(4);
            line.addView(val, vp);
        }
        line.addView(chevron(), new LinearLayout.LayoutParams(dp(20), dp(20)));
        r = shell(line);
        r.valueView = val;
        press(line, click);
        r.keys(title, subtitle);
        return r;
    }

    /** A row that does something at once, in red when it destroys. */
    public Row action(int icon, String title, String subtitle, boolean danger, Runnable click) {
        LinearLayout line = line(icon, title, subtitle, danger, null);
        Row r = shell(line);
        press(line, click);
        r.keys(title, subtitle);
        return r;
    }

    /** Title and a glass switch; the whole row is the target. */
    public Row toggle(int icon, String title, String subtitle, final Bool state, final Runnable changed) {
        LinearLayout line = line(icon, title, subtitle, false, null);
        final IosSwitchView sw = new IosSwitchView(c);
        sw.setOnTint(accent);
        sw.setChecked(state.get(), false);
        sw.setOnChange(new IosSwitchView.OnChange() {
            @Override public void onChange(boolean on) { state.set(on); if (changed != null) changed.run(); }
        });
        line.addView(sw, new LinearLayout.LayoutParams(-2, -2));
        line.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { sw.toggle(); } });
        Row r = shell(line);
        r.toggle = sw;
        r.keys(title, subtitle);
        return r;
    }

    /** Title with a selector under it. */
    public Row segment(int icon, String title, String[] options, final Num state, final Runnable changed) {
        LinearLayout line = line(icon, title, null, false, null);
        line.setPadding(dp(ROW_INSET), dp(11), dp(ROW_INSET), dp(8));
        line.setMinimumHeight(0);
        LinearLayout stack = new LinearLayout(c);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.addView(line, new LinearLayout.LayoutParams(-1, -2));
        final GlassSegmented seg = new GlassSegmented(c, options, state.get(), null, new GlassSegmented.OnSelect() {
            @Override public void onSelect(int i) { state.set(i); if (changed != null) changed.run(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(42));
        sp.setMargins(dp(ROW_INSET), 0, dp(ROW_INSET), dp(14));
        stack.addView(seg, sp);
        Row r = shell(stack);
        r.segmented = seg;
        String[] k = new String[options.length + 1];
        k[0] = title;
        System.arraycopy(options, 0, k, 1, options.length);
        r.keys(k);
        return r;
    }

    /** Title, its value on the right and a slider under it. */
    public Row slider(int icon, String title, String subtitle, int min, int max, int step, final Num state,
                      final IosSliderFormat format, final Runnable changed) {
        LinearLayout line = line(icon, title, subtitle, false, null);
        line.setPadding(dp(ROW_INSET), dp(11), dp(ROW_INSET), dp(0));
        final TextView val = text(format.label(state.get()), 16f, GREY, 400);
        line.addView(val, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout stack = new LinearLayout(c);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.addView(line, new LinearLayout.LayoutParams(-1, -2));
        IosSliderView sl = new IosSliderView(c);
        sl.setAccent(accent);
        sl.setRange(min, max, step);
        sl.setValue(state.get());
        sl.setOnChange(new IosSliderView.OnChange() {
            @Override public void onChange(int v, boolean user) { state.set(v); val.setText(format.label(v)); if (changed != null) changed.run(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(dp(ROW_INSET - 6), 0, dp(ROW_INSET - 6), dp(6));
        stack.addView(sl, sp);
        Row r = shell(stack);
        r.slider = sl;
        r.valueView = val;
        r.keys(title, subtitle);
        return r;
    }

    /** A view of the page's own, filling the card's width. */
    public Row custom(View view, int heightDp, String... keys) {
        LinearLayout holder = new LinearLayout(c);
        holder.addView(view, new LinearLayout.LayoutParams(-1, dp(heightDp)));
        Row r = shell(holder);
        r.keys(keys);
        return r;
    }

    public interface IosSliderFormat { String label(int v); }

    /**
     * The app icon picker, as the original draws it: the dark icons on a top row and each colour's bright version
     * under it, both rows scrolling together so the pairs stay lined up. Tiles are 60dp, drawn by an ImageView so the
     * adaptive icon takes the device's own mask; the one in use has a 2dp ring in the accent, and the colour names
     * sit once, under the bright row.
     */
    public Row iconPicker(int icon, final String title) {
        LinearLayout line = line(icon, title, null, false, null);
        line.setPadding(dp(ROW_INSET), dp(11), dp(ROW_INSET), dp(4));
        line.setMinimumHeight(0);
        LinearLayout stack = new LinearLayout(c);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.addView(line, new LinearLayout.LayoutParams(-1, -2));

        final int n = AppIcon.count();
        final ImageView[] tiles = new ImageView[n];
        final TextView[] names = new TextView[AppIcon.COLORS.length];
        final int[] selected = {AppIcon.current(c)};

        final Runnable paint = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < n; i++) {
                    GradientDrawable ring = new GradientDrawable();
                    ring.setColor(Color.TRANSPARENT);
                    ring.setCornerRadius(dp(18));
                    if (i == selected[0]) ring.setStroke(dp(2), accent);
                    tiles[i].setBackground(ring);
                }
                for (int k = 0; k < names.length; k++) {
                    boolean on = AppIcon.colorOf(selected[0]) == k;
                    names[k].setTextColor(on ? accent : GREY);
                    names[k].setTypeface(Fonts.of(c, on ? 700 : 400));
                }
            }
        };

        LinearLayout rows = new LinearLayout(c);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (int pass = 0; pass < 2; pass++) {
            final boolean dark = pass == 0;
            LinearLayout strip = new LinearLayout(c);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < AppIcon.COLORS.length; k++) {
                final int idx = AppIcon.of(k, dark);
                LinearLayout cell = new LinearLayout(c);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, dp(6), 0, dp(6));
                ImageView iv = new ImageView(c);
                iv.setPadding(dp(4), dp(4), dp(4), dp(4));
                iv.setImageResource(AppIcon.resOf(idx));
                tiles[idx] = iv;
                cell.addView(iv, new LinearLayout.LayoutParams(dp(60), dp(60)));
                if (!dark) {
                    TextView nm = text(AppIcon.COLORS[k], 12f, GREY, 400);
                    nm.setSingleLine(true);
                    nm.setGravity(Gravity.CENTER);
                    names[k] = nm;
                    LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
                    np.topMargin = dp(6);
                    cell.addView(nm, np);
                }
                cell.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x14FFFFFF), null, round(Color.WHITE, 16)));
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (idx == selected[0]) return;
                        Haptics.play(v, Haptics.Haptic.TAP);
                        try {
                            AppIcon.apply(c, idx);
                            selected[0] = idx;
                            paint.run();
                        } catch (Throwable t) {
                            Notice.show(c, "Could not change the icon");
                        }
                    }
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(72), -2);
                if (k > 0) cp.leftMargin = dp(8);
                strip.addView(cell, cp);
            }
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
            if (!dark) sp.topMargin = dp(4);
            rows.addView(strip, sp);
        }
        paint.run();

        IosHScrollView scroll = new IosHScrollView(c);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(ROW_INSET), 0, dp(ROW_INSET), dp(14));
        scroll.addView(rows, new ViewGroup.LayoutParams(-2, -2));
        stack.addView(scroll, new LinearLayout.LayoutParams(-1, -2));

        Row r = shell(stack);
        r.keys(title, "icon", "launcher", "logo", "app icon", "colour", "color", "home screen");
        return r;
    }

    /** A choice among several on a page of its own: the name, and a check on the one in use. */
    public Row choice(String title, boolean checked, Runnable click) {
        LinearLayout line = new LinearLayout(c);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(48));
        line.setPadding(dp(ROW_INSET + ICON + ICON_GAP), dp(10), dp(ROW_INSET), dp(10));
        TextView t = text(title, 16.5f, Color.WHITE, 400);
        line.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView ck = new ImageView(c);
        ck.setImageResource(R.drawable.ic_check);
        ck.setColorFilter(accent);
        ck.setVisibility(checked ? View.VISIBLE : View.INVISIBLE);
        ck.setTag("check");
        line.addView(ck, new LinearLayout.LayoutParams(dp(22), dp(22)));
        Row r = shell(line);
        press(line, click);
        r.keys(title);
        return r;
    }

    /** Moves the check of a [choice] row. */
    public static void setChecked(Row r, boolean on) {
        View ck = r.box.findViewWithTag("check");
        if (ck != null) ck.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
    }

    public static void expand(ViewGroup g, View v) { g.addView(v); }
}
