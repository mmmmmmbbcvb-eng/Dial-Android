package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;

/**
 * Dial's default progress bar (GlowProgress / ThinSlider "GlowTrack"), after the media player on OnePlus phones:
 * a slim solid line whose played part runs from a pale tint of the song's accent into white at the playhead,
 * with a soft comet of light trailing back from the playhead. The light breathes while music plays and steps
 * aside while a finger holds the bar, which thickens (4.5dp -> 7dp) and brightens.
 *
 * Dragging is relative: the playhead moves by however far the finger travels from where it was, not to where it
 * landed. A tap seeks to where it lands. While dragging, the row around the bar (the time labels too, see
 * {@link #setLeanViews}) leans a little with the finger and stretches like rubber past either end.
 *
 * Same listener API as WaveSeekBar, so it drops in where that was.
 */
public class GlowSeekBar extends View {

    public interface Listener {
        void onStart(GlowSeekBar bar);
        void onChange(GlowSeekBar bar, int progress, boolean fromUser);
        void onStop(GlowSeekBar bar, int progress);
    }

    // sizes (dp), as the original
    private static final float LINE_IDLE_DP = 4.5f, LINE_ACTIVE_DP = 7f;
    private static final float LEAN_FOLLOW_MAX_DP = 4f, STRETCH_MAX_DP = 14f, LEAN_FOLLOW = 0.03f;
    private static final float WHITE_RUN_DP = 52f, WHITE_HEAD_DP = 12f, INK_RUN_DP = 120f, INK_HEAD_DP = 3f;
    private static final float INK_ACCENT_AT = 0.55f;
    /** The teardrop light at the playhead (GlowTrack's comet), as the original draws it. */
    private static final boolean GLOW_ENABLED = false; // the original iOS bar is flat
    private static final int GLOW_LAYERS = 7;
    private static final float GLOW_STEP_DP = 10f, GLOW_SPREAD_BASE_DP = 2f, GLOW_SPREAD_SLOPE = 0.22f, GLOW_LAYER_ALPHA = 0.34f;
    private static final float BREATH_LOW = 0.82f, BREATH_MS = 1600f;
    private static final long MAX_FRAME_NANOS = 100000000L;

    private final float d;
    private final int slop;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final PathInterpolator ease = new PathInterpolator(0.4f, 0f, 0.2f, 1f);

    private int max = 1, progress;
    private boolean dragging, playing, inkDark;
    private int ink = Color.WHITE;
    private Listener listener;
    private int inactive = 0x47FFFFFF;

    // accent: light / accent / dark as r,g,b triples, crossfaded when the song changes
    private final float[] from = new float[9];
    private final float[] to = new float[9];
    private float fade = 1f;
    private ValueAnimator fadeAnim;

    // eased channels (value, from, to, start, duration)
    private final Tween flare = new Tween(1f), held = new Tween(0f), lit = new Tween(0f), inkMix = new Tween(0f), breathGate = new Tween(0f);
    private float breathPhase;
    private float lineDp = LINE_IDLE_DP, lineVel;
    private float idleDp = LINE_IDLE_DP, activeDp = LINE_ACTIVE_DP;
    /** The player's bar: the wide iOS track, wider still under a finger. */
    public void setThick() { idleDp = 7f; activeDp = 12f; lineDp = idleDp; invalidate(); }
    private long lastNanos;
    private boolean running;

    // lean (spring back after a drag)
    private View[] leanViews = new View[0];
    private float lean, leanVel;
    private boolean leanLive, leaning;

    // gesture
    private float startFraction, downX;
    private boolean scrubbing;

    // the glow's unit teardrop shader, rebuilt only when its colour changes
    private RadialGradient unit;
    private int unitColor;

    private static final class Tween {
        float v, a, b; long t0; float dur;
        Tween(float v) { this.v = v; a = b = v; }
        void to(float target, float ms, long now) { if (target == b) return; a = v; b = target; t0 = now; dur = ms; }
        boolean running() { return v != b; }
    }

