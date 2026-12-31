package com.my.dial;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Preview: short cuts of music videos picked from your listening, one to a screen, swiped upwards.
 * It lies over everything (bar and mini player too) and is opened from its card on Home.
 * The main player is paused while it is up and takes over again when it closes.
 */
public class PreviewPage {

    public interface Host {
        void openArtist(String name);
        void addToPlaylist(Song s, View anchor);
        void share(Song s);
        void menu(Song s, View anchor);
        void favChanged();
        void playFull(List<Song> list, int index);
        /** True while a page or the player opened from here is on screen. */
        boolean pageOpen();
    }

    /** How long each cut runs before it starts over. */
    private static final long CUT_MS = 30000L;
    private static final long TICK_MS = 250L;
    private static final long LIST_AGE_MS = 60 * 60 * 1000L;

    private static final class Cut {
        String video, audio;   // audio is null when the picture carries its own sound
        long at;
    }

    private final Activity act;
    private final ViewGroup parent;
    private final MusicRepo repo;
    private final PlayerHub hub;
    private final Host host;
    private final float d;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Map<String, Cut> cuts = new ConcurrentHashMap<String, Cut>();
    /** Songs whose link is being fetched right now, with who is waiting for each. Main thread only. */
    private final Map<String, List<Got>> waiting = new HashMap<String, List<Got>>();
    private final List<Song> songs = new ArrayList<Song>();
    private long listAt;
    /** A list handed in from the player: the home feed's own songs wait in [kept] meanwhile. */
    private final List<Song> kept = new ArrayList<Song>();
    private String heading;
    private Runnable afterClose;
    private boolean loading;

    private FrameLayout layer;
    private RecyclerView feed;
    private LinearLayoutManager lm;
    private ProgressBar spinner;
    private TextView empty;
    private PreviewGlyph speaker;
    private int insetTop, insetBottom;

    /** The picture, and beside it the sound when they come as two streams. */
    private MediaPlayer player, sound;
    private boolean pictureReady, soundReady;
    private long lastSync;
    private volatile String lastError;
    /** The YouTube song behind each Apple one, for liking, playlists and playing it whole. */
    private final Map<String, Song> full = new ConcurrentHashMap<String, Song>();
    /** Apple videos that would not play: these use YouTube. */
    private final java.util.Set<String> appleFailed = new java.util.HashSet<String>();
    /** Both are prepared and at the start of the cut: only then may they be started, paused or read. */
    private boolean ready;
    private boolean hasFocus, noisyOn;
    private Surface surface;
    private Holder playing;
    private int current = -1, gen;
    private long cutStart = -1;
    private boolean open, muted, userPaused, hostStopped, resumeHub;
    private boolean suspended, sawPage;
    private long suspendedAt;

    public PreviewPage(Activity a, ViewGroup parent, MusicRepo repo, PlayerHub hub, Host host) {
        this.act = a;
        this.parent = parent;
        this.repo = repo;
        this.hub = hub;
        this.host = host;
        this.d = a.getResources().getDisplayMetrics().density;
    }

    private int dp(float v) { return Math.round(v * d); }

    public boolean isOpen() { return open; }

    /** Open and in front (not stepped aside for an artist page). */
    public boolean isShowing() { return open && !suspended; }

    public void setInsets(int top, int bottom) {
        if (top == insetTop && bottom == insetBottom) return;
        insetTop = top;
        insetBottom = bottom;
        if (open && feed != null) {
            View header = layer.findViewWithTag("header");
            if (header != null) header.setPadding(dp(12), insetTop + dp(8), dp(12), dp(8));
            if (feed.getAdapter() != null) {
                stopPlayer();
                feed.setAdapter(new Feed());
                if (current >= 0) lm.scrollToPosition(current);
                current = -1;
            }
        }
    }

    // ------------------------------------------------------------ opening and closing

    /** The same page over a list of its own; [closed] runs when the person backs out of it. */
    public void openList(String title, List<Song> list, Runnable closed) {
        if (open || list.isEmpty()) return;
        kept.clear();
        kept.addAll(songs);
        songs.clear();
        songs.addAll(list);
        heading = title;
        afterClose = closed;
        open();
    }

