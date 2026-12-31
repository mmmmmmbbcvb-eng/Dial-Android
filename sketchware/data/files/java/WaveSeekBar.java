package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/**
 * Dial's wave progress (WaveProgress / ThinSlider "WaveTrack"): three soft ranges of humps rise out of the
 * played part of the line and drift toward the playhead - a light tint of the song's accent, a dark shade of
 * it, and the accent - blended additively so that where they cross their colours add up and brighten. The
 * set tapers to nothing at the start and where it meets the bead. The line is 3dp (5dp under a finger), the
 * playhead a white bead with an accent core and a soft halo. The waves only move while music plays, and
 * ease down into the line when it stops.
 */
public class WaveSeekBar extends View {

    public interface Listener {
        void onStart(WaveSeekBar bar);
        void onChange(WaveSeekBar bar, int progress, boolean fromUser);
        void onStop(WaveSeekBar bar, int progress);
    }

    private static final class Layer {
        final int tone;          // 0 light, 1 dark, 2 accent
        final float height, wavelengthDp, speedDp, phase, alpha, unevenness;
        Layer(int tone, float height, float wavelengthDp, float speedDp, float phase, float alpha, float unevenness) {
            this.tone = tone; this.height = height; this.wavelengthDp = wavelengthDp; this.speedDp = speedDp;
            this.phase = phase; this.alpha = alpha; this.unevenness = unevenness;
        }
    }

    // Back to front; different wavelengths and speeds so the humps slide past one another.
    private static final Layer[] LAYERS = {
            new Layer(0, 0.55f, 92f, 30f, 0.35f, 0.85f, 0.35f),
            new Layer(1, 0.72f, 128f, 40f, 0.50f, 0.72f, 0.30f),
            new Layer(2, 1.00f, 150f, 48f, 0.00f, 0.72f, 0.25f),
    };
    private static final float WAVE_HEIGHT_DP = 9f, WAVE_TAPER_DP = 72f, TAPER_SHARE = 0.4f, WAVE_STEP_DP = 2f;
    private static final float UNEVEN_RATIO = 0.37f, WAVE_TIME_WRAP = 3600f;
    private static final float LINE_IDLE_DP = 3f, LINE_ACTIVE_DP = 5f;
    private static final float THUMB_RADIUS_DP = 5f, THUMB_CORE_DP = 3f, THUMB_HALO_DP = 10f;
    private static final float SWELL_MS = 600f;
    private static final long MAX_FRAME_NANOS = 100000000L;

    private final float d;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wave = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private int max = 1, progress;
    private boolean dragging, playing;
    private Listener listener;
    private int inactive = 0x47FFFFFF;

    // the three wave colours, crossfaded when the song's accent changes
    private final float[] from = new float[9];
    private final float[] to = new float[9];
    private float fade = 1f;
    private ValueAnimator fadeAnim;

    private float time, swell, lineDp = LINE_IDLE_DP, thumbScale = 1f;
    private long lastNanos;
    private boolean running;
    private ValueAnimator lineAnim, thumbAnim;

    public WaveSeekBar(Context c) { this(c, null); }

