package com.my.dial;

import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.InputStream;
import java.net.URL;
import java.util.Locale;

/** The pieces Evamu's screens share inside Dial: text, pills, faces, covers and the verification mark. */
final class EvamuKit {
    private EvamuKit() {}

    static final int GREY = 0xFF98989F, BADGE = 0xFFE3735E;
    private static final android.util.LruCache<String, Bitmap> IMAGES = new android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final java.util.concurrent.ExecutorService LOADER = java.util.concurrent.Executors.newFixedThreadPool(3);

    static int dp(Activity a, float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    static TextView text(Activity a, String s, float size, int color, int weight) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(a, weight));
        return t;
    }

    static LinearLayout card(Activity a, LinearLayout parent) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        c.setBackground(new ChipGlassDrawable(a, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(a, 12);
        parent.addView(c, lp);
        return c;
    }

    /** A pill: white when it is the main action, Dial's glass otherwise. */
    static TextView pill(Activity a, String label, boolean solid) {
        TextView t = text(a, label, 14, solid ? 0xFF111111 : Color.WHITE, 600);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(a, 18), dp(a, 9), dp(a, 18), dp(a, 9));
        style(a, t, solid);
        press(t);
        return t;
    }

    static void style(Activity a, TextView t, boolean solid) {
        if (solid) {
            GradientDrawable g = new GradientDrawable();
            g.setColor(Color.WHITE);
            g.setCornerRadius(dp(a, 20));
            t.setBackground(g);
        } else t.setBackground(new ChipGlassDrawable(a, 20));
        t.setTextColor(solid ? 0xFF111111 : Color.WHITE);
    }

    /** Sinks a little under the finger and springs back. */
    static void press(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View x, MotionEvent e) {
                int what = e.getActionMasked();
                if (what == MotionEvent.ACTION_DOWN) x.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();
                else if (what == MotionEvent.ACTION_UP || what == MotionEvent.ACTION_CANCEL)
                    x.animate().scaleX(1f).scaleY(1f).setDuration(260)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
                return false;
            }
        });
    }

    /** A round photo with the first letter standing in until there is one. */
    static final class Avatar extends FrameLayout {
        private final ImageView photo;
        private final TextView letter;

        Avatar(Activity a, float letterSize) {
            super(a);
            GradientDrawable round = new GradientDrawable();
            round.setShape(GradientDrawable.OVAL);
            round.setColor(0xFF2C2C2E);
            setBackground(round);
            setClipToOutline(true);
            letter = text(a, "", letterSize, Color.WHITE, 700);
            letter.setGravity(Gravity.CENTER);
            addView(letter, new FrameLayout.LayoutParams(-1, -1));
            photo = new ImageView(a);
            photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(photo, new FrameLayout.LayoutParams(-1, -1));
        }

        void name(String n) {
            letter.setText(n.length() == 0 ? "?" : n.substring(0, n.offsetByCodePoints(0, 1)).toUpperCase(Locale.ROOT));
        }

        void set(Bitmap b) { photo.setImageBitmap(b); }

        interface Got { void got(Bitmap b); }

        /** Fetches the small photo Evamu keeps for lists. */
        void load(final Activity a, final String uid, final Got then) {
            final String key = "face:" + uid;
            Bitmap known = IMAGES.get(key);
            if (known != null) {
                set(known);
                if (then != null) then.got(known);
                return;
            }
            LOADER.execute(new Runnable() {
                @Override public void run() {
                    try {
                        final Bitmap b = decode(EvamuCloud.photo(a, uid), 128);
                        if (b == null) return;
                        IMAGES.put(key, b);
                        post(new Runnable() {
                            @Override public void run() {
                                set(b);
                                if (then != null) then.got(b);
                            }
                        });
                    } catch (Throwable offline) { }
                }
            });
        }
    }

    /** A Base64 picture as Evamu stores it, shrunk to about [side] pixels; null when there is none. */
    static Bitmap decode(String base64, int side) {
        try {
            if (base64 == null || base64.length() == 0) return null;
            if (base64.startsWith("data:")) base64 = base64.substring(base64.indexOf(',') + 1);
            byte[] data = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            o.inSampleSize = 1;
            while (Math.min(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= side) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable broken) {
            return null;
        }
    }

    /** A song's cover from its web address. */
    static void cover(final ImageView into, final String url) {
        if (url == null || !url.startsWith("http")) return;
        Bitmap known = IMAGES.get(url);
        if (known != null) { into.setImageBitmap(known); return; }
        LOADER.execute(new Runnable() {
            @Override public void run() {
                try {
                    InputStream in = new URL(url).openStream();
                    final Bitmap b;
                    try { b = BitmapFactory.decodeStream(in); } finally { in.close(); }
                    if (b == null) return;
                    IMAGES.put(url, b);
                    into.post(new Runnable() { @Override public void run() { into.setImageBitmap(b); } });
                } catch (Throwable offline) { }
            }
        });
    }

    /** Evamu's verification mark: eight soft lobes with a rounded check. */
    static final class Badge extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path(), check = new Path();

        Badge(Activity a) {
            super(a);
            for (int i = 0; i <= 160; i++) {
                double r = 2 * Math.PI * i / 160, q = .92 + .08 * Math.cos(8 * r);
                float x = (float) (q * Math.cos(r)), y = (float) (q * Math.sin(r));
                if (i == 0) shape.moveTo(x, y); else shape.lineTo(x, y);
            }
            shape.close();
            check.moveTo(-.36f, 0f);
            check.lineTo(-.12f, .24f);
            check.lineTo(.37f, -.26f);
            fill.setColor(BADGE);
            tick.setColor(Color.WHITE);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
            tick.setStrokeWidth(.17f);
            setContentDescription("Verified");
        }

        /** Evamu's rule: the mark wears the photo's colour. */
        void color(Bitmap photo) {
            int c = photo == null ? 0 : ColorUtil.dominant(photo);
            if (c == 0) return;
            float[] hsv = new float[3];
            Color.colorToHSV(c, hsv);
            if (hsv[2] < .75f) hsv[2] = .75f;
            c = Color.HSVToColor(hsv);
            fill.setColor(c);
            boolean light = .299f * Color.red(c) + .587f * Color.green(c) + .114f * Color.blue(c) > 158f;
            tick.setColor(light ? Color.BLACK : Color.WHITE);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float half = Math.min(getWidth(), getHeight()) / 2f;
            c.translate(getWidth() / 2f, getHeight() / 2f);
            c.scale(half, half);
            c.drawPath(shape, fill);
            c.drawPath(check, tick);
        }
    }

    // ------------------------------------------------------------ iOS pieces, and their loading shapes

    /** A grouped list's container: rows sit inside one rounded glass, hairlines between them. */
    static LinearLayout group(Activity a, LinearLayout parent, int top) {
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(new ChipGlassDrawable(a, 22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(a, top);
        parent.addView(g, lp);
        return g;
    }

    static void hairline(Activity a, LinearLayout into, int inset) {
        View v = new View(a);
        v.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(a, .5f)));
        lp.leftMargin = dp(a, inset);
        into.addView(v, lp);
    }

    static ImageView icon(Activity a, int res, float alpha) {
        ImageView i = new ImageView(a);
        i.setImageResource(res);
        i.setColorFilter(Color.WHITE);
        i.setAlpha(alpha);
        return i;
    }

    /**
     * The loading shape of one line of text: an unseen text of the same size and face holds the exact
     * height, and the shimmering bar lies where the words will be.
     */
    static View bone(Activity a, float size, int weight, int width, boolean centred) {
        FrameLayout f = new FrameLayout(a);
        TextView ghost = text(a, "Ag", size, Color.TRANSPARENT, weight);
        ghost.setSingleLine(true);
        f.addView(ghost, new FrameLayout.LayoutParams(-2, -2));
        f.addView(new ShimmerView(a).radius(dp(a, size * .35f)), new FrameLayout.LayoutParams(dp(a, width), dp(a, size * .8f),
                Gravity.CENTER_VERTICAL | (centred ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT)));
        f.setLayoutParams(new LinearLayout.LayoutParams(centred ? -1 : dp(a, width), -2));
        return f;
    }

    static View circle(Activity a) { return new ShimmerView(a).circle(); }

    /** A drawn flame: orange while lit, grey once the day has passed without a rating. */
    static final class Flame extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final boolean lit;

        Flame(Activity a, boolean lit) {
            super(a);
            this.lit = lit;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            path.reset();
            path.moveTo(w * .52f, h * .02f);
            path.cubicTo(w * .62f, h * .28f, w * .92f, h * .40f, w * .88f, h * .66f);
            path.cubicTo(w * .85f, h * .88f, w * .68f, h * .98f, w * .50f, h * .98f);
            path.cubicTo(w * .30f, h * .98f, w * .12f, h * .86f, w * .12f, h * .64f);
            path.cubicTo(w * .12f, h * .46f, w * .24f, h * .34f, w * .34f, h * .26f);
            path.cubicTo(w * .34f, h * .40f, w * .40f, h * .46f, w * .47f, h * .46f);
            path.cubicTo(w * .56f, h * .36f, w * .56f, h * .20f, w * .52f, h * .02f);
            path.close();
            paint.setColor(lit ? 0xFFFF7A2F : 0xFF636366);
            c.drawPath(path, paint);
        }
    }
}
