package com.my.dial;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Explore [artist]" under the player: three tall cards (their songs, artists like them, songs like the one
 * playing). A card opens its list as full-screen video cuts to swipe through.
 */
final class ArtistExplore {
    private ArtistExplore() { }

    interface Open { void open(String heading, List<Song> songs); }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final int BY = 0, SIMILAR = 1, LIKE = 2;

    /** The last few songs' lists, so coming back to the player does not ask again. Main thread only. */
    private static final Map<String, List<Song>> CACHE = new java.util.LinkedHashMap<String, List<Song>>() {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<Song>> e) { return size() > 30; }
    };

    static String mainArtist(Song s) {
        if (s == null || s.artist == null) return "";
        String a = s.artist.split("(?i),| & | feat\\.? | ft\\.? | • | · ")[0].trim();
        return "Unknown artist".equalsIgnoreCase(a) ? "" : a;
    }

    static boolean suits(Song s) {
        return s != null && s.remote && s.videoId != null && !s.episode
                && !PreviewPicks.isApple(s) && mainArtist(s).length() > 0;
    }

    /** Fills [box] (a card's column) with the title and the three cards. */
    static void build(final Activity act, LinearLayout box, final Song song, final Open open) {
        final float d = act.getResources().getDisplayMetrics().density;
        final String artist = mainArtist(song);

        TextView h = new TextView(act);
        h.setText("Explore " + artist);
        h.setTextSize(20);
        h.setTextColor(0xFFFFFFFF);
        h.setTypeface(Fonts.of(act, 700));
        h.setSingleLine(true);
        h.setEllipsize(TextUtils.TruncateAt.END);
        h.setPadding(px(d, 20), px(d, 14), px(d, 20), px(d, 12));
        box.addView(h, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(act);
        row.setPadding(px(d, 12), 0, px(d, 12), px(d, 10));
        box.addView(row, new LinearLayout.LayoutParams(-1, -2));

        // the card sits 14dp in from each side; inside it 12dp at the edges and 10dp between the three
        int screen = act.getResources().getDisplayMetrics().widthPixels;
        int w = (screen - px(d, 14 * 2 + 12 * 2 + 10 * 2)) / 3;
        int tall = Math.round(w * 1.75f);

        String title = ColorUtil.clean(song.title);
        String[] captions = {"Songs by\n" + artist, "Similar to\n" + artist, "Like\n\u201C" + title + "\u201D"};
        String[] headings = {"Songs by " + artist, "Similar to " + artist, "Like \u201C" + title + "\u201D"};
        for (int i = 0; i < 3; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, tall);
            if (i < 2) lp.setMarginEnd(px(d, 10));
            row.addView(card(act, d, i, song, artist, captions[i], headings[i], open), lp);
        }
    }

    private static int px(float d, float v) { return Math.round(v * d); }

    private static View card(final Activity act, final float d, final int kind, final Song song, final String artist,
            String caption, final String heading, final Open open) {
        final FrameLayout f = new FrameLayout(act);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x33FFFFFF);
        bg.setCornerRadius(px(d, 14));
        f.setBackground(bg);
        f.setClipToOutline(true);
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(d, 14)); }
        });
        final ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(art, new FrameLayout.LayoutParams(-1, -1));
        drift(art, kind);

        View shade = new View(act);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x00000000, 0x14000000, 0xD9000000}));
        f.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        View edge = new View(act);
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0);
        eg.setStroke(Math.max(1, px(d, 0.8f)), 0x40FFFFFF);
        eg.setCornerRadius(px(d, 14));
        edge.setBackground(eg);
        f.addView(edge, new FrameLayout.LayoutParams(-1, -1));

        TextView t = new TextView(act);
        t.setText(caption);
        t.setTextSize(13);
        t.setTextColor(0xFFFFFFFF);
        t.setTypeface(Fonts.of(act, 700));
        t.setMaxLines(3);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(px(d, 9), 0, px(d, 9), px(d, 10));
        f.addView(t, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        final boolean[] wanted = {false};
        load(act, kind, song, artist, new Got() {
            @Override public void got(List<Song> list) {
                if (list.isEmpty()) return;
                picture(act, art, list.get(kind == BY && list.size() > 1 ? 1 : 0));
            }
        });
        f.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                if (wanted[0]) return;
                wanted[0] = true;
                v.setAlpha(0.6f);
                load(act, kind, song, artist, new Got() {
                    @Override public void got(List<Song> list) {
                        wanted[0] = false;
                        f.setAlpha(1f);
                        if (!f.isShown()) return;       // the player was left meanwhile
                        if (list.isEmpty()) Notice.show(act, "Couldn't load this. Try again.");
                        else open.open(heading, list);
                    }
                });
            }
        });
        f.setContentDescription(heading);
        return f;
    }

    private static void picture(Activity act, final ImageView into, Song s) {
        ArtLoader.load(act, s, 720, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null) return;
                into.setImageBitmap(b);
                into.setAlpha(0f);
                into.animate().alpha(1f).setDuration(260).start();
            }
        });
    }

    /** The picture moves slowly, so the card is never a still square. It stops when the card leaves the screen. */
    private static void drift(final ImageView art, final int phase) {
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(7000 + phase * 1200);
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.setRepeatMode(ValueAnimator.REVERSE);
        a.setInterpolator(new AccelerateDecelerateInterpolator());
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) {
                if (!art.isShown()) return;
                float p = (Float) v.getAnimatedValue();
                art.setScaleX(1.06f + 0.16f * p);
                art.setScaleY(1.06f + 0.16f * p);
                art.setTranslationX((phase - 1) * art.getWidth() * 0.04f * p);
            }
        });
        art.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { if (!BackMotion.reduced()) a.start(); }
            @Override public void onViewDetachedFromWindow(View v) { a.cancel(); }
        });
    }

    // ------------------------------------------------------------ the lists

    private interface Got { void got(List<Song> list); }

    private static void load(final Activity act, final int kind, final Song song, final String artist, final Got got) {
        final String key = kind + ":" + (kind == LIKE ? song.videoId : artist.toLowerCase(Locale.ROOT));
        List<Song> hit = CACHE.get(key);
        if (hit != null) {
            got.got(new ArrayList<Song>(hit));
            return;
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                List<Song> out = new ArrayList<Song>();
                try {
                    out = kind == BY ? by(artist) : kind == SIMILAR ? similar(artist, song) : like(song);
                } catch (Throwable ignored) {
                }
                final List<Song> list = out;
                UI.post(new Runnable() {
                    @Override public void run() {
                        if (!list.isEmpty()) CACHE.put(key, list);
                        got.got(new ArrayList<Song>(list));
                    }
                });
            }
        });
    }

    private static boolean sameArtist(Song s, String artist) {
        return s.artist != null && s.artist.toLowerCase(Locale.ROOT).contains(artist.toLowerCase(Locale.ROOT));
    }

    private static List<Song> by(String artist) throws Exception {
        List<Song> out = new ArrayList<Song>();
        Set<String> seen = new HashSet<String>();
        for (Song s : YtMusic.searchBlocking(artist)) {
            if (s.videoId != null && sameArtist(s, artist) && seen.add(s.videoId)) out.add(s);
            if (out.size() >= 20) break;
        }
        return out;
    }

    /** Artists from YouTube Music's "Fans might also like", a few songs of each. */
    private static List<Song> similar(String artist, Song song) throws Exception {
        List<Song> out = new ArrayList<Song>();
        Set<String> seen = new HashSet<String>();
        List<String> names = Recommender.alike(artist);
        for (int i = 0; i < names.size() && i < 6; i++) {
            int taken = 0;
            try {
                for (Song s : YtMusic.searchBlocking(names.get(i))) {
                    if (s.videoId == null || !sameArtist(s, names.get(i)) || !seen.add(s.videoId)) continue;
                    out.add(s);
                    if (++taken >= 3) break;
                }
            } catch (Exception ignored) {
            }
        }
        if (out.size() > 2) Collections.shuffle(out.subList(1, out.size()));
        // no such shelf for this artist: the song's radio without the artist themselves
        if (out.isEmpty()) {
            for (Song s : like(song)) if (!sameArtist(s, artist)) out.add(s);
        }
        return out;
    }

    /** YouTube Music's radio of the song. */
    private static List<Song> like(Song song) throws Exception {
        JSONObject client = new JSONObject().put("clientName", "WEB_REMIX")
                .put("clientVersion", "1.20250101.01.00").put("hl", "en");
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client))
                .put("videoId", song.videoId).put("playlistId", "RDAMVM" + song.videoId).put("isAudioOnly", true);
        HttpURLConnection c = (HttpURLConnection) new URL("https://music.youtube.com/youtubei/v1/next?prettyPrint=false").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Origin", "https://music.youtube.com");
        try {
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            InputStream in = c.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            in.close();
            List<Song> out = new ArrayList<Song>();
            Set<String> seen = new HashSet<String>();
            seen.add(song.videoId);
            radio(new JSONObject(all.toString("UTF-8")), seen, out);
            return out;
        } finally {
            c.disconnect();
        }
    }

    static void radio(Object node, Set<String> seen, List<Song> out) {
        if (out.size() >= 25) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject v = o.optJSONObject("playlistPanelVideoRenderer");
            if (v != null) {
                String id = v.optString("videoId", "");
                String title = firstRun(v.optJSONObject("title"));
                if (id.length() == 0 || title.length() == 0 || !seen.add(id)) return;
                Song s = new Song();
                s.remote = true;
                s.videoId = id;
                s.id = Song.idFor(id);
                s.webUrl = "https://www.youtube.com/watch?v=" + id;
                s.title = title;
                s.artist = firstRun(v.optJSONObject("longBylineText"));
                s.album = "YouTube Music";
                JSONObject thumb = v.optJSONObject("thumbnail");
                JSONArray t = thumb == null ? null : thumb.optJSONArray("thumbnails");
                if (t != null && t.length() > 0) s.thumbUrl = t.optJSONObject(t.length() - 1).optString("url", null);
                out.add(s);
                return;
            }
            // a wrapper holds the track twice (song and video): only its first side is taken
            JSONObject w = o.optJSONObject("playlistPanelVideoWrapperRenderer");
            if (w != null) {
                radio(w.opt("primaryRenderer"), seen, out);
                return;
            }
            // the panel's rows keep their order; other keys are searched as they come
            java.util.Iterator<String> k = o.keys();
            while (k.hasNext()) radio(o.opt(k.next()), seen, out);
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) radio(a.opt(i), seen, out);
        }
    }

    private static String firstRun(JSONObject text) {
        JSONArray r = text == null ? null : text.optJSONArray("runs");
        JSONObject first = r == null ? null : r.optJSONObject(0);
        return first == null ? "" : first.optString("text", "");
    }
}
