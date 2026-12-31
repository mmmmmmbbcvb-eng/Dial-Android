package com.my.dial;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * "From the community" as the original draws it (PlaylistPreviewShelf): one wide card for each playlist with the
 * next one showing at the side. The cover in the middle, the name and its line with a play button, and the
 * playlist's first three songs, all on a card of the cover's colour, darkened.
 */
public final class CommunityShelf {
    private CommunityShelf() { }

    public static final String TITLE = "From the community";
    private static final int SONGS = 3, ROW = 64;

    public interface Host {
        void open(InnerTube.Card card);
        void songMenu(Song s, View anchor);
    }

    /** The songs of each playlist a card has shown, kept while the app runs. */
    private static final HashMap<String, List<Song>> CACHE = new HashMap<String, List<Song>>();

    private static String listId(InnerTube.Card c) {
        if (c.videoId != null) return null;
        if (c.playlistId != null) return c.playlistId;
        return c.browseId != null && c.browseId.startsWith("VL") ? c.browseId.substring(2) : null;
    }

    /** False when the shelf holds no playlist, and then nothing is added. */
    public static boolean build(Activity a, LinearLayout col, InnerTube.Shelf sh, Host host) {
        List<InnerTube.Card> lists = new ArrayList<InnerTube.Card>();
        for (InnerTube.Card c : sh.cards) if (listId(c) != null) lists.add(c);
        if (lists.isEmpty()) return false;

        TextView head = text(a, TITLE, 22, Color.WHITE, 700);
        head.setLetterSpacing(-0.4f / 22f);
        head.setPadding(dp(a, 16), dp(a, 24), dp(a, 16), dp(a, 10));
        col.addView(head, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new IosHScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(a, 16), 0, dp(a, 16), 0);
        LinearLayout row = new LinearLayout(a);
        int screen = a.getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(screen - dp(a, 16 * 2 + 28), dp(a, 420));
        for (int i = 0; i < lists.size(); i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width, -2);
            if (i > 0) p.leftMargin = dp(a, 12);
            row.addView(card(a, lists.get(i), width, host), p);
        }
        hs.addView(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(a, 2);
        col.addView(hs, lp);
        return true;
    }

