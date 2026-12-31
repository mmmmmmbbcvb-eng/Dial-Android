package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The Blend dialogs, in the same glass alert as the rest of the app: first "share my code / paste a friend's
 * code", then the result (match, shared artists) with "Make playlist". The logic is in {@link BlendCode}.
 */
public final class BlendSheet {
    private BlendSheet() { }

    private static final int TEXT = 0xFFFFFFFF;
    private static final int MUTED = 0xB3FFFFFF;
    private static final int RULE = 0x24FFFFFF;
    private static final int BLUE = 0xFF64A8FF;

    private static int dp(Context c, float v) { return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f); }

    private static LinearLayout copy(Context c, String title, String message) {
        LinearLayout copy = new LinearLayout(c);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(c, 18), dp(c, 19), dp(c, 18), dp(c, 17));
        TextView h = new TextView(c);
        h.setText(title);
        h.setTextColor(TEXT);
        h.setTextSize(17);
        Fonts.title(h, 700);
        h.setGravity(Gravity.CENTER);
        copy.addView(h, new LinearLayout.LayoutParams(-1, -2));
        if (message != null && message.length() > 0) {
            TextView b = new TextView(c);
            b.setText(message);
            b.setTextColor(MUTED);
            b.setTextSize(13);
            b.setGravity(Gravity.CENTER);
            b.setLineSpacing(dp(c, 2), 1f);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.topMargin = dp(c, 5);
            copy.addView(b, bp);
        }
        return copy;
    }

    private static void row(Context c, LinearLayout card, String label, boolean bold, int color, View.OnClickListener click) {
        View rule = new View(c);
        rule.setBackgroundColor(RULE);
        card.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 0.5f))));
        TextView b = new TextView(c);
        b.setText(label);
        b.setTextColor(color);
        b.setTextSize(17);
        b.setTypeface(Fonts.of(b.getContext(), bold ? 600 : 400));
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 44));
        GlassDialogSurface.wash(b);
        b.setOnClickListener(click);
        card.addView(b, new LinearLayout.LayoutParams(-1, dp(c, 44)));
    }

    private static void present(Context c, LinearLayout card) {
        Dialog d = (Dialog) card.getTag();
        Fonts.tree(card);
        GlassDialogSurface.show(d, card, 14f, 290f);
    }

    private static LinearLayout newCard(Context c, String title, String message) {
        Dialog dialog = GlassDialogSurface.create(c);
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setTag(dialog);
        card.addView(copy(c, title, message), new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    // ------------------------------------------------------------ first screen

    public static void show(final Activity a, int accent) {
        final LinearLayout card = newCard(a, "Blend with a friend",
                "Send your friend your taste code, paste theirs, and Dial makes a playlist from what you both listen to.");
        final Dialog dialog = (Dialog) card.getTag();

        row(a, card, "Share my taste code", true, BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                GlassDialogSurface.close(dialog, new Runnable() { @Override public void run() { share(a); } });
            }
        });
        row(a, card, "Paste friend's code", false, BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                GlassDialogSurface.close(dialog, new Runnable() { @Override public void run() { paste(a); } });
            }
        });
        row(a, card, "Cancel", false, BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(dialog); }
        });
        present(a, card);
    }

    private static void share(Activity a) {
        try {
            BlendCode.Taste mine = BlendCode.mine(a);
            if (mine.isEmpty()) {
                Notice.show(a, "Listen to some music first, so there is something to blend");
                return;
            }
            String text = "Blend with me on Dial!\nCopy this message, then in Dial open Settings > Your data > Blend with a friend > Paste friend's code.\n\n"
                    + BlendCode.encode(mine);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "My Dial taste");
            send.putExtra(Intent.EXTRA_TEXT, text);
            a.startActivity(Intent.createChooser(send, "Share my taste code"));
        } catch (Throwable e) {
            Notice.show(a, "Could not make the code");
        }
    }

    // ------------------------------------------------------------ the friend's code

    private static void paste(final Activity a) {
        String text = null;
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = cm == null ? null : cm.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence cs = clip.getItemAt(0).coerceToText(a);
                text = cs == null ? null : cs.toString();
            }
        } catch (Throwable ignored) {
        }
        BlendCode.Taste friend = BlendCode.decode(text);
        if (friend == null) {
            Notice.show(a, "Copy your friend's message first, then try again");
            return;
        }
        BlendCode.Taste mine = BlendCode.mine(a);
        if (mine.isEmpty()) {
            Notice.show(a, "Listen to some music first, so there is something to blend");
            return;
        }
        result(a, BlendCode.blend(mine, friend));
    }

    private static void result(final Activity a, final BlendCode.Result r) {
        StringBuilder sb = new StringBuilder();
        if (!r.shared.isEmpty()) {
            sb.append("You both listen to ");
            for (int i = 0; i < r.shared.size() && i < 4; i++) {
                if (i > 0) sb.append(i == Math.min(r.shared.size(), 4) - 1 ? " and " : ", ");
                sb.append(r.shared.get(i));
            }
            sb.append(".\n");
        } else {
            sb.append("No artists in common, so this one is a discovery mix.\n");
        }
        sb.append(r.list.size()).append(r.list.size() == 1 ? " song" : " songs").append(" ready.");
        final LinearLayout card = newCard(a, r.percent + "% match", sb.toString());
        final Dialog dialog = (Dialog) card.getTag();
        if (!r.list.isEmpty()) {
            row(a, card, "Make playlist", true, BLUE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    GlassDialogSurface.close(dialog, new Runnable() { @Override public void run() { make(a, r); } });
                }
            });
        }
        row(a, card, "Close", false, BLUE, new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(dialog); }
        });
        present(a, card);
    }

    private static void make(final Activity a, BlendCode.Result r) {
        Notice.show(a, "Making your blend…");
        BlendCode.makePlaylist(a, "Blend " + r.percent + "%", r.list, new BlendCode.Done() {
            @Override public void onDone(int added, String id) {
                Notice.show(a, added > 0 ? "Blend playlist ready: " + added + " songs" : "Could not find any songs for the blend");
            }
        });
    }
}
