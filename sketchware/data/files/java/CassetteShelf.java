package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.OverScroller;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * A shelf of cassettes seen in perspective. Lying flat, each shows its spine with the title on it, and above and
 * below the middle of the screen you see under and over it; "mode" turns them all to face the front.
 * The boxes are projected by hand and their faces mapped on with Matrix.setPolyToPoly, so it needs no 3D library
 * and works on every Android version the app does.
 */
public class CassetteShelf extends View {

    public interface Listener {
        /** A cassette was tapped. [centerY] is where it is in this view, [mode] how far it is turned. */
        void open(CassetteShelf shelf, int index, float centerY, float mode);
        void scrolled(CassetteShelf shelf);
    }

    /** Draws one cassette at a pose. Shared with the detail view. */
    public static final class Box {
        private final float d, persp;
        private final Paint bmp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final Path path = new Path();
        private final float[] src = new float[8], dst = new float[8];
        public float w, h, t;
        /** The front faces drawn last, for taps: up to 3 quads of 8 numbers. */
        public final float[][] hit = new float[6][8];
        public int hits;

        public Box(float density) {
            d = density;
            persp = 1100f * density;
        }

        public void size(int viewWidth) {
            w = Math.min(viewWidth * 0.87f, 360 * d);
            h = w * 0.66f;
            t = Math.max(30 * d, w * 0.094f);
        }

        /**
         * @param cx,cy    where the eye looks, in view pixels
         * @param x,y,z    the cassette's centre from there (z towards the eye)
         * @param rot      degrees about the horizontal axis: -90 shows the spine, 0 the face
         * @param shade    0..1 of black over the faces
         * @param soft     0..1 how blurred
         * @param face     the face picture; spine may be null
         */
        public void draw(Canvas c, float cx, float cy, float x, float y, float z, float rot, float scale,
                         float shade, float soft, int color, Bitmap face, Bitmap faceSoft, Bitmap spine, Bitmap spineSoft) {
            double a = Math.toRadians(rot);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            float X = w / 2f * scale, Y = h / 2f * scale, Z = t / 2f * scale;
            hits = 0;
            // sides first, so the pictures' rounded corners sit over them
            side(c, cx, cy, x, y, z, cos, sin, color, 0.22f, soft, -X, Y, Z, X, Y, Z, X, Y, -Z, -X, Y, -Z);
            side(c, cx, cy, x, y, z, cos, sin, color, 0.14f, soft, -X, -Y, -Z, -X, -Y, Z, -X, Y, Z, -X, Y, -Z);
            side(c, cx, cy, x, y, z, cos, sin, color, 0.3f, soft, X, -Y, Z, X, -Y, -Z, X, Y, -Z, X, Y, Z);
            picture(c, cx, cy, x, y, z, cos, sin, face, faceSoft, shade, soft, -X, -Y, Z, X, -Y, Z, X, Y, Z, -X, Y, Z);
            picture(c, cx, cy, x, y, z, cos, sin, face, faceSoft, shade, soft, X, -Y, -Z, -X, -Y, -Z, -X, Y, -Z, X, Y, -Z);
            if (spine != null) picture(c, cx, cy, x, y, z, cos, sin, spine, spineSoft, 0f, soft,
                    -X, -Y, -Z, X, -Y, -Z, X, -Y, Z, -X, -Y, Z);
            else side(c, cx, cy, x, y, z, cos, sin, color, 0.05f, soft, -X, -Y, -Z, X, -Y, -Z, X, -Y, Z, -X, -Y, Z);
        }

        /** Projects four corners into dst; false when the face points away. */
        private boolean project(float cx, float cy, float x, float y, float z, float cos, float sin, float... p) {
            for (int i = 0; i < 4; i++) {
                float px = p[i * 3], py = p[i * 3 + 1], pz = p[i * 3 + 2];
                float ry = py * cos - pz * sin, rz = py * sin + pz * cos;
                float k = persp / Math.max(persp * 0.3f, persp - (z + rz));
                dst[i * 2] = cx + (x + px) * k;
                dst[i * 2 + 1] = cy + (y + ry) * k;
            }
            float area = (dst[2] - dst[0]) * (dst[5] - dst[1]) - (dst[3] - dst[1]) * (dst[4] - dst[0]);
            return area > d * d * 4;
        }

