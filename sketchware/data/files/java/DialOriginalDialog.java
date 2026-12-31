package com.my.dial;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Dial's UIAlertController-style alert, ported from the original Compose AlertScaffold. The card is the
 * same liquid glass the menus are made of (see GlassDialogSurface), not a flat slab, and it pops in and
 * out the way the original's does.
 */
public final class DialOriginalDialog {
    private static final int TEXT = 0xFFFFFFFF;
    private static final int MUTED = 0xB3FFFFFF;
    private static final int RULE = 0x24FFFFFF;
    private DialOriginalDialog() {}

    private static LinearLayout copy(Context context, String title, String message, boolean spaced) {
        LinearLayout copy = new LinearLayout(context);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(context, 18), dp(context, 19), dp(context, 18), dp(context, 17));
        TextView heading = new TextView(context);
        heading.setText(title == null ? "" : title);
        heading.setTextColor(TEXT);
        heading.setTextSize(17);
        Fonts.title(heading, 700);
        heading.setGravity(Gravity.CENTER);
        copy.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        if (message != null && message.length() > 0) {
            TextView body = new TextView(context);
            body.setText(message);
            body.setTextColor(MUTED);
            body.setTextSize(13);
            body.setGravity(Gravity.CENTER);
            if (spaced) body.setLineSpacing(dp(context, 2), 1f);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.topMargin = dp(context, 5);
            copy.addView(body, bp);
        }
        return copy;
    }

    private static TextView action(Context context, String label, int color, boolean bold) {
        TextView b = new TextView(context);
        b.setText(label);
        b.setTextColor(color);
        b.setTextSize(17);
        b.setTypeface(Fonts.of(b.getContext(), bold ? 600 : 400));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(context, 44));
        GlassDialogSurface.wash(b);
        return b;
    }

    public static Dialog show(Context context, String title, String message, String action, final Runnable onAction) {
        final Dialog dialog = GlassDialogSurface.create(context);
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.addView(copy(context, title, message, true), new LinearLayout.LayoutParams(-1, -2));
        card.addView(rule(context));

        TextView button = action(context, action == null ? "OK" : action, 0xFF64A8FF, true);
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(dialog, onAction); }
        });
        card.addView(button, new LinearLayout.LayoutParams(-1, dp(context, 44)));

        Fonts.tree(card);
        GlassDialogSurface.show(dialog, card, 14f, 270f);
        return dialog;
    }

    /** The same alert with two rows under the text: the destructive action in red, then Cancel. */
    public static Dialog confirm(Context context, String title, String message, String destructive, final Runnable onAction) {
        final Dialog dialog = GlassDialogSurface.create(context);
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.addView(copy(context, title, message, false), new LinearLayout.LayoutParams(-1, -2));

        String[] labels = {destructive, "Cancel"};
        for (int i = 0; i < 2; i++) {
            card.addView(rule(context));
            final boolean act = i == 0;
            TextView b = action(context, labels[i], i == 0 ? 0xFFFF453A : 0xFF64A8FF, i == 0);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    GlassDialogSurface.close(dialog, act ? onAction : null);
                }
            });
            card.addView(b, new LinearLayout.LayoutParams(-1, dp(context, 44)));
        }

        Fonts.tree(card);
        GlassDialogSurface.show(dialog, card, 14f, 270f);
        return dialog;
    }

    private static View rule(Context c) {
        View v = new View(c);
        v.setBackgroundColor(RULE);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 0.5f))));
        return v;
    }
    private static int dp(Context c, float v) { return (int)(v * c.getResources().getDisplayMetrics().density + 0.5f); }
}
