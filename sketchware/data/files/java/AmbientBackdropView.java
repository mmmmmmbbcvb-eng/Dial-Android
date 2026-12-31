package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.os.SystemClock;

/** The original's ambient background: three soft blobs of the song's colour drifting over the black page (AmbientBlobs.kt). */
public class AmbientBackdropView extends View {
    /** The drift is slow (a few percent of the width per second), so ~15 frames a second reads as smooth. */
    /** The coloured glow from the top edge is switched off (plain black page); set true to bring it back. */
    private static final boolean GLOW_ENABLED = true;
    private static final long TICK_MS = 80;      // AMBIENT_STEP_MS
    private static final long CYCLE_MS = 36000;  // AMBIENT_CYCLE_MS
    private static final float ALPHA = 0.30f;    // AMBIENT_ALPHA
    private static final float RADIUS = 0.48f;   // AMBIENT_RADIUS_FRACTION
    /** The page-scene copy for the glass is drawn from a bitmap this many times smaller than the view. */
    private static final int SMALL_DIV = 10;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint copyPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Rect src = new Rect(), dst = new Rect();
    private int accent = 0xFF5964D8;
    /** The second blob's colour; 0 = derive it from the accent (ambientCompanion). */
    private int secondary = 0;
    private boolean motionEnabled = true;
    private long started = SystemClock.uptimeMillis();

    // Gradients are built once per size/accent, centred on the origin, and moved with the canvas.
    private final RadialGradient[] grads = new RadialGradient[3];
    private final float[] radii = new float[3];
    private int gW, gH, gAccent, gSecond;
    private Bitmap small;
    private Canvas smallCanvas;

    public AmbientBackdropView(Context c) { super(c); init(); }
    public AmbientBackdropView(Context c, AttributeSet a) { super(c,a); init(); }
    public AmbientBackdropView(Context c, AttributeSet a, int d) { super(c,a,d); init(); }
    private void init() { setLayerType(View.LAYER_TYPE_HARDWARE, null); setWillNotDraw(false); }
    public void setAccentColor(int c) { accent = c; secondary = 0; invalidate(); }
    /** The main blob's colour and the second blob's, as the original draws them: the song's accent and its most colourful common colour. */
    public void setColors(int primary, int second) { accent = primary; secondary = second; invalidate(); }
    /** Enables or freezes the animated artwork backdrop without changing its colours. */
    public void setMotionEnabled(boolean enabled) {
        if (motionEnabled == enabled) return;
        motionEnabled = enabled;
        invalidate();
    }
    public boolean isMotionEnabled() { return motionEnabled; }

    /** ambientTone: the colour held between brightness 0.6 and 0.85 (HSV value), so text stays legible and dark art keeps some colour. */
    private static int tone(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[2] = Math.max(0.6f, Math.min(0.85f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    /** ambientCompanion: the same hue turned 28 degrees and darkened. */
    public static int companion(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        hsv[0] = (hsv[0] + 28f) % 360f;
        hsv[2] = hsv[2] * 0.8f;
        return Color.HSVToColor(hsv);
    }

    private void build(int w, int h) {
        int main = tone(accent);
        int dim = Color.rgb((int) (Color.red(main) * 0.7f), (int) (Color.green(main) * 0.7f), (int) (Color.blue(main) * 0.7f));
        int second = tone(secondary != 0 ? secondary : companion(accent));
        float r = Math.max(w, h) * RADIUS;
        radii[0] = radii[1] = radii[2] = r;
        grads[0] = gradient(r, main, ALPHA);
        grads[1] = gradient(r, dim, ALPHA * 0.9f);
        grads[2] = gradient(r, second, ALPHA * 0.95f);
        gW = w; gH = h; gAccent = accent; gSecond = secondary;
        int sw = Math.max(2, w / SMALL_DIV), sh = Math.max(2, h / SMALL_DIV);
        if (small == null || small.getWidth() != sw || small.getHeight() != sh) {
            small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
            smallCanvas = new Canvas(small);
        }
    }

    /** colour @ strength at the centre, @ 0.45 of it half way out, transparent at the edge. */
    private static RadialGradient gradient(float r, int color, float strength) {
        int rgb = color & 0x00FFFFFF;
        int center = ((int) (255 * strength) << 24) | rgb;
        int mid = ((int) (255 * strength * 0.45f) << 24) | rgb;
        return new RadialGradient(0, 0, r, new int[]{center, mid, Color.TRANSPARENT}, new float[]{0f, .5f, 1f}, Shader.TileMode.CLAMP);
    }

    /** [phase] is 0..1 of the 36 s loop; each blob runs its own Lissajous path (AmbientBlobs.kt). */
    private void paintBlobs(Canvas canvas, int w, int h, float phase) {
        canvas.drawColor(Color.BLACK);
        if (!GLOW_ENABLED) return;
        float t = phase * 2f * (float) Math.PI;
        blob(canvas, 0, w * (0.5f + 0.38f * (float) Math.sin(t)), h * (0.35f + 0.28f * (float) Math.sin(2f * t + 0.6f)));
        blob(canvas, 1, w * (0.5f + 0.38f * (float) Math.cos(2f * t + 1.3f)), h * (0.6f + 0.3f * (float) Math.sin(t + 2.2f)));
        blob(canvas, 2, w * (0.5f + 0.4f * (float) Math.sin(3f * t + 2.4f)), h * (0.5f + 0.34f * (float) Math.cos(t + 0.9f)));
    }

    private void blob(Canvas c, int i, float x, float y) {
        paint.setShader(grads[i]);
        c.save();
        c.translate(x, y);
        c.drawCircle(0, 0, radii[i], paint);
        c.restore();
        paint.setShader(null);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w=getWidth(), h=getHeight(); if(w<=0||h<=0)return;
        // The glass's page scene is drawn on the CPU, where three screen-sized radial gradients are
        // expensive. They are soft enough that a copy a tenth the size is indistinguishable once blurred.
        if (LiquidGlassSurface.isRecordingScene() && small != null && gW == w && gH == h) {
            src.set(0, 0, small.getWidth(), small.getHeight());
            dst.set(0, 0, w, h);
            canvas.drawBitmap(small, src, dst, copyPaint);
            return;
        }
        if (grads[0] == null || gW != w || gH != h || gAccent != accent || gSecond != secondary) build(w, h);
        float t = motionEnabled ? (((SystemClock.uptimeMillis() - started) + (long) (0.15f * CYCLE_MS)) % CYCLE_MS) / (float) CYCLE_MS : 0.15f;
        paintBlobs(canvas, w, h, t);
        // Refresh the small copy the scene reads, at a hundredth of the pixels.
        smallCanvas.save();
        smallCanvas.scale(small.getWidth() / (float) w, small.getHeight() / (float) h);
        paintBlobs(smallCanvas, w, h, t);
        smallCanvas.restore();
        if (motionEnabled && GLOW_ENABLED) postInvalidateDelayed(TICK_MS);
    }
}
