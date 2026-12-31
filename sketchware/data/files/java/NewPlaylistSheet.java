package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The original's new-playlist sheet (PlaylistPickerSheet, offline): a title with "Saved on this
 * device" under it, a hairline, one rounded name field with a clear button, and a full-width button.
 * Also used to rename.
 */
public final class NewPlaylistSheet {

    public interface Done { void onName(String name); }

    private NewPlaylistSheet() {}

    private static int dp(Activity a, int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    public static void show(final Activity a, final int accent, String heading, String sub, String initial,
                            String action, final Done done) {
        show(a, accent, heading, sub, initial, action, "Playlist name", false, done);
    }

    /** The same sheet for a pasted line (a link or a token): its own hint, no capital letters, no autocorrect. */
    public static void show(final Activity a, final int accent, String heading, String sub, String initial,
                            String action, String hint, boolean pasted, final Done done) {
        show(a, accent, heading, sub, initial, action, hint, pasted, null, done);
    }

    /** With {@code onImport}, an "Import from Spotify" button sits under the main one, as in the original's sheet. */
    public static void show(final Activity a, final int accent, String heading, String sub, String initial,
                            String action, String hint, boolean pasted, final Runnable onImport, final Done done) {
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        final float r = dp(a, 24);

        // Handle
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
        head.setPadding(dp(a, 22), dp(a, 16), dp(a, 22), dp(a, 14));
        TextView t = new TextView(a);
        t.setText(heading);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        Fonts.title(t, 500);
        head.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView s = new TextView(a);
        s.setText(sub);
        s.setTextColor(0xA6FFFFFF);
        s.setTextSize(14);
        head.addView(s, new LinearLayout.LayoutParams(-1, -2));
        sheet.addView(head, new LinearLayout.LayoutParams(-1, -2));

        View rule = new View(a);
        rule.setBackgroundColor(0x24FFFFFF);
        sheet.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(a, 1) / 2)));

        // The name field: 11dp corners, filled, with a clear button once there is text.
        LinearLayout field = new LinearLayout(a);
        field.setOrientation(LinearLayout.HORIZONTAL);
        field.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable fb = new GradientDrawable();
        fb.setColor(0x26FFFFFF);
        fb.setCornerRadius(dp(a, 11));
        field.setBackground(fb);
        field.setPadding(dp(a, 12), dp(a, 4), dp(a, 8), dp(a, 4));
        final EditText input = new EditText(a);
        input.setBackground(null);
        input.setHint(hint);
        input.setHintTextColor(0xA6FFFFFF);
        input.setTextColor(Color.WHITE);
        input.setTextSize(16);
        input.setSingleLine(true);
        input.setInputType(pasted
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setPadding(0, dp(a, 8), 0, dp(a, 8));
        if (initial != null) { input.setText(initial); input.setSelection(initial.length()); }
        field.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        final ImageView clear = new ImageView(a);
        clear.setImageResource(R.drawable.ic_close);
        clear.setColorFilter(0xA6FFFFFF);
        clear.setPadding(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
        field.addView(clear, new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.setMargins(dp(a, 22), dp(a, 16), dp(a, 22), 0);
        sheet.addView(field, fp);

        final TextView button = new TextView(a);
        button.setText(action);
        button.setGravity(Gravity.CENTER);
        button.setTextSize(16);
        button.setTypeface(Fonts.of(button.getContext(), 600));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(a, 48));
        bp.setMargins(dp(a, 22), dp(a, 20), dp(a, 22), onImport == null ? dp(a, 28) : dp(a, 12));
        sheet.addView(button, bp);

        if (onImport != null) {
            LinearLayout imp = new LinearLayout(a);
            imp.setOrientation(LinearLayout.HORIZONTAL);
            imp.setGravity(Gravity.CENTER);
            GradientDrawable ib = new GradientDrawable();
            ib.setCornerRadius(dp(a, 24));
            ib.setColor(0x14FFFFFF);
            ib.setStroke(Math.max(1, dp(a, 1)), 0x33FFFFFF);
            imp.setBackground(ib);
            ImageView logo = new ImageView(a);
            logo.setImageResource(R.drawable.ic_spotify);
            imp.addView(logo, new LinearLayout.LayoutParams(dp(a, 22), dp(a, 22)));
            TextView il = new TextView(a);
            il.setText("Import from Spotify");
            il.setTextColor(Color.WHITE);
            il.setTextSize(15);
            il.setPadding(dp(a, 8), 0, 0, 0);
            imp.addView(il, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, dp(a, 48));
            ip.setMargins(dp(a, 22), 0, dp(a, 22), dp(a, 28));
            sheet.addView(imp, ip);
            imp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    View target = sheet.getParent() instanceof View ? (View) sheet.getParent() : sheet;
                    dismiss(a, dialog, target, input);
                    input.postDelayed(onImport, 230);
                }
            });
        }

        final Runnable paint = new Runnable() {
            @Override public void run() {
                boolean ok = input.getText().toString().trim().length() > 0;
                GradientDrawable g = new GradientDrawable();
                g.setCornerRadius(dp(a, 24));
                g.setColor(ok ? accent : 0x33FFFFFF);
                button.setBackground(g);
                button.setTextColor(ok ? Color.WHITE : 0x66FFFFFF);
                clear.setVisibility(input.getText().length() > 0 ? View.VISIBLE : View.GONE);
            }
        };
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a1, int b, int c) { }
            @Override public void onTextChanged(CharSequence x, int a1, int b, int c) { paint.run(); }
            @Override public void afterTextChanged(Editable e) { }
        });
        paint.run();
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { input.setText(""); }
        });

        final Runnable submit = new Runnable() {
            @Override public void run() {
                String name = input.getText().toString().trim();
                if (name.length() == 0) return;
                // the glass wrapper is built further down; by the time this runs, it is the sheet's parent
                View target = sheet.getParent() instanceof View ? (View) sheet.getParent() : sheet;
                dismiss(a, dialog, target, input);
                done.onName(name);
            }
        };
        button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); submit.run(); }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                if (id == EditorInfo.IME_ACTION_DONE) { submit.run(); return true; }
                return false;
            }
        });

        FrameLayout host = new FrameLayout(a);
        // The sheet is made of the same liquid glass as the menus: glass and the menus' dim under its content,
        // cut to the sheet's rounded top.
        final FrameLayout glassSheet = new FrameLayout(a);
        glassSheet.setClipToOutline(true);
        glassSheet.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight() + Math.round(r), r);
            }
        });
        View src = a.findViewById(R.id.dial_root);
        if (src != null) {
            LiquidGlassSurface glass = new LiquidGlassSurface(a);
            glass.setGlass(24f, 16f);   // SHEET_MIN_BLUR_DP
            glass.setMenu(true, GlassStyle.MENU_SCRIM_DARK);
            glass.setBackdropRoot(src);
            glassSheet.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        } else {
            glassSheet.setBackgroundColor(0xF01C1C1E);
        }
        glassSheet.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
        host.addView(glassSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        host.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(a, dialog, glassSheet, input); }
        });
        sheet.setClickable(true);
        Fonts.tree(host);   // its texts follow the font setting like the other dialogs
        dialog.setContentView(host);

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams p = w.getAttributes();
            p.width = ViewGroup.LayoutParams.MATCH_PARENT;
            p.height = ViewGroup.LayoutParams.MATCH_PARENT;
            p.gravity = Gravity.BOTTOM;
            p.dimAmount = 0.45f;
            w.setAttributes(p);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();

        // Rises from the bottom edge.
        glassSheet.setTranslationY(dp(a, 400));
        glassSheet.animate().translationY(0f).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
        input.requestFocus();
        input.postDelayed(new Runnable() {
            @Override public void run() {
                InputMethodManager imm = (InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(input, 0);
            }
        }, 120);
    }

    private static void dismiss(final Activity a, final Dialog dialog, View sheet, EditText input) {
        try {
            InputMethodManager imm = (InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        } catch (Throwable ignored) { }
        sheet.animate().translationY(sheet.getHeight()).setDuration(200).withEndAction(new Runnable() {
            @Override public void run() { try { dialog.dismiss(); } catch (Throwable ignored) { } }
        }).start();
    }
}
