package com.my.dial;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dial's alert card (SongInfoDialog / AlertScaffold): a 270dp card with 14dp corners, a centred title and
 * the song under it, hairlines between full-width rows - label on the left, value on the right, a small
 * spinner while it loads - and one emphasised "Done" at the foot. Rows: Album, Release date, Plays / views,
 * Likes. Used wherever the app shows Song info.
 */
public final class InfoDialog {
    private InfoDialog() { }

    private static final int RULE = 0x2EFFFFFF;

    /** What the slow lookups bring back; any field may be null. */
    private static final class Info {
        String album, release, views, likes;
        boolean failed;
    }

    public static void show(final Activity act, final Song s, final int accent) {
        if (act == null || act.isFinishing() || s == null) return;
        final float d = act.getResources().getDisplayMetrics().density;
        final Dialog dlg = GlassDialogSurface.create(act);

        // The card itself is plain: GlassDialogSurface puts it in the menus' liquid glass.
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);

        // heading: title, song, artist - centred
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setGravity(Gravity.CENTER_HORIZONTAL);
        head.setPadding((int) (16 * d), (int) (19 * d), (int) (16 * d), (int) (19 * d));
        TextView title = label(act, "Song info", 17, Color.WHITE, true);
        Fonts.title(title, 600);
        title.setGravity(Gravity.CENTER);
        head.addView(title);
        TextView song = label(act, ColorUtil.clean(s.title), 13, Color.WHITE, false);
        song.setGravity(Gravity.CENTER);
        song.setMaxLines(2);
        song.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = (int) (4 * d);
        head.addView(song, sp);
        if (s.artist != null && s.artist.trim().length() > 0) {
            TextView art = label(act, s.artist, 13, 0x99FFFFFF, false);
            art.setGravity(Gravity.CENTER);
            art.setSingleLine(true);
            art.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(art, new LinearLayout.LayoutParams(-1, -2));
        }
        card.addView(head, new LinearLayout.LayoutParams(-1, -2));
        card.addView(rule(act, 0));