    public WaveSeekBar(Context c, AttributeSet a) {
        super(c, a);
        d = c.getResources().getDisplayMetrics().density;
        wave.setStyle(Paint.Style.FILL);
        wave.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        fill.setStyle(Paint.Style.FILL);
        thumb.setStyle(Paint.Style.FILL);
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

    /** The colour of the unplayed line. */
    public void setInactiveColor(int c) { inactive = c; invalidate(); }

    /** The song's accent; the waves' three colours are derived from it and crossfade over 900 ms. */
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
        fadeAnim.setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f));
        fadeAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { fade = (Float) a.getAnimatedValue(); invalidate(); }
        });
        fadeAnim.start();
    }

    // ------------------------------------------------------------ colours (HSL, as the original)

    /** light, accent, dark as r,g,b triples. */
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

    private static int argb(float[] c, int o, float alpha) {
        return Color.argb(Math.round(Math.max(0f, Math.min(1f, alpha)) * 255f),
                Math.round(c[o] * 255f), Math.round(c[o + 1] * 255f), Math.round(c[o + 2] * 255f));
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

    // ------------------------------------------------------------ clock

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); startClock(); }

    @Override protected void onDetachedFromWindow() { running = false; super.onDetachedFromWindow(); }

    private void startClock() {
        if (running || !isAttachedToWindow()) return;
        running = true;
        lastNanos = System.nanoTime();
        postInvalidateOnAnimation();
    }

    private static float smooth(float t) {
        float x = Math.max(0f, Math.min(1f, t));
        return x * x * (3f - 2f * x);
    }

    // ------------------------------------------------------------ drawing

    @Override protected void onMeasure(int wSpec, int hSpec) {
        int h = (int) (30 * d);
        setMeasuredDimension(resolveSize(getSuggestedMinimumWidth(), wSpec), resolveSize(h, hSpec));
    }

    @Override protected void onDraw(Canvas canvas) {
        // advance the clock: waves run only while playing and not dragging
        long now = System.nanoTime();
        float dt = Math.min(Math.max(0L, now - lastNanos), MAX_FRAME_NANOS) / 1000000000f;
        lastNanos = now;
        boolean moving = playing && !dragging;
        if (moving) time = (time + dt) % WAVE_TIME_WRAP;
        float target = moving ? 1f : 0f;
        float step = dt * 1000f / SWELL_MS;
        if (swell < target) swell = Math.min(target, swell + step);
        else if (swell > target) swell = Math.max(target, swell - step);

        float w = getWidth(), h = getHeight();
        float inset = THUMB_HALO_DP * d;
        float width = w - inset * 2f;
        float line = lineDp * d;
        float top = h / 2f - line / 2f;
        float fraction = max <= 0 ? 0f : Math.max(0f, Math.min(1f, progress / (float) max));
        float played = width * fraction;
        float[] col = current(new float[9]);

        // the unplayed line
        fill.setColor(inactive);
        rect.set(inset, top, inset + width, top + line);
        canvas.drawRoundRect(rect, line / 2f, line / 2f, fill);

        // waves, then the played line over their feet, then the bead
        float eased = smooth(swell);
        if (played > 1f && eased > 0f) {
            canvas.save();
            canvas.translate(inset, 0f);
            drawWaves(canvas, played, top + line / 2f, eased, col);
            canvas.restore();
        }
        if (played > 0f) {
            fill.setColor(argb(col, 3, 1f));
            rect.set(inset, top, inset + Math.min(width, Math.max(played, line)), top + line);
            canvas.drawRoundRect(rect, line / 2f, line / 2f, fill);
        }
        drawThumb(canvas, inset + played, h / 2f, thumbScale, argb(col, 3, 1f));

        if (swell > 0f || moving || swell != target) postInvalidateOnAnimation();
        else running = false;
    }

    private void drawWaves(Canvas canvas, float played, float baseline, float swellNow, float[] col) {
        float maxHeight = WAVE_HEIGHT_DP * d * swellNow;
        float taper = Math.min(played * TAPER_SHARE, WAVE_TAPER_DP * d);
        float step = WAVE_STEP_DP * d;
        float twoPi = (float) (2.0 * Math.PI);
        for (int li = 0; li < LAYERS.length; li++) {
            Layer layer = LAYERS[li];
            float wavelength = layer.wavelengthDp * d;
            float travel = layer.speedDp * d * time;
            path.reset();
            path.moveTo(0f, baseline);
            float x = 0f;
            while (true) {
                float env = smooth(x / taper) * smooth((played - x) / taper);
                float u = (x - travel) / wavelength + layer.phase;
                float c = 0.5f + 0.5f * (float) Math.cos(twoPi * u);
                float beat = 1f - layer.unevenness * (0.5f + 0.5f * (float) Math.sin(twoPi * (u * UNEVEN_RATIO + layer.phase)));
                path.lineTo(x, baseline - maxHeight * layer.height * env * c * c * beat);
                if (x >= played) break;
                x = Math.min(played, x + step);
            }
            path.lineTo(played, baseline);
            path.close();
            int off = layer.tone == 0 ? 0 : layer.tone == 1 ? 6 : 3;
            wave.setColor(argb(col, off, layer.alpha));
            canvas.drawPath(path, wave);
        }
    }

    private void drawThumb(Canvas canvas, float cx, float cy, float scale, int accent) {
        // no soft halo / glow around the bead (removed); THUMB_HALO_DP is still used as the side inset
        thumb.setShader(null);
        thumb.setColor(Color.WHITE);
        canvas.drawCircle(cx, cy, THUMB_RADIUS_DP * d * scale, thumb);
        thumb.setColor(accent);
        canvas.drawCircle(cx, cy, THUMB_CORE_DP * d * scale, thumb);
    }

    // ------------------------------------------------------------ touch

    private int progressAt(float x) {
        float inset = THUMB_HALO_DP * d;
        float width = Math.max(1f, getWidth() - inset * 2f);
        float f = Math.max(0f, Math.min(1f, (x - inset) / width));
        return Math.round(f * max);
    }

    private void animateDrag(boolean on) {
        if (lineAnim != null) lineAnim.cancel();
        if (thumbAnim != null) thumbAnim.cancel();
        lineAnim = ValueAnimator.ofFloat(lineDp, on ? LINE_ACTIVE_DP : LINE_IDLE_DP);
        lineAnim.setDuration(160);
        lineAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { lineDp = (Float) a.getAnimatedValue(); invalidate(); }
        });
        lineAnim.start();
        thumbAnim = ValueAnimator.ofFloat(thumbScale, on ? 1.3f : 1f);
        thumbAnim.setDuration(on ? 260 : 200);
        thumbAnim.setInterpolator(new OvershootInterpolator(2f));
        thumbAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { thumbScale = (Float) a.getAnimatedValue(); invalidate(); }
        });
        thumbAnim.start();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                animateDrag(true);
                if (listener != null) listener.onStart(this);
                progress = progressAt(e.getX());
                if (listener != null) listener.onChange(this, progress, true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                progress = progressAt(e.getX());
                if (listener != null) listener.onChange(this, progress, true);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) return false;
                if (e.getActionMasked() == MotionEvent.ACTION_UP) progress = progressAt(e.getX());
                dragging = false;
                animateDrag(false);
                if (listener != null) listener.onStop(this, progress);
                startClock();
                invalidate();
                return true;
            default:
                return true;
        }
    }
}
