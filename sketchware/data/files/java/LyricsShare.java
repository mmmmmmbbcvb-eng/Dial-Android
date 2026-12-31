package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The picked lyric lines as a share card, ported from the original Dial (LyricsShare.kt, LyricsShareCard.kt and
 * AndroidLyricsShareSheet.kt).
 *
 * The card is drawn, not screenshotted: the verse in the panel's own face (SF Pro Heavy, tight tracking), the
 * "dial." mark top right, the sleeve and song under it, all on a backdrop mixed from the sleeve. It is only as
 * tall as its words need (so a chorus is a strip, a verse is a tall sheet) and never past 1080x1920. "Make it a
 * story" pads it out to the full 9:16 frame. Text is laid out with StaticLayout so Arabic, Persian and Hebrew
 * lines are shaped and aligned right-to-left, exactly as they read in the panel.
 */
public final class LyricsShare {
    private LyricsShare() { }

    /** How much text one card holds, in characters (the original's SHARE_CARD_CHAR_BUDGET). */
    public static final int CARD_CHAR_BUDGET = 250;

    /** One picked passage; {@code gap} is the "(...)" that stands for lines skipped between two picked ones. */
    public static final class Line {
        public final String text;
        public final boolean gap;

        public Line(String text, boolean gap) {
            this.text = text == null ? "" : text;
            this.gap = gap;
        }

        public static Line of(String text) { return new Line(text, false); }

        public static Line gap() { return new Line("", true); }
    }

    // ================================================================ the sheet

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    /** Opens the "Share lyrics" sheet for [lines] of [song]: preview, Make it a story, Save, Share. */
    public static void show(final Activity a, final Song song, final List<Line> lines) {
        if (a == null || song == null || lines == null || lines.isEmpty()) return;
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final LinearLayout sheet = new LinearLayout(a);
        sheet.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1C1C1E);
        float r = dp(a, 28);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        final float sheetR = r;   // the sheet itself is plain; the glass below it is cut to this rounded top

