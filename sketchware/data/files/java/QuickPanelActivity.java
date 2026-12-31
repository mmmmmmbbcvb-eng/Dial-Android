package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The small glass player that the quick-settings tile and the Play/Shuffle shortcuts open over any screen. */
public class QuickPanelActivity extends Activity implements PlayerHub.Listener {
    private PlayerHub hub;
    private ImageView cover, play;
    private TextView title, artist;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        AppSettings.load(this);
        YtStore.init(this);
        YtAuth.init(this);
        Downloads.init(this);
        hub = PlayerHub.get(this);
        build();
        hub.addListener(this);
        onPlayerChanged();
        if (state == null) run(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        run(intent);
    }

    @Override protected void onDestroy() {
        if (hub != null) hub.removeListener(this);
        super.onDestroy();
    }

    private void run(Intent in) {
        String a = in == null ? null : in.getAction();
        if (QuickActions.PLAY.equals(a)) {
            if (hub.current() == null) shuffle();
            else if (!hub.isPlaying() && !hub.isLoading()) hub.toggle();
        } else if (QuickActions.SHUFFLE.equals(a)) {
            shuffle();
        }
    }

    /** Shuffles the current queue; with nothing queued, the music on the phone. */
    private void shuffle() {
        if (!hub.queue().isEmpty()) {
            start(new ArrayList<Song>(hub.queue()));
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                List<Song> found;
                try { found = MusicRepo.query(getApplicationContext()); }
                catch (Throwable e) { found = new ArrayList<Song>(); }
                final List<Song> songs = found;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        if (songs.isEmpty()) Notice.show(getApplicationContext(), "Nothing to play yet. Open Dial and pick a song");
                        else start(new ArrayList<Song>(songs));
                    }
                });
            }
        }).start();
    }

    private void start(List<Song> songs) {
        Collections.shuffle(songs);
        hub.playList(songs, 0);
    }

    private void build() {
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(.35f);
        boolean blur = Build.VERSION.SDK_INT >= 31 && getWindowManager().isCrossWindowBlurEnabled();
        if (blur) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.setBlurBehindRadius(dp(30));
            w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            w.setAttributes(lp);
        }

        FrameLayout root = new FrameLayout(this);
        root.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });

        // a dark base under the app's own glass, heavier where the system cannot blur what is behind
        FrameLayout base = new FrameLayout(this);
        GradientDrawable dark = new GradientDrawable();
        dark.setColor(blur ? 0x8C101012 : 0xF21C1C1E);
        dark.setCornerRadius(dp(32));
        base.setBackground(dark);
        base.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(new ChipGlassDrawable(this, 32));
        card.setPadding(dp(18), dp(18), dp(18), dp(14));
        base.addView(card, new FrameLayout.LayoutParams(-1, -2));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(new ChipGlassDrawable(this, 14));
        cover.setClipToOutline(true);
        head.addView(cover, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(14), 0, 0, 0);
        title = line(17, Color.WHITE, 700);
        artist = line(14, 0xFFAEAEB2, 500);
        names.addView(title);
        names.addView(artist);
        head.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(head);

        LinearLayout transport = new LinearLayout(this);
        transport.setGravity(Gravity.CENTER);
        transport.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        transport.addView(round(R.drawable.ic_prev, "Previous", 52, new Runnable() { @Override public void run() { hub.prev(); } }));
        play = round(R.drawable.ic_play, "Play or pause", 66, new Runnable() {
            @Override public void run() { if (hub.current() == null) shuffle(); else hub.toggle(); }
        });
        transport.addView(play);
        transport.addView(round(R.drawable.ic_next, "Next", 52, new Runnable() { @Override public void run() { hub.next(true); } }));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
        tp.topMargin = dp(14);
        card.addView(transport, tp);

        LinearLayout row = new LinearLayout(this);
        row.addView(tile(R.drawable.ic_shuffle, "Shuffle", new Runnable() { @Override public void run() { shuffle(); } }));
        row.addView(tile(R.drawable.ic_search, "Search", open(QuickActions.SEARCH)));
        row.addView(tile(R.drawable.ic_download, "Downloads", open(QuickActions.DOWNLOADS)));
        row.addView(tile(R.drawable.ic_dial_mark, "Open", open(Intent.ACTION_MAIN)));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(14);
        card.addView(row, rp);

        int width = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(32));
        root.addView(base, new FrameLayout.LayoutParams(width, -2, Gravity.CENTER));
        Fonts.tree(root);
        setContentView(root);
    }

    private Runnable open(final String action) {
        return new Runnable() {
            @Override public void run() {
                startActivity(QuickActions.page(QuickPanelActivity.this, action));
                finish();
            }
        };
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private TextView line(float size, int color, int weight) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(this, weight));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private ImageView round(int icon, String label, int size, final Runnable r) {
        ImageView v = new ImageView(this);
        v.setImageResource(icon);
        v.setColorFilter(Color.WHITE);
        v.setContentDescription(label);
        v.setBackground(new ChipGlassDrawable(this, size / 2f));
        int pad = dp(size * .3f);
        v.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(size), dp(size));
        lp.leftMargin = lp.rightMargin = dp(10);
        v.setLayoutParams(lp);
        press(v, r);
        return v;
    }

    private View tile(int icon, String label, final Runnable r) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackground(new ChipGlassDrawable(this, 18));
        t.setPadding(dp(2), dp(11), dp(2), dp(9));
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setColorFilter(Color.WHITE);
        t.addView(i, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView n = line(11, 0xFFD1D1D6, 600);
        n.setText(label);
        n.setGravity(Gravity.CENTER);
        n.setPadding(0, dp(6), 0, 0);
        t.addView(n, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = lp.rightMargin = dp(3);
        t.setLayoutParams(lp);
        press(t, r);
        return t;
    }

    /** A tap that dips the glass a little. */
    private void press(View v, final Runnable r) {
        v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { r.run(); } });
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View x, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) x.animate().scaleX(.93f).scaleY(.93f).setDuration(90).start();
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) x.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                return false;
            }
        });
    }

    @Override public void onPlayerChanged() {
        Song s = hub.current();
        title.setText(s == null ? "Dial" : s.title);
        artist.setText(s == null ? "Nothing playing" : s.artist == null ? "Unknown artist" : s.artist);
        Bitmap art = s == null ? null : hub.art();
        cover.setImageBitmap(art);
        play.setImageResource(hub.isPlaying() || hub.isLoading() ? R.drawable.ic_pause : R.drawable.ic_play);
    }
}
