package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Import Spotify playlist (SpotifyImportAlert): the original's frosted alert card with a centred title and
 * description, a pill field for the link, the language preference chips, then Import / Cancel rows under a hairline.
 * While it works the description line is the status ("Matching songs 12 of 40"); songs that matched nothing are
 * listed once the playlist is made, with a Done row.
 */
public final class SpotifyImportDialog {

    public interface Host {
        /** The songs are matched: make the playlist. */
        void onImported(String title, List<Song> songs);
    }

    private static final String[] LANGUAGES = {"Tamil", "Telugu", "Kannada", "Malayalam", "Hindi", "English",
            "Multilingual", "No Preference", "Manual / Other"};
    private static final int SURFACE = 0xFF1C1C1E, TEXT = 0xFFFFFFFF, MUTED = 0x99FFFFFF, FIELD = 0x26FFFFFF,
            RULE = 0x24FFFFFF, ERROR = 0xFFFF453A;

    private final Activity a;
    private final int accent;
    private final Host host;
    private Dialog dialog;
    private LinearLayout card;
    private LinearLayout body;
    private LinearLayout actions;
    private TextView desc;
    private EditText link, custom;
    private TextView importBtn, cancelBtn;
    private final TextView[] chips = new TextView[LANGUAGES.length];
    private String lang = "No Preference";
    private boolean working;

    private SpotifyImportDialog(Activity a, int accent, Host host) {
        this.a = a;
        this.accent = accent;
        this.host = host;
    }

    public static void show(Activity a, int accent, Host host) {
        new SpotifyImportDialog(a, accent, host).open();
    }

    private int dp(int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int fill, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        g.setStroke(1, 0x22FFFFFF);
        return g;
    }