        View handle = new View(a);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0x4DFFFFFF);
        hb.setCornerRadius(dp(a, 3));
        handle.setBackground(hb);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 5));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.topMargin = dp(a, 10);
        sheet.addView(handle, hp);

        TextView heading = new TextView(a);
        heading.setText("Share lyrics");
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(24);
        Fonts.title(heading, 700);
        LinearLayout.LayoutParams headP = new LinearLayout.LayoutParams(-1, -2);
        headP.setMargins(dp(a, 22), dp(a, 18), dp(a, 22), 0);
        sheet.addView(heading, headP);

        TextView sub = new TextView(a);
        sub.setText("The lines you picked, laid out on a card with the cover.");
        sub.setTextColor(0xB3FFFFFF);
        sub.setTextSize(15);
        sub.setTypeface(Fonts.of(a, 400));
        LinearLayout.LayoutParams subP = new LinearLayout.LayoutParams(-1, -2);
        subP.setMargins(dp(a, 22), dp(a, 4), dp(a, 22), 0);
        sheet.addView(sub, subP);

        // the preview: the finished bitmap in a frame that follows its shape
        final int screenW = a.getResources().getDisplayMetrics().widthPixels;
        final int screenH = a.getResources().getDisplayMetrics().heightPixels;
        final int maxW = screenW - dp(a, 44);
        final int maxH = Math.round(screenH * 0.40f);
        final FrameLayout previewBox = new FrameLayout(a);
        LinearLayout.LayoutParams pbp = new LinearLayout.LayoutParams(-1, maxH);
        pbp.setMargins(0, dp(a, 16), 0, 0);
        sheet.addView(previewBox, pbp);

        final ImageView preview = new ImageView(a);
        preview.setScaleType(ImageView.ScaleType.FIT_XY);
        final float corner = dp(a, 18);
        preview.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner); }
        });
        preview.setClipToOutline(true);
        preview.setVisibility(View.GONE);
        previewBox.addView(preview, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));

        final ProgressBar spinner = new ProgressBar(a);
        spinner.setIndeterminate(true);
        previewBox.addView(spinner, new FrameLayout.LayoutParams(dp(a, 28), dp(a, 28), Gravity.CENTER));

        final TextView failed = new TextView(a);
        failed.setText("Could not create the picture");
        failed.setTextColor(0xFFFF6B6B);
        failed.setTextSize(14);
        failed.setGravity(Gravity.CENTER);
        failed.setVisibility(View.GONE);
        previewBox.addView(failed, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // "Make it a story"
        final TextView storyLabel = new TextView(a);
        final ImageView storyIcon = new ImageView(a);
        final LinearLayout storyBtn = pill(a, storyLabel, storyIcon, R.drawable.ic_phone, "Make it a story", false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(a, 56));
        sp.setMargins(dp(a, 14), dp(a, 14), dp(a, 14), 0);
        sheet.addView(storyBtn, sp);

        // Save / Share
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView saveLabel = new TextView(a);
        final ImageView saveIcon = new ImageView(a);
        final LinearLayout saveBtn = pill(a, saveLabel, saveIcon, R.drawable.ic_download, "Save", false);
        final TextView shareLabel = new TextView(a);
        final ImageView shareIcon = new ImageView(a);
        final LinearLayout shareBtn = pill(a, shareLabel, shareIcon, R.drawable.ic_share, "Share", true);
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, dp(a, 56), 1f);
        l1.rightMargin = dp(a, 6);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, dp(a, 56), 1f);
        l2.leftMargin = dp(a, 6);
        row.addView(saveBtn, l1);
        row.addView(shareBtn, l2);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.setMargins(dp(a, 14), dp(a, 10), dp(a, 14), dp(a, 22));
        sheet.addView(row, rp);

        final State st = new State();
        final Runnable[] render = new Runnable[1];

        render[0] = new Runnable() {
            @Override public void run() {
                st.bitmap = null;
                st.savedUri = null;
                final int ticket = ++st.ticket;
                preview.setVisibility(View.GONE);
                failed.setVisibility(View.GONE);
                spinner.setVisibility(View.VISIBLE);
                setEnabled(storyBtn, false);
                setEnabled(saveBtn, false);
                setEnabled(shareBtn, false);
                saveLabel.setText("Save");
                ArtLoader.load(a, song, ArtLoader.S_BIG, new ArtLoader.Callback() {
                    @Override public void onArt(final Bitmap cover) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                Bitmap out = null;
                                try { out = renderCard(a, song, cover, lines, st.story); } catch (Throwable ignored) { }
                                final Bitmap done = out;
                                MAIN.post(new Runnable() {
                                    @Override public void run() {
                                        if (ticket != st.ticket || st.dismissed) return;
                                        spinner.setVisibility(View.GONE);
                                        if (done == null) {
                                            failed.setVisibility(View.VISIBLE);
                                            setEnabled(storyBtn, true);
                                            return;
                                        }
                                        st.bitmap = done;
                                        float ratio = done.getWidth() / (float) done.getHeight();
                                        int w = maxW, h = Math.round(w / ratio);
                                        if (h > maxH) { h = maxH; w = Math.round(h * ratio); }
                                        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.CENTER);
                                        preview.setLayoutParams(lp);
                                        preview.setImageBitmap(done);
                                        preview.setVisibility(View.VISIBLE);
                                        setEnabled(storyBtn, true);
                                        setEnabled(saveBtn, true);
                                        setEnabled(shareBtn, true);
                                    }
                                });
                            }
                        }).start();
                    }
                });
            }
        };

        storyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!storyBtn.isEnabled()) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                st.story = !st.story;
                storyLabel.setText(st.story ? "Back to the card" : "Make it a story");
                storyIcon.setImageResource(st.story ? R.drawable.ic_back : R.drawable.ic_phone);
                render[0].run();
            }
        });

        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Bitmap b = st.bitmap;
                if (b == null || !saveBtn.isEnabled()) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                setEnabled(saveBtn, false);
                new Thread(new Runnable() {
                    @Override public void run() {
                        final Uri u = st.savedUri != null ? st.savedUri : saveToGallery(a, b, song.title);
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                if (st.dismissed || b != st.bitmap) return;
                                if (u != null) {
                                    st.savedUri = u;
                                    saveLabel.setText("Saved!");
                                } else {
                                    saveLabel.setText("Save");
                                    setEnabled(saveBtn, true);
                                    Notice.show(a, "Could not save the picture");
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        shareBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final Bitmap b = st.bitmap;
                if (b == null || !shareBtn.isEnabled()) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                setEnabled(shareBtn, false);
                new Thread(new Runnable() {
                    @Override public void run() {
                        final Uri u = st.savedUri != null ? st.savedUri : saveToGallery(a, b, song.title);
                        MAIN.post(new Runnable() {
                            @Override public void run() {
                                setEnabled(shareBtn, true);
                                if (st.dismissed || b != st.bitmap) return;
                                if (u == null) {
                                    Notice.show(a, "Could not create the picture");
                                    return;
                                }
                                st.savedUri = u;
                                try {
                                    Intent send = new Intent(Intent.ACTION_SEND);
                                    send.setType("image/png");
                                    send.putExtra(Intent.EXTRA_STREAM, u);
                                    send.setClipData(ClipData.newRawUri("lyrics", u));
                                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    a.startActivity(Intent.createChooser(send, "Send your lyrics card"));
                                } catch (Throwable t) {
                                    Notice.show(a, "Could not share the picture");
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        FrameLayout host = new FrameLayout(a);
        // The same liquid glass as the menus and the new-playlist sheet, cut to the sheet's rounded top.
        final FrameLayout glassSheet = new FrameLayout(a);
        glassSheet.setClipToOutline(true);
        glassSheet.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight() + Math.round(sheetR), sheetR);
            }
        });
        View glassSrc = a.findViewById(R.id.dial_root);
        if (glassSrc != null) {
            LiquidGlassSurface glass = new LiquidGlassSurface(a);
            glass.setGlass(24f, 16f);   // SHEET_MIN_BLUR_DP
            glass.setMenu(true, GlassStyle.MENU_SCRIM_DARK);
            glass.setBackdropRoot(glassSrc);
            glassSheet.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        } else {
            glassSheet.setBackgroundColor(0xF01C1C1E);
        }
        glassSheet.addView(sheet, new FrameLayout.LayoutParams(-1, -2));
        host.addView(glassSheet, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        host.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dismiss(dialog, sheet, st); }
        });
        sheet.setClickable(true);
        dialog.setContentView(host);
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) { st.dismissed = true; }
        });

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams p = w.getAttributes();
            p.width = ViewGroup.LayoutParams.MATCH_PARENT;
            p.height = ViewGroup.LayoutParams.MATCH_PARENT;
            p.gravity = Gravity.BOTTOM;
            p.dimAmount = 0.5f;
            w.setAttributes(p);
        }
        dialog.show();
        glassSheet.setTranslationY(dp(a, 520));
        glassSheet.animate().translationY(0f).setDuration(320).setInterpolator(new DecelerateInterpolator(2f)).start();
        render[0].run();
    }

    private static final class State {
        volatile Bitmap bitmap;
        volatile Uri savedUri;
        volatile int ticket;
        boolean story;
        volatile boolean dismissed;
    }

    private static void dismiss(final Dialog dialog, View sheet, State st) {
        st.dismissed = true;
        // the glass wrapper around the sheet is what slides away
        final View target = sheet.getParent() instanceof View ? (View) sheet.getParent() : sheet;
        target.animate().translationY(target.getHeight()).setDuration(200).withEndAction(new Runnable() {
            @Override public void run() { try { dialog.dismiss(); } catch (Throwable ignored) { } }
        }).start();
    }

    private static void setEnabled(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.45f);
    }

    /** A 16dp-cornered action: an icon and a label; the accent one is solid white with dark ink, like the original's Share. */
    private static LinearLayout pill(Activity a, TextView label, ImageView icon, int iconRes, String text, boolean accent) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(a, 18));
        g.setColor(accent ? 0xFFFFFFFF : 0xFF2C2C2E);
        b.setBackground(g);
        int ink = accent ? 0xFF121212 : 0xFFFFFFFF;
        icon.setImageResource(iconRes);
        icon.setColorFilter(ink);
        b.addView(icon, new LinearLayout.LayoutParams(dp(a, 22), dp(a, 22)));
        label.setText(text);
        label.setTextColor(ink);
        label.setTextSize(18);
        label.setTypeface(Fonts.of(a, 700));
        label.setSingleLine(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(a, 10);
        b.addView(label, lp);
        return b;
    }

    // ================================================================ save / share

    /** Writes [bmp] to Pictures/Dial through MediaStore; the Uri it lands at, or null. Call off the main thread. */
    static Uri saveToGallery(Context c, Bitmap bmp, String title) {
        try {
            ContentResolver cr = c.getContentResolver();
            String file = "dial-lyrics-" + System.currentTimeMillis() + ".png";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Images.Media.DISPLAY_NAME, file);
                v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Dial");
                v.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri u = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (u == null) return null;
                OutputStream os = cr.openOutputStream(u);
                if (os == null) return null;
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
                v.clear();
                v.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(u, v, null, null);
                return u;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Dial");
            if (!dir.exists() && !dir.mkdirs()) return null;
            File f = new File(dir, file);
            FileOutputStream os = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
            os.close();
            MediaScannerConnection.scanFile(c, new String[]{f.getAbsolutePath()}, new String[]{"image/png"}, null);
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DATA, f.getAbsolutePath());
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.DISPLAY_NAME, file);
            return cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Throwable t) {
            return null;
        }
    }

    // ================================================================ the card

    private static final int CARD_W = 1080;
    private static final float MAX_CARD_H = 1920f;
    private static final float CARD_MARGIN = 72f;
    private static final int CONTENT_W = Math.round(CARD_W - CARD_MARGIN * 2);

    private static final float LOGO_GAP = 22f, BRAND_SIZE = 64f, MARK_H = 56f;
    private static final float HEADER_BASELINE = 132f, HEADER_BOTTOM = 170f;
    private static final float GAP_ABOVE_BODY = 20f, GAP_BELOW_BODY = 20f;
    private static final float FOOTER_THUMB = 160f, FOOTER_PAD = 96f;
    private static final float[] FIT_LADDER = {96f, 88f, 80f, 72f, 64f, 56f, 50f, 44f, 38f, 32f};
    private static final float TRACKING = -0.7f / 34f;
    private static final float LEAD = 41f / 34f;
    private static final int BRAND_INK = 0xE6FFFFFF;

    private static final boolean[][] MARK_LIT = {
            {false, true, true},
            {false, true, false},
            {true, true, false},
            {true, true, false},
    };

    private static final class Row {
        StaticLayout layout;
        float height, gapBefore;
    }

    private static final class Plan {
        final List<Row> rows = new ArrayList<Row>();
        float content() {
            float t = 0f;
            for (int i = 0; i < rows.size(); i++) t += rows.get(i).gapBefore + rows.get(i).height;
            return t;
        }
    }

    private static StaticLayout layoutOf(String text, TextPaint paint, int width, float lead) {
        Paint.FontMetrics fm = paint.getFontMetrics();
        float natural = fm.descent - fm.ascent + fm.leading;
        return StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setLineSpacing(lead - natural, 1f)
                .build();
    }

    private static Plan planAt(Context c, List<Line> lines, float size) {
        TextPaint primary = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        primary.setTypeface(Fonts.of(c, 800));
        primary.setTextSize(size);
        primary.setColor(Color.WHITE);
        primary.setLetterSpacing(TRACKING);
        TextPaint marker = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        marker.setTypeface(Fonts.of(c, 500));
        marker.setTextSize(size * 0.65f);
        marker.setColor(0x66FFFFFF);

        Plan plan = new Plan();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            Row row = new Row();
            if (line.gap) {
                Paint.FontMetrics fm = marker.getFontMetrics();
                row.layout = layoutOf("(...)", marker, CONTENT_W, fm.descent - fm.ascent);
                row.height = row.layout.getHeight();
                row.gapBefore = size * 0.10f;
            } else {
                String t = line.text.trim();
                if (t.length() == 0) continue;
                row.layout = layoutOf(t, primary, CONTENT_W, size * LEAD);
                row.height = row.layout.getHeight();
                row.gapBefore = plan.rows.isEmpty() ? 0f : size * 0.55f;
            }
            plan.rows.add(row);
        }
        return plan;
    }

    /** The biggest size on the ladder whose rows fit [room]; the bottom rung when none do (the frame then grows). */
    private static Plan fittestPlan(Context c, List<Line> lines, float room) {
        for (int i = 0; i < FIT_LADDER.length; i++) {
            Plan p = planAt(c, lines, FIT_LADDER[i]);
            if (p.content() <= room) return p;
        }
        return planAt(c, lines, FIT_LADDER[FIT_LADDER.length - 1]);
    }

    /** Draws the card. Call off the main thread. */
    static Bitmap renderCard(Context c, Song song, Bitmap cover, List<Line> lines, boolean story) {
        float headTop = HEADER_BOTTOM + GAP_ABOVE_BODY;
        float frameRoom = MAX_CARD_H - FOOTER_THUMB - FOOTER_PAD - GAP_BELOW_BODY - headTop;
        Plan plan = fittestPlan(c, lines, frameRoom);
        float content = plan.content();
        float spare = story ? Math.max(0f, frameRoom - content) : 0f;
        float bodyTop = headTop + spare / 2f;
        float bodyBottom = bodyTop + content;
        float cardH = bodyBottom + spare / 2f + GAP_BELOW_BODY + FOOTER_THUMB + FOOTER_PAD;

        Bitmap bitmap = Bitmap.createBitmap(CARD_W, Math.round(cardH), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawBackdrop(canvas, cover, cardH);

        // header: the 3x4 mark and "dial." in the pixel face, top right
        Paint word = new Paint(Paint.ANTI_ALIAS_FLAG);
        word.setTypeface(pixelFont(c));
        word.setTextSize(BRAND_SIZE);
        word.setColor(BRAND_INK);
        word.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("dial.", CARD_W - CARD_MARGIN, HEADER_BASELINE, word);
        drawDialMark(canvas, CARD_W - CARD_MARGIN - word.measureText("dial.") - LOGO_GAP, HEADER_BASELINE);

        // the passage
        float y = bodyTop;
        for (int i = 0; i < plan.rows.size(); i++) {
            Row row = plan.rows.get(i);
            y += row.gapBefore;
            canvas.save();
            canvas.translate(CARD_MARGIN, y);
            row.layout.draw(canvas);
            canvas.restore();
            y += row.height;
        }

        // footer: sleeve, title, artist
        float thumbY = cardH - FOOTER_PAD - FOOTER_THUMB;
        drawArtwork(canvas, cover, CARD_MARGIN, thumbY, FOOTER_THUMB);
        float textX = CARD_MARGIN + FOOTER_THUMB + 34f;
        float room = CARD_W - CARD_MARGIN - textX;
        TextPaint title = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        title.setTypeface(Fonts.of(c, 700));
        title.setTextSize(50f);
        title.setColor(Color.WHITE);
        canvas.drawText(TextUtils.ellipsize(song.title == null ? "" : ColorUtil.clean(song.title), title, room, TextUtils.TruncateAt.END).toString(),
                textX, thumbY + 74f, title);
        TextPaint artist = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        artist.setTypeface(Fonts.of(c, 400));
        artist.setTextSize(42f);
        artist.setColor(0x99FFFFFF);
        canvas.drawText(TextUtils.ellipsize(song.artist == null ? "" : song.artist, artist, room, TextUtils.TruncateAt.END).toString(),
                textX, thumbY + 132f, artist);
        return bitmap;
    }

    private static Typeface pixelFont(Context c) {
        try {
            Typeface tiny = Typeface.createFromAsset(c.getApplicationContext().getAssets(), "fonts/tiny5_lcd_regular.ttf");
            Fonts.keep(tiny);
            return tiny;
        } catch (Throwable t) {
            return Typeface.DEFAULT_BOLD;
        }
    }

    /** Three columns by four rows of rounded squares, the lit ones tracing the logo, standing on [bottom]. */
    private static void drawDialMark(Canvas canvas, float right, float bottom) {
        float scale = MARK_H / 220f;
        float left = right - 160f * scale;
        float top = bottom - MARK_H;
        Paint lit = new Paint(Paint.ANTI_ALIAS_FLAG);
        lit.setColor(BRAND_INK);
        Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
        dim.setColor(0x33FFFFFF);
        RectF box = new RectF();
        float corner = 8f * scale;
        for (int row = 0; row < MARK_LIT.length; row++) {
            for (int col = 0; col < MARK_LIT[row].length; col++) {
                float x = left + col * 60f * scale;
                float y = top + row * 60f * scale;
                box.set(x, y, x + 40f * scale, y + 40f * scale);
                canvas.drawRoundRect(box, corner, corner, MARK_LIT[row][col] ? lit : dim);
            }
        }
    }

    private static void drawArtwork(Canvas canvas, Bitmap cover, float x, float y, float size) {
        RectF dst = new RectF(x, y, x + size, y + size);
        float radius = size * 0.09f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (cover == null) {
            p.setColor(0x33FFFFFF);
            canvas.drawRoundRect(dst, radius, radius, p);
            return;
        }
        BitmapShader shader = new BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        float s = Math.max(size / cover.getWidth(), size / cover.getHeight());
        Matrix m = new Matrix();
        m.setScale(s, s);
        m.postTranslate(x + (size - cover.getWidth() * s) / 2f, y + (size - cover.getHeight() * s) / 2f);
        shader.setLocalMatrix(m);
        p.setShader(shader);
        canvas.drawRoundRect(dst, radius, radius, p);
    }

    // ---- backdrop: four colours off the sleeve, mixed, with ink weighted to the foot

    private static int[] paletteOf(Bitmap cover) {
        int[] fallback = {0xFF3A1C71, 0xFFD76D77, 0xFF2B5876, 0xFFFFAF7B};
        if (cover == null) return fallback;
        int[] out = new int[4];
        try {
            Bitmap small = Bitmap.createScaledBitmap(cover, 2, 2, true);
            int[] px = {small.getPixel(0, 0), small.getPixel(1, 0), small.getPixel(1, 1), small.getPixel(0, 1)};
            for (int i = 0; i < 4; i++) {
                float[] h = PlayerInk.hsl(px[i]);
                float s = h[1] < 0.08f ? h[1] : Math.max(h[1], 0.55f);
                out[i] = PlayerInk.fromHsl(h[0], Math.min(1f, s), Math.max(0.38f, Math.min(0.56f, h[2])));
            }
            return out;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static void drawBackdrop(Canvas canvas, Bitmap cover, float height) {
        int[] colors = paletteOf(cover);
        float[] base = PlayerInk.hsl(colors[0]);
        canvas.drawColor(PlayerInk.fromHsl(base[0], base[1] * 0.7f, 0.12f));
        float[][] anchors = {{0.20f, 0.16f}, {0.84f, 0.22f}, {0.76f, 0.66f}, {0.18f, 0.78f}};
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (int i = 0; i < 4; i++) {
            float cx = CARD_W * anchors[i][0];
            float cy = height * anchors[i][1];
            float radius = CARD_W * 0.95f;
            paint.setShader(new RadialGradient(cx, cy, radius,
                    new int[]{PlayerInk.alpha(colors[i], 210f / 255f), PlayerInk.alpha(colors[i], 0f)},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius, paint);
        }
        paint.setShader(new LinearGradient(0f, 0f, 0f, height,
                new int[]{0x8C000000, 0x59000000, 0xCC000000},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0f, 0f, CARD_W, height, paint);
        paint.setShader(null);
    }
}
