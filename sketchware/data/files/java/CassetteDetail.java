package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * One cassette taken off the shelf: it comes forward and turns to face you over the blurred shelf, its reels
 * turning, with its numbers under it on two pages. Tap the cassette (or go back) and it returns to its place.
 */
public class CassetteDetail extends FrameLayout {

    public interface Host {
        /** Where the source cassette is now: {centre y in this view, how far the shelf is turned}. */
        float[] source();
        void closed();
    }

    private final float d;
    private final CassetteArt art;
    private final Host host;
    private final CassetteArt.Tape tape;
    private final ImageView veil;
    private final Hero hero;
    private final LinearLayout info;
    private ValueAnimator anim;
    private float progress;
    private boolean closing;
    private float[] from;

    public CassetteDetail(Activity act, CassetteArt art, CassetteArt.Tape tape, View shelf, Host host) {
        super(act);
        this.art = art;
        this.host = host;
        this.tape = tape;
        d = act.getResources().getDisplayMetrics().density;
        setClickable(true);

        veil = new ImageView(act);
        veil.setScaleType(ImageView.ScaleType.FIT_XY);
        veil.setImageBitmap(backdrop(shelf));
        addView(veil, new LayoutParams(-1, -1));
        veil.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) { close(); }
        });

        info = new LinearLayout(act);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setAlpha(0f);
        veil.setAlpha(0f);
        addView(info, new LayoutParams(-1, -1));

        hero = new Hero(act);
        addView(hero, new LayoutParams(-1, -1));
    }

    /** The shelf as it is, small, blurred and darkened. */
    private Bitmap backdrop(View shelf) {
        int w = Math.max(1, shelf.getWidth() / 10), h = Math.max(1, shelf.getHeight() / 10);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(0xFF000000);
        c.scale(w / (float) Math.max(1, shelf.getWidth()), h / (float) Math.max(1, shelf.getHeight()));
        shelf.draw(c);
        CassetteArt.blur(b, 3, 3);
        c = new Canvas(b);
        c.drawColor(0xA8000000);
        return b;
    }

    private float scale() { return Math.min(0.86f, getHeight() * 0.28f / hero.box.h); }
    private float targetY(float topInset) { return topInset + 16 * d + hero.box.h * scale() / 2f; }

    private float insetTop;

    /** Lays the text out under where the cassette will land, then lifts it there. */
    public void show(final int top, final int bottom, final View body) {
        insetTop = top;
        post(new Runnable() {
            @Override public void run() {
                if (closing || getWidth() == 0) return;
                hero.box.size(getWidth());
                int under = Math.round(targetY(insetTop) + hero.box.h * scale() / 2f + 20 * d);
                info.setPadding(0, under, 0, bottom);
                info.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));
                if (from == null) from = host.source();
                hero.invalidate();
                run_(0f, 1f, 620);
            }
        });
    }

    private void run_(float a, float b, long ms) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(a, b);
        anim.setDuration(ms);
        anim.setInterpolator(new PathInterpolator(0.65f, 0f, 0.35f, 1f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator v) {
                progress = (Float) v.getAnimatedValue();
                veil.setAlpha(progress);
                float i = StatsUi.clamp01((progress - 0.55f) / 0.45f);
                info.setAlpha(i);
                info.setTranslationY((1f - i) * 18 * d);
                hero.invalidate();
            }
        });
        if (b == 0f) anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator v) { host.closed(); }
        });
        anim.start();
    }

    public void close() {
        if (closing) return;
        closing = true;
        if (from == null) {
            host.closed();
            return;
        }
        from = host.source();
        run_(progress, 0f, 520);
    }

    private final class Hero extends View {
        final CassetteShelf.Box box = new CassetteShelf.Box(d);
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private Bitmap work;
        private boolean pressed;
        private final Runnable redraw = new Runnable() {
            @Override public void run() { work = null; invalidate(); }
        };

        Hero(Activity a) { super(a); }

        @Override protected void onDraw(Canvas c) {
            if (getWidth() == 0) return;
            box.size(getWidth());
            if (from == null) from = host.source();   // the first frame: exactly over the one on the shelf
            float v = progress;
            float m = from[1];
            float y0 = from[0], y1 = targetY(insetTop);
            float y = y0 + (y1 - y0) * v;
            float z0 = (-box.h / 2f) + ((-box.t / 2f) - (-box.h / 2f)) * m, z1 = -box.t / 2f;
            float z = z0 + (z1 - z0) * v + (float) Math.sin(v * Math.PI) * 60 * d;
            float rot0 = -90f + 90f * m;
            art.want(tape, redraw);
            int fw = Math.min(Math.round(box.w), 600);
            Bitmap face = art.face(tape, fw);
            if (!closing && v >= 1f) {
                if (work == null || work.getWidth() != face.getWidth()) work = face.copy(Bitmap.Config.ARGB_8888, true);
                Canvas wc = new Canvas(work);
                wc.scale(fw / 340f, fw / 340f);
                float deg = (android.os.SystemClock.uptimeMillis() % 2600) * 360f / 2600f;
                CassetteArt.drawReel(wc, p, 102, 108, deg);
                CassetteArt.drawReel(wc, p, 238, 108, deg);
                face = work;
                postInvalidateOnAnimation();
            }
            int sw = Math.min(Math.round(box.w), 900);
            Bitmap spine = art.spine(tape, sw, Math.round(sw * box.t / box.w));
            box.draw(c, getWidth() / 2f, getHeight() / 2f, 0, y - getHeight() / 2f, z, rot0 * (1f - v),
                    1f + (scale() - 1f) * v, (1f - m) * 0.3f * (1f - v), 0f, CassetteArt.colorOf(tape), face, null, spine, null);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                pressed = box.contains(e.getX(), e.getY());
                return pressed;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_UP && pressed) close();
            return true;
        }
    }
}