    private TextView label(String t, int size, int color, boolean bold) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setTypeface(Fonts.of(v.getContext(), bold ? 600 : 400));
        return v;
    }

    private void open() {
        dialog = GlassDialogSurface.create(a);

        card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);

        body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(16), dp(19), dp(16), dp(19));
        ScrollView scroll = new IosScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        card.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        actions = new LinearLayout(a);
        actions.setOrientation(LinearLayout.VERTICAL);
        card.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        buildInput();

        Window w = dialog.getWindow();
        if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        // the same liquid-glass card and pop as every other alert; a tap outside does nothing here
        GlassDialogSurface.show(dialog, card, 14f, 270f, false, 0x14000000);
        dialog.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface d, int code, android.view.KeyEvent e) {
                if (code == android.view.KeyEvent.KEYCODE_BACK && e.getAction() == android.view.KeyEvent.ACTION_UP) {
                    if (!working) close();
                    return true;
                }
                return false;
            }
        });
    }

    private void close() {
        try { GlassDialogSurface.close(dialog); } catch (Throwable t) { try { dialog.dismiss(); } catch (Throwable ignored) { } }
    }

    // ------------------------------------------------------------ the form

    private void buildInput() {
        body.removeAllViews();
        actions.removeAllViews();
        TextView title = label("Import Spotify playlist", 17, TEXT, true);
        Fonts.title(title, 700);
        title.setGravity(Gravity.CENTER);
        body.addView(title, new LinearLayout.LayoutParams(-1, -2));

        desc = label("Paste a public playlist link. Songs are matched on YouTube Music and saved on this device.", 13, TEXT, false);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams dp1 = new LinearLayout.LayoutParams(-1, -2);
        dp1.topMargin = dp(4);
        dp1.bottomMargin = dp(14);
        body.addView(desc, dp1);

        link = pill("open.spotify.com/playlist/…", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int s, int c, int n) { }
            @Override public void onTextChanged(CharSequence x, int s, int b, int c) { fieldChanged(); }
            @Override public void afterTextChanged(Editable e) { }
        });
        body.addView(link, new LinearLayout.LayoutParams(-1, dp(40)));
        link.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                if (id == EditorInfo.IME_ACTION_DONE) { if (canStart()) start(); return true; }
                return false;
            }
        });

        TextView pref = label("Language preference", 12, MUTED, false);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
        pp.topMargin = dp(14);
        pp.bottomMargin = dp(6);
        body.addView(pref, pp);

        Flow flow = new Flow(a, dp(6));
        for (int i = 0; i < LANGUAGES.length; i++) {
            final String name = LANGUAGES[i];
            TextView c = label(name, 11, MUTED, false);
            c.setPadding(dp(10), dp(6), dp(10), dp(6));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (working) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    lang = name;
                    paintChips();
                    if (custom != null) custom.setVisibility("Manual / Other".equals(lang) ? View.VISIBLE : View.GONE);
                }
            });
            chips[i] = c;
            flow.addView(c);
        }
        body.addView(flow, new LinearLayout.LayoutParams(-1, -2));
        custom = pill("e.g. Punjabi, Marathi, Korean…", InputType.TYPE_CLASS_TEXT);
        custom.setVisibility(View.GONE);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, dp(40));
        cp.topMargin = dp(8);
        body.addView(custom, cp);
        paintChips();

        actions.addView(rule());
        importBtn = action("Import", true);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (canStart()) { Haptics.play(v, Haptics.Haptic.TAP); start(); } }
        });
        actions.addView(importBtn, new LinearLayout.LayoutParams(-1, dp(44)));
        actions.addView(rule());
        cancelBtn = action("Cancel", false);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (!working) close(); }
        });
        actions.addView(cancelBtn, new LinearLayout.LayoutParams(-1, dp(44)));
        fieldChanged();
    }

    private EditText pill(String hint, int type) {
        EditText e = new EditText(a);
        e.setBackground(round(FIELD, dp(11)));
        e.setPadding(dp(12), 0, dp(12), 0);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setImeOptions(EditorInfo.IME_ACTION_DONE);
        e.setGravity(Gravity.CENTER_VERTICAL);
        return e;
    }

    private View rule() {
        View v = new View(a);
        v.setBackgroundColor(RULE);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2)));
        return v;
    }

    /** An alert row: the whole row washes while pressed, as on iOS. */
    private TextView action(String text, boolean bold) {
        final TextView b = label(text, 17, accent, bold);
        b.setGravity(Gravity.CENTER);
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (!v.isEnabled()) return false;
                int act = e.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) v.setBackgroundColor(0x17FFFFFF);
                else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) v.setBackgroundColor(Color.TRANSPARENT);
                return false;
            }
        });
        return b;
    }

    private void paintChips() {
        for (int i = 0; i < chips.length; i++) {
            boolean on = LANGUAGES[i].equals(lang);
            chips[i].setBackground(round(on ? accent : FIELD, dp(20)));
            chips[i].setTextColor(on ? Color.WHITE : MUTED);
        }
    }

    private boolean canStart() {
        return !working && link != null && link.getText().toString().trim().length() > 0;
    }

    private void fieldChanged() {
        if (importBtn != null) {
            boolean ok = canStart();
            importBtn.setEnabled(ok);
            importBtn.setAlpha(ok ? 1f : 0.4f);
        }
        if (desc != null && desc.getTag() != null) {
            // typing again clears an error
            desc.setTag(null);
            desc.setTextColor(TEXT);
            desc.setText("Paste a public playlist link. Songs are matched on YouTube Music and saved on this device.");
        }
    }

    private void status(String text, int color) {
        desc.setText(text);
        desc.setTextColor(color);
    }

    // ------------------------------------------------------------ importing

    private void start() {
        final String id = SpotifyApi.extractPlaylistId(link.getText().toString());
        if (id == null) {
            status("That isn't a Spotify playlist link.", ERROR);
            desc.setTag("err");
            return;
        }
        String effective = lang;
        if ("Manual / Other".equals(lang)) {
            String c = custom.getText().toString().trim();
            effective = c.length() == 0 ? null : c;
        } else if ("No Preference".equals(lang) || "Multilingual".equals(lang)) {
            effective = null;
        }
        working = true;
        link.setEnabled(false);
        custom.setEnabled(false);
        cancelBtn.setEnabled(false);
        cancelBtn.setAlpha(0.4f);
        fieldChanged();
        status("Reading the Spotify playlist…", accent);
        SpotifyApi.importPublic(a, id, effective, new SpotifyApi.ImportListener() {
            @Override public void onStatus(String text) {
                if (working) status(text, accent);
            }
            @Override public void onDone(String title, List<Song> songs, List<SpotifyApi.Track> missed) {
                working = false;
                host.onImported(title, songs);
                if (missed.isEmpty()) close(); else showMissed(missed);
            }
            @Override public void onError(Exception e) {
                working = false;
                link.setEnabled(true);
                custom.setEnabled(true);
                cancelBtn.setEnabled(true);
                cancelBtn.setAlpha(1f);
                String m = e.getMessage();
                status("Couldn't import the playlist: " + (m == null ? "" : m), ERROR);
                desc.setTag("err");
                importBtn.setEnabled(canStart());
                importBtn.setAlpha(canStart() ? 1f : 0.4f);
            }
        });
    }

    private void showMissed(List<SpotifyApi.Track> missed) {
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    a.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(link.getWindowToken(), 0);
        } catch (Throwable ignored) { }
        body.removeAllViews();
        actions.removeAllViews();
        TextView title = label("Import Spotify playlist", 17, TEXT, true);
        Fonts.title(title, 700);
        title.setGravity(Gravity.CENTER);
        body.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = label(missed.size() + (missed.size() == 1 ? " song wasn't" : " songs weren't") + " found on YouTube Music", 13, TEXT, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(4);
        sp.bottomMargin = dp(10);
        body.addView(sub, sp);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(8), dp(12), dp(8));
        for (int i = 0; i < missed.size(); i++) {
            SpotifyApi.Track t = missed.get(i);
            String line = t.artist == null || t.artist.trim().length() == 0 ? t.title : t.title + " · " + t.artist;
            TextView row = label(line, 12, MUTED, false);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            if (i > 0) rp.topMargin = dp(6);
            list.addView(row, rp);
        }
        ScrollView box = new IosScrollView(a);
        box.setBackground(round(FIELD, dp(10)));
        box.setClipToOutline(true);
        box.addView(list, new ViewGroup.LayoutParams(-1, -2));
        body.addView(box, new LinearLayout.LayoutParams(-1, Math.min(dp(200), dp(28) + missed.size() * dp(24))));
        actions.addView(rule());
        TextView done = action("Done", true);
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { close(); }
        });
        actions.addView(done, new LinearLayout.LayoutParams(-1, dp(44)));
        Fonts.tree(card);
    }

    /** Chips that wrap onto new lines. */
    private static final class Flow extends ViewGroup {
        private final int gap;

        Flow(Activity a, int gap) {
            super(a);
            this.gap = gap;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int maxW = MeasureSpec.getSize(wSpec);
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED);
                int w = c.getMeasuredWidth(), h = c.getMeasuredHeight();
                if (x > 0 && x + w > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                x += w + gap;
                rowH = Math.max(rowH, h);
            }
            setMeasuredDimension(maxW, y + rowH);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int maxW = r - l;
            int x = 0, y = 0, rowH = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View c = getChildAt(i);
                int w = c.getMeasuredWidth(), h = c.getMeasuredHeight();
                if (x > 0 && x + w > maxW) { x = 0; y += rowH + gap; rowH = 0; }
                c.layout(x, y, x + w, y + h);
                x += w + gap;
                rowH = Math.max(rowH, h);
            }
        }
    }
}