    public void open() {
        if (open) return;
        open = true;
        suspended = false;
        userPaused = false;
        hostStopped = false;
        current = -1;
        resumeHub = false;
        pauseHub();
        build();
        parent.addView(layer, new ViewGroup.LayoutParams(-1, -1));
        layer.setAlpha(0f);
        layer.setTranslationY(dp(40));
        layer.animate().alpha(1f).translationY(0f).setDuration(260).start();
        if (heading == null) dropSeen();
        if (heading == null && songs.size() < 6) load();
        else show();
        main.removeCallbacks(tick);
        main.postDelayed(tick, TICK_MS);
    }

    public void close() { close(true); }

    private void close(boolean giveBack) {
        if (!open) return;
        open = false;
        suspended = false;
        main.removeCallbacks(tick);
        releasePlayer();
        final View gone = layer;
        layer = null;
        feed = null;
        if (gone != null) {
            gone.animate().alpha(0f).translationY(dp(40)).setDuration(200).withEndAction(new Runnable() {
                @Override public void run() { parent.removeView(gone); }
            }).start();
        }
        if (giveBack && resumeHub && !hub.isPlaying()) hub.toggle();
        resumeHub = false;
        if (heading != null) {
            heading = null;
            songs.clear();
            songs.addAll(kept);
            kept.clear();
            Runnable then = afterClose;
            afterClose = null;
            if (giveBack && then != null) then.run();
        }
    }

    /** Another tab was asked for: the page goes for good. */
    public void dismiss() { afterClose = null; close(true); }

    public boolean back() {
        if (!isShowing()) return false;
        close();
        return true;
    }

    public void onHostStop() {
        hostStopped = true;
        pausePlayer();
    }

    public void onHostStart() { hostStopped = false; }

    public void release() {
        main.removeCallbacks(tick);
        releasePlayer();
        pool.shutdownNow();
    }

    private void pauseHub() {
        if (hub.current() != null && hub.isPlaying()) {
            hub.toggle();
            resumeHub = true;
        }
    }

    /** Out of the way for a page opened from here; comes back when that page closes. */
    private void suspend() {
        if (!open || suspended) return;
        suspended = true;
        sawPage = false;
        suspendedAt = SystemClock.uptimeMillis();
        pausePlayer();
        layer.setVisibility(View.GONE);
    }

