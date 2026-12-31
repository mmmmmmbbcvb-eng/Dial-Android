package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Java port of Dial's original animated playlist backdrop: one large front
 * sleeve with several smaller sleeves floating around it.  It is intentionally
 * drawn as one view so the page has the same continuous, moving artwork instead
 * of a static ImageView collage.
 */
public final class PlaylistCollageView extends View {
    private static final int MAX_TILES = 8;
    private static final float[] X = {-0.02f, 0.50f, 1.00f, 0.98f, 0.02f, 0.90f, 0.16f, 0.60f};
    private static final float[] Y = { 0.20f, 0.02f, 0.06f, 0.42f, 0.62f, 0.76f, 0.86f, 0.92f};
    private static final float[] SIZE = {0.46f,0.44f,0.36f,0.38f,0.40f,0.30f,0.26f,0.24f};
    private static final float[] ROT = {-9f,0f,14f,9f,-5f,7f,-12f,6f};
    private static final float[] DEPTH = {0.85f,0.60f,0.70f,1.00f,0.90f,0.55f,0.50f,0.45f};
    private static final float[] PERIOD = {31f,27f,34f,23f,29f,37f,33f,39f};
    private static final float[] PHASE = {0.4f,2.1f,4.0f,5.2f,1.3f,3.3f,0.9f,2.7f};
    private static final float[] AMP_X = {0.030f,0.024f,0.026f,0.030f,0.028f,0.022f,0.020f,0.020f};
    private static final float[] AMP_Y = {0.022f,0.030f,0.020f,0.026f,0.030f,0.024f,0.020f,0.020f};
    private static final float[] AMP_R = {2.2f,3.0f,2.5f,3.0f,2.5f,3.0f,3.0f,3.0f};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Bitmap> tiles = new ArrayList<Bitmap>();
    private Bitmap main;
    private Uri customMain;
    private boolean animated = true;
    private long started = SystemClock.uptimeMillis();
    private boolean running;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!running) return;
            invalidate();
            postDelayed(this, 33L);
        }
    };

    public PlaylistCollageView(Context c) {
        super(c);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(dp(1));
        border.setColor(0x38FFFFFF);
        setBackground(new ColorDrawable(Color.TRANSPARENT));
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    public void setAnimated(boolean on) {
        animated = on;
        invalidate();
    }

    public boolean isAnimated() { return animated; }

    public void setSongs(List<Song> songs) {
        tiles.clear();
        if (customMain == null) main = null;
        if (songs != null) {
            List<Song> distinct = PlaylistsPage.distinctCovers(songs, MAX_TILES + 1);
            for (int i = 0; i < distinct.size(); i++) {
                final int index = i;
                ArtLoader.load(getContext(), distinct.get(i), index == 0 ? ArtLoader.S_BIG : ArtLoader.S_TILE,
                        new ArtLoader.Callback() {
                            @Override public void onArt(Bitmap b) {
                                if (b == null) return;
                                while (tiles.size() <= index) tiles.add(null);
                                tiles.set(index, b);
                                if (index == 0) main = b;
                                invalidate();
                            }
                        });
            }
        }
        invalidate();
    }

    public void setMainUrl(String url) {
        if (url == null || url.length() == 0) return;
        final Song s = new Song();
        s.remote = true;
        s.videoId = "collage-main-" + url.hashCode();
        s.thumbUrl = url;
        ArtLoader.load(getContext(), s, ArtLoader.S_BIG, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b != null) { main = b; invalidate(); }
            }
        });
    }

    public void setCustomMain(Uri uri) {
        customMain = uri;
        if (uri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap b = null;
                InputStream in = null;
                try {
                    in = getContext().getContentResolver().openInputStream(customMain);
                    if (in != null) b = android.graphics.BitmapFactory.decodeStream(in);
                } catch (Throwable ignored) {
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignored) { }
                }
                final Bitmap result = b;
                post(new Runnable() { @Override public void run() { if (result != null) { main = result; invalidate(); } } });
            }
        }).start();
    }

    public void clearCustomMain() { customMain = null; }

    /** The cover the page is showing: the main picture, or the first tile; null until one has loaded. */
    public Bitmap art() { return main != null ? main : tileAt(0); }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        started = SystemClock.uptimeMillis();
        post(ticker);
    }

    @Override protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    private Path roundPath(float cx, float cy, float side, int kind) {
        float h = side * .5f;
        float r;
        switch (kind) {
            case 1: r = side * .50f; break;
            case 2: r = side * .45f; break;
            case 3: r = side * .30f; break;
            default: r = side * .22f;
        }
        Path p = new Path();
        p.addRoundRect(new RectF(cx-h, cy-h, cx+h, cy+h), r, r, Path.Direction.CW);
        return p;
    }

    private Bitmap tileAt(int index) {
        if (index < 0 || index >= tiles.size()) return null;
        return tiles.get(index);
    }

    private void drawTile(Canvas c, Bitmap b, float cx, float cy, float side, float rot, float scale, float alpha, float dim, int shape) {
        if (b == null) return;
        c.save();
        c.translate(cx, cy);
        c.rotate(rot);
        c.scale(scale, scale);
        Path path = roundPath(0, 0, side, shape);
        c.clipPath(path);
        RectF dst = new RectF(-side/2f, -side/2f, side/2f, side/2f);
        int m = Math.min(b.getWidth(), b.getHeight());
        Rect src = new Rect((b.getWidth()-m)/2, (b.getHeight()-m)/2, (b.getWidth()+m)/2, (b.getHeight()+m)/2);
        paint.setAlpha(Math.max(0, Math.min(255, (int)(255f * alpha))));
        c.drawBitmap(b, src, dst, paint);
        if (dim > 0f) {
            paint.setColor(Color.BLACK);
            paint.setAlpha((int)(255f * dim * alpha));
            c.drawRect(dst, paint);
        }
        border.setAlpha(Math.max(0, Math.min(255, (int)(56f * alpha))));
        c.drawPath(path, border);
        c.restore();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth();
        float h = Math.max(1, getHeight());
        if (main == null && tileAt(0) == null) return;
        float t = animated ? (SystemClock.uptimeMillis() - started) / 1000f : 0f;

        // Furthest covers first, just like the original.
        for (int order = 0; order < MAX_TILES; order++) {
            int i = order;
            Bitmap b = tileAt(i + 1);
            if (b == null) continue;
            double omega = 2.0 * Math.PI / PERIOD[i];
            float dx = AMP_X[i] * w * DEPTH[i] * (float)Math.sin(omega * t + PHASE[i]);
            float dy = AMP_Y[i] * w * DEPTH[i] * (float)Math.sin(omega * .83 * t + PHASE[i] * 1.7 + 1.1);
            float rot = ROT[i] + AMP_R[i] * (float)Math.sin(omega * .61 * t + PHASE[i] * .9);
            float sc = 1f + .03f * (float)Math.sin(omega * 1.2 * t + PHASE[i] * 2.3);
            float alpha = .94f + .06f * (float)Math.sin(omega * .37 * t + PHASE[i]);
            drawTile(c, b, X[i] * w + dx, Y[i] * h + dy, SIZE[i] * w, rot, sc, alpha,
                    (1f - DEPTH[i]) * .45f, i % 4);
        }

        Bitmap front = main != null ? main : tileAt(0);
        if (front == null) return;
        float side = Math.max(2f, Math.min(w * .60f, h * .56f));
        float cx = w / 2f + .012f * w * (float)Math.sin(2.0 * Math.PI * t / 26.0 * .7 + 1.0);
        float cy = h * .40f + .012f * w * (float)Math.sin(2.0 * Math.PI * t / 26.0 * .9 + 2.0);
        float rot = -7f + 1.6f * (float)Math.sin(2.0 * Math.PI * t / 26.0);
        float sc = 1f + .012f * (float)Math.sin(2.0 * Math.PI * t / 26.0 * 1.3);
        drawTile(c, front, cx, cy + .02f * w, side, rot, sc, 1f, 0f, 3);
    }
}