    private static View card(final Activity a, final InnerTube.Card c, int width, final Host host) {
        final LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, dp(a, 16), 0, dp(a, 10));
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(a, 16));
        fill.setColor(0xFF2B2B2B);
        card.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                fill, new GlassEdge(a, 16)}));
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.open(c); }
        });

        final ImageView cover = picture(a, 6);
        int side = Math.round(width * 0.43f);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(side, side);
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        card.addView(cover, cp);
        load(a, c.thumb, ArtLoader.S_BIG, cover, new Art() {
            @Override public void ready(Bitmap b) { fill.setColor(colorOf(b)); }
        });

        LinearLayout title = new LinearLayout(a);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(a, 16), dp(a, 14), dp(a, 12), dp(a, 6));
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(line(a, c.title, 20, Color.WHITE, 700));
        if (c.sub != null && c.sub.length() > 0) words.addView(line(a, c.sub, 12, 0xB3FFFFFF, 400));
        title.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        final ImageView play = new ImageView(a);
        play.setImageResource(R.drawable.ic_play);
        play.setColorFilter(Color.WHITE);
        play.setPadding(dp(a, 12), dp(a, 12), dp(a, 12), dp(a, 12));
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x24FFFFFF);
        play.setBackground(disc);
        play.setContentDescription("Play");
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48));
        pp.leftMargin = dp(a, 8);
        title.addView(play, pp);
        card.addView(title, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout songs = new LinearLayout(a);
        songs.setOrientation(LinearLayout.VERTICAL);
        card.addView(songs, new LinearLayout.LayoutParams(-1, dp(a, ROW * SONGS)));

        final String id = listId(c);
        List<Song> known = CACHE.get(id);
        if (known != null) {
            fill(a, songs, play, known, host);
            return card;
        }
        for (int i = 0; i < SONGS; i++) songs.addView(placeholder(a), new LinearLayout.LayoutParams(-1, dp(a, ROW)));
        YtMusic.Entity e = new YtMusic.Entity();
        e.kind = YtMusic.Entity.ALBUM;
        e.name = c.title;
        e.thumb = c.thumb;
        e.url = "https://music.youtube.com/playlist?list=" + id;
        YtMusic.albumAsync(e, new YtMusic.Cb<YtMusic.AlbumData>() {
            @Override public void onResult(YtMusic.AlbumData d) {
                CACHE.put(id, d.tracks);
                fill(a, songs, play, d.tracks, host);
            }
            @Override public void onError(Exception ex) { songs.removeAllViews(); }
        });
        return card;
    }

    /**
     * A glass edge: light catching the top-left and bottom-right of the rim, a faint hairline between them, and on the
     * Glass style the app's own edge highlight over it.
     */
    public static final class GlassEdge extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final GlassShaders.Rim rim = new GlassShaders.Rim();
        private final android.graphics.RectF box = new android.graphics.RectF();
        private final float density, radius;

        public GlassEdge(android.content.Context c, float radiusDp) {
            density = c.getResources().getDisplayMetrics().density;
            radius = radiusDp * density;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(1.4f * density);
        }

        @Override protected void onBoundsChange(android.graphics.Rect b) {
            float half = paint.getStrokeWidth() / 2f;
            box.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            paint.setShader(new android.graphics.LinearGradient(b.left, b.top, b.right, b.bottom,
                    new int[]{0x99FFFFFF, 0x26FFFFFF, 0x14FFFFFF, 0x66FFFFFF},
                    new float[]{0f, 0.3f, 0.7f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override public void draw(android.graphics.Canvas c) {
            float r = radius - paint.getStrokeWidth() / 2f;
            c.drawRoundRect(box, r, r, paint);
            if (!LiquidGlassSurface.isRecordingScene() && GlassStyle.effective() == GlassStyle.GLASS) {
                android.graphics.Rect b = getBounds();
                rim.draw(c, b.left, b.top, b.right, b.bottom, radius, density, 1f, 150);
            }
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private static void fill(final Activity a, LinearLayout box, View play, final List<Song> all, final Host host) {
        box.removeAllViews();
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { start(a, v, all, 0); }
        });
        for (int i = 0; i < Math.min(SONGS, all.size()); i++) {
            final int index = i;
            final Song s = all.get(i);
            LinearLayout r = new LinearLayout(a);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(a, 16), 0, dp(a, 4), 0);
            ImageView art = picture(a, 4);
            load(a, s.thumbUrl, ArtLoader.S_ROW, art, null);
            r.addView(art, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
            LinearLayout words = new LinearLayout(a);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(dp(a, 12), 0, 0, 0);
            words.addView(line(a, ColorUtil.clean(s.title), 16, Color.WHITE, 600));
            words.addView(line(a, s.artist, 14, 0xB3FFFFFF, 400));
            r.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            final ImageView more = new ImageView(a);
            more.setImageResource(R.drawable.ic_more_vert);
            more.setColorFilter(0xD9FFFFFF);
            more.setPadding(dp(a, 9), dp(a, 9), dp(a, 9), dp(a, 9));
            more.setContentDescription("More");
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.songMenu(s, v); }
            });
            r.addView(more, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { start(a, v, all, index); }
            });
            r.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { host.songMenu(s, more); return true; }
            });
            box.addView(r, new LinearLayout.LayoutParams(-1, dp(a, ROW)));
        }
    }

    private static void start(Activity a, View v, List<Song> songs, int index) {
        if (songs.isEmpty()) return;
        Haptics.play(v, Haptics.Haptic.RESUME);
        PlayerHub hub = PlayerHub.get(a);
        hub.setShuffle(false);
        hub.playList(new ArrayList<Song>(songs), index);
    }

    private static View placeholder(Activity a) {
        FrameLayout f = new FrameLayout(a);
        f.addView(block(a, 4, 0x14FFFFFF), at(a, 48, 48, 16, 8));
        f.addView(block(a, 3, 0x1AFFFFFF), at(a, 140, 12, 76, 17));
        f.addView(block(a, 3, 0x12FFFFFF), at(a, 90, 10, 76, 37));
        return f;
    }

    private static FrameLayout.LayoutParams at(Activity a, int w, int h, int left, int top) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(a, w), dp(a, h));
        p.leftMargin = dp(a, left);
        p.topMargin = dp(a, top);
        return p;
    }

    private static View block(Activity a, int radius, int color) {
        View v = new View(a);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(a, radius));
        g.setColor(color);
        v.setBackground(g);
        return v;
    }

    private static ImageView picture(final Activity a, final int radius) {
        ImageView v = new ImageView(a);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(0x14FFFFFF);
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(a, radius));
            }
        });
        return v;
    }

    private interface Art { void ready(Bitmap b); }

    private static void load(Activity a, String url, int px, final ImageView into, final Art done) {
        if (url == null || url.trim().length() == 0) return;
        Song s = new Song();
        s.remote = true;
        s.thumbUrl = url;
        s.videoId = url;
        s.id = Song.idFor(url);
        ArtLoader.load(a, s, px, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null) return;
                into.setImageBitmap(b);
                if (done != null) done.ready(b);
            }
        });
    }

    /** The hue of the cover's most colourful common colour, at a fixed depth and a held-back strength. */
    private static int colorOf(Bitmap b) {
        Bitmap small = Bitmap.createScaledBitmap(b, 24, 24, true);
        HashMap<Integer, Integer> counts = new HashMap<Integer, Integer>();
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 24; x++) {
                int key = small.getPixel(x, y) & 0x00E0E0E0;
                Integer n = counts.get(key);
                counts.put(key, n == null ? 1 : n + 1);
            }
        }
        float best = 0f, hue = 0f, sat = 0f;
        float[] hsv = new float[3];
        for (java.util.Map.Entry<Integer, Integer> e : counts.entrySet()) {
            if (e.getValue() < 8) continue;
            Color.colorToHSV(0xFF000000 | e.getKey() | 0x101010, hsv);
            float l = hsv[2] * (1f - hsv[1] / 2f);
            if (l < 0.12f || l > 0.92f) continue;
            float s = l <= 0f || l >= 1f ? 0f : (hsv[2] - l) / Math.min(l, 1f - l);
            float score = s * (1f - Math.abs(l - 0.5f));
            if (score > best) { best = score; hue = hsv[0]; sat = s; }
        }
        if (sat >= 0.08f) sat = Math.max(0.28f, Math.min(0.55f, sat));
        else sat = 0f;
        // HSL at lightness 0.17, written as HSV for Android
        float l = 0.17f;
        float v = l + sat * l;
        return Color.HSVToColor(new float[]{hue, v == 0f ? 0f : 2f * (1f - l / v), v});
    }

    private static TextView text(Activity a, String s, float sp, int color, int weight) {
        TextView t = new TextView(a);
        t.setText(s == null ? "" : s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(a, weight));
        return t;
    }

    private static TextView line(Activity a, String s, float sp, int color, int weight) {
        TextView t = text(a, s, sp, color, weight);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private static int dp(Activity a, int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
