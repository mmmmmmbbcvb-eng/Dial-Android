package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.LruCache;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Draws the pictures the Stats cassettes are made of: the two faces and the spine, plus their soft copies. */
public final class CassetteArt {

    /** One cassette on a shelf: a song, an album or an artist. */
    public static final class Tape {
        public static final int SONG = 0, ALBUM = 1, ARTIST = 2;
        public int kind, rank, plays;
        public long ms;
        public String title = "", by = "", key = "";
        public StatsEngine.Play sample;
        /** The songs behind it (one for a song). */
        public final List<StatsEngine.SongAgg> songs = new ArrayList<StatsEngine.SongAgg>();

        Bitmap cover;
        int color;
        boolean asked;
    }

    private static final int[] COLORS = {0xFFCBD97C, 0xFF35A557, 0xFFD98A2B, 0xFFD9D8DC, 0xFF8D7FC4, 0xFF4F3F42, 0xFF9DB4D6,
            0xFFC9C3BC, 0xFFA9D5EE, 0xFFD92F73, 0xFFC92C3F, 0xFF2F7FAE, 0xFF7FB5A2, 0xFF4B3B86, 0xFF3F5250};
    private static final int[] SHAPES = {0xFFE8553D, 0xFFF2B134, 0xFF2F8F83, 0xFF3552A1, 0xFF7A3E8E, 0xFF8DB255, 0xFFE9E2CF,
            0xFFC4476A, 0xFF22333B};