        private void quad() {
            path.rewind();
            path.moveTo(dst[0], dst[1]);
            path.lineTo(dst[2], dst[3]);
            path.lineTo(dst[4], dst[5]);
            path.lineTo(dst[6], dst[7]);
            path.close();
        }

        private void keep() {
            if (hits < hit.length) System.arraycopy(dst, 0, hit[hits++], 0, 8);
        }

        private void side(Canvas c, float cx, float cy, float x, float y, float z, float cos, float sin,
                          int color, float dim, float soft, float... p) {
            if (!project(cx, cy, x, y, z, cos, sin, p)) return;
            keep();
            quad();
            fill.setColor(ColorUtil.mix(color, 0xFF000000, dim));
            fill.setAlpha(Math.round(255 * (1f - soft * 0.8f)));
            c.drawPath(path, fill);
        }

        private void picture(Canvas c, float cx, float cy, float x, float y, float z, float cos, float sin,
                             Bitmap sharp, Bitmap blurred, float shade, float soft, float... p) {
            if (!project(cx, cy, x, y, z, cos, sin, p)) return;
            keep();
            if (sharp == null) return;
            if (soft < 0.99f) map(c, sharp, Math.round(255 * (1f - soft * 0.85f)));
            if (soft > 0.01f && blurred != null) map(c, blurred, Math.round(255 * Math.min(1f, soft * 1.1f)));
            if (shade > 0.01f) {
                quad();
                fill.setColor(0xFF000000);
                fill.setAlpha(Math.round(255 * shade));
                c.drawPath(path, fill);
            }
        }

        private void map(Canvas c, Bitmap b, int alpha) {
            float bw = b.getWidth(), bh = b.getHeight();
            src[0] = 0; src[1] = 0; src[2] = bw; src[3] = 0; src[4] = bw; src[5] = bh; src[6] = 0; src[7] = bh;
            m.setPolyToPoly(src, 0, dst, 0, 4);
            bmp.setAlpha(alpha);
            c.drawBitmap(b, m, bmp);
        }

        public boolean contains(float px, float py) {
            for (int f = 0; f < hits; f++) {
                float[] q = hit[f];
                boolean in = true;
                for (int i = 0; i < 4; i++) {
                    int j = (i + 1) % 4;
                    if ((q[j * 2] - q[i * 2]) * (py - q[i * 2 + 1]) - (q[j * 2 + 1] - q[i * 2 + 1]) * (px - q[i * 2]) < 0) in = false;
                }
                if (in) return true;
            }
            return false;
        }
    }

    private final float d;
    private final CassetteArt art;
    private final Listener listener;
    private final Box box;
    private final OverScroller scroller;
    private final int slop, maxFling;
    private final Paint note = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<CassetteArt.Tape> tapes = new ArrayList<CassetteArt.Tape>();
    private final Runnable redraw = new Runnable() {
        @Override public void run() { invalidate(); }
    };

    private float headerH, bottomPad, scroll, mode;
    private int hidden = -1;
    private long born;
    private String empty = "";
    private ValueAnimator anim;

    private VelocityTracker tracker;
    private float downX, downY, lastY;
    private boolean dragging, caught;

    public CassetteShelf(Context c, CassetteArt art, Listener l) {
        super(c);
        this.art = art;
        this.listener = l;
        d = c.getResources().getDisplayMetrics().density;
        box = new Box(d);
        scroller = new OverScroller(c);
        ViewConfiguration vc = ViewConfiguration.get(c);
        slop = vc.getScaledTouchSlop();
        maxFling = vc.getScaledMaximumFlingVelocity();
        note.setTextAlign(Paint.Align.CENTER);
        note.setColor(0x80FFFFFF);
        note.setTextSize(15 * d);
        note.setTypeface(Fonts.of(c, 500));
        setClickable(true);
    }

