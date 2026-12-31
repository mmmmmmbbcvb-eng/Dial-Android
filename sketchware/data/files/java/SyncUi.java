package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.net.ServerSocket;

/** The glass dialogs sync and RSS ask their questions in. */
final class SyncUi {
    private SyncUi() { }

    interface Form { void done(String[] values); }

    private static int dp(Activity a, float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static TextView label(Activity a, String s, int color, float sp, int weight) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Fonts.of(a, weight));
        return t;
    }

    private static TextView button(Activity a, LinearLayout card, String text, int color, int weight) {
        View rule = new View(a);
        rule.setBackgroundColor(0x24FFFFFF);
        card.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(a, 0.5f))));
        TextView b = label(a, text, color, 17, weight);
        GlassDialogSurface.wash(b);
        card.addView(b, new LinearLayout.LayoutParams(-1, dp(a, 44)));
        return b;
    }

    private static LinearLayout head(Activity a, String title, String message) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout copy = new LinearLayout(a);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(a, 16), dp(a, 18), dp(a, 16), dp(a, 14));
        copy.addView(label(a, title, 0xFFFFFFFF, 17, 700), new LinearLayout.LayoutParams(-1, -2));
        if (message != null) {
            TextView m = label(a, message, 0xB3FFFFFF, 13, 400);
            m.setPadding(0, dp(a, 6), 0, 0);
            copy.addView(m, new LinearLayout.LayoutParams(-1, -2));
        }
        copy.setTag("copy");
        card.addView(copy, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    /** [fields]: {hint, value, "password" or ""}. */
    static void form(final Activity a, String title, String message, String[][] fields, String action, final Form form) {
        final Dialog dialog = GlassDialogSurface.create(a);
        LinearLayout card = head(a, title, message);
        LinearLayout copy = (LinearLayout) card.getChildAt(0);
        final EditText[] edits = new EditText[fields.length];
        for (int i = 0; i < fields.length; i++) {
            EditText e = new EditText(a);
            e.setHint(fields[i][0]);
            e.setText(fields[i][1]);
            e.setTextColor(0xFFFFFFFF);
            e.setHintTextColor(0x66FFFFFF);
            e.setTextSize(15);
            e.setSingleLine(true);
            e.setInputType("password".equals(fields[i][2])
                    ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0x33000000);
            bg.setCornerRadius(dp(a, 9));
            e.setBackground(bg);
            e.setPadding(dp(a, 10), dp(a, 9), dp(a, 10), dp(a, 9));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(a, 10);
            copy.addView(e, lp);
            edits[i] = e;
        }
        button(a, card, action, 0xFF64A8FF, 600).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String[] values = new String[edits.length];
                for (int i = 0; i < edits.length; i++) values[i] = edits[i].getText().toString();
                GlassDialogSurface.close(dialog, new Runnable() {
                    @Override public void run() { form.done(values); }
                });
            }
        });
        button(a, card, "Cancel", 0xFF64A8FF, 400).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(dialog, null); }
        });
        GlassDialogSurface.show(dialog, card, 14f, 290f);
    }

    /** Shows this phone's address and code, and waits up to three minutes for the other phone. */
    static void host(final Activity a) {
        final String ip = LanLink.address();
        if (ip == null) { Notice.show(a, "Connect to Wi-Fi first"); return; }
        final ServerSocket server;
        try {
            server = LanLink.open();
        } catch (Exception e) {
            Notice.show(a, "Could not open the connection");
            return;
        }
        final String code = LanLink.newCode();
        final Dialog dialog = GlassDialogSurface.create(a);
        LinearLayout card = head(a, "Waiting for the other phone",
                "On the other phone: Settings, Your data, Join another phone. Keep this open. Both phones must be on the same Wi-Fi.");
        LinearLayout copy = (LinearLayout) card.getChildAt(0);
        TextView addr = label(a, ip + ":" + server.getLocalPort(), 0xFFFFFFFF, 18, 600);
        addr.setPadding(0, dp(a, 12), 0, 0);
        copy.addView(addr, new LinearLayout.LayoutParams(-1, -2));
        TextView big = label(a, code.substring(0, 4) + " " + code.substring(4), 0xFFFFFFFF, 28, 700);
        big.setPadding(0, dp(a, 4), 0, 0);
        copy.addView(big, new LinearLayout.LayoutParams(-1, -2));
        button(a, card, "Cancel", 0xFF64A8FF, 400).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { GlassDialogSurface.close(dialog, null); }
        });
        GlassDialogSurface.show(dialog, card, 14f, 290f);
        // however the dialog goes (button, tap outside, Back), the port closes with it
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                try { server.close(); } catch (Exception ignored) { }
            }
        });
        new Thread(new Runnable() {
            @Override public void run() {
                String said = "Both phones are now in sync";
                try {
                    LanLink.serve(server, code, 180000, new LanLink.Exchange() {
                        @Override public String apply(String theirs) throws Exception {
                            return SyncManager.hostExchange(a.getApplicationContext(), theirs);
                        }
                    });
                } catch (java.net.SocketTimeoutException e) {
                    said = "No phone connected in time";
                } catch (java.net.SocketException closed) {
                    said = null;     // cancelled here
                } catch (Exception e) {
                    said = "Sync with the other phone failed";
                }
                final String message = said;
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (message == null) return;
                        dialog.setOnDismissListener(null);
                        GlassDialogSurface.close(dialog, null);
                        Notice.show(a, message);
                    }
                });
            }
        }).start();
    }

    /** Types the other phone's address and code. */
    static void join(final Activity a) {
        form(a, "Join another phone", "Type what the other phone shows. Lists and history from both are joined; where a setting differs, the other phone's is used.",
                new String[][]{{"Address, like 192.168.1.5:47821", "", ""}, {"Code", "", ""}}, "Sync", new Form() {
            @Override public void done(String[] v) {
                String at = v[0].trim();
                int colon = at.lastIndexOf(':');
                final String host = colon < 0 ? at : at.substring(0, colon);
                int p = LanLink.FIRST_PORT;
                try { if (colon >= 0) p = Integer.parseInt(at.substring(colon + 1).trim()); } catch (Exception ignored) { }
                final int port = p;
                final String code = LanLink.cleanCode(v[1]);
                if (host.length() == 0 || code.length() != 8) { Notice.show(a, "Type the address and the 8-letter code"); return; }
                Notice.show(a, "Syncing…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        String said = "Synced with the other phone";
                        try {
                            SyncManager.join(a, host, port, code);
                        } catch (javax.crypto.AEADBadTagException e) {
                            said = "Wrong code";
                        } catch (java.io.IOException e) {
                            said = "Could not reach the other phone";
                        } catch (Exception e) {
                            said = "Sync failed";
                        }
                        final String message = said;
                        a.runOnUiThread(new Runnable() {
                            @Override public void run() { Notice.show(a, message); }
                        });
                    }
                }).start();
            }
        });
    }
}
