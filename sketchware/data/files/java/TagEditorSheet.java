package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * "Edit tags" for a song on this phone: title, artist, album and cover, in the same glass sheet the new-playlist
 * sheet uses. Saved through {@link TagStore} (the file itself is not rewritten). The cover is picked with the
 * system picker; DialActivity hands the result to {@link #onActivityResult}.
 */
public final class TagEditorSheet {
    private TagEditorSheet() { }

    public static final int REQ_COVER = 7702;

    private static Activity curAct;
    private static Song curSong;
    private static ImageView curThumb;
    private static File pendingCover;     // a picked cover, copied but not saved yet
    private static boolean removeCover;

    private static int dp(Activity a, int v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static EditText field(final Activity a, LinearLayout sheet, String label, String initial) {
        TextView l = new TextView(a);
        l.setText(label);
        l.setTextColor(0xA6FFFFFF);
        l.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(a, 24), dp(a, 14), dp(a, 24), dp(a, 4));
        sheet.addView(l, lp);

        GradientDrawable fb = new GradientDrawable();
        fb.setColor(0x26FFFFFF);
        fb.setCornerRadius(dp(a, 11));
        EditText input = new EditText(a);
        input.setBackground(fb);
        input.setTextColor(Color.WHITE);
        input.setTextSize(16);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        input.setPadding(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
        if (initial != null) input.setText(initial);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(-1, -2);
        ip.setMargins(dp(a, 22), 0, dp(a, 22), 0);
        sheet.addView(input, ip);
        return input;
    }

    private static TextView pill(Activity a, String text, int fill, int color) {
        TextView b = new TextView(a);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(16);
        b.setTypeface(Fonts.of(b.getContext(), 600));
        b.setTextColor(color);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(a, 24));
        g.setColor(fill);
        b.setBackground(g);
        return b;
    }

    public static void show(final Activity a, final int accent, final Song song, final Runnable saved) {
        if (song == null || song.remote) return;
        curAct = a;
        curSong = song;
        pendingCover = null;
        removeCover = false;

        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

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
        head.setPadding(dp(a, 22), dp(a, 16), dp(a, 22), dp(a, 4));
        TextView t = new TextView(a);
        t.setText("Edit tags");
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        Fonts.title(t, 500);
        head.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView s = new TextView(a);
        s.setText("Saved in Dial. The music file itself is not changed.");
        s.setTextColor(0xA6FFFFFF);
        s.setTextSize(13);
        head.addView(s, new LinearLayout.LayoutParams(-1, -2));
        sheet.addView(head, new LinearLayout.LayoutParams(-1, -2));

        final EditText title = field(a, sheet, "Title", song.title);
        final EditText artist = field(a, sheet, "Artist", song.artist);
        final EditText album = field(a, sheet, "Album", song.album);

        // cover row
        LinearLayout cover = new LinearLayout(a);
        cover.setOrientation(LinearLayout.HORIZONTAL);
        cover.setGravity(Gravity.CENTER_VERTICAL);
        curThumb = new ImageView(a);
        curThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable tb = new GradientDrawable();
        tb.setColor(0x26FFFFFF);
        tb.setCornerRadius(dp(a, 10));
        curThumb.setBackground(tb);
        curThumb.setClipToOutline(true);
        curThumb.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(a, 10));
            }
        });
        cover.addView(curThumb, new LinearLayout.LayoutParams(dp(a, 64), dp(a, 64)));
        ArtLoader.load(a, song, ArtLoader.S_ROW, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) { if (curThumb != null && pendingCover == null && b != null) curThumb.setImageBitmap(b); }
        });
        LinearLayout btns = new LinearLayout(a);
        btns.setOrientation(LinearLayout.VERTICAL);
        TextView change = new TextView(a);
        change.setText("Change cover");
        change.setTextColor(accent);
        change.setTextSize(16);
        change.setPadding(dp(a, 14), dp(a, 6), dp(a, 8), dp(a, 6));
        btns.addView(change, new LinearLayout.LayoutParams(-2, -2));
        TextView drop = new TextView(a);
        drop.setText("Remove custom cover");
        drop.setTextColor(0xFFFF453A);
        drop.setTextSize(14);
        drop.setPadding(dp(a, 14), dp(a, 6), dp(a, 8), dp(a, 6));
        drop.setVisibility(TagStore.coverPath(song.id) != null ? View.VISIBLE : View.GONE);
        btns.addView(drop, new LinearLayout.LayoutParams(-2, -2));
        cover.addView(btns, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.setMargins(dp(a, 22), dp(a, 18), dp(a, 22), 0);
        sheet.addView(cover, cp);

        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    in.setType("image/*");
                    in.addCategory(Intent.CATEGORY_OPENABLE);
                    a.startActivityForResult(in, REQ_COVER);
                } catch (Throwable e) {
                    Notice.show(a, "No file picker found");
                }
            }
        });
        drop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                removeCover = true;
                pendingCover = null;
                curThumb.setImageDrawable(null);
                Notice.show(a, "Cover goes back to the file's own when you save");
            }
        });

        final TextView save = pill(a, "Save", accent, Color.WHITE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(a, 48));
        sp.setMargins(dp(a, 22), dp(a, 22), dp(a, 22), 0);
        sheet.addView(save, sp);

        boolean edited = TagStore.has(a, song.id);
        final TextView reset = new TextView(a);
        reset.setText("Reset to the file's tags");
        reset.setGravity(Gravity.CENTER);
        reset.setTextSize(15);
        reset.setTextColor(0xFFFF453A);
        reset.setVisibility(edited ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(a, 44));
        rp.setMargins(dp(a, 22), dp(a, 6), dp(a, 22), 0);
        sheet.addView(reset, rp);
        View pad = new View(a);
        sheet.addView(pad, new LinearLayout.LayoutParams(-1, dp(a, 26)));

        final FrameLayout host = new FrameLayout(a);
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
        ScrollView scroll = new IosScrollView(a);
        scroll.setFillViewport(false);
        scroll.addView(sheet, new ViewGroup.LayoutParams(-1, -2));
        glassSheet.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
        host.addView(glassSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        host.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(a, dialog, glassSheet, title); }
        });
        sheet.setClickable(true);
        dialog.setContentView(host);
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                curThumb = null;
                curAct = null;
                curSong = null;
                if (pendingCover != null) { try { pendingCover.delete(); } catch (Throwable ignored) { } pendingCover = null; }
            }
        });

        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String nt = title.getText().toString().trim();
                if (nt.length() == 0) { Notice.show(a, "The title can't be empty"); return; }
                TagStore.Edit e = new TagStore.Edit();
                TagStore.Edit old = TagStore.load(a).get(Long.valueOf(song.id));
                e.title = nt;
                e.artist = artist.getText().toString().trim();
                e.album = album.getText().toString().trim();
                e.cover = old == null ? "" : old.cover;
                if (removeCover) {
                    try { TagStore.coverFile(a, song.id).delete(); } catch (Throwable ignored) { }
                    e.cover = "";
                }
                if (pendingCover != null) {
                    File dst = TagStore.coverFile(a, song.id);
                    try { dst.delete(); } catch (Throwable ignored) { }
                    if (pendingCover.renameTo(dst)) e.cover = dst.getAbsolutePath();
                    pendingCover = null;
                }
                TagStore.save(a, song.id, e);
                dismiss(a, dialog, glassSheet, title);
                Notice.show(a, "Tags saved");
                if (saved != null) saved.run();
            }
        });
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                TagStore.reset(a, song.id);
                dismiss(a, dialog, glassSheet, title);
                Notice.show(a, "Back to the file's tags");
                if (saved != null) saved.run();
            }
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
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        Fonts.tree(host);
        dialog.show();
        glassSheet.setTranslationY(dp(a, 500));
        glassSheet.animate().translationY(0f).setDuration(300).setInterpolator(new DecelerateInterpolator(2f)).start();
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

    /** The picker came back: the image is shrunk and copied now, and only becomes the cover on Save. */
    public static void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_COVER || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        final Activity a = curAct;
        final Song song = curSong;
        if (a == null || song == null) return;
        final Uri uri = data.getData();
        new Thread(new Runnable() {
            @Override public void run() {
                InputStream in = null;
                FileOutputStream out = null;
                Bitmap bmp = null;
                File tmp = null;
                try {
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    in = a.getContentResolver().openInputStream(uri);
                    android.graphics.BitmapFactory.decodeStream(in, null, o);
                    in.close();
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= 1024 && o.outHeight / (sample * 2) >= 1024) sample *= 2;
                    o.inJustDecodeBounds = false;
                    o.inSampleSize = sample;
                    in = a.getContentResolver().openInputStream(uri);
                    bmp = android.graphics.BitmapFactory.decodeStream(in, null, o);
                    if (bmp == null) throw new Exception("not an image");
                    tmp = new File(TagStore.coverFile(a, song.id).getParentFile(), "pending.jpg");
                    out = new FileOutputStream(tmp);
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, out);
                    out.flush();
                } catch (Throwable e) {
                    final boolean bad = true;
                    a.runOnUiThread(new Runnable() { @Override public void run() { if (bad) Notice.show(a, "Could not read that image"); } });
                    return;
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignored) { }
                    try { if (out != null) out.close(); } catch (Throwable ignored) { }
                }
                final File done = tmp;
                final Bitmap shown = bmp;
                a.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (curThumb == null) { try { done.delete(); } catch (Throwable ignored) { } return; }
                        pendingCover = done;
                        removeCover = false;
                        curThumb.setImageBitmap(shown);
                    }
                });
            }
        }).start();
    }
}
