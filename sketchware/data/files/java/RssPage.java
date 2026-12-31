package com.my.dial;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The person's own RSS feeds: a row of them on top of the Podcasts tab, and each show on a page of its own over the
 * app. The list is an ordinary setting (so backups and sync carry it); the feeds' text is cached to open offline.
 */
public final class RssPage {
    static final String KEY = "rss_feeds";          // [{u, title, author, image}]
    private static final int MAX_BYTES = 12 * 1024 * 1024;
    private static final int PAGE = 60;

    private final Activity act;
    private final ViewGroup parent;
    private final int insertIndex;
    private final float d;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private LinearLayout section;        // on the Podcasts tab
    private FrameLayout layer;           // an open show
    private IosScrollView scroll;
    private LinearLayout content;
    private String openUrl;
    private int insetTop, insetBottom, bottomSpace;

    public RssPage(Activity a, ViewGroup parent, int insertIndex) {
        this.act = a;
        this.parent = parent;
        this.insertIndex = insertIndex;
        this.d = a.getResources().getDisplayMetrics().density;
    }

    private int dp(float v) { return Math.round(v * d); }

    // ------------------------------------------------------------ the saved list

    private JSONArray feeds() {
        try {
            return new JSONArray(Prefs.getRaw(act, KEY, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private boolean follows(String url) {
        JSONArray a = feeds();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && url.equals(o.optString("u"))) return true;
        }
        return false;
    }

    private void store(RssFeed f, boolean keep) {
        try {
            JSONArray a = feeds(), out = new JSONArray();
            JSONObject mine = new JSONObject();
            mine.put("u", f.url);
            mine.put("title", f.title);
            mine.put("author", f.author);
            if (f.image != null) mine.put("image", f.image);
            boolean there = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                if (f.url.equals(o.optString("u"))) {
                    there = true;
                    if (keep) out.put(mine);
                } else out.put(o);
            }
            if (keep && !there) {
                JSONArray first = new JSONArray();
                first.put(mine);
                for (int i = 0; i < out.length(); i++) first.put(out.get(i));
                out = first;
            }
            Prefs.putRaw(act, KEY, out.toString());
        } catch (Exception ignored) {
        }
    }

    private void unfollow(String url) {
        RssFeed f = new RssFeed();
        f.url = url;
        store(f, false);
        cacheFile(url).delete();
        refresh();
    }

    // ------------------------------------------------------------ reading

    private File cacheFile(String url) {
        return new File(act.getCacheDir(), "rss_" + Long.toHexString(Song.idFor(url)) + ".xml");
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BYTES) throw new Exception("too big");
        }
        in.close();
        return out.toByteArray();
    }

    private static byte[] download(String url) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "Dial/1.0 (podcast)");
            c.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml, */*");
            try {
                int code = c.getResponseCode();
                if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                    url = RssFeed.secure(new URL(new URL(url), c.getHeaderField("Location")).toString());
                    continue;
                }
                if (code != 200) throw new java.io.IOException("HTTP " + code);
                return readAll(c.getInputStream());
            } finally {
                c.disconnect();
            }
        }
        throw new java.io.IOException("too many redirects");
    }

    private RssFeed cached(String url) {
        try {
            return RssFeed.parse(readAll(new FileInputStream(cacheFile(url))), url);
        } catch (Exception e) {
            return null;
        }
    }

    private void write(String url, byte[] data) {
        try {
            FileOutputStream out = new FileOutputStream(cacheFile(url));
            out.write(data);
            out.close();
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ on the Podcasts tab

    /** Called each time the tab is filled: the section goes back on top of [col]. */
    public void attach(LinearLayout col) {
        if (section == null) {
            section = new LinearLayout(act);
            section.setOrientation(LinearLayout.VERTICAL);
        }
        if (section.getParent() != null) ((ViewGroup) section.getParent()).removeView(section);
        col.addView(section, 0, new LinearLayout.LayoutParams(-1, -2));
        refresh();
    }

    /** Redraws the row of feeds (after adding, removing, or a sync). */
    public void refresh() {
        if (section == null) return;
        section.removeAllViews();
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(10), dp(16), dp(10));
        head.addView(text("Your RSS feeds", 22, 0xFFFFFFFF, 700), new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(pill("+ Add", new Runnable() {
            @Override public void run() { askAdd(); }
        }));
        section.addView(head, new LinearLayout.LayoutParams(-1, -2));

        final JSONArray a = feeds();
        if (a.length() == 0) {
            TextView hint = text("Follow any podcast by its RSS address.", 13, 0x99FFFFFF, 400);
            hint.setPadding(dp(20), 0, dp(20), dp(12));
            section.addView(hint, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        for (int i = 0; i < a.length(); i++) {
            final JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            final String url = o.optString("u");
            LinearLayout tile = new LinearLayout(act);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.addView(cover(o.optString("image", null), 128, 14));
            TextView name = text(o.optString("title"), 12, 0xE6FFFFFF, 600);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setPadding(dp(2), dp(7), dp(2), 0);
            tile.addView(name, new LinearLayout.LayoutParams(dp(128), -2));
            tile.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); open(url); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(128), -2);
            lp.rightMargin = dp(12);
            row.addView(tile, lp);
        }
        hs.addView(row, new ViewGroup.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.bottomMargin = dp(12);
        section.addView(hs, hp);
    }

    private void askAdd() {
        SyncUi.form(act, "Add RSS feed", "Paste the podcast's feed address.",
                new String[][]{{"https://example.com/feed.xml", "", ""}}, "Add", new SyncUi.Form() {
            @Override public void done(String[] v) { add(RssFeed.normalize(v[0])); }
        });
    }

    private void add(final String url) {
        if (url.length() == 0) return;
        Notice.show(act, "Reading the feed…");
        io.execute(new Runnable() {
            @Override public void run() {
                RssFeed f = null;
                String said = null;
                try {
                    byte[] data = download(url);
                    f = RssFeed.parse(data, url);
                    if (f.episodes.isEmpty()) said = "That feed has no audio episodes";
                    else write(url, data);
                } catch (java.io.IOException e) {
                    said = "Could not reach that address";
                } catch (Exception e) {
                    said = "That address is not an RSS feed";
                }
                final RssFeed feed = f;
                final String error = said;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (error != null) { Notice.show(act, error); return; }
                        store(feed, true);
                        refresh();
                        open(url);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------ a show's page

    public boolean isOpen() { return layer != null; }

    public boolean back() {
        if (layer == null) return false;
        parent.removeView(layer);
        layer = null;
        openUrl = null;
        return true;
    }

    public void setInsets(int top, int bottom, int space) {
        insetTop = top;
        insetBottom = bottom;
        bottomSpace = space;
        applyInsets();
    }

    private void applyInsets() {
        if (content != null) content.setPadding(0, insetTop + dp(12), 0, Math.max(insetBottom + dp(48), bottomSpace + dp(16)));
    }

    private void open(final String url) {
        back();
        openUrl = url;
        layer = new FrameLayout(act);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);
        scroll = new IosScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(act);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
        layer.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        applyInsets();
        parent.addView(layer, Math.min(insertIndex, parent.getChildCount()), new ViewGroup.LayoutParams(-1, -1));
        note("Loading…");
        final FrameLayout mine = layer;
        io.execute(new Runnable() {
            @Override public void run() {
                final RssFeed old = cached(url);
                if (old != null) post(mine, old, false);
                try {
                    byte[] data = download(url);
                    RssFeed fresh = RssFeed.parse(data, url);
                    write(url, data);
                    if (old == null || !same(old, fresh)) post(mine, fresh, false);
                } catch (Exception e) {
                    if (old == null) post(mine, null, true);
                }
            }
        });
    }

    private static boolean same(RssFeed a, RssFeed b) {
        return a.episodes.size() == b.episodes.size()
                && (a.episodes.isEmpty() || a.episodes.get(0).audio.equals(b.episodes.get(0).audio));
    }

    private void post(final FrameLayout into, final RssFeed f, final boolean failed) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (layer != into) return;
                if (failed) note("Couldn't load this feed.\nCheck your connection and try again.");
                else show(f);
            }
        });
    }

    private View header() {
        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(16), dp(8));
        bar.addView(pill("‹  Podcasts", new Runnable() {
            @Override public void run() { back(); }
        }));
        return bar;
    }

    private void note(String message) {
        content.removeAllViews();
        content.addView(header());
        TextView t = text(message, 15, 0x99FFFFFF, 400);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(32), dp(48), dp(32), dp(20));
        content.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (openUrl != null && follows(openUrl)) {
            LinearLayout mid = new LinearLayout(act);
            mid.setGravity(Gravity.CENTER);
            mid.addView(removeButton(openUrl));
            content.addView(mid, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private View removeButton(final String url) {
        return pill("Remove feed", new Runnable() {
            @Override public void run() {
                DialOriginalDialog.confirm(act, "Remove this feed?", "It leaves your list. You can add it again with its address.", "Remove", new Runnable() {
                    @Override public void run() { back(); unfollow(url); }
                });
            }
        });
    }

    private void show(final RssFeed f) {
        content.removeAllViews();
        content.addView(header());

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER_HORIZONTAL);
        top.setPadding(dp(24), dp(4), dp(24), dp(16));
        top.addView(cover(f.image, 200, 18));
        TextView title = text(f.title, 22, 0xFFFFFFFF, 700);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(14), 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(-1, -2));
        if (f.author.length() > 0) {
            TextView by = text(f.author, 15, 0x99FFFFFF, 400);
            by.setGravity(Gravity.CENTER);
            by.setPadding(0, dp(4), 0, 0);
            top.addView(by, new LinearLayout.LayoutParams(-1, -2));
        }
        if (f.description != null) {
            final TextView about = text(f.description, 13, 0x99FFFFFF, 400);
            about.setMaxLines(3);
            about.setEllipsize(TextUtils.TruncateAt.END);
            about.setPadding(0, dp(10), 0, 0);
            about.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { about.setMaxLines(about.getMaxLines() == 3 ? 200 : 3); }
            });
            top.addView(about, new LinearLayout.LayoutParams(-1, -2));
        }
        if (follows(f.url)) {
            View remove = removeButton(f.url);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = dp(12);
            top.addView(remove, lp);
        }
        content.addView(top, new LinearLayout.LayoutParams(-1, -2));

        final List<Song> queue = new ArrayList<Song>();
        for (int i = 0; i < f.episodes.size(); i++) queue.add(song(f, f.episodes.get(i)));
        rows(f, queue, 0);
    }

    private void rows(final RssFeed f, final List<Song> queue, final int from) {
        int end = Math.min(f.episodes.size(), from + PAGE);
        for (int i = from; i < end; i++) {
            final RssFeed.Episode e = f.episodes.get(i);
            final int at = i;
            LinearLayout row = new LinearLayout(act);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            row.addView(cover(e.image, 56, 8));
            LinearLayout tx = new LinearLayout(act);
            tx.setOrientation(LinearLayout.VERTICAL);
            TextView title = text(e.title, 15, 0xFFFFFFFF, 600);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            tx.addView(title);
            StringBuilder meta = new StringBuilder();
            if (e.published > 0) meta.append(new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(new java.util.Date(e.published)));
            if (e.seconds > 0) meta.append(meta.length() > 0 ? " · " : "").append(Math.max(1, e.seconds / 60)).append(" min");
            if (meta.length() > 0) {
                TextView m = text(meta.toString(), 12, 0x99FFFFFF, 400);
                m.setPadding(0, dp(3), 0, 0);
                tx.addView(m);
            }
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.leftMargin = dp(14);
            row.addView(tx, tp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    PlayerHub hub = PlayerHub.get(act);
                    hub.setShuffle(false);
                    hub.playList(queue, at);
                }
            });
            content.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (end < f.episodes.size()) {
            final int next = end;
            final LinearLayout mid = new LinearLayout(act);
            mid.setGravity(Gravity.CENTER);
            mid.setPadding(0, dp(12), 0, dp(12));
            mid.addView(pill("Show more", new Runnable() {
                @Override public void run() { content.removeView(mid); rows(f, queue, next); }
            }));
            content.addView(mid, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private static Song song(RssFeed f, RssFeed.Episode e) {
        Song s = new Song();
        s.id = Song.idFor(e.audio);
        s.title = e.title;
        s.artist = f.title;
        s.album = f.title;
        s.duration = e.seconds * 1000L;
        s.uri = android.net.Uri.parse(e.audio);
        s.thumbUrl = e.image;
        s.episode = true;
        return s;
    }

    // ------------------------------------------------------------ small pieces

    private TextView text(String s, float sp, int color, int weight) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        return t;
    }

    private TextView pill(String label, final Runnable click) {
        TextView t = text(label, 14, 0xFFFFFFFF, 600);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x1FFFFFFF);
        g.setCornerRadius(dp(20));
        g.setStroke(Math.max(1, dp(0.5f)), 0x33FFFFFF);
        t.setBackground(g);
        t.setPadding(dp(14), dp(8), dp(14), dp(8));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); click.run(); }
        });
        return t;
    }

    private View cover(String url, int sizeDp, int radiusDp) {
        ImageView v = new ImageView(act);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1A1A1A);
        g.setCornerRadius(dp(radiusDp));
        v.setBackground(g);
        v.setClipToOutline(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        if (url != null && url.length() > 0) {
            Song s = new Song();
            s.id = Song.idFor(url);
            s.thumbUrl = url;
            final ImageView into = v;
            ArtLoader.load(act, s, dp(sizeDp), new ArtLoader.Callback() {
                @Override public void onArt(android.graphics.Bitmap b) { if (b != null) into.setImageBitmap(b); }
            });
        }
        return v;
    }
}