    public GlowSeekBar(Context c) { this(c, null); }

    public GlowSeekBar(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        fill.setStyle(Paint.Style.FILL);
        glow.setStyle(Paint.Style.FILL);
        setAccentColor(0xFFFF9F45, false);
    }

    // ------------------------------------------------------------ the SeekBar-shaped API

    public void setListener(Listener l) { listener = l; }
    public void setMax(int m) { max = Math.max(1, m); invalidate(); }
    public int getMax() { return max; }
    public int getProgress() { return progress; }

    public void setProgress(int p) {
        if (dragging) return;
        progress = Math.max(0, Math.min(max, p));
        invalidate();
    }

    public void setPlaying(boolean on) {
        if (playing == on) return;
        playing = on;
        startClock();
    }

    /** The colour of the unplayed line (drawn at 65% of its own alpha, as the original). */
    public void setInactiveColor(int c) { inactive = c; invalidate(); }

    /** The player's ink, and whether it has gone dark (a bright sleeve): the fill then wears the ink's colour. */
    public void setInk(int inkColor, boolean dark) {
        ink = inkColor | 0xFF000000;
        inkDark = dark;
        startClock();
    }

    /** Views that lean with the bar while it is dragged (the bar itself and the time labels). */
    public void setLeanViews(View... views) { leanViews = views == null ? new View[0] : views; }

