package com.my.dial;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The wide cards at the top of Apple Music's "New" page, in English, read from Apple's own editorial feed:
 * the small label, the title and who made it over a 3:2 picture with the editors' line on its foot, one card
 * at a time with the next one peeking in.
 */
public final class AppleNew {
    private AppleNew() { }

    private static final String FEED = "https://amp-api.music.apple.com/v1/editorial/us/groupings"
            + "?name=music&platform=web&extend=editorialArtwork&l=en-US";
    private static final String TRACKS = "https://amp-api.music.apple.com/v1/catalog/us/playlists/";
    private static final String CACHE_FILE = "apple_new.json";
    private static final long FRESH_MS = 3L * 60L * 60L * 1000L;
    private static final int MAX_TRACKS = 50;

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    public static final class Card {
        public String id, badge, title, by, line, art, cover;
        public boolean album;
    }

    public interface Open { void open(Card c); }

    // ------------------------------------------------------------ the feed

    public interface Cards { void on(List<Card> list); }

    /** The saved cards at once when there are any, then Apple's again if those are old. An empty list: nothing to show. */
    public static void load(final Activity act, final Cards cb) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                File file = new File(act.getCacheDir(), CACHE_FILE);
                List<Card> saved = new ArrayList<Card>();
                try { if (file.isFile()) saved = parse(read(file)); } catch (Throwable ignored) { }
                if (!saved.isEmpty()) {
                    post(cb, saved);
                    if (System.currentTimeMillis() - file.lastModified() < FRESH_MS) return;
                }
                List<Card> fresh = new ArrayList<Card>();
                try {
                    String body = AlbumMotion.editorial(FEED);
                    if (body != null) {
                        fresh = parse(body);
                        if (!fresh.isEmpty()) write(file, body);
                    }
                } catch (Throwable ignored) { }
                if (!fresh.isEmpty() || saved.isEmpty()) post(cb, fresh);
            }
        });
    }

    private static void post(final Cards cb, final List<Card> list) {
        UI.post(new Runnable() { @Override public void run() { cb.on(list); } });
    }

    private static JSONArray kids(JSONObject node, String relation) {
        JSONObject r = node == null ? null : node.optJSONObject("relationships");
        JSONObject x = r == null ? null : r.optJSONObject(relation);
        JSONArray a = x == null ? null : x.optJSONArray("data");
        return a == null ? new JSONArray() : a;
    }

    /** The grouping's tabs hold elements; the hero row is element kind 316, each child holding one release. */
    private static List<Card> parse(String body) throws Exception {
        List<Card> out = new ArrayList<Card>();
        JSONArray groupings = new JSONObject(body).optJSONArray("data");
        for (int g = 0; groupings != null && g < groupings.length(); g++) {
            JSONArray tabs = kids(groupings.optJSONObject(g), "tabs");
            for (int t = 0; t < tabs.length(); t++) {
                JSONArray elements = kids(tabs.optJSONObject(t), "children");
                for (int e = 0; e < elements.length(); e++) {
                    JSONObject el = elements.optJSONObject(e);
                    JSONObject ea = el == null ? null : el.optJSONObject("attributes");
                    if (ea == null || !"316".equals(ea.optString("editorialElementKind"))) continue;
                    JSONArray children = kids(el, "children");
                    for (int i = 0; i < children.length(); i++) {
                        Card c = card(children.optJSONObject(i));
                        if (c != null) out.add(c);
                    }
                    if (!out.isEmpty()) return out;
                }
            }
        }
        return out;
    }

    /** Albums and playlists only: Apple's radio episodes and videos cannot be played here. */
    private static Card card(JSONObject child) {
        JSONArray contents = kids(child, "contents");
        JSONObject content = contents.optJSONObject(0);
        if (content == null) return null;
        String type = content.optString("type");
        if (!type.equals("albums") && !type.equals("playlists")) return null;
        JSONObject a = content.optJSONObject("attributes");
        JSONObject ca = child.optJSONObject("attributes");
        if (a == null) return null;
        if (ca == null) ca = new JSONObject();
        Card c = new Card();
        c.album = type.equals("albums");
        c.id = content.optString("id");
        c.title = a.optString("name");
        c.by = c.album ? a.optString("artistName") : a.optString("curatorName", "Apple Music");
        c.badge = ca.optString("designBadge").trim();
        c.line = line(a.optJSONObject("plainEditorialNotes"));
        if (c.line.length() == 0) c.line = line(ca.optJSONObject("plainEditorialNotes"));
        if (c.line.length() == 0) c.line = line(a.optJSONObject("editorialNotes"));
        c.cover = picture(a.optJSONObject("artwork"), 320, 320);
        c.art = wide(ca.optJSONObject("editorialArtwork"));
        if (c.art == null) c.art = wide(a.optJSONObject("editorialArtwork"));
        if (c.art == null) c.art = picture(ca.optJSONObject("artwork"), 1080, 720);
        if (c.art == null) c.art = picture(a.optJSONObject("artwork"), 1080, 1080);
        return c.title.length() == 0 || c.art == null ? null : c;
    }

    private static String line(JSONObject notes) {
        if (notes == null) return "";
        String s = notes.optString("tagline");
        if (s.length() == 0) s = notes.optString("short");
        return s.replaceAll("<[^>]*>", "").trim();
    }

    private static String wide(JSONObject editorial) {
        if (editorial == null) return null;
        String[] keys = {"subscriptionHero", "superHeroWide"};
        for (int i = 0; i < keys.length; i++) {
            JSONObject art = editorial.optJSONObject(keys[i]);
            if (art == null) continue;
            int w = art.optInt("width"), h = art.optInt("height");
            if (w <= 0 || h <= 0) continue;
            String url = picture(art, 1080, Math.round(1080f * h / w));
            if (url != null) return url;
        }
        return null;
    }

    /** Apple's address is a template: {w}x{h}, and sometimes a crop {c} and a format {f}. */
    private static String picture(JSONObject art, int w, int h) {
        if (art == null) return null;
        String url = art.optString("url");
        if (!url.startsWith("https://")) return null;
        return url.replace("{w}", String.valueOf(w)).replace("{h}", String.valueOf(h))
                .replace("{c}", "sr").replace("{f}", "jpg");
    }

    // ------------------------------------------------------------ a playlist's songs

    /** The playlist's songs, each found on YouTube Music, in Apple's order. Call off the main thread. */
    public static List<Song> songs(String playlistId) throws Exception {
        String body = AlbumMotion.editorial(TRACKS + playlistId + "/tracks?limit=" + MAX_TRACKS + "&l=en-US");
        if (body == null) throw new Exception("no answer");
        JSONArray data = new JSONObject(body).optJSONArray("data");
        final List<Callable<Song>> jobs = new ArrayList<Callable<Song>>();
        for (int i = 0; data != null && i < data.length() && i < MAX_TRACKS; i++) {
            JSONObject a = data.optJSONObject(i).optJSONObject("attributes");
            if (a == null) continue;
            final String words = a.optString("name") + " " + a.optString("artistName");
            jobs.add(new Callable<Song>() {
                @Override public Song call() {
                    try {
                        List<Song> hit = YtMusic.searchBlocking(words);
                        return hit.isEmpty() ? null : hit.get(0);
                    } catch (Exception e) {
                        return null;
                    }
                }
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Song> out = new ArrayList<Song>();
        try {
            for (Future<Song> f : pool.invokeAll(jobs)) if (f.get() != null) out.add(f.get());
        } finally {
            pool.shutdown();
        }
        return out;
    }

    // ------------------------------------------------------------ the shelf

    private static int dp(Activity act, float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    private static TextView text(Activity act, String s, float sp, int color, int weight) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        t.setIncludeFontPadding(false);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setSingleLine(true);
        return t;
    }

    private static void rounded(View v, final float radius) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View x, Outline o) { o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), radius); }
        });
        v.setClipToOutline(true);
    }

    private static void picture(Activity act, final ImageView into, String url, int px) {
        Song s = new Song();
        s.remote = true;
        s.thumbUrl = url;
        s.videoId = url;
        s.id = Song.idFor(url);
        ArtLoader.load(act, s, px, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) { if (b != null) into.setImageBitmap(b); }
        });
    }

    private static int cardWidth(Activity act) {
        return Math.min(act.getResources().getDisplayMetrics().widthPixels - dp(act, 68), dp(act, 420));
    }

    /** A grey card where the first one will be, while the feed is on its way. */
    public static View waiting(Activity act) {
        LinearLayout box = new LinearLayout(act);
        box.setPadding(dp(act, 20), dp(act, 64), dp(act, 20), dp(act, 26));
        View v = new View(act);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF1C1C1E);
        g.setCornerRadius(dp(act, 12));
        v.setBackground(g);
        int w = cardWidth(act);
        box.addView(v, new LinearLayout.LayoutParams(w, Math.round(w / 1.5f)));
        return box;
    }

    public static View shelf(final Activity act, List<Card> cards, final Open open) {
        final int w = cardWidth(act), gap = dp(act, 12);
        final int step = w + gap;
        final int last = cards.size() - 1;
        final HorizontalScrollView hs = new IosHScrollView(act) {
            @Override public void fling(int velocityX) { }     // the snap below does the moving
            /** A flick moves one card; a slow drag settles on the nearest. */
            private int from = -1;
            private float downX;
            private long downAt;
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    from = Math.round(getScrollX() / (float) step);
                    downX = e.getRawX();
                    downAt = e.getEventTime();
                }
                boolean took = super.dispatchTouchEvent(e);
                if (from >= 0 && (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)) {
                    float moved = e.getRawX() - downX;
                    boolean flick = e.getEventTime() - downAt < 300 && Math.abs(moved) > dp(act, 24);
                    final int to = flick ? from + (moved < 0 ? 1 : -1) : Math.round(getScrollX() / (float) step);
                    from = -1;
                    post(new Runnable() {
                        @Override public void run() { smoothScrollTo(Math.max(0, Math.min(last, to)) * step, 0); }
                    });
                }
                return took;
            }
        };
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(act, 20), 0, dp(act, 20), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (int i = 0; i <= last; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
            if (i < last) lp.rightMargin = gap;
            row.addView(cell(act, cards.get(i), w, open), lp);
        }
        hs.addView(row);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, dp(act, 26));
        box.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    private static View cell(final Activity act, final Card c, int w, final Open open) {
        LinearLayout cell = new LinearLayout(act);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        // an empty label keeps its line, so every picture starts at the same height
        cell.addView(text(act, c.badge.toUpperCase(java.util.Locale.US), 11.5f, 0x80FFFFFF, 600), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(act, 5);
        cell.addView(text(act, c.title, 20, Color.WHITE, 400), tp);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = dp(act, 4);
        cell.addView(text(act, c.by, 20, 0x99FFFFFF, 400), bp);

        FrameLayout card = new FrameLayout(act);
        card.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF3A2A5E, 0xFF151518}));
        rounded(card, dp(act, 12));
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        card.addView(art, new FrameLayout.LayoutParams(-1, -1));
        if (c.art != null) picture(act, art, c.art, ArtLoader.S_BIG / 2);

        if (c.album || c.line.length() > 0) {
            View shade = new View(act);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xB3000000}));
            card.addView(shade, new FrameLayout.LayoutParams(-1, Math.round(w / 1.5f * 0.55f), Gravity.BOTTOM));
            LinearLayout foot = new LinearLayout(act);
            foot.setOrientation(LinearLayout.HORIZONTAL);
            foot.setGravity(Gravity.BOTTOM);
            foot.setPadding(dp(act, 14), 0, dp(act, 14), dp(act, 12));
            if (c.album && c.cover != null) {
                ImageView cover = new ImageView(act);
                cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                rounded(cover, dp(act, 4));
                picture(act, cover, c.cover, ArtLoader.S_TILE);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(act, 46), dp(act, 46));
                cp.rightMargin = dp(act, 12);
                foot.addView(cover, cp);
            }
            TextView line = text(act, c.line, 13, 0xF2FFFFFF, 400);
            line.setSingleLine(false);
            line.setMaxLines(3);
            line.setLineSpacing(dp(act, 2), 1f);
            foot.addView(line, new LinearLayout.LayoutParams(0, -2, 1f));
            card.addView(foot, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }

        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-1, Math.round(w / 1.5f));
        kp.topMargin = dp(act, 10);
        cell.addView(card, kp);
        cell.setContentDescription(c.title + ", " + c.by);
        DetailPage.pressable(cell);
        cell.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); open.open(c); }
        });
        return cell;
    }

    // ------------------------------------------------------------ Home's way in

    /** One card of the same make on Home, wearing the first New card's picture; it opens Explore. */
    public static View entry(final Activity act, final Runnable open) {
        final LinearLayout box = new LinearLayout(act);
        box.setPadding(dp(act, 20), dp(act, 14), dp(act, 20), dp(act, 12));
        final String[] shown = {null};
        entryCard(act, box, null, open);
        load(act, new Cards() {
            @Override public void on(List<Card> list) {
                if (list.isEmpty() || list.get(0).art.equals(shown[0])) return;
                shown[0] = list.get(0).art;
                entryCard(act, box, shown[0], open);
            }
        });
        return box;
    }

    private static void entryCard(Activity act, LinearLayout box, String art, final Runnable open) {
        Card c = new Card();
        c.badge = "New";
        c.title = "Explore";
        c.by = "Apple Music";
        c.line = "New releases, moods and genres.";
        c.art = art;
        int w = Math.min(act.getResources().getDisplayMetrics().widthPixels - dp(act, 40), dp(act, 520));
        box.removeAllViews();
        box.addView(cell(act, c, w, new Open() {
            @Override public void open(Card card) { open.run(); }
        }), new LinearLayout.LayoutParams(w, -2));
    }

    // ------------------------------------------------------------ the saved copy

    private static String read(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    private static void write(File f, String s) throws Exception {
        FileOutputStream out = new FileOutputStream(f);
        try { out.write(s.getBytes("UTF-8")); } finally { out.close(); }
    }
}