    private final Context ctx;
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(36 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    public CassetteArt(Context c) { ctx = c; }

    public void clear() { cache.evictAll(); }

    public static int colorOf(Tape t) {
        if (t.color == 0) t.color = COLORS[(t.title.hashCode() & 0x7FFFFFFF) % COLORS.length];
        return t.color;
    }

    /** Asks for the song's cover once; [ready] runs when it arrives, and the cassette takes its colour. */
    public void want(final Tape t, final Runnable ready) {
        if (t.asked || t.sample == null) return;
        t.asked = true;
        Song s = StatsUi.artSong(t.sample);
        if (!s.remote && s.uri == null) return;
        if (s.remote && (s.thumbUrl == null || s.thumbUrl.length() == 0)) return;
        ArtLoader.load(ctx, s, 400, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null) return;
                t.cover = b;
                int c = ColorUtil.dominant(b);
                if (c != 0) t.color = c;
                ready.run();
            }
        });
    }

    private String key(Tape t, String what, int w) {
        return what + w + "|" + t.kind + "|" + t.key + "|" + t.rank + "|" + t.plays + "|" + (t.cover != null) + "|" + colorOf(t);
    }

    // ------------------------------------------------------------ the face

    /** 340 x 224 design units, [w] pixels wide. */
    public Bitmap face(Tape t, int w) {
        String k = key(t, "f", w);
        Bitmap b = cache.get(k);
        if (b != null) return b;
        int h = Math.round(w * 224f / 340f);
        b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(w / 340f, w / 340f);
        drawFace(c, t);
        cache.put(k, b);
        return b;
    }

    private void drawFace(Canvas c, Tape t) {
        int color = colorOf(t);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        RectF r = new RectF(0, 0, 340, 224);
        p.setColor(color);
        c.drawRoundRect(r, 11, 11, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        p.setColor(0x4DFFFFFF);
        r.set(1, 1, 339, 223);
        c.drawRoundRect(r, 10, 10, p);
        p.setStyle(Paint.Style.FILL);

        // the sticker: the cover (or shapes of its own), a grey wash, the white strip on top
        c.save();
        Path clip = new Path();
        clip.addRoundRect(new RectF(24, 22, 316, 158), 3, 3, Path.Direction.CW);
        c.clipPath(clip);
        RectF art = new RectF(24, 54, 316, 158);
        if (t.cover != null) {
            int bw = t.cover.getWidth(), bh = t.cover.getHeight();
            float want = art.width() / art.height();
            int sw = bw, sh = Math.round(bw / want);
            if (sh > bh) { sh = bh; sw = Math.round(bh * want); }
            Rect src = new Rect((bw - sw) / 2, (bh - sh) / 2, (bw + sw) / 2, (bh + sh) / 2);
            p.setColor(0xFFFFFFFF);
            c.drawBitmap(t.cover, src, art, p);
        } else {
            drawShapes(c, p, t);
        }
        p.setColor(0x52777777);
        c.drawRect(art, p);
        p.setColor(0xFFF8F7F4);
        c.drawRect(24, 22, 316, 54, p);
        p.setColor(0xFFC9C6BF);
        c.drawRect(32, 45, 308, 46, p);
        c.restore();

        p.setTypeface(Fonts.of(ctx, 500));
        p.setColor(0xFF77736B);
        p.setTextSize(6.5f);
        c.drawText("CASSETTE LABEL", 32, 41, p);
        c.drawText("N.R. \u25a2", 188, 41, p);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("\u2758 \u25a2 IN  \u25a2 OUT", 304, 41, p);
        p.setTextAlign(Paint.Align.LEFT);
        if (t.rank <= 3) {
            p.setTypeface(Typeface.create("cursive", Typeface.BOLD));
            p.setTextSize(21);
            p.setColor(0xFF15151A);
            c.drawText("No." + t.rank + (t.rank == 1 ? " \uD83D\uDD25" : ""), 98, 43, p);
        }
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Fonts.of(ctx, 500));
        p.setTextSize(12);
        c.drawText("Aside", 34, 80, p);
        p.setTextSize(8.5f);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("Noise", 308, 80, p);
        c.drawText("reduction", 308, 91, p);
        p.setTextAlign(Paint.Align.LEFT);

        // the window and the two hubs
        p.setColor(color);
        r.set(70, 84, 270, 132);
        c.drawRoundRect(r, 24, 24, p);
        p.setColor(0xFF3A3432);
        c.drawRect(134, 94, 206, 122, p);
        p.setColor(0xFF17120F);
        c.drawRect(160, 94, 180, 122, p);
        p.setColor(color);
        c.drawCircle(102, 108, 19, p);
        c.drawCircle(238, 108, 19, p);
        p.setColor(0xFFF3F1EC);
        c.drawCircle(102, 108, 15, p);
        c.drawCircle(238, 108, 15, p);
        drawReel(c, p, 102, 108, 0);
        drawReel(c, p, 238, 108, 0);

        p.setColor(0xFFFFFFFF);
        c.drawCircle(78, 145, 6.5f, p);
        p.setColor(0xFF333333);
        c.drawRect(74.5f, 143.8f, 81.5f, 146.2f, p);
        p.setColor(0xFFFFFFFF);
        p.setTypeface(Fonts.of(ctx, 800));
        p.setTextSize(17);
        c.drawText("DIAL", 87, 151, p);
        p.setTypeface(Fonts.of(ctx, 500));
        p.setTextSize(7.5f);
        c.drawText("Normal Bias 120\u03bcs EQ", 138, 148, p);
        p.setTextSize(17);
        c.drawText("A|90", 226, 151, p);
        p.setTextSize(5);
        p.setTextAlign(Paint.Align.RIGHT);
        c.drawText("MADE IN JAPAN", 311, 149, p);
        p.setTextAlign(Paint.Align.LEFT);

        // the raised plate at the bottom and its holes
        Path plate = new Path();
        plate.moveTo(56, 224);
        plate.lineTo(68, 176);
        plate.lineTo(272, 176);
        plate.lineTo(284, 224);
        plate.close();
        p.setColor(0x12000000);
        c.drawPath(plate, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1);
        p.setColor(0x40FFFFFF);
        c.drawPath(plate, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF1B171A);
        c.drawCircle(93, 205, 6.5f, p);
        c.drawCircle(247, 205, 6.5f, p);
        r.set(119, 193, 129, 203);
        c.drawRoundRect(r, 2, 2, p);
        r.set(211, 193, 221, 203);
        c.drawRoundRect(r, 2, 2, p);
    }

    private void drawShapes(Canvas c, Paint p, Tape t) {
        Random r = new Random((t.title + t.by).hashCode());
        p.setColor(SHAPES[r.nextInt(SHAPES.length)]);
        c.drawRect(24, 54, 316, 158, p);
        for (int i = 0; i < 7; i++) {
            float x = 24 + r.nextFloat() * 292, y = 54 + r.nextFloat() * 104;
            p.setColor(SHAPES[r.nextInt(SHAPES.length)]);
            if (r.nextBoolean()) {
                c.drawCircle(x, y, 12 + r.nextFloat() * 42, p);
            } else {
                Path path = new Path();
                path.moveTo(x, y);
                path.rQuadTo(40 - r.nextFloat() * 80, -60 * r.nextFloat(), 50 + r.nextFloat() * 60, 10 - r.nextFloat() * 20);
                path.rQuadTo(-30, 40, -20 - r.nextFloat() * 50, 30 + r.nextFloat() * 40);
                path.close();
                c.drawPath(path, p);
            }
        }
    }

    /** The black centre of a hub with its six teeth, turned by [deg]. Also used to spin them in the detail view. */
    static void drawReel(Canvas c, Paint p, float cx, float cy, float deg) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF0D0C0C);
        c.drawCircle(cx, cy, 10.5f, p);
        p.setColor(0xFFF3F1EC);
        c.save();
        c.rotate(deg, cx, cy);
        for (int i = 0; i < 6; i++) {
            c.drawRect(cx + 7.5f, cy - 1.8f, cx + 11.5f, cy + 1.8f, p);
            c.rotate(60, cx, cy);
        }
        c.restore();
    }

    // ------------------------------------------------------------ the spine

    public Bitmap spine(Tape t, int w, int h) {
        String k = key(t, "s" + h + "x", w);
        Bitmap b = cache.get(k);
        if (b != null) return b;
        b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float u = w / 340f;
        int color = colorOf(t);
        boolean light = (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) > 158;
        int ink = light ? 0xFF26262B : 0xFFFFFFFF;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        RectF r = new RectF(0, 0, w, h);
        p.setColor(color);
        c.drawRoundRect(r, 3 * u, 3 * u, p);
        p.setShader(new LinearGradient(0, 0, w, 0, new int[]{0x30FFFFFF, 0x00FFFFFF, 0x00000000, 0x1F000000},
                new float[]{0f, 0.22f, 0.82f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 3 * u, 3 * u, p);
        p.setShader(null);

        TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        tp.setColor(ink);
        float size = 13.5f * u;
        float base = h / 2f + size * 0.36f;

        tp.setTypeface(Fonts.of(ctx, 500));
        tp.setTextSize(10.5f * u);
        tp.setAlpha(140);
        c.drawText(String.valueOf(t.rank), 10 * u, base, tp);
        String plays = t.plays + "\u00d7";
        c.drawText(plays, w - 10 * u - tp.measureText(plays), base, tp);

        float room = w - 72 * u, gap = 7 * u;
        String title = t.title, by = t.by;
        tp.setTextSize(size);
        tp.setTypeface(Fonts.of(ctx, 700));
        float tw = tp.measureText(title);
        tp.setTypeface(Fonts.of(ctx, 400));
        float bw = tp.measureText(by);
        if (tw + gap + bw > room) {
            float forBy = Math.max(room - gap - tw, Math.min(bw, room * 0.3f));
            by = TextUtils.ellipsize(by, tp, forBy, TextUtils.TruncateAt.END).toString();
            bw = tp.measureText(by);
            tp.setTypeface(Fonts.of(ctx, 700));
            title = TextUtils.ellipsize(title, tp, room - gap - bw, TextUtils.TruncateAt.END).toString();
            tw = tp.measureText(title);
        }
        float x = (w - (tw + gap + bw)) / 2f;
        tp.setTypeface(Fonts.of(ctx, 700));
        tp.setColor(ink);
        c.drawText(title, x, base, tp);
        tp.setTypeface(Fonts.of(ctx, 400));
        tp.setAlpha(175);
        c.drawText(by, x + tw + gap, base, tp);
        cache.put(k, b);
        return b;
    }

    // ------------------------------------------------------------ soft copies, for the top and bottom edges

    public Bitmap soft(Tape t, Bitmap sharp, String what) {
        String k = key(t, "b" + what, sharp.getWidth());
        Bitmap b = cache.get(k);
        if (b != null) return b;
        int w = Math.max(8, sharp.getWidth() / 7), h = Math.max(4, sharp.getHeight() / 7);
        b = Bitmap.createScaledBitmap(sharp, w, h, true).copy(Bitmap.Config.ARGB_8888, true);
        blur(b, 2, 2);
        cache.put(k, b);
        return b;
    }

    /** A small box blur, [passes] times over. */
    static void blur(Bitmap b, int radius, int passes) {
        int w = b.getWidth(), h = b.getHeight();
        int[] a = new int[w * h], o = new int[w * h];
        b.getPixels(a, 0, w, 0, 0, w, h);
        for (int i = 0; i < passes; i++) {
            pass(a, o, w, h, radius, 1, w);
            pass(o, a, h, w, radius, w, 1);
        }
        b.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static void pass(int[] in, int[] out, int len, int lines, int radius, int step, int lineStep) {
        for (int l = 0; l < lines; l++) {
            int start = l * lineStep;
            for (int i = 0; i < len; i++) {
                int a = 0, r = 0, g = 0, b = 0, n = 0;
                for (int j = -radius; j <= radius; j++) {
                    int q = Math.max(0, Math.min(len - 1, i + j));
                    int v = in[start + q * step];
                    a += v >>> 24;
                    r += (v >> 16) & 255;
                    g += (v >> 8) & 255;
                    b += v & 255;
                    n++;
                }
                out[start + i * step] = ((a / n) << 24) | ((r / n) << 16) | ((g / n) << 8) | (b / n);
            }
        }
    }
}