    /** The song's accent; the three tones are derived from it and crossfade over 900 ms. */
    public void setAccentColor(int base, boolean animate) {
        float[] target = derive(base);
        if (fadeAnim != null) fadeAnim.cancel();
        float[] now = current(new float[9]);
        System.arraycopy(now, 0, from, 0, 9);
        System.arraycopy(target, 0, to, 0, 9);
        if (!animate) { fade = 1f; invalidate(); return; }
        fade = 0f;
        fadeAnim = ValueAnimator.ofFloat(0f, 1f);
        fadeAnim.setDuration(900);
        fadeAnim.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        fadeAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { fade = (Float) a.getAnimatedValue(); invalidate(); }
        });
        fadeAnim.start();
    }

    // ------------------------------------------------------------ colours (HSL, as the original)

    private static float[] derive(int base) {
        float[] hsl = new float[3];
        rgbToHsl(Color.red(base), Color.green(base), Color.blue(base), hsl);
        float h = hsl[0], s = hsl[1], l = hsl[2];
        s = s < 0.08f ? 0f : Math.max(s, 0.6f);
        float[] out = new float[9];
        hslToRgb(h, s * 0.75f, 0.80f, out, 0);
        hslToRgb(h, s, Math.max(0.56f, Math.min(0.66f, l)), out, 3);
        hslToRgb(h, s, 0.36f, out, 6);
        return out;
    }

    private float[] current(float[] out) {
        for (int i = 0; i < 9; i++) out[i] = from[i] + (to[i] - from[i]) * fade;
        return out;
    }

    private static void rgbToHsl(int r8, int g8, int b8, float[] out) {
        float r = r8 / 255f, g = g8 / 255f, b = b8 / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        float l = (mx + mn) / 2f, dd = mx - mn;
        if (dd == 0f) { out[0] = 0f; out[1] = 0f; out[2] = l; return; }
        float s = dd / (1f - Math.abs(2f * l - 1f));
        float h;
        if (mx == r) h = 60f * (((g - b) / dd) % 6f);
        else if (mx == g) h = 60f * ((b - r) / dd + 2f);
        else h = 60f * ((r - g) / dd + 4f);
        out[0] = (h + 360f) % 360f;
        out[1] = Math.max(0f, Math.min(1f, s));
        out[2] = l;
    }

    private static void hslToRgb(float h, float s, float l, float[] out, int o) {
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = l - c / 2f;
        float r, g, b;
        if (h < 60f) { r = c; g = x; b = 0; }
        else if (h < 120f) { r = x; g = c; b = 0; }
        else if (h < 180f) { r = 0; g = c; b = x; }
        else if (h < 240f) { r = 0; g = x; b = c; }
        else if (h < 300f) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        out[o] = r + m; out[o + 1] = g + m; out[o + 2] = b + m;
    }

    private static int rgb(float[] c, int o) {
        return Color.rgb(Math.round(c[o] * 255f), Math.round(c[o + 1] * 255f), Math.round(c[o + 2] * 255f));
    }

    private static int lerpColor(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb(
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    // ------------------------------------------------------------ clock

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); startClock(); }

    @Override protected void onDetachedFromWindow() {
        running = false;
        super.onDetachedFromWindow();
    }

    private void startClock() {
        if (running || !isAttachedToWindow()) return;
        running = true;
        lastNanos = System.nanoTime();
        postInvalidateOnAnimation();
    }

    private float step(Tween t, long now) {
        if (t.v == t.b) return t.v;
        float p = Math.min(1f, (now - t.t0) / 1000000f / t.dur);
        t.v = t.a + (t.b - t.a) * ease.getInterpolation(p);
        if (p >= 1f) t.v = t.b;
        return t.v;
    }

    // ------------------------------------------------------------ drawing

    @Override protected void onMeasure(int wSpec, int hSpec) {
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), wSpec), resolveSize((int) (30 * d), hSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        long now = System.nanoTime();
        float dt = Math.min(Math.max(0L, now - lastNanos), MAX_FRAME_NANOS) / 1000000000f;
        lastNanos = now;

        // targets, as GlowTrack: the light goes out under a finger and when paused
        flare.to((dragging || !playing) ? 0f : 1f, dragging ? 160f : !playing ? 700f : 420f, now);
        held.to(dragging ? 1f : 0f, 220f, now);
        lit.to((playing || dragging) ? 1f : 0f, 700f, now);
        inkMix.to(inkDark ? 1f : 0f, 900f, now);
        breathGate.to(playing ? 1f : 0f, 400f, now);
        float fl = step(flare, now), he = step(held, now), li = step(lit, now), im = step(inkMix, now), bg = step(breathGate, now);

        // the slow swell of the light while the song moves
        if (playing) breathPhase = (breathPhase + dt * 1000f / BREATH_MS) % 2f;
        float tri = breathPhase <= 1f ? breathPhase : 2f - breathPhase;
        float breath = 1f - (1f - BREATH_LOW) * ease.getInterpolation(tri) * bg;

        // the line's height on a bouncy spring (damping .5, stiffness 400)
        float targetLine = dragging ? activeDp : idleDp;
        float k = 400f, c = 2f * 0.5f * (float) Math.sqrt(k);
        int sub = Math.max(1, (int) Math.ceil(dt / 0.004f));
        float sdt = dt / sub;
        for (int i = 0; i < sub; i++) {
            float acc = -k * (lineDp - targetLine) - c * lineVel;
            lineVel += acc * sdt;
            lineDp += lineVel * sdt;
        }

        float w = getWidth(), h = getHeight();
        float line = lineDp * d;
        float cy = h / 2f, top = cy - line / 2f;
        float r = line / 2f;

        float fraction = max <= 0 ? 0f : Math.max(0f, Math.min(1f, progress / (float) max));
        float played = Math.min(w, Math.max(line, w * fraction));

        // the unplayed line
        fill.setShader(null);
        int ia = Math.round(Color.alpha(inactive) * 0.65f);
        fill.setColor((inactive & 0x00FFFFFF) | (ia << 24));
        rect.set(0f, top, w, top + line);
        canvas.drawRoundRect(rect, r, r, fill);

        float[] col = current(new float[9]);
        int accent = rgb(col, 3), lightTone = rgb(col, 0);
        int bright = lerpColor(accent, lightTone, 0.4f);
        int fillC, head, mid, lightC;
        if (im <= 0f) {
            fillC = lerpColor(bright, Color.WHITE, 0.25f * he);
            head = lerpColor(fillC, Color.WHITE, li);
            mid = lerpColor(fillC, head, 0.5f);
            lightC = lerpColor(fillC, Color.WHITE, 0.75f);
        } else {
            int lift = lerpColor(Color.WHITE, bright, im);
            fillC = lerpColor(lerpColor(bright, ink, im), lift, 0.25f * he);
            head = lerpColor(fillC, Color.WHITE, li);
            mid = lerpColor(lerpColor(fillC, head, 0.5f), lerpColor(fillC, bright, li), im);
            lightC = lerpColor(lerpColor(fillC, Color.WHITE, 0.75f), Color.WHITE, im);
        }

        // the played part: the song's colour, turning to white over the last stretch before the playhead
        float whiteRun = (WHITE_RUN_DP + (INK_RUN_DP - WHITE_RUN_DP) * im) * d;
        float solidWhite = (WHITE_HEAD_DP + (INK_HEAD_DP - WHITE_HEAD_DP) * im) * d;
        float whiteFrom = Math.max(0f, Math.min(1f, 1f - whiteRun / played));
        float whiteTo = Math.max(whiteFrom, Math.min(1f, 1f - solidWhite / played));
        LinearGradient g;
        if (im <= 0f) {
            g = new LinearGradient(0f, 0f, played, 0f,
                    new int[]{fillC, fillC, head, head}, new float[]{0f, whiteFrom, whiteTo, 1f}, Shader.TileMode.CLAMP);
        } else {
            g = new LinearGradient(0f, 0f, played, 0f,
                    new int[]{fillC, fillC, mid, head, head},
                    new float[]{0f, whiteFrom, whiteFrom + (whiteTo - whiteFrom) * INK_ACCENT_AT, whiteTo, 1f}, Shader.TileMode.CLAMP);
        }
        fill.setShader(null); // one flat ink colour, no gradient
        fill.setColor(ink);
        rect.set(0f, top, played, top + line);
        canvas.drawRoundRect(rect, r, r, fill);
        fill.setShader(null);

        // the light: a run of teardrops that all reach the playhead, each centred further back, taller and
        // fainter than the last, so it gathers brightest by the playhead and has no edge anywhere
        float strength = fl * breath;
        if (GLOW_ENABLED && strength > 0f) {
            float stepPx = GLOW_STEP_DP * d;
            float reach = Math.max(0f, Math.min(1f, played / (stepPx * GLOW_LAYERS)));
            ensureUnit(lightC);
            for (int i = 0; i < GLOW_LAYERS; i++) {
                float back = stepPx * (i + 1) * reach;
                float ry = GLOW_SPREAD_BASE_DP * d + back * GLOW_SPREAD_SLOPE;
                float a = GLOW_LAYER_ALPHA * (1f - 0.65f * i / (GLOW_LAYERS - 1)) * strength;
                teardrop(canvas, played - back, cy, back, back * 0.5f, ry, a);
            }
        }

        boolean busy = playing || dragging || running(fl, he, li, im, bg) || fade < 1f
                || Math.abs(lineDp - targetLine) > 0.01f || Math.abs(lineVel) > 0.01f;
        if (busy) postInvalidateOnAnimation(); else running = false;
    }

    private boolean running(float... ignored) {
        return flare.running() || held.running() || lit.running() || inkMix.running() || breathGate.running();
    }

    private void ensureUnit(int color) {
        if (unit != null && unitColor == color) return;
        unitColor = color;
        int rgb = color & 0x00FFFFFF;
        unit = new RadialGradient(0f, 0f, 1f,
                new int[]{rgb | (255 << 24), rgb | (140 << 24), rgb | (38 << 24), rgb},
                new float[]{0f, 0.3f, 0.65f, 1f}, Shader.TileMode.CLAMP);
    }

    /** A soft light shaped like a teardrop on its side: radial falloff stretched [front] px ahead and [back] px behind. */
    private void teardrop(Canvas canvas, float cx, float cy, float front, float back, float ry, float alpha) {
        if (ry <= 0f) return;
        glow.setShader(unit);
        glow.setAlpha(Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f));
        if (back > 0f) {
            canvas.save();
            canvas.clipRect(cx - back - 1f, cy - ry, cx, cy + ry);
            canvas.translate(cx, cy);
            canvas.scale(back, ry);
            canvas.drawCircle(0f, 0f, 1f, glow);
            canvas.restore();
        }
        if (front > 0f) {
            canvas.save();
            canvas.clipRect(cx, cy - ry, cx + front + 1f, cy + ry);
            canvas.translate(cx, cy);
            canvas.scale(front, ry);
            canvas.drawCircle(0f, 0f, 1f, glow);
            canvas.restore();
        }
    }

    // ------------------------------------------------------------ touch (relative drag, tap seeks)

    private float leanFor(float dx, float raw, float width) {
        float past = raw < 0f ? raw * width : raw > 1f ? (raw - 1f) * width : 0f;
        float follow = LEAN_FOLLOW_MAX_DP * d, maxStretch = STRETCH_MAX_DP * d;
        float drift = Math.max(-follow, Math.min(follow, dx * LEAN_FOLLOW));
        float stretch = Math.signum(past) * maxStretch * (1f - (float) Math.exp(-Math.abs(past) / (maxStretch * 3f)));
        return drift + stretch;
    }

    private void applyLean(float px) {
        lean = px;
        for (View v : leanViews) if (v != null) v.setTranslationX(px);
        setTranslationX(px);
    }

    /** Let go: springs back through centre with a small overshoot (damping .42, stiffness 380). */
    private void releaseLean() {
        leaning = true;
        leanLive = false;
        final long[] last = {System.nanoTime()};
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (!leaning || leanLive) return;
                long n = System.nanoTime();
                float dt = Math.min(0.032f, (n - last[0]) / 1000000000f);
                last[0] = n;
                float k = 380f, c = 2f * 0.42f * (float) Math.sqrt(k);
                int sub = Math.max(1, (int) Math.ceil(dt / 0.004f));
                float sdt = dt / sub;
                for (int i = 0; i < sub; i++) {
                    leanVel += (-k * lean - c * leanVel) * sdt;
                    lean += leanVel * sdt;
                }
                if (Math.abs(lean) < 0.05f && Math.abs(leanVel) < 0.5f) { applyLean(0f); leanVel = 0f; leaning = false; return; }
                applyLean(lean);
                postOnAnimation(this);
            }
        };
        postOnAnimation(tick);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        float width = Math.max(1f, getWidth());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                scrubbing = false;
                leanLive = true;
                leanVel = 0f;
                downX = e.getX();
                startFraction = max <= 0 ? 0f : Math.max(0f, Math.min(1f, progress / (float) max));
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (listener != null) listener.onStart(this);
                startClock();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return false;
                float moved = e.getX() - downX;
                if (!scrubbing && Math.abs(moved) > slop) scrubbing = true;
                if (scrubbing) {
                    // measured from where the drag cleared the slop, so the playhead doesn't hop by its width
                    float dx = moved - Math.signum(moved) * slop;
                    float raw = startFraction + dx / width;
                    progress = Math.round(Math.max(0f, Math.min(1f, raw)) * max);
                    if (listener != null) listener.onChange(this, progress, true);
                    applyLean(leanFor(dx, raw, width));
                    invalidate();
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) return false;
                boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                if (up && !scrubbing) {
                    progress = Math.round(Math.max(0f, Math.min(1f, e.getX() / width)) * max);
                    if (listener != null) listener.onChange(this, progress, true);
                }
                dragging = false;
                releaseLean();
                if (listener != null) listener.onStop(this, progress);
                startClock();
                invalidate();
                return true;
            }
            default:
                return true;
        }
    }
}
