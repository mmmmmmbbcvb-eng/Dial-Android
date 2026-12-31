package com.my.dial;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The video player: the picture of what is playing, over Liquid Glass controls, upright or turned.
 *
 * Portrait, a wide picture: the picture on top, then the title, a glass scrubber and the glass transport, on a
 * blurred wash of the artwork (the way iOS's Podcasts shows a video episode). Landscape, or a tall picture: the
 * picture fills the screen and the same controls float over it in glass, and fade out after a few seconds
 * (tap to bring them back; double-tap the left or right of the picture to skip back or ahead).
 *
 * The screen stays portrait; landscape turns this layer's own content, following the device's sensor or the
 * rotate button, so it works whatever the activity itself is locked to. The glass samples the layer's own scene:
 * a still of the picture is kept under it, because a video surface cannot be copied into the scene.
 *
 * The sound is PlayerHub's; the picture is VideoEngine's, silent and held to the sound's clock.
 */
public final class VideoPlayerLayer implements PlayerHub.Listener, VideoEngine.Listener {

    private static final long HIDE_AFTER_MS = 3600L;
    private static final int BACK_MS = 15000;
    private static final int AHEAD_MS = 30000;

    private final Activity act;
    private final FrameLayout host;
    private final PlayerHub hub;
    private final float d;
    private final Handler H = new Handler(Looper.getMainLooper());

    private int safeTop, safeBottom;

    private FrameLayout layer, content, scene;
    private ImageView bgArt, proxy, cover;
    private View bgShade, shade, touch;
    private TextureView tv;
    private FrameLayout btnClose, btnRotate, btnBack, btnFwd, btnPlay, bar;
    private ImageView playIcon, rotateIcon;
    private TextView title, sub, tCur, tLeft;
    private SeekView seek;
    private Bitmap frame;

    private boolean open, controls = true, hasPicture, dragging, paused;
    private int vw = 16, vh = 9;
    private int applied;            // 0 upright, 90 turned clockwise, -90 turned the other way
    private int forced = Integer.MIN_VALUE;   // what the rotate button asked for, until the sensor agrees
    private int lastLandscape = 90;
    private int prevOrientation;
    private int prevSysUi;
    private OrientationEventListener sensor;
    private int logicalW, logicalH;

    public VideoPlayerLayer(Activity a, FrameLayout host, PlayerHub hub) {
        this.act = a;
        this.host = host;
        this.hub = hub;
        this.d = a.getResources().getDisplayMetrics().density;
    }

    private int dp(float v) { return Math.round(v * d); }

    public boolean isOpen() { return open; }

    public void setInsets(int top, int bottom) {
        safeTop = top;
        safeBottom = bottom;
    }

    // ------------------------------------------------------------ open / close

    public void open() {
        if (open) return;
        open = true;
        prevOrientation = act.getRequestedOrientation();
        act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        prevSysUi = act.getWindow().getDecorView().getSystemUiVisibility();
        build();
        host.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        layer.setAlpha(0f);
        layer.animate().alpha(1f).setDuration(200).start();
        hub.addListener(this);
        CanvasEngine.setVideoOpen(true);
        startEngine();
        enableSensor();
        applyRotation(0, false);
        bindSong();
        H.post(poll);
    }

    public void close() {
        if (!open) return;
        open = false;
        H.removeCallbacks(poll);
        H.removeCallbacks(autoHide);
        hub.removeListener(this);
        VideoEngine.stop();
        CanvasEngine.setVideoOpen(false);
        if (sensor != null) sensor.disable();
        sensor = null;
        act.setRequestedOrientation(prevOrientation);
        act.getWindow().getDecorView().setSystemUiVisibility(prevSysUi);
        final View l = layer;
        layer = null;
        l.animate().alpha(0f).setDuration(170).withEndAction(new Runnable() {
            @Override public void run() {
                try { ((ViewGroup) l.getParent()).removeView(l); } catch (Throwable ignored) { }
            }
        }).start();
    }

    /** The app went to the background: the picture stops streaming; the sound goes on. */
    public void onHostPause() {
        if (!open) return;
        paused = true;
        VideoEngine.stop();
        if (sensor != null) sensor.disable();
    }

    public void onHostResume() {
        if (!open || !paused) return;
        paused = false;
        startEngine();
        enableSensor();
    }

    private void startEngine() {
        VideoEngine.start(act, hub, tv, this, 480);
    }

    // ------------------------------------------------------------ building

    private void build() {
        layer = new FrameLayout(act);
        layer.setBackgroundColor(Color.BLACK);
        layer.setClickable(true);
        layer.setKeepScreenOn(true);

        content = new FrameLayout(act);
        layer.addView(content, new FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.LEFT));

        scene = new FrameLayout(act);
        scene.setBackgroundColor(Color.BLACK);
        content.addView(scene, new FrameLayout.LayoutParams(-1, -1));

        bgArt = new ImageView(act);
        bgArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (Build.VERSION.SDK_INT >= 31) bgArt.setRenderEffect(RenderEffect.createBlurEffect(60f, 60f, Shader.TileMode.CLAMP));
        scene.addView(bgArt, abs());
        bgShade = new View(act);
        bgShade.setBackgroundColor(0xA6000000);
        scene.addView(bgShade, abs());

        proxy = new ImageView(act);
        proxy.setScaleType(ImageView.ScaleType.FIT_XY);
        scene.addView(proxy, abs());

        cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        scene.addView(cover, abs());

        tv = new TextureView(act);
        tv.setOpaque(false);
        tv.setAlpha(0f);
        scene.addView(tv, abs());

        shade = new View(act);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x00000000, 0x00000000, 0xCC000000}));
        scene.addView(shade, abs());

        touch = new View(act);
        final GestureDetector gd = new GestureDetector(act, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (overlayMode()) setControls(!controls, true);
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                float x = e.getX(), w = touch.getWidth();
                if (x < w / 3f) skip(-BACK_MS);
                else if (x > w * 2f / 3f) skip(AHEAD_MS);
                else hub.toggle();
                return true;
            }
        });
        touch.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) { return gd.onTouchEvent(e); }
        });
        scene.addView(touch, abs());

        btnClose = glassButton(44, R.drawable.ic_down, 0.24f, null, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); close(); }
        });
        btnRotate = glassButton(44, R.drawable.ic_expand, 0.26f, null, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); toggleRotate(); }
        });
        rotateIcon = (ImageView) btnRotate.getTag();
        btnBack = glassButton(68, R.drawable.ic_skip_back, 0.22f, "15", new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); skip(-BACK_MS); }
        });
        btnFwd = glassButton(68, R.drawable.ic_skip_fwd, 0.22f, "30", new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); skip(AHEAD_MS); }
        });
        btnPlay = glassButton(92, R.drawable.ic_play, 0.30f, null, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); hub.toggle(); wake(); }
        });
        playIcon = (ImageView) btnPlay.getTag();

        title = text(15, Color.WHITE, 600);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        sub = text(13, 0xB3FFFFFF, 400);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);

        bar = new FrameLayout(act);
        LiquidGlassSurface bg = new LiquidGlassSurface(act);
        bg.setGlass(26f, 14f);
        bg.setChainOffset(true);
        bg.setBackdropRoot(scene);
        bar.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), 0, dp(18), 0);
        tCur = text(12, 0xE6FFFFFF, 500);
        tLeft = text(12, 0xE6FFFFFF, 500);
        tCur.setMinWidth(dp(40));
        tLeft.setMinWidth(dp(44));
        tLeft.setGravity(Gravity.RIGHT);
        seek = new SeekView(act);
        row.addView(tCur, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -1, 1f);
        sp.leftMargin = dp(10);
        sp.rightMargin = dp(10);
        row.addView(seek, sp);
        row.addView(tLeft, new LinearLayout.LayoutParams(-2, -2));
        bar.addView(row, new FrameLayout.LayoutParams(-1, -1));

        View[] ui = {title, sub, bar, btnClose, btnRotate, btnBack, btnFwd, btnPlay};
        for (int i = 0; i < ui.length; i++) scene.addView(ui[i], new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));

        seek.listener = new SeekView.Listener() {
            @Override public void onScrub(float f, boolean done) {
                int dur = hub.duration();
                dragging = !done;
                int to = (int) (f * dur);
                tCur.setText(fmt(to));
                tLeft.setText("-" + fmt(Math.max(0, dur - to)));
                if (done) hub.seekTo(to);
                wake();
            }
        };
    }

    private FrameLayout.LayoutParams abs() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    private TextView text(float sp, int color, int weight) {
        TextView t = new TextView(act);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        t.setIncludeFontPadding(false);
        return t;
    }

    /** A round glass button; its icon view is kept in the tag. [label] is a small number set over the icon. */
    private FrameLayout glassButton(final int sizeDp, int icon, float pad, String label, View.OnClickListener click) {
        final FrameLayout f = new FrameLayout(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(sizeDp / 2f, 14f);
        g.setChainOffset(true);
        g.setBackdropRoot(scene);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setColorFilter(Color.WHITE);
        int p = dp(sizeDp * pad);
        iv.setPadding(p, p, p, p);
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        if (label != null) {
            TextView t = text(sizeDp >= 68 ? 13 : 11, Color.WHITE, 700);
            t.setText(label);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
            lp.topMargin = dp(sizeDp * 0.07f);
            f.addView(t, lp);
        }
        f.setTag(iv);
        f.setOnClickListener(click);
        f.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(90).start();
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                return false;
            }
        });
        f.setLayoutParams(new FrameLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return f;
    }

    // ------------------------------------------------------------ geometry

    private boolean overlayMode() {
        float aspect = vw / (float) Math.max(1, vh);
        return logicalW > logicalH || aspect < 1f;
    }

    private void place(View v, int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.width = w;
        lp.height = h;
        v.setLayoutParams(lp);
    }

    private void relayout() {
        if (layer == null) return;
        int W = logicalW, H_ = logicalH;
        boolean land = W > H_;
        int sT = land ? dp(10) : safeTop, sB = land ? dp(10) : safeBottom;
        int sL = land ? dp(28) : 0, sR = land ? dp(28) : 0;
        float aspect = hasPicture ? vw / (float) Math.max(1, vh) : 16f / 9f;
        boolean overlay = land || aspect < 1f;

        // the picture
        int pw, ph, px, py;
        if (overlay) {
            pw = Math.round(Math.min(W, H_ * aspect));
            ph = Math.round(pw / aspect);
            px = (W - pw) / 2;
            py = (H_ - ph) / 2;
        } else {
            ph = Math.round(Math.min(W / aspect, H_ * 0.44f));
            pw = Math.round(ph * aspect);
            px = (W - pw) / 2;
            py = sT + dp(60);
        }
        place(tv, px, py, pw, ph);
        place(proxy, px, py, pw, ph);
        place(cover, px, py, pw, ph);
        round(tv, overlay ? 0 : dp(14));
        round(cover, overlay ? 0 : dp(14));
        bgArt.setVisibility(overlay ? View.GONE : View.VISIBLE);
        bgShade.setVisibility(overlay ? View.GONE : View.VISIBLE);
        shade.setVisibility(overlay ? View.VISIBLE : View.GONE);
        place(touch, 0, 0, W, H_);

        int cs = dp(44);
        place(btnClose, sL + dp(16), sT + dp(8), cs, cs);
        place(btnRotate, W - sR - dp(16) - cs, sT + dp(8), cs, cs);
        rotateIcon.setImageResource(applied != 0 ? R.drawable.ic_collapse : R.drawable.ic_expand);

        int barH = dp(overlay ? 50 : 56);
        if (overlay) {
            int tx = sL + dp(16) + cs + dp(12);
            int tw = W - sR - dp(16) - cs - dp(12) - tx;
            place(title, tx, sT + dp(8), Math.max(dp(80), tw), dp(22));
            title.setMaxLines(1);
            title.setTextSize(15);
            place(sub, tx, sT + dp(8) + dp(22), Math.max(dp(80), tw), dp(18));
            place(bar, sL + dp(16), H_ - sB - dp(16) - barH, W - sL - sR - dp(32), barH);
            int gap = dp(26);
            int midY = H_ / 2;
            int bw = dp(68), pw2 = dp(92);
            int total = bw + gap + pw2 + gap + bw;
            int x0 = (W - total) / 2;
            place(btnBack, x0, midY - bw / 2, bw, bw);
            place(btnPlay, x0 + bw + gap, midY - pw2 / 2, pw2, pw2);
            place(btnFwd, x0 + bw + gap + pw2 + gap, midY - bw / 2, bw, bw);
        } else {
            int y0 = py + ph + dp(22);
            int mx = dp(24);
            place(title, mx, y0, W - mx * 2, dp(56));
            title.setMaxLines(2);
            title.setTextSize(22);
            place(sub, mx, y0 + dp(60), W - mx * 2, dp(20));
            int by = y0 + dp(96);
            place(bar, dp(20), by, W - dp(40), barH);
            int gap = dp(30);
            int bw = dp(68), pw2 = dp(92);
            int total = bw + gap + pw2 + gap + bw;
            int x0 = (W - total) / 2;
            int ty = by + barH + dp(28);
            place(btnBack, x0, ty + (pw2 - bw) / 2, bw, bw);
            place(btnPlay, x0 + bw + gap, ty, pw2, pw2);
            place(btnFwd, x0 + bw + gap + pw2 + gap, ty + (pw2 - bw) / 2, bw, bw);
        }
        setControls(overlay ? controls : true, false);
    }

    private void round(View v, final int radius) {
        if (radius <= 0) {
            v.setClipToOutline(false);
            return;
        }
        v.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        v.setClipToOutline(true);
    }

    // ------------------------------------------------------------ turning

    private void enableSensor() {
        if (sensor == null) {
            sensor = new OrientationEventListener(act) {
                @Override public void onOrientationChanged(int o) {
                    if (o == ORIENTATION_UNKNOWN || layer == null) return;
                    int want;
                    if (o >= 240 && o <= 300) want = 90;
                    else if (o >= 60 && o <= 120) want = -90;
                    else if (o >= 335 || o <= 25 || (o >= 155 && o <= 205)) want = 0;
                    else return;
                    if (want != 0) lastLandscape = want;
                    if (forced != Integer.MIN_VALUE) {
                        // The rotate button holds its choice until the device itself is turned that way.
                        if (want != forced) return;
                        forced = Integer.MIN_VALUE;
                    }
                    if (want != applied) applyRotation(want, true);
                }
            };
        }
        if (sensor.canDetectOrientation()) sensor.enable();
    }

    private void toggleRotate() {
        int to = applied == 0 ? lastLandscape : 0;
        forced = to;
        applyRotation(to, true);
    }

    private void applyRotation(final int r, boolean animate) {
        if (layer == null) return;
        if (!animate) {
            doRotate(r);
            return;
        }
        content.animate().alpha(0f).setDuration(110).withEndAction(new Runnable() {
            @Override public void run() {
                if (layer == null) return;
                doRotate(r);
                content.animate().alpha(1f).setDuration(160).start();
            }
        }).start();
    }

    private void doRotate(int r) {
        applied = r;
        int sw = host.getWidth(), sh = host.getHeight();
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) content.getLayoutParams();
        content.setPivotX(0f);
        content.setPivotY(0f);
        if (r == 0) {
            lp.width = sw;
            lp.height = sh;
            content.setRotation(0f);
            content.setTranslationX(0f);
            content.setTranslationY(0f);
            logicalW = sw;
            logicalH = sh;
            act.getWindow().getDecorView().setSystemUiVisibility(prevSysUi);
        } else {
            lp.width = sh;
            lp.height = sw;
            content.setRotation(r);
            if (r == 90) {
                content.setTranslationX(sw);
                content.setTranslationY(0f);
            } else {
                content.setTranslationX(0f);
                content.setTranslationY(sh);
            }
            logicalW = sh;
            logicalH = sw;
            act.getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
        content.setLayoutParams(lp);
        if (!paused) VideoEngine.setMaxHeight(480);
        relayout();
        wake();
    }

    // ------------------------------------------------------------ controls

    private void setControls(boolean on, boolean animate) {
        controls = on;
        View[] ui = {title, sub, bar, btnClose, btnRotate, btnBack, btnFwd, btnPlay, shade};
        float a = on ? 1f : 0f;
        for (int i = 0; i < ui.length; i++) {
            View v = ui[i];
            if (v == shade && !overlayMode()) continue;
            if (animate) v.animate().alpha(a).setDuration(180).start();
            else v.setAlpha(a);
            v.setEnabled(on);
            v.setVisibility(View.VISIBLE);
        }
        btnClose.setClickable(on);
        btnRotate.setClickable(on);
        btnBack.setClickable(on);
        btnFwd.setClickable(on);
        btnPlay.setClickable(on);
        if (on) wake();
    }

    private final Runnable autoHide = new Runnable() {
        @Override public void run() {
            if (open && overlayMode() && hub.isPlaying() && !dragging) setControls(false, true);
        }
    };

    private void wake() {
        H.removeCallbacks(autoHide);
        if (overlayMode()) H.postDelayed(autoHide, HIDE_AFTER_MS);
    }

    private void skip(int deltaMs) {
        int to = Math.max(0, Math.min(Math.max(0, hub.duration() - 500), hub.position() + deltaMs));
        hub.seekTo(to);
        wake();
    }

    // ------------------------------------------------------------ following the sound

    private final Runnable poll = new Runnable() {
        private int n;
        @Override public void run() {
            if (!open) return;
            int dur = hub.duration(), pos = hub.position();
            if (!dragging) {
                seek.setProgress(dur > 0 ? pos / (float) dur : 0f);
                tCur.setText(fmt(pos));
                tLeft.setText("-" + fmt(Math.max(0, dur - pos)));
            }
            playIcon.setImageResource(hub.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            // A small still of the picture, kept under the glass so it has something to refract.
            if (hasPicture && controls && tv != null && tv.isAvailable() && (n++ % 2 == 0)) {
                try {
                    if (frame == null) frame = Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888);
                    tv.getBitmap(frame);
                    proxy.setImageBitmap(frame);
                    proxy.invalidate();
                } catch (Throwable ignored) {
                }
            }
            H.postDelayed(this, 250);
        }
    };

    @Override
    public void onPlayerChanged() {
        if (!open) return;
        bindSong();
        if (hub.isPlaying()) wake();
        else setControls(true, true);
    }

    private String boundId;

    private void bindSong() {
        Song s = hub.current();
        if (s == null) {
            close();
            return;
        }
        title.setText(s.title == null ? "" : ColorUtil.clean(s.title));
        sub.setText(s.artist == null ? "" : ColorUtil.clean(s.artist));
        String id = s.videoId == null ? "" : s.videoId;
        if (id.equals(boundId)) return;
        boundId = id;
        hasPicture = false;
        vw = 16;
        vh = 9;
        tv.setAlpha(0f);
        cover.setAlpha(1f);
        ArtLoader.load(act, s, ArtLoader.S_BIG, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null || layer == null) return;
                bgArt.setImageBitmap(b);
                cover.setImageBitmap(b);
                if (!hasPicture) proxy.setImageBitmap(b);
            }
        });
        relayout();
    }

    // ------------------------------------------------------------ the picture's side

    @Override
    public void onSize(int w, int h) {
        if (w <= 0 || h <= 0) return;
        vw = w;
        vh = h;
        relayout();
    }

    @Override
    public void onState(boolean has) {
        hasPicture = has;
        if (tv == null) return;
        tv.animate().alpha(has ? 1f : 0f).setDuration(300).start();
        cover.animate().alpha(has ? 0f : 1f).setDuration(300).start();
        relayout();
    }

    private static String fmt(int ms) {
        int s = Math.max(0, ms) / 1000;
        int h = s / 3600, m = (s / 60) % 60, sec = s % 60;
        if (h > 0) return h + ":" + (m < 10 ? "0" : "") + m + ":" + (sec < 10 ? "0" : "") + sec;
        return m + ":" + (sec < 10 ? "0" : "") + sec;
    }

    // ------------------------------------------------------------ the scrubber

    /** A glass-white track that thickens under the finger, as iOS draws it. */
    private static class SeekView extends View {
        interface Listener { void onScrub(float f, boolean done); }

        Listener listener;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private float progress;
        private boolean down;
        private float thick = 1f;

        SeekView(android.content.Context c) { super(c); }

        void setProgress(float f) {
            progress = Math.max(0f, Math.min(1f, f));
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float dn = getResources().getDisplayMetrics().density;
            float h = (down ? 10f : 6f) * dn;
            float cy = getHeight() / 2f;
            r.set(0, cy - h / 2, getWidth(), cy + h / 2);
            p.setColor(0x47FFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
            r.set(0, cy - h / 2, Math.max(h, getWidth() * progress), cy + h / 2);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, h / 2, h / 2, p);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                down = true;
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP) {
                float f = Math.max(0f, Math.min(1f, e.getX() / Math.max(1, getWidth())));
                progress = f;
                boolean done = a == MotionEvent.ACTION_UP;
                if (done) down = false;
                if (listener != null) listener.onScrub(f, done);
                invalidate();
                return true;
            }
            if (a == MotionEvent.ACTION_CANCEL) {
                down = false;
                if (listener != null) listener.onScrub(progress, true);
                invalidate();
                return true;
            }
            return true;
        }
    }
}