    public void setTapes(List<CassetteArt.Tape> list, String emptyText, boolean animate) {
        tapes.clear();
        tapes.addAll(list);
        empty = emptyText;
        hidden = -1;
        scroller.forceFinished(true);
        if (animate) {
            scroll = 0;
            appear();
        } else if (getHeight() > 0) {
            scroll = Math.max(0, Math.min(scroll, maxScroll(mode)));
        }
        invalidate();
        listener.scrolled(this);
    }

    /** The rows come in again, the middle ones first. */
    public void appear() {
        born = SystemClock.uptimeMillis();
        invalidate();
    }

    public void setFrame(float headerHeight, float bottom) {
        headerH = headerHeight;
        bottomPad = bottom;
        invalidate();
    }

    public float scrollAmount() { return scroll; }

    public List<CassetteArt.Tape> tapes() { return tapes; }

    public void setHidden(int i) {
        hidden = i;
        invalidate();
    }

    private float thick(float m) { return box.t + (box.h - box.t) * m; }
    private float pitch(float m) { return (box.t + box.w * 0.118f) + ((box.h + box.w * 0.075f) - (box.t + box.w * 0.118f)) * m; }
    private float first(float m) { return headerH + 22 * d + thick(m) / 2f; }

    private float maxScroll(float m) {
        return Math.max(0, first(m) + (tapes.size() - 1) * pitch(m) + thick(m) / 2f + bottomPad - getHeight());
    }

    /** Where cassette [i]'s centre is right now, in this view. */
    public float centerY(int i) { return first(mode) - scroll + i * pitch(mode); }

    public float mode() { return mode; }

