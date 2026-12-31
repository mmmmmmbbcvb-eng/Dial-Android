package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** Dial's glass alert and notice for Evamu's pages. */
final class EvamuGlass {
    private EvamuGlass() {}

    private static Dialog showing;

    /** An iOS alert: title, an optional field, the actions and Cancel. [red] marks the destructive action, or -1. */
    static void alert(Activity act, View page, String title, final EditText field, String[] labels, int red, final Runnable[] taps) {
        final Dialog dlg = GlassDialogSurface.create(act);
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        TextView head = EvamuKit.text(act, title, 17, Color.WHITE, 600);
        head.setGravity(Gravity.CENTER);
        head.setPadding(EvamuKit.dp(act, 16), EvamuKit.dp(act, 19), EvamuKit.dp(act, 16), EvamuKit.dp(act, 16));
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        if (field != null) {
            GradientDrawable well = new GradientDrawable();
            well.setColor(0x26FFFFFF);
            well.setCornerRadius(EvamuKit.dp(act, 11));
            field.setBackground(well);
            field.setTextColor(Color.WHITE);
            field.setHintTextColor(0x80FFFFFF);
            field.setTextSize(15);
            int p = EvamuKit.dp(act, 12);
            field.setPadding(p, p, p, p);
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
            fp.setMargins(EvamuKit.dp(act, 16), 0, EvamuKit.dp(act, 16), EvamuKit.dp(act, 16));
            card.addView(field, fp);
        }
        for (int i = 0; i <= labels.length; i++) {
            final int at = i;
            boolean cancel = i == labels.length;
            EvamuKit.hairline(act, card, 0);
            TextView t = EvamuKit.text(act, cancel ? "Cancel" : labels[i], 17, i == red ? 0xFFFF453A : 0xFF64A8FF, cancel ? 600 : 400);
            t.setGravity(Gravity.CENTER);
            GlassDialogSurface.wash(t);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    GlassDialogSurface.close(dlg, at < taps.length ? taps[at] : null);
                }
            });
            card.addView(t, new LinearLayout.LayoutParams(-1, EvamuKit.dp(act, 44)));
        }
        Fonts.tree(card);
        if (page == null) GlassDialogSurface.show(dlg, card, 14f, 270f);
        else {
            GlassDialogSurface.show(dlg, card, 14f, 270f, page);
            page.postInvalidateDelayed(32);
            page.postInvalidateDelayed(140);
        }
    }

    /** A short glass capsule over whatever is on screen, Evamu's full-screen pages included. */
    static void note(Activity act, String message) {
        if (act == null || act.isFinishing() || message == null) return;
        if (showing != null) try { showing.dismiss(); } catch (Exception gone) { }
        final Dialog d = new Dialog(act);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        TextView t = EvamuKit.text(act, message, 14, Color.WHITE, 500);
        t.setGravity(Gravity.CENTER);
        t.setPadding(EvamuKit.dp(act, 18), EvamuKit.dp(act, 11), EvamuKit.dp(act, 18), EvamuKit.dp(act, 11));
        t.setBackground(new GlassMenuDrawable(act, 22, true));
        d.setContentView(t);
        Window w = d.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        w.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        WindowManager.LayoutParams p = w.getAttributes();
        p.y = EvamuKit.dp(act, 96);
        w.setAttributes(p);
        d.show();
        showing = d;
        t.postDelayed(new Runnable() {
            @Override public void run() { try { d.dismiss(); } catch (Exception gone) { } }
        }, 2400);
    }
}