    private void unsuspend() {
        suspended = false;
        pauseHub();
        layer.setVisibility(View.VISIBLE);
        parent.bringChildToFront(layer);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!open) return;
            boolean page = host.pageOpen();
            if (suspended) {
                if (page) sawPage = true;
                else if (sawPage || SystemClock.uptimeMillis() - suspendedAt > 8000L) unsuspend();
            } else if (page) {
                suspend();
                sawPage = true;
            } else {
                follow();
            }
            main.postDelayed(this, TICK_MS);
        }
    };

    // ------------------------------------------------------------ the list

    private void dropSeen() {
        java.util.Set<String> seen = PreviewPicks.seen(act);
        for (int i = songs.size() - 1; i >= 0; i--) {
            if (seen.contains(songs.get(i).videoId)) songs.remove(i);
        }
    }

    /** Fills the list, or adds to its end while you are swiping through it. */
    private void load() {
        if (heading != null) return;          // a handed-in list is all there is
        if (songs.isEmpty()) {
            spinner.setVisibility(View.VISIBLE);
            empty.setVisibility(View.GONE);
        }
        if (loading) return;
        loading = true;
        final java.util.Set<String> skip = PreviewPicks.seen(act);
        for (int i = 0; i < songs.size(); i++) skip.add(songs.get(i).videoId);
        pool.execute(new Runnable() {
            @Override public void run() {
                final List<Song> got = PreviewPicks.load(act.getApplicationContext(), skip);
                main.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        if (heading != null) { kept.addAll(got); return; }
                        boolean first = songs.isEmpty();
                        int from = songs.size();
                        songs.addAll(got);
                        if (!open) return;
                        if (first) show();
                        else if (feed.getAdapter() != null) feed.getAdapter().notifyItemRangeInserted(from, got.size());
                    }
                });
            }
        });
    }

    private void show() {
        spinner.setVisibility(View.GONE);
        empty.setVisibility(songs.isEmpty() ? View.VISIBLE : View.GONE);
        current = -1;
        feed.setAdapter(new Feed());
    }

    // ------------------------------------------------------------ views

    private void build() {
        layer = new FrameLayout(act);
        layer.setBackgroundColor(Color.BLACK);
        layer.setClickable(true);
        layer.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        feed = new RecyclerView(act);
        lm = new LinearLayoutManager(act);
        feed.setLayoutManager(lm);
        feed.setOverScrollMode(View.OVER_SCROLL_NEVER);
        feed.setItemViewCacheSize(1);
        new PagerSnapHelper().attachToRecyclerView(feed);
        feed.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrollStateChanged(RecyclerView rv, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) settle();
            }
        });
        // the first page starts once it has been laid out; so does any page after the list is set again
        feed.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (current < 0) main.post(new Runnable() { @Override public void run() { if (open && current < 0) settle(); } });
            }
        });
        layer.addView(feed, new FrameLayout.LayoutParams(-1, -1));

        spinner = new ProgressBar(act);
        layer.addView(spinner, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));

        empty = label("Couldn't load previews.\nTap to try again.", 15, 500, 0xCCFFFFFF);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        empty.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });
        layer.addView(empty, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        FrameLayout header = new FrameLayout(act);
        header.setTag("header");
        header.setPadding(dp(12), insetTop + dp(8), dp(12), dp(8));

        speaker = new PreviewGlyph(act, PreviewGlyph.SPEAKER);
        speaker.setMuted(muted);
        header.addView(circle(speaker, "Mute", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                muted = !muted;
                speaker.setMuted(muted);
                applyVolume();
            }
        }), new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView top = label(heading == null ? "Preview" : heading, heading == null ? 20 : 17, 700, Color.WHITE);
        top.setSingleLine(true);
        top.setEllipsize(TextUtils.TruncateAt.END);
        top.setMaxWidth(act.getResources().getDisplayMetrics().widthPixels - dp(136));
        titles.addView(top);
        titles.addView(label(heading == null ? "Picked from what you listen to" : "Swipe up for more", 13, 400, 0xB3FFFFFF));
        header.addView(titles, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        ImageView arrow = icon(R.drawable.ic_back);
        header.addView(circle(arrow, "Back", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                close();
            }
        }), new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.LEFT | Gravity.CENTER_VERTICAL));

        layer.addView(header, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
    }

    private TextView label(String s, float sp, int weight, int color) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        t.setShadowLayer(dp(4), 0f, dp(1), 0x66000000);
        return t;
    }

    private ImageView icon(int res) {
        ImageView v = new ImageView(act);
        v.setImageResource(res);
        v.setColorFilter(Color.WHITE);
        return v;
    }

    /** A 44dp glass disc round [glyph]. */
    private FrameLayout circle(View glyph, String what, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(act);
        f.setBackground(new ChipGlassDrawable(act, 22));
        f.setContentDescription(what);
        f.addView(glyph, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setOnClickListener(click);
        return f;
    }

    // ------------------------------------------------------------ one screen of the feed

    private class Holder extends RecyclerView.ViewHolder implements TextureView.SurfaceTextureListener {
        final TextureView video;
        final ImageView poster, heart;
        final TextView title, artist, initial;
        private final TextView store;
        private ImageView pauseMark;
        private View shadeRef;
        final LinearLayout artistRow;
        Song song;
        int vw, vh;

        Holder(FrameLayout page) {
            super(page);
            video = new TextureView(act);
            video.setOpaque(false);
            video.setSurfaceTextureListener(this);
            page.addView(video, new FrameLayout.LayoutParams(-1, -1));

            // the cover lies over the picture until its first frame: a fully clear TextureView would never get a surface
            poster = new ImageView(act);
            poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
            page.addView(poster, new FrameLayout.LayoutParams(-1, -1));

            View shade = new View(act);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x8C000000, 0x00000000, 0x00000000, 0x66000000, 0xCC000000}));
            page.addView(shade, new FrameLayout.LayoutParams(-1, -1));
            final ImageView paused = icon(R.drawable.ic_play);
            paused.setColorFilter(Color.WHITE);
            paused.setPadding(dp(16), dp(16), dp(16), dp(16));
            paused.setBackground(new ChipGlassDrawable(act, 32));
            paused.setVisibility(View.GONE);
            page.addView(paused, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
            pauseMark = paused;
            final FrameLayout sheet = page;
            final android.view.GestureDetector taps = new android.view.GestureDetector(act,
                    new android.view.GestureDetector.SimpleOnGestureListener() {
                        @Override public boolean onDown(android.view.MotionEvent e) { return true; }
                        @Override public boolean onSingleTapConfirmed(android.view.MotionEvent e) {
                            userPaused = !userPaused;
                            if (!userPaused) takeFocus();
                            paused.setVisibility(userPaused ? View.VISIBLE : View.GONE);
                            return true;
                        }
                        @Override public boolean onDoubleTap(android.view.MotionEvent e) {
                            burst(sheet, e.getX(), e.getY());
                            love(shadeRef, true);
                            return true;
                        }
                    });
            shadeRef = shade;
            shade.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, android.view.MotionEvent e) { return taps.onTouchEvent(e); }
            });

            LinearLayout bottom = new LinearLayout(act);
            bottom.setOrientation(LinearLayout.VERTICAL);
            bottom.setPadding(dp(12), 0, dp(12), insetBottom + dp(14));

            LinearLayout middle = new LinearLayout(act);
            middle.setOrientation(LinearLayout.HORIZONTAL);
            middle.setGravity(Gravity.BOTTOM);

            LinearLayout side = new LinearLayout(act);
            side.setOrientation(LinearLayout.VERTICAL);
            heart = icon(R.drawable.ic_heart_outline);
            side.addView(circle(heart, "Like", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    love(v, false);
                    v.setScaleX(0.7f);
                    v.setScaleY(0.7f);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(260).start();
                }
            }), sideLp());
            side.addView(circle(new PreviewGlyph(act, PreviewGlyph.ADD), "Add to playlist", new View.OnClickListener() {
                @Override public void onClick(final View v) {
                    if (song == null) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    withFull(song, new Use() {
                        @Override public void use(Song f) {
                            YtStore.keep(Item.of(f));
                            host.addToPlaylist(f, v);
                        }
                    });
                }
            }), sideLp());
            side.addView(circle(icon(R.drawable.ic_share), "Share", new View.OnClickListener() {
                @Override public void onClick(final View v) {
                    if (song == null) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    withFull(song, new Use() {
                        @Override public void use(Song f) { host.share(f); }
                    });
                }
            }), sideLp());
            side.addView(circle(icon(R.drawable.ic_more_horiz), "More", new View.OnClickListener() {
                @Override public void onClick(final View v) {
                    if (song == null) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    withFull(song, new Use() {
                        @Override public void use(Song f) {
                            YtStore.keep(Item.of(f));
                            host.menu(f, v);
                        }
                    });
                }
            }), sideLp());

            LinearLayout words = new LinearLayout(act);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setGravity(Gravity.LEFT);
            words.setPadding(dp(4), 0, dp(12), dp(6));
            title = label("", 30, 700, Color.WHITE);
            title.setGravity(Gravity.LEFT);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(title, new LinearLayout.LayoutParams(-2, -2));
            artistRow = new LinearLayout(act);
            artistRow.setGravity(Gravity.CENTER_VERTICAL);
            artistRow.setPadding(0, dp(8), 0, dp(4));
            artist = label("", 17, 400, 0xCCFFFFFF);
            artist.setSingleLine(true);
            artist.setEllipsize(TextUtils.TruncateAt.END);
            artist.setMaxWidth(dp(220));
                        initial = label("", 12, 600, Color.WHITE);
            initial.setGravity(Gravity.CENTER);
            GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(0xFF4B3590);
            initial.setBackground(disc);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(24), dp(24));
            il.rightMargin = dp(10);
            artistRow.addView(initial, il);
            artistRow.addView(artist);
            artistRow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (song == null || song.artist == null || song.artist.length() == 0) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    suspend();
                    host.openArtist(song.artist);
                }
            });
            words.addView(artistRow, new LinearLayout.LayoutParams(-2, -2));
            middle.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            middle.addView(side, new LinearLayout.LayoutParams(-2, -2));
            bottom.addView(middle, new LinearLayout.LayoutParams(-1, -2));

            LinearLayout fullButton = new LinearLayout(act);
            fullButton.setGravity(Gravity.CENTER);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(0xFFFFFFFF);
            pill.setCornerRadius(dp(30));
            fullButton.setBackground(pill);
            TextView go = new TextView(act);
            go.setText("Play full song");
            go.setTextSize(19);
            go.setTextColor(0xFF000000);
            go.setTypeface(Fonts.of(act, 600));
            ImageView tri = new ImageView(act);
            tri.setImageResource(R.drawable.ic_play);
            tri.setColorFilter(0xFF000000);
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(20), dp(20));
            tl.rightMargin = dp(8);
            fullButton.addView(tri, tl);
            fullButton.addView(go);
            fullButton.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(final View v) {
                    if (song == null) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    final int at = songs.indexOf(song);
                    if (at < 0) return;
                    withFull(song, new Use() {
                        @Override public void use(Song f) {
                            // this one, then the following ones already found on YouTube
                            List<Song> list = new ArrayList<Song>();
                            list.add(f);
                            for (int i = at + 1; i < songs.size(); i++) {
                                Song next = known(songs.get(i));
                                if (next != null) list.add(next);
                            }
                            for (int i = 0; i < list.size(); i++) YtStore.keep(Item.of(list.get(i)));
                            close(false);
                            host.playFull(list, 0);
                        }
                    });
                }
            });
            LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, dp(60));
            fl.topMargin = dp(20);
            bottom.addView(fullButton, fl);
            // Apple's terms for its previews: say where they come from and link to the store
            store = label("provided courtesy of iTunes  \u00B7  Open in Apple Music", 11, 500, 0xCCFFFFFF);
            store.setGravity(Gravity.CENTER);
            store.setPadding(0, dp(10), 0, 0);
            store.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (!PreviewPicks.isApple(song)) return;
                    try {
                        act.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(song.webUrl)));
                    } catch (Throwable ignored) { }
                }
            });
            bottom.addView(store, new LinearLayout.LayoutParams(-1, -2));
            page.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }

        /** Likes the song; a double tap only ever adds, never takes away. */
        private void love(View v, final boolean onlyAdd) {
            if (song == null) return;
            Haptics.play(v, Haptics.Haptic.TAP);
            withFull(song, new Use() {
                @Override public void use(Song f) {
                    if (onlyAdd && Prefs.isFav(act, f.id)) return;
                    YtStore.keep(Item.of(f));
                    Prefs.toggleFav(act, f.id);
                    YtStore.flush(act);
                    paintHeart();
                    host.favChanged();
                }
            });
        }

        /** A big heart where the finger landed: it pops in, then drifts up and fades. */
        private void burst(final FrameLayout page, float x, float y) {
            final ImageView big = icon(R.drawable.ic_heart_filled);
            big.setColorFilter(0xFFFF375F);
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(dp(110), dp(110), Gravity.LEFT | Gravity.TOP);
            at.leftMargin = (int) x - dp(55);
            at.topMargin = (int) y - dp(55);
            page.addView(big, at);
            big.setScaleX(0f);
            big.setScaleY(0f);
            big.setRotation((float) (Math.random() * 30 - 15));
            big.animate().scaleX(1f).scaleY(1f).setDuration(320)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(2f))
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            big.animate().translationY(-dp(90)).scaleX(.6f).scaleY(.6f).alpha(0f)
                                    .setStartDelay(220).setDuration(320).setInterpolator(null)
                                    .withEndAction(new Runnable() { @Override public void run() { page.removeView(big); } });
                        }
                    });
        }

        private LinearLayout.LayoutParams sideLp() {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(44), dp(44));
            p.topMargin = dp(10);
            return p;
        }

        void bind(final Song s) {
            song = s;
            vw = vh = 0;
            pauseMark.setVisibility(View.GONE);
            poster.animate().cancel();
            title.setText(s.title);
            store.setVisibility(PreviewPicks.isApple(s) ? View.VISIBLE : View.GONE);
            artist.setText(s.artist);
            String a = s.artist == null ? "" : s.artist.trim();
            initial.setText(a.length() == 0 ? "\u266a" : a.substring(0, a.offsetByCodePoints(0, 1)).toUpperCase());
            paintHeart();
            poster.setImageDrawable(null);
            poster.setAlpha(0.55f);
            ArtLoader.load(act, s, 720, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (song == s && b != null) poster.setImageBitmap(b);
                }
            });
        }

        void paintHeart() {
            Song f = known(song);
            boolean on = f != null && Prefs.isFav(act, f.id);
            heart.setImageResource(on ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);
            heart.setColorFilter(on ? 0xFFFF375F : Color.WHITE);
        }

        /** Fills the screen with the picture, cutting the sides of a wide one. */
        void crop() {
            int w = video.getWidth(), h = video.getHeight();
            if (w <= 0 || h <= 0 || vw <= 0 || vh <= 0) return;
            float scale = Math.max(w / (float) vw, h / (float) vh);
            Matrix m = new Matrix();
            m.setScale(vw * scale / w, vh * scale / h, w / 2f, h / 2f);
            video.setTransform(m);
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
            if (playing == this) attach();
        }

        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { crop(); }

        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
            if (playing == this) detach();
            return true;
        }

        @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
    }

    private class Feed extends RecyclerView.Adapter<Holder> {
        @Override public int getItemCount() { return songs.size(); }

        @Override public Holder onCreateViewHolder(ViewGroup p, int type) {
            FrameLayout page = new FrameLayout(act);
            page.setLayoutParams(new RecyclerView.LayoutParams(-1, -1));
            return new Holder(page);
        }

        @Override public void onBindViewHolder(Holder h, int position) { h.bind(songs.get(position)); }
    }

    // ------------------------------------------------------------ playing

    /** The page that came to rest is the one that plays. */
    private void settle() {
        if (!open || feed == null || songs.isEmpty()) return;
        int at = lm.findFirstCompletelyVisibleItemPosition();
        if (at < 0) at = lm.findFirstVisibleItemPosition();
        if (at < 0) return;
        RecyclerView.ViewHolder h = feed.findViewHolderForAdapterPosition(at);
        if (!(h instanceof Holder)) return;
        if (at == current && playing == h) return;
        stopPlayer();
        current = at;
        playing = (Holder) h;
        userPaused = false;
        advancing = false;
        playing.pauseMark.setVisibility(View.GONE);
        if (heading == null) PreviewPicks.markSeen(act, playing.song.videoId);
        start(playing.song, 0);
        if (PreviewPicks.isApple(playing.song)) {
            // found ahead, so the heart is right and Play full song is instant
            final Holder page = playing;
            final Song look = page.song;
            pool.execute(new Runnable() {
                @Override public void run() {
                    if (match(look) == null) return;
                    main.post(new Runnable() { @Override public void run() { page.paintHeart(); } });
                }
            });
        }
        if (at >= songs.size() - 5) load();
        for (int i = at + 1; i <= at + 2 && i < songs.size(); i++) resolve(songs.get(i), null);
    }

    private interface Got { void cut(Cut c); }

    private interface Use { void use(Song f); }

    /** The song the rest of the app can play, if already at hand. */
    private Song known(Song s) {
        if (!PreviewPicks.isApple(s)) return s;
        return full.get(s.videoId);
    }

    /** Blocking: an Apple song looked up on YouTube Music by its name. */
    private Song match(Song s) {
        Song f = full.get(s.videoId);
        if (f != null) return f;
        try {
            List<Song> hit = YtMusic.searchBlocking(s.title + " " + s.artist);
            if (!hit.isEmpty()) {
                f = hit.get(0);
                full.put(s.videoId, f);
            }
        } catch (Throwable ignored) { }
        return f;
    }

    private void withFull(final Song s, final Use use) {
        Song at = known(s);
        if (at != null) {
            use.use(at);
            return;
        }
        pool.execute(new Runnable() {
            @Override public void run() {
                final Song f = match(s);
                main.post(new Runnable() {
                    @Override public void run() {
                        if (!open) return;
                        if (f != null) use.use(f);
                        else Notice.show(act, "Couldn't find this song on YouTube");
                    }
                });
            }
        });
    }

    /** The stream links of a song's music video, resolved off the main thread and kept for a while. */
    private void resolve(final Song s, final Got got) {
        Cut hit = cuts.get(s.videoId);
        if (hit != null && SystemClock.elapsedRealtime() - hit.at < LIST_AGE_MS) {
            if (got != null) got.cut(hit);
            return;
        }
        String apple = PreviewPicks.isApple(s) && !appleFailed.contains(s.videoId) ? PreviewPicks.CLIPS.get(s.videoId) : null;
        if (apple != null) {
            Cut c = new Cut();
            c.video = apple;
            c.at = SystemClock.elapsedRealtime();
            if (got != null) got.cut(c);
            return;
        }
        // already on its way (fetched ahead): wait for that one instead of asking twice
        List<Got> queue = waiting.get(s.videoId);
        if (queue != null) {
            if (got != null) queue.add(got);
            return;
        }
        final List<Got> mine = new ArrayList<Got>();
        if (got != null) mine.add(got);
        waiting.put(s.videoId, mine);
        pool.execute(new Runnable() {
            @Override public void run() {
                String clip = null;
                String[] links = null;
                Song f = PreviewPicks.isApple(s) ? match(s) : s;
                if (f == null) f = s;
                try { clip = VideoPair.lookUp(f.videoId); } catch (Throwable ignored) { }
                if (clip != null) {
                    try { links = YtMusic.pickPreview("https://www.youtube.com/watch?v=" + clip, 480); } catch (Throwable ignored) { }
                }
                if (links == null) {
                    try {
                        links = YtMusic.pickPreview(f.webUrl, 480);
                    } catch (Throwable t) {
                        lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
                    }
                }
                Cut c = null;
                if (links != null) {
                    c = new Cut();
                    c.video = links[0];
                    c.audio = links[1];
                    c.at = SystemClock.elapsedRealtime();
                    cuts.put(s.videoId, c);
                }
                final Cut out = c;
                main.post(new Runnable() {
                    @Override public void run() {
                        waiting.remove(s.videoId);
                        for (int i = 0; i < mine.size(); i++) mine.get(i).cut(out);
                    }
                });
            }
        });
    }

    private void start(final Song s, final int tries) {
        final int my = ++gen;
        cutStart = -1;
        spinner.setVisibility(View.VISIBLE);
        resolve(s, new Got() {
            @Override public void cut(Cut c) {
                if (my != gen || !open) return;
                if (c == null) {
                    spinner.setVisibility(View.GONE);
                    Notice.show(act, "No preview: " + lastError);
                    return;
                }
                play(s, c, tries);
            }
        });
    }

    private void play(final Song s, Cut c, final int tries) {
        try {
            releaseMp();   // fresh players for each page: no listener or frame of the last one is left over
            cutStart = -1;
            player = new MediaPlayer();
            if (c.audio != null) sound = new MediaPlayer();
            attach();
            takeFocus();
            prepare(player, c.video, s, tries);
            if (sound != null) prepare(sound, c.audio, s, tries);
            applyVolume();
        } catch (Throwable t) {
            spinner.setVisibility(View.GONE);
            Notice.show(act, "Preview failed: " + t.getClass().getSimpleName());
        }
    }

    private void prepare(MediaPlayer m, String url, final Song s, final int tries) throws Exception {
        final int my = gen;
        m.setAudioStreamType(AudioManager.STREAM_MUSIC);
        Map<String, String> headers = new HashMap<String, String>();
        headers.put("User-Agent", YtMusic.UA);
        m.setDataSource(act.getApplicationContext(), Uri.parse(url), headers);
        m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer p) {
                if (my != gen) return;
                // the cut starts a third of the way in, where a song usually has got going
                if (cutStart < 0) {
                    int length = p.getDuration();
                    cutStart = length > 60000 ? length * 3L / 10 : 0L;
                }
                if (cutStart > 0) seek(p, cutStart);
                else arrived(p);
            }
        });
        m.setOnSeekCompleteListener(new MediaPlayer.OnSeekCompleteListener() {
            @Override public void onSeekComplete(MediaPlayer p) {
                if (my == gen) arrived(p);
            }
        });
        m.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(MediaPlayer p, int what, int extra) {
                if (my == gen && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) showPicture();
                return false;
            }
        });
        m.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
            @Override public void onVideoSizeChanged(MediaPlayer p, int w, int h) {
                if (my != gen || p != player || playing == null || w <= 0 || h <= 0) return;
                playing.vw = w;
                playing.vh = h;
                playing.crop();
            }
        });
        m.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override public void onCompletion(MediaPlayer p) {
                if (my == gen) next();
            }
        });
        m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer p, int what, int extra) {
                if (my != gen) return true;
                pictureReady = soundReady = false;
                cuts.remove(s.videoId);   // a stale link: asked for once more
                if (PreviewPicks.isApple(s)) appleFailed.add(s.videoId);
                if (tries < 1) {
                    start(s, tries + 1);
                } else {
                    spinner.setVisibility(View.GONE);
                    Notice.show(act, "Preview failed: " + what + " / " + extra);
                }
                return true;
            }
        });
        m.prepareAsync();
    }

    private void arrived(MediaPlayer p) {
        if (p == player) pictureReady = true;
        if (p == sound) soundReady = true;
        ready = pictureReady && (sound == null || soundReady);
        follow();
    }

    private void seek(MediaPlayer m, long ms) {
        try {
            if (Build.VERSION.SDK_INT >= 26) m.seekTo(ms, MediaPlayer.SEEK_CLOSEST);
            else m.seekTo((int) ms);
        } catch (Throwable ignored) { }
    }

    private void seekCut() {
        if (player == null) return;
        ready = pictureReady = soundReady = false;
        seek(player, cutStart);
        if (sound != null) seek(sound, cutStart);
    }

    /** Plays or holds the cut as the page stands now, and starts it over when its time is up. */
    private void follow() {
        if (player == null || !ready) return;
        try {
            // a song started from a menu wins over the preview
            boolean want = !userPaused && !hostStopped && !suspended && !hub.isPlaying();
            if (!want) {
                pausePlayer();
                return;
            }
            MediaPlayer clock = sound != null ? sound : player;
            if (!clock.isPlaying()) clock.start();
            if (!player.isPlaying()) player.start();
            long pos = clock.getCurrentPosition();
            if (pos > cutStart + CUT_MS) {
                next();
                return;
            }
            // the picture is held to the sound
            long now = SystemClock.uptimeMillis();
            if (sound != null && Math.abs(pos - player.getCurrentPosition()) > 500 && now - lastSync > 2000) {
                lastSync = now;
                seek(player, pos + 200);
            }
            if (pos > cutStart + 400) showPicture();   // some phones never report the first frame
        } catch (Throwable ignored) { }
    }

    private boolean advancing;

    /** The clip is over: on to the following song, or round again when this is the last one found. */
    private void next() {
        if (advancing) return;
        if (feed != null && current >= 0 && current + 1 < songs.size()) {
            advancing = true;
            feed.smoothScrollToPosition(current + 1);
        } else seekCut();
    }

    private void showPicture() {
        if (playing == null || spinner.getVisibility() != View.VISIBLE) return;
        spinner.setVisibility(View.GONE);
        playing.poster.animate().alpha(0f).setDuration(220).start();
    }

    private void pausePlayer() {
        if (!ready) return;
        try { if (player != null && player.isPlaying()) player.pause(); } catch (Throwable ignored) { }
        try { if (sound != null && sound.isPlaying()) sound.pause(); } catch (Throwable ignored) { }
    }

    private void applyVolume() {
        float v = muted ? 0f : 1f;
        // the picture's own player stays silent when the sound has one of its own
        if (sound != null) {
            sound.setVolume(v, v);
            if (player != null) player.setVolume(0f, 0f);
        } else if (player != null) {
            player.setVolume(v, v);
        }
    }

    // ------------------------------------------------------------ audio focus and headphones

    private final AudioManager.OnAudioFocusChangeListener focus = new AudioManager.OnAudioFocusChangeListener() {
        @Override public void onAudioFocusChange(int change) {
            // a call or another player took over: stay paused until the picture is tapped
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                userPaused = true;
                pausePlayer();
            }
        }
    };

    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            userPaused = true;
            pausePlayer();
        }
    };

    private void takeFocus() {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            hasFocus = true;
        }
        if (!noisyOn) {
            act.registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyOn = true;
        }
    }

    private void dropFocus() {
        AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
        if (hasFocus && am != null) am.abandonAudioFocus(focus);
        hasFocus = false;
        if (noisyOn) {
            act.unregisterReceiver(noisy);
            noisyOn = false;
        }
    }

    private void attach() {
        if (player == null || playing == null || !playing.video.isAvailable()) return;
        if (surface != null) surface.release();
        surface = new Surface(playing.video.getSurfaceTexture());
        try { player.setSurface(surface); } catch (Throwable ignored) { }
    }

    private void detach() {
        if (player != null) {
            try { player.setSurface(null); } catch (Throwable ignored) { }
        }
        if (surface != null) surface.release();
        surface = null;
    }

    private void releaseMp() {
        detach();
        ready = pictureReady = soundReady = false;
        release(player);
        release(sound);
        player = null;
        sound = null;
    }

    private void release(MediaPlayer m) {
        if (m == null) return;
        try { m.reset(); } catch (Throwable ignored) { }
        try { m.release(); } catch (Throwable ignored) { }
    }

    private void stopPlayer() {
        gen++;
        cutStart = -1;
        releaseMp();
        if (playing != null) {
            playing.poster.animate().cancel();
            playing.poster.setAlpha(0.55f);
        }
        playing = null;
    }

    private void releasePlayer() {
        stopPlayer();
        current = -1;
        dropFocus();
    }
}
