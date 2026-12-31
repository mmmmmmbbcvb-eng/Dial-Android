package com.my.dial;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * The player over the lock screen, laid out like Apple Music's: the album's moving cover fills the screen, a small
 * time and date sit on top and a glass card with the controls sits at the bottom. Albums with no loop show the still
 * cover over a blurred copy of itself.
 */
public class LockActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private PlayerHub hub;
    private Song shown;
    private ImageView back, cover;
    private FrameLayout motionBox;
    private ArtistMotionView motion;
    private String motionUrl;
    private TextView when, title, artist, at, left;
    private SeekBar seek;
    private PlayPauseGlyphView play;
    private Icon star;
    private boolean dragging, resumed;
    private float downY;
    private BroadcastReceiver unlocked;

    private static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    /** The playback service calls this once: the screen going off while music plays puts the player up. */
    public static BroadcastReceiver watch(final Context service) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (!c.getSharedPreferences("standby", 0).getBoolean("lock", true)) return;
                if (!allowed(c) || !PlayerHub.get(c).isPlaying()) return;
                try {
                    service.startActivity(new Intent(service, LockActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION));
                } catch (Exception ignored) { }
            }
        };
        service.registerReceiver(r, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        return r;
    }

    public static boolean isOn(Context c) {
        return allowed(c) && c.getSharedPreferences("standby", 0).getBoolean("lock", true);
    }

    /** The Settings switch: turning it on the first time also asks for "display over other apps". */
    public static void setOn(Activity a, boolean on) {
        a.getSharedPreferences("standby", 0).edit().putBoolean("lock", on).apply();
        if (on && !allowed(a)) {
            Toast.makeText(a, "Allow \"Display over other apps\" for Dial", Toast.LENGTH_LONG).show();
            a.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.getPackageName())));
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        hub = PlayerHub.get(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF111111);

        back = new ImageView(this);
        back.setScaleType(ImageView.ScaleType.CENTER_CROP);
        back.setColorFilter(0x33000000, PorterDuff.Mode.SRC_ATOP);
        root.addView(back, new FrameLayout.LayoutParams(-1, -1));

        // the still cover, a square in the upper part; the moving one fades in over it and fills the screen
        int width = getResources().getDisplayMetrics().widthPixels;
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(glass(14));
        cover.setClipToOutline(true);
        int side = width - dp(56);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(side, side, Gravity.CENTER_HORIZONTAL);
        cp.topMargin = dp(104);
        root.addView(cover, cp);

        motionBox = new FrameLayout(this);
        root.addView(motionBox, new FrameLayout.LayoutParams(-1, -1));

        // soft shade so the white text reads on a bright cover
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x55000000, 0x00000000, 0x00000000, 0x00000000, 0x80000000}));
        root.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        when = text(17, Color.WHITE, 600);
        when.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams wp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        wp.topMargin = dp(52);
        root.addView(when, wp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(10));
        card.setBackground(glass(30));
        title = text(17, Color.WHITE, 700);
        artist = text(15, 0xB3FFFFFF, 400);
        for (TextView t : new TextView[]{title, artist}) {
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setGravity(Gravity.CENTER);
            card.addView(t, new LinearLayout.LayoutParams(-1, -2));
        }

        // a thin flat bar with no knob, as on iOS
        seek = new SeekBar(this);
        seek.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        seek.setProgressDrawable(track());
        seek.setThumb(new ColorDrawable(Color.TRANSPARENT));
        seek.setSplitTrack(false);
        seek.setPadding(0, dp(11), 0, dp(11));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; hub.seekTo(s.getProgress()); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(28));
        sp.topMargin = dp(6);
        card.addView(seek, sp);

        LinearLayout times = new LinearLayout(this);
        times.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        at = text(12, 0x99FFFFFF, 500);
        left = text(12, 0x99FFFFFF, 500);
        times.addView(at);
        times.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        times.addView(left);
        card.addView(times);

        LinearLayout bar = new LinearLayout(this);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        star = new Icon(this, Icon.STAR);
        tap(bar, star, "Favourite", new Runnable() { @Override public void run() {
            if (shown == null) return;
            YtStore.keep(Item.of(shown));
            star.setFilled(Prefs.toggleFav(LockActivity.this, shown.id));
            YtStore.flush(LockActivity.this);
        } });
        tap(bar, new Icon(this, Icon.PREV), "Previous", new Runnable() { @Override public void run() { hub.prev(); } });
        play = new PlayPauseGlyphView(this);
        play.setTint(Color.WHITE);
        tap(bar, play, "Play or pause", new Runnable() { @Override public void run() { hub.toggle(); } });
        tap(bar, new Icon(this, Icon.NEXT), "Next", new Runnable() { @Override public void run() { hub.next(true); } });
        tap(bar, new Icon(this, Icon.OUTPUT), "Sound output", new Runnable() { @Override public void run() {
            try { startActivity(new Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
                    .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", getPackageName())); }
            catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ignored) { }
            }
        } });
        card.addView(bar, new LinearLayout.LayoutParams(-1, dp(64)));

        FrameLayout.LayoutParams kp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        kp.setMargins(dp(12), 0, dp(12), dp(40));
        root.addView(card, kp);

        // the home bar at the very bottom: swipe up anywhere to leave
        View handle = new View(this);
        handle.setBackground(round(0xE6FFFFFF, 3));
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(dp(130), dp(5), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hp.bottomMargin = dp(12);
        root.addView(handle, hp);
        setContentView(root);

        unlocked = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { finish(); }
        };
        registerReceiver(unlocked, new IntentFilter(Intent.ACTION_USER_PRESENT));
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        if (motion != null) motion.setOnScreen(true);
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    @Override protected void onPause() {
        resumed = false;
        if (motion != null) motion.setOnScreen(false);
        ui.removeCallbacks(tick);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (unlocked != null) unregisterReceiver(unlocked);
        dropMotion();
        super.onDestroy();
    }

    // swipes that no button took land here
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) downY = e.getRawY();
        else if (e.getAction() == MotionEvent.ACTION_UP && downY - e.getRawY() > dp(90)) finish();
        return true;
    }

    // ------------------------------------------------------------ the moving cover

    private boolean motionAllowed() {
        if (!AppSettings.flag(this, AppSettings.ARTIST_MOTION, true) || AppSettings.reduceMotion(this)) return false;
        if (AppSettings.flag(this, AppSettings.ARTIST_MOTION_CELL, true)) return true;
        try { return !((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).isActiveNetworkMetered(); }
        catch (Throwable t) { return true; }
    }

    /** Finds the song's album name (asking YouTube Music when the song does not carry it), then Apple's loop. */
    private void findMotion(final Song s) {
        if (!motionAllowed()) { dropMotion(); return; }
        final String known = s.album != null && !"YouTube Music".equals(s.album) ? s.album : "";
        new Thread(new Runnable() {
            @Override public void run() {
                String album = known;
                if (album.length() == 0 && s.videoId != null) {
                    try {
                        String[] found = InnerTube.albumOf(s.videoId);
                        if (found != null && found[1] != null) album = found[1];
                    } catch (Throwable ignored) { }
                }
                final String name = album.length() > 0 ? album : s.title;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (s != shown || isFinishing()) return;
                        AlbumMotion.find(name, s.artist, new AlbumMotion.Cb() {
                            @Override public void onInfo(AlbumMotion.Info info) {
                                if (s != shown || isFinishing()) return;
                                if (info == null || info.video == null) { dropMotion(); return; }
                                showMotion(info.tall != null ? info.tall : info.video, info.tall != null ? info.video : info.alt);
                            }
                        });
                    }
                });
            }
        }).start();
    }

    private void showMotion(String url, String other) {
        if (url.equals(motionUrl)) return;          // the next song of the same album keeps looping
        dropMotion();
        motionUrl = url;
        motion = new ArtistMotionView(this);
            motion.setFullQuality();
        motion.setOnScreen(resumed);
        motionBox.addView(motion, new FrameLayout.LayoutParams(-1, -1));
        motion.start(url, other);
    }

    private void dropMotion() {
        if (motion != null) {
            motion.release();
            motionBox.removeView(motion);
            motion = null;
        }
        motionUrl = null;
    }

    // ------------------------------------------------------------ drawing

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private Drawable glass(float radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x45FFFFFF, 0x26FFFFFF});
        g.setCornerRadius(dp(radius));
        g.setStroke(Math.max(1, dp(.8f)), 0x40FFFFFF);
        return g;
    }

    private Drawable track() {
        LayerDrawable l = new LayerDrawable(new Drawable[]{round(0x40FFFFFF, 3),
                new ClipDrawable(round(0xCCFFFFFF, 3), Gravity.LEFT, ClipDrawable.HORIZONTAL)});
        l.setId(0, android.R.id.background);
        l.setId(1, android.R.id.progress);
        for (int i = 0; i < 2; i++) l.setLayerInset(i, 0, 0, 0, 0);
        return l;
    }

    private TextView text(float size, int color, int weight) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(this, weight));
        return t;
    }

    private void tap(LinearLayout bar, View glyph, String label, final Runnable r) {
        FrameLayout hit = new FrameLayout(this);
        hit.setContentDescription(label);
        hit.addView(glyph, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        hit.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { r.run(); } });
        bar.addView(hit, new LinearLayout.LayoutParams(0, -1, 1));
    }

    /** The card's small symbols, drawn so they look the same on every phone. */
    private static final class Icon extends View {
        static final int STAR = 0, PREV = 1, NEXT = 2, OUTPUT = 3;
        private final int kind;
        private boolean filled;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Icon(Context c, int kind) {
            super(c);
            this.kind = kind;
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setFilled(boolean on) { filled = on; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight());
            c.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
            c.scale(s / 100f, s / 100f);
            paint.setColor(kind == STAR || kind == OUTPUT ? (filled ? Color.WHITE : 0xB3FFFFFF) : Color.WHITE);
            paint.setStrokeWidth(7);
            Path p = new Path();
            if (kind == STAR) {
                paint.setStyle(filled ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? 34 : 15;
                    float x = 50 + (float) Math.cos(a) * r, y = 52 + (float) Math.sin(a) * r;
                    if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                }
                p.close();
                c.drawPath(p, paint);
            } else if (kind == OUTPUT) {
                paint.setStyle(Paint.Style.STROKE);
                for (int r = 14; r <= 32; r += 18) c.drawArc(new RectF(50 - r, 46 - r, 50 + r, 46 + r), 135, 270, false, paint);
                paint.setStyle(Paint.Style.FILL_AND_STROKE);
                p.moveTo(50, 62); p.lineTo(64, 82); p.lineTo(36, 82); p.close();
                c.drawPath(p, paint);
            } else {
                if (kind == PREV) c.scale(-1, 1, 50, 50);
                paint.setStyle(Paint.Style.FILL_AND_STROKE);
                for (int x = 4; x <= 50; x += 46) {
                    p.moveTo(x, 24); p.lineTo(x + 42, 50); p.lineTo(x, 76); p.close();
                }
                c.drawPath(p, paint);
            }
        }
    }

    private static String mmss(int ms) {
        int s = Math.max(0, ms / 1000);
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Date d = new Date();
            String time = new SimpleDateFormat(android.text.format.DateFormat.is24HourFormat(LockActivity.this) ? "H:mm" : "h:mm", Locale.US).format(d);
            when.setText(time + "  " + new SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(d));
            final Song s = hub.current();
            if (s == null) { finish(); return; }
            if (s != shown) {
                shown = s;
                cover.setImageDrawable(null);
                back.setImageDrawable(null);
                title.setText(s.title);
                artist.setText(s.artist);
                star.setFilled(Prefs.isFav(LockActivity.this, s.id));
                ArtLoader.load(LockActivity.this, s, 720, new ArtLoader.Callback() {
                    @Override public void onArt(Bitmap b) {
                        if (s != shown || b == null) return;
                        cover.setImageBitmap(b);
                        // shrunk to a few pixels and stretched back: a soft blur on every Android version
                        back.setImageBitmap(Bitmap.createScaledBitmap(b, 24, 24, true));
                    }
                });
                findMotion(s);
            }
            int dur = hub.duration(), pos = hub.position();
            seek.setMax(Math.max(1, dur));
            if (!dragging) seek.setProgress(pos);
            at.setText(mmss(pos));
            left.setText("-" + mmss(dur - pos));
            play.setPlaying(hub.isPlaying());
            ui.postDelayed(this, 500);
        }
    };
}
