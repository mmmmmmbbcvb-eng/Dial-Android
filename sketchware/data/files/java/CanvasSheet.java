package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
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
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * "Search for music video" (the original's Song fixes): a glass sheet with a search field already holding the
 * song's name, and the videos found under it. Picking one makes it the song's Canvas for good (CanvasStore).
 */
public final class CanvasSheet {
    private CanvasSheet() { }

    private static int dp(Activity a, int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static String fmt(long ms) {
        long s = Math.max(0L, ms / 1000L);
        long h = s / 3600L, m = (s % 3600L) / 60L, r = s % 60L;
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, r)
                : String.format(java.util.Locale.US, "%d:%02d", m, r);
    }

    /** What the sheet searches for and what a pick does. */
    public interface SongPick { void onPick(Song picked); }

    /** "Search for music video": the picked video becomes the song's Canvas. */
    public static void show(final Activity a, final int accent, final Song song, final Runnable onPicked) {
        show(a, accent, song, false, null, onPicked);
    }

    /** "Incorrect song version": a search of songs; the pick plays in place of the song, from now on. */
    public static void showSongs(final Activity a, final int accent, final Song song, SongPick pick, final Runnable onPicked) {
        show(a, accent, song, true, pick, onPicked);
    }

    private static void show(final Activity a, final int accent, final Song song, final boolean songs, final SongPick songPick, final Runnable onPicked) {
        final String current = songs ? song.videoId : (CanvasStore.activeId(a, song));
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final boolean[] dead = {false};
        final int[] token = {0};

        final LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        final float r = dp(a, 24);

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
        head.setPadding(dp(a, 22), dp(a, 16), dp(a, 22), dp(a, 12));
        TextView t = new TextView(a);
        t.setText(songs ? "Incorrect song version" : "Search for music video");
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        Fonts.title(t, 500);
        head.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView s = new TextView(a);
        s.setText(songs ? "Pick the song that should play here. It plays in its place from now on."
                : "Pick the music video to show as this song's Canvas. It's kept for this song from now on.");
        s.setTextColor(0xA6FFFFFF);
        s.setTextSize(13);
        s.setPadding(0, dp(a, 4), 0, 0);
        head.addView(s, new LinearLayout.LayoutParams(-1, -2));
        sheet.addView(head, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout field = new LinearLayout(a);
        field.setOrientation(LinearLayout.HORIZONTAL);
        field.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable fb = new GradientDrawable();
        fb.setColor(0x26FFFFFF);
        fb.setCornerRadius(dp(a, 24));
        field.setBackground(fb);
        field.setPadding(dp(a, 12), dp(a, 2), dp(a, 8), dp(a, 2));
        final EditText input = new EditText(a);
        input.setBackground(null);
        input.setHint("Search");
        input.setHintTextColor(0xA6FFFFFF);
        input.setTextColor(Color.WHITE);
        input.setTextSize(15);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(0, dp(a, 8), 0, dp(a, 8));
        String initial = ((song.title == null ? "" : song.title) + " " + (song.artist == null ? "" : song.artist)).trim();
        input.setText(initial);
        input.setSelection(initial.length());
        field.addView(input, new LinearLayout.LayoutParams(0, -2, 1f));
        final ImageView clear = new ImageView(a);
        clear.setImageResource(R.drawable.ic_close);
        clear.setColorFilter(0xA6FFFFFF);
        clear.setPadding(dp(a, 5), dp(a, 5), dp(a, 5), dp(a, 5));
        field.addView(clear, new LinearLayout.LayoutParams(dp(a, 28), dp(a, 28)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.setMargins(dp(a, 22), dp(a, 4), dp(a, 22), dp(a, 8));
        sheet.addView(field, fp);

        View rule = new View(a);
        rule.setBackgroundColor(0x24FFFFFF);
        sheet.addView(rule, new LinearLayout.LayoutParams(-1, Math.max(1, dp(a, 1) / 2)));

        // the results, in a fixed-height area so the sheet does not jump while it loads
        final FrameLayout body = new FrameLayout(a);
        int screenH = a.getResources().getDisplayMetrics().heightPixels;
        sheet.addView(body, new LinearLayout.LayoutParams(-1, Math.round(screenH * 0.72f)));
        final ScrollView scroll = new IosScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(a, 14), dp(a, 6), dp(a, 14), dp(a, 20));
        scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        final ProgressBar spin = new ProgressBar(a);
        spin.setIndeterminate(true);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(a, 28), dp(a, 28), Gravity.CENTER);
        body.addView(spin, sp);
        final TextView empty = new TextView(a);
        empty.setTextColor(0xA6FFFFFF);
        empty.setTextSize(14);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        body.addView(empty, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        final View[] glassTarget = new View[1];
        final Runnable close = new Runnable() {
            @Override public void run() {
                dead[0] = true;
                try {
                    InputMethodManager imm = (InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                } catch (Throwable ignored) { }
                View target = glassTarget[0] != null ? glassTarget[0] : sheet;
                target.animate().translationY(target.getHeight()).setDuration(200).withEndAction(new Runnable() {
                    @Override public void run() { try { dialog.dismiss(); } catch (Throwable ignored) { } }
                }).start();
            }
        };

        final Runnable search = new Runnable() {
            @Override public void run() {
                final String q = input.getText().toString().trim();
                if (q.length() == 0) return;
                final int mine = ++token[0];
                list.removeAllViews();
                empty.setVisibility(View.GONE);
                spin.setVisibility(View.VISIBLE);
                try {
                    InputMethodManager imm = (InputMethodManager) a.getSystemService(Activity.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
                } catch (Throwable ignored) { }
                YtMusic.Cb<Object[]> answer = new YtMusic.Cb<Object[]>() {
                    @Override public void onResult(Object[] value) {
                        if (dead[0] || mine != token[0] || a.isFinishing()) return;
                        spin.setVisibility(View.GONE);
                        YtMusic.AllResult res = (YtMusic.AllResult) value[1];
                        List<Song> found = songs ? res.songs : res.videos;
                        fill(a, list, found, song, current, songs, songPick, close, onPicked);
                        if (found.isEmpty()) {
                            empty.setText("Nothing found");
                            empty.setVisibility(View.VISIBLE);
                        }
                    }

                    @Override public void onError(Exception e) {
                        if (dead[0] || mine != token[0] || a.isFinishing()) return;
                        spin.setVisibility(View.GONE);
                        empty.setText("Couldn't search right now");
                        empty.setVisibility(View.VISIBLE);
                    }
                };
                if (songs) YtMusic.filteredAsync(q, YtMusic.F_SONGS, answer);
                else YtMusic.videosAsync(q, answer);
            }
        };

        clear.setVisibility(input.getText().length() > 0 ? View.VISIBLE : View.GONE);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a1, int b, int c) { }
            @Override public void onTextChanged(CharSequence x, int a1, int b, int c) {
                clear.setVisibility(input.getText().length() > 0 ? View.VISIBLE : View.GONE);
            }
            @Override public void afterTextChanged(Editable e) { }
        });
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { input.setText(""); }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, android.view.KeyEvent e) {
                if (id == EditorInfo.IME_ACTION_SEARCH) { search.run(); return true; }
                return false;
            }
        });

        FrameLayout host = new FrameLayout(a);
        final FrameLayout glassSheet = new FrameLayout(a);
        glassTarget[0] = glassSheet;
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
            @Override public void onClick(View v) { close.run(); }
        });
        sheet.setClickable(true);
        Fonts.tree(host);
        dialog.setContentView(host);
        dialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
            @Override public void onCancel(android.content.DialogInterface d) { dead[0] = true; }
        });
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) { dead[0] = true; }
        });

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
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        dialog.show();
        glassSheet.setTranslationY(dp(a, 500));
        glassSheet.animate().translationY(0f).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
        search.run();
    }

    private static void fill(final Activity a, LinearLayout list, List<Song> videos, final Song song, String current,
                             final boolean songs, final SongPick songPick, final Runnable close, final Runnable onPicked) {
        for (int i = 0; i < videos.size(); i++) {
            final Song v = videos.get(i);
            if (v.videoId == null) continue;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(a, 8), dp(a, 8), dp(a, 8), dp(a, 8));

            final ImageView thumb = new ImageView(a);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(0x26FFFFFF);
            tb.setCornerRadius(dp(a, 6));
            thumb.setBackground(tb);
            thumb.setClipToOutline(true);
            thumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(a, 6));
                }
            });
            row.addView(thumb, new LinearLayout.LayoutParams(dp(a, 44), dp(a, 44)));
            ArtLoader.load(a, v, ArtLoader.S_ROW, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (b != null && !a.isFinishing()) thumb.setImageBitmap(b);
                }
            });

            LinearLayout texts = new LinearLayout(a);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView title = new TextView(a);
            title.setText(v.title);
            title.setTextColor(Color.WHITE);
            title.setTextSize(14);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title, new LinearLayout.LayoutParams(-1, -2));
            TextView by = new TextView(a);
            by.setText(v.artist == null ? "" : v.artist);
            by.setTextColor(0xA6FFFFFF);
            by.setTextSize(12);
            by.setSingleLine(true);
            by.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(by, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.leftMargin = dp(a, 12);
            row.addView(texts, tp);

            boolean here = current != null && current.equals(v.videoId);
            if (here) {
                ImageView tick = new ImageView(a);
                tick.setImageResource(R.drawable.ic_fix_check);
                tick.setColorFilter(0xFFFFFFFF);
                LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(dp(a, 22), dp(a, 22));
                kp.rightMargin = dp(a, 4);
                row.addView(tick, kp);
                title.setTypeface(Fonts.of(a, 700));
            }
            TextView dur = new TextView(a);
            dur.setText(v.duration > 0 ? fmt(v.duration) : "");
            dur.setTextColor(0xA6FFFFFF);
            dur.setTextSize(12);
            LinearLayout.LayoutParams dpm = new LinearLayout.LayoutParams(-2, -2);
            dpm.leftMargin = dp(a, 10);
            row.addView(dur, dpm);

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    Haptics.play(view, Haptics.Haptic.SELECT);
                    close.run();
                    if (songs) {
                        if (songPick != null && !v.videoId.equals(song.videoId)) songPick.onPick(v);
                        return;
                    }
                    CanvasStore.set(a, song, v.videoId);
                    CanvasStore.forgetOffset(a, v.videoId, song);
                    if (onPicked != null) onPicked.run();
                }
            });
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        Fonts.tree(list);
    }
}