    /** 0 = spines, 1 = faces. The cassette in the middle of the screen stays there. */
    public void setMode(float to, boolean animate) {
        if (anim != null) anim.cancel();
        scroller.forceFinished(true);
        if (!animate || getWidth() == 0) {
            mode = to;
            scroll = Math.max(0, Math.min(scroll, maxScroll(mode)));
            invalidate();
            return;
        }
        final boolean anchored = scroll > 30 * d;
        final float at = Math.max(0, Math.min(tapes.size() - 1, (scroll + getHeight() / 2f - first(mode)) / pitch(mode)));
        anim = ValueAnimator.ofFloat(mode, to);
        anim.setDuration(680);
        anim.setInterpolator(new PathInterpolator(0.65f, 0f, 0.35f, 1f));
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                mode = (Float) a.getAnimatedValue();
                if (anchored) scroll = Math.max(0, Math.min(maxScroll(mode), first(mode) + at * pitch(mode) - getHeight() / 2f));
                listener.scrolled(CassetteShelf.this);
                invalidate();
            }
        });
        anim.start();
    }

    public void toTop() {
        scroller.forceFinished(true);
        scroller.startScroll(0, Math.round(scroll), 0, -Math.round(scroll), 520);
        postInvalidateOnAnimation();
    }

    @Override public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            scroll = scroller.getCurrY();
            listener.scrolled(this);
            postInvalidateOnAnimation();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        box.size(w);
        art.clear();
    }

    @Override protected void onDraw(Canvas c) {
        final int vw = getWidth(), vh = getHeight();
        if (tapes.isEmpty()) {
            c.drawText(empty, vw / 2f, headerH + 70 * d, note);
            return;
        }
        final float pt = pitch(mode), base = first(mode) - scroll;
        final float mid = vh / 2f;
        List<Integer> show = new ArrayList<Integer>();
        for (int i = 0; i < tapes.size(); i++) {
            float y = base + i * pt;
            if (y > -box.h && y < vh + box.h && i != hidden) show.add(i);
        }
        // the far ones (from the middle) first, so nearer ones cover their tops and undersides
        Collections.sort(show, new Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                return Float.compare(Math.abs(base + b * pt - mid), Math.abs(base + a * pt - mid));
            }
        });
        long now = SystemClock.uptimeMillis();
        float middle = Math.max(0, Math.min(tapes.size() - 1, (mid - base) / pt));
        DecelerateInterpolator out = new DecelerateInterpolator(1.6f);
        boolean again = false;
        for (int n = 0; n < show.size(); n++) {
            int i = show.get(n);
            float y = base + i * pt;
            float in = 1f;
            if (born > 0) {
                float t = (now - born - Math.abs(i - middle) * 55f) / 420f;
                if (t < 1f) again = true;
                if (t <= 0f) continue;
                in = out.getInterpolation(Math.min(1f, t));
            }
            float off = Math.min(1f, Math.abs(y - mid) / mid);
            float soft = Math.max(
                    StatsUi.clamp01((y - (vh - 112 * d)) / (90 * d)),
                    StatsUi.clamp01((36 * d - y) / (60 * d)));
            drawTape(c, i, y, in, off, soft);
        }
        if (again) postInvalidateOnAnimation();
    }

    private void drawTape(Canvas c, int i, float y, float in, float off, float soft) {
        CassetteArt.Tape t = tapes.get(i);
        art.want(t, redraw);
        int fw = Math.min(Math.round(box.w), 600);
        Bitmap face = art.face(t, fw);
        int sw = Math.min(Math.round(box.w), 900);
        Bitmap spine = art.spine(t, sw, Math.round(sw * box.t / box.w));
        Bitmap faceSoft = soft > 0.01f ? art.soft(t, face, "f") : null;
        Bitmap spineSoft = soft > 0.01f ? art.soft(t, spine, "s") : null;
        float z = (-box.h / 2f) + ((-box.t / 2f) - (-box.h / 2f)) * mode - (1f - in) * 260 * d;
        box.draw(c, getWidth() / 2f, getHeight() / 2f, 0, y - getHeight() / 2f, z, -90f + 90f * mode, 1f,
                (1f - mode) * (0.22f + off * 0.25f), soft, CassetteArt.colorOf(t), face, faceSoft, spine, spineSoft);
    }

    /** The cassette under a point: the one drawn last there, which is the one nearest the middle. */
    private int hitTest(float x, float y) {
        float pt = pitch(mode), base = first(mode) - scroll, mid = getHeight() / 2f;
        int best = -1;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < tapes.size(); i++) {
            float cy = base + i * pt;
            if (cy < -box.h || cy > getHeight() + box.h) continue;
            drawProbe(i, cy);
            if (box.contains(x, y) && Math.abs(cy - mid) < bestD) {
                bestD = Math.abs(cy - mid);
                best = i;
            }
        }
        return best;
    }

    private final Canvas probe = new Canvas();

    /** Projects cassette [i] without pictures, to fill in the box's hit quads. */
    private void drawProbe(int i, float y) {
        float z = (-box.h / 2f) + ((-box.t / 2f) - (-box.h / 2f)) * mode;
        int c = CassetteArt.colorOf(tapes.get(i));
        box.draw(probe, getWidth() / 2f, getHeight() / 2f, 0, y - getHeight() / 2f, z, -90f + 90f * mode, 1f,
                0f, 0f, c, null, null, null, null);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (tracker == null) tracker = VelocityTracker.obtain();
        tracker.addMovement(e);
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                caught = !scroller.isFinished() && Math.abs(scroller.getCurrVelocity()) > 200 * d;
                scroller.forceFinished(true);
                downX = x;
                downY = lastY = y;
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!dragging && Math.abs(y - downY) > slop) {
                    dragging = true;
                    lastY = y;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    float dy = lastY - y;
                    if (scroll < 0 || scroll > maxScroll(mode)) dy *= 0.4f;
                    scroll += dy;
                    lastY = y;
                    listener.scrolled(this);
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (dragging) {
                    tracker.computeCurrentVelocity(1000, maxFling);
                    int max = Math.round(maxScroll(mode));
                    int at = Math.round(scroll);
                    if (at < 0 || at > max) scroller.springBack(0, at, 0, 0, 0, max);
                    else scroller.fling(0, at, 0, Math.round(-tracker.getYVelocity()), 0, 0, 0, max, 0, Math.round(60 * d));
                    postInvalidateOnAnimation();
                } else if (up && !caught && Math.abs(x - downX) <= slop) {
                    int i = hitTest(x, y);
                    if (i >= 0) listener.open(this, i, centerY(i), mode);
                }
                tracker.recycle();
                tracker = null;
                return true;
            }
            default:
                return true;
        }
    }
}