        // rows
        LinearLayout rows = new LinearLayout(act);
        rows.setOrientation(LinearLayout.VERTICAL);
        // a file on the phone also has a Quality row: its format and bitrate (a FLAC shows its lossless bitrate)
        final boolean localFile = !s.remote && s.uri != null;
        final String[] names = localFile ? new String[]{"Album", "Release date", "Plays / views", "Likes", "Quality"}
                : new String[]{"Album", "Release date", "Plays / views", "Likes"};
        final TextView[] values = new TextView[names.length];
        final ProgressBar[] spins = new ProgressBar[names.length];
        for (int i = 0; i < names.length; i++) {
            if (i > 0) rows.addView(rule(act, (int) (16 * d)));
            FrameLayout cell = new FrameLayout(act);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight((int) (44 * d));
            row.setPadding((int) (16 * d), (int) (10 * d), (int) (16 * d), (int) (10 * d));
            row.addView(label(act, names[i], 15, 0x99FFFFFF, false), new LinearLayout.LayoutParams(-2, -2));
            FrameLayout end = new FrameLayout(act);
            TextView v = label(act, "", 15, Color.WHITE, false);
            v.setGravity(Gravity.END);
            end.addView(v, new FrameLayout.LayoutParams(-1, -2, Gravity.END | Gravity.CENTER_VERTICAL));
            ProgressBar pb = new ProgressBar(act);
            pb.setIndeterminate(true);
            pb.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0x80FFFFFF));
            end.addView(pb, new FrameLayout.LayoutParams((int) (14 * d), (int) (14 * d), Gravity.END | Gravity.CENTER_VERTICAL));
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0, -2, 1f);
            ep.leftMargin = (int) (12 * d);
            row.addView(end, ep);
            cell.addView(row, new FrameLayout.LayoutParams(-1, -2));
            rows.addView(cell, new LinearLayout.LayoutParams(-1, -2));
            values[i] = v;
            spins[i] = pb;
        }
        ScrollView sv = new IosScrollView(act);
        sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        sv.addView(rows, new ViewGroup.LayoutParams(-1, -2));
        card.addView(sv, new LinearLayout.LayoutParams(-1, -2));
        card.addView(rule(act, 0));

        // the one action
        TextView done = label(act, "Done", 17, Color.WHITE, true);
        done.setGravity(Gravity.CENTER);
        done.setMinHeight((int) (44 * d));
        GlassDialogSurface.wash(done);
        done.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { GlassDialogSurface.close(dlg); } });
        card.addView(done, new LinearLayout.LayoutParams(-1, (int) (44 * d)));

        Fonts.tree(card);
        GlassDialogSurface.show(dlg, card, 14f, 270f);

        // what is already known goes in at once; the rest is fetched
        final boolean haveAlbum = s.album != null && s.album.length() > 0 && !"YouTube Music".equals(s.album);
        if (haveAlbum) fill(values, spins, 0, s.album);
        if (!s.remote || s.videoId == null) {
            if (!haveAlbum) fill(values, spins, 0, null);
            fill(values, spins, 1, null);
            fill(values, spins, 2, null);
            fill(values, spins, 3, null);
            if (localFile) {
                final android.content.Context appc = act.getApplicationContext();
                final Song fs = s;
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String q = quality(appc, fs);
                        values[4].post(new Runnable() {
                            @Override public void run() { if (dlg.isShowing()) fill(values, spins, 4, q); }
                        });
                    }
                }, "song-quality").start();
            }
            return;
        }
        final String videoId = s.videoId;
        final boolean needAlbum = !haveAlbum;
        InnerTube.async(new Callable<Info>() {
            @Override public Info call() {
                Info in = new Info();
                if (needAlbum) {
                    try { String[] al = InnerTube.albumOf(videoId); if (al != null) in.album = al[1]; } catch (Throwable ignored) { }
                }
                try { watchPage(videoId, in); } catch (Throwable e) { in.failed = true; }
                return in;
            }
        }, new YtMusic.Cb<Info>() {
            @Override public void onResult(Info in) {
                if (!dlg.isShowing()) return;
                if (needAlbum) fill(values, spins, 0, in.album);
                fill(values, spins, 1, in.release);
                fill(values, spins, 2, in.views);
                fill(values, spins, 3, in.likes);
            }
            @Override public void onError(Exception e) {
                if (!dlg.isShowing()) return;
                for (int i = 0; i < values.length; i++) if (spins[i].getVisibility() == View.VISIBLE) fill(values, spins, i, null);
            }
        });
    }

    /** "FLAC \u00b7 1,021 kbps \u00b7 44.1 kHz": the file's own format, its bitrate (worked out from its size where the file does not state one) and sample rate. */
    private static String quality(android.content.Context c, Song s) {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(c, s.uri, null);
            for (int i = 0; i < ex.getTrackCount(); i++) {
                android.media.MediaFormat f = ex.getTrackFormat(i);
                String mime = f.containsKey(android.media.MediaFormat.KEY_MIME) ? f.getString(android.media.MediaFormat.KEY_MIME) : null;
                if (mime == null || !mime.startsWith("audio/")) continue;
                String codec = mime.contains("flac") ? "FLAC" : mime.contains("alac") ? "ALAC" : mime.contains("mp4a") ? "AAC"
                        : mime.contains("mpeg") ? "MP3" : mime.contains("vorbis") ? "Vorbis" : mime.contains("opus") ? "Opus"
                        : mime.contains("raw") ? "WAV" : mime.substring(6).toUpperCase(Locale.US);
                int sr = f.containsKey(android.media.MediaFormat.KEY_SAMPLE_RATE) ? f.getInteger(android.media.MediaFormat.KEY_SAMPLE_RATE) : 0;
                long durMs = f.containsKey(android.media.MediaFormat.KEY_DURATION) ? f.getLong(android.media.MediaFormat.KEY_DURATION) / 1000L : s.duration;
                long kbps = f.containsKey(android.media.MediaFormat.KEY_BIT_RATE) ? f.getInteger(android.media.MediaFormat.KEY_BIT_RATE) / 1000L : 0L;
                if (kbps <= 0 && durMs > 0) {
                    // a lossless file does not state a bitrate: it is its size over its length
                    try {
                        android.content.res.AssetFileDescriptor fd = c.getContentResolver().openAssetFileDescriptor(s.uri, "r");
                        if (fd != null) {
                            long size = fd.getLength();
                            fd.close();
                            if (size > 0) kbps = size * 8L / durMs;
                        }
                    } catch (Throwable ignored) { }
                }
                StringBuilder b = new StringBuilder(codec);
                if (kbps > 0) b.append(" \u00b7 ").append(String.format(Locale.US, "%,d", kbps)).append(" kbps");
                if (sr > 0) b.append(" \u00b7 ").append(sr % 1000 == 0 ? String.valueOf(sr / 1000) : String.format(Locale.US, "%.1f", sr / 1000f)).append(" kHz");
                return b.toString();
            }
        } catch (Throwable ignored) {
        } finally {
            try { ex.release(); } catch (Throwable ignored) { }
        }
        return null;
    }

    private static void fill(TextView[] values, ProgressBar[] spins, int i, String value) {
        spins[i].setVisibility(View.GONE);
        values[i].setText(value == null || value.length() == 0 ? "Not available" : value);
        values[i].setAlpha(value == null || value.length() == 0 ? 0.5f : 1f);
    }

    private static TextView label(Activity a, String text, float sp, int color, boolean medium) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(a, medium ? 600 : 400));
        return t;
    }

    private static View rule(Activity a, int startInset) {
        float d = a.getResources().getDisplayMetrics().density;
        LinearLayout holder = new LinearLayout(a);
        View v = new View(a);
        v.setBackgroundColor(RULE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, (int) (0.5f * d)));
        lp.leftMargin = startInset;
        holder.addView(v, lp);
        holder.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return holder;
    }

    // ------------------------------------------------------------ the YouTube watch page

    private static final Pattern VIEWS = Pattern.compile("\"viewCount\":\"(\\d+)\"");
    private static final Pattern PUBLISHED = Pattern.compile("\"publishDate\":\"([0-9T:+\\-]{10,25})\"");
    private static final Pattern LIKES = Pattern.compile("\"likeCount\":\"?(\\d+)\"?");
    private static final Pattern LIKES_LABEL = Pattern.compile("\"label\":\"([0-9][0-9.,]*[KMB]?) likes\"");

    private static void watchPage(String videoId, Info out) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://www.youtube.com/watch?v=" + videoId + "&hl=en").openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36");
            // Without a consent answer an EU request is redirected to consent.youtube.com.
            c.setRequestProperty("Cookie", "SOCS=CAI");
            if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            String text = "";
            while ((n = in.read(buf)) > 0 && bo.size() < 1500000) {
                bo.write(buf, 0, n);
                text = bo.toString("UTF-8");
                if (VIEWS.matcher(text).find() && PUBLISHED.matcher(text).find() && (LIKES.matcher(text).find() || bo.size() > 900000)) break;
            }
            in.close();
            Matcher m = VIEWS.matcher(text);
            if (m.find()) out.views = compact(m.group(1));
            m = PUBLISHED.matcher(text);
            if (m.find()) out.release = date(m.group(1));
            m = LIKES.matcher(text);
            if (m.find()) out.likes = compact(m.group(1));
            else {
                m = LIKES_LABEL.matcher(text);
                if (m.find()) out.likes = m.group(1);
            }
            if (out.views == null && out.release == null && out.likes == null) out.failed = true;
        } finally {
            c.disconnect();
        }
    }

    /** YouTube-style short count, truncated not rounded: 1234 -> 1.2K, 999999 -> 999K. */
    private static String compact(String digits) {
        long n;
        try { n = Long.parseLong(digits); } catch (Exception e) { return digits; }
        if (n < 1000L) return String.valueOf(n);
        double v; String suffix;
        if (n < 1000000L) { v = n / 1000.0; suffix = "K"; }
        else if (n < 1000000000L) { v = n / 1000000.0; suffix = "M"; }
        else { v = n / 1000000000.0; suffix = "B"; }
        double t = Math.floor(v * 10.0) / 10.0;
        if (v >= 100.0) return ((long) Math.floor(v)) + suffix;
        return (t == Math.floor(t) ? String.valueOf((long) t) : String.valueOf(t)) + suffix;
    }

    private static String date(String iso) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso.substring(0, 10));
            return new SimpleDateFormat("MMM d, yyyy", Locale.US).format(d);
        } catch (Throwable e) {
            return iso;
        }
    }
}
