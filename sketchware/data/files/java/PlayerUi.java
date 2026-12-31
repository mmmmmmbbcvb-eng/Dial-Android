package com.my.dial;

import android.graphics.drawable.Drawable;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The full-screen player, laid out and moved like Dial's NowPlayingScreen: a full-bleed sleeve that melts into
 * a blurred colour field, the title and artist with a glass "more" button, one line of lyrics (or a loading
 * line) under them, the progress bar, three big transport glyphs and the action row (lyrics, a glass capsule of
 * three, queue). Opening the queue or the lyrics carries the sleeve up into a 54dp thumbnail beside the title,
 * the controls settle lower and smaller, and the list or the verses take the room in between. A pull down
 * closes it. The audio underneath is the hub's and is not touched here.
 */
public class PlayerUi implements PlayerHub.Listener {

    public interface Host {
        /** dominant: the player's own colour; accent and second: what the app and the ambient background wear (SongColors), 0 if unread. */
        void onSongColor(int dominant, int accent, int second);

        void onFavChanged();

        void onMiniChanged();

        void onOpenArtist(String name);
        /** A card of "Explore artist" under the player. */
        void onExplore(String heading, java.util.List<Song> songs);

        /** Opens the same full Dial song menu used by track rows and speed-dial tiles. */
        void onSongMenu(Song song, View anchor);
        void onFullVideo();
        boolean fullVideoOpen();
        void onAddToPlaylist(Song song);
    }

    private static final int LY_IDLE = 0, LY_LOADING = 1, LY_READY = 2, LY_NONE = 3;
    private static final String[] LOADING_LINES = {
            "Lyrics are coming together", "Finding the right words", "Lyrics are on the way",
            "Tuning the lyrics", "Listening for the lyrics", "Lyrics are loading"};

    private final Activity act;
    /** The player docking into the mini player (the original's PlayerDock + PlayerSheetMotion). */
    private PlayerDock dock;
    private PlayerSheetMotion motion;
    private final Host host;
    private final PlayerHub hub;
    private final Handler handler = new Handler();
    private final float d;
    private final Random random = new Random();
    private final SharedPreferences prefs;

    private final PullDownLayout layer;
    private final View mini, queuePanel, scrim, backdrop, dim;
    private final ImageView bg, miniArt, fav, queueBtn, lyricsBtn, seg1, seg2, seg3, prevBtn, nextBtn, lyrTr, lyrGl;
    private final HeroArtView hero;
    private final android.view.TextureView canvasView;
    private final PlayPauseGlyphView play, miniToggle;
    private final TextView title, artist, pos, rem, miniTitle, miniArtist, statusRow, formatText;
    private final TextView queueTitle, autoplayTitle, autoplaySub, lyricsEmpty;
    private final LyricsList lyricsList;
    private final ImageView autoplayIcon;
    private final GlowSeekBar seek;
    private final MiniGlowProgress miniProgress;
    private final RecyclerView queueList;
    private final QueueAdapter queueAdapter;
    private final ScrollView lyricsPanel;
    private final LyricsSkeletonView skeleton;
    private final View head, favWrap, transport, actions, lyrWrap, lyrTrWrap, lyrGlWrap, pillWrap, autoplayRow;
    private final ProgressBar loading;
    private final GradientDrawable backdropGradient = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0, 0});
    private final GradientDrawable scrimGradient = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0, 0});

    private boolean open, queueOpen, lyricsOpen, tracking;
    private float qa, la;                       // 0..1: how far the queue / the lyrics are open
    private ValueAnimator qAnim, lAnim;
    private int insetTop, insetBottom;

    private long shownSong = -1;
    private int accent = 0xFFFFFFFF;
    private int baseColor;
    private float artLum;
    private boolean dark;
    private int ink = 0xFFF5DDD1;

    private int lyState = LY_IDLE;
    private long lyricsFor = Long.MIN_VALUE;
    private Lyrics lyrics;
    private int lyricsShownIdx = -2;

    // lyrics: the deck steps aside while you read (the original's controls-on-scroll), and lines can be picked for a card
    private static final long CONTROLS_IDLE_MS = 5000L;
    private boolean ctlOpen = true;
    private float ca = 1f;                      // 1 the deck is in place under the verses .. 0 it has stepped aside
    private ValueAnimator cAnim;
    private float dragLastY = Float.NaN, dragTravel;
    private boolean picking;
    private float seekBase = 1f;
    private LinearLayout pickBar;
    private LinearLayout pickShareBtn;
    private final Runnable ctlIdle = new Runnable() {
        @Override public void run() { hideControlsIfIdle(); }
    };
    private String loadingLine = LOADING_LINES[0];
    private CharSequence statusText = "";
    private boolean statusUnderline;
    private float statusAlpha = 1f;
    private int statusIcon;

    private boolean autoplay;
    private long autoplayFor = Long.MIN_VALUE;
    private boolean autoplayBusy;
    private boolean dragging;
    private int dragStart = -1, dragEnd = -1;
    private ItemTouchHelper touchHelper;
    private int tickCount;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if ((++tickCount % 6) == 0) updateOutput();
            if (open) handler.postDelayed(this, 400);
        }
    };

    public PlayerUi(Activity a, Host h) {
        act = a;
        host = h;
        hub = PlayerHub.get(a);
        d = a.getResources().getDisplayMetrics().density;
        prefs = a.getSharedPreferences("dial_player", Context.MODE_PRIVATE);
        autoplay = prefs.getBoolean("autoplay", true);

        layer = (PullDownLayout) a.findViewById(R.id.player_layer);
        mini = a.findViewById(R.id.mini);
        bg = (ImageView) a.findViewById(R.id.player_bg);
        backdrop = a.findViewById(R.id.player_backdrop);
        dim = a.findViewById(R.id.player_dim);
        hero = (HeroArtView) a.findViewById(R.id.player_art);
        canvasView = (android.view.TextureView) a.findViewById(R.id.player_canvas);
        dock = new PlayerDock(layer, a.findViewById(R.id.player_under), a.findViewById(R.id.player_over), hero, mini);
        motion = new PlayerSheetMotion(dock, layer, new PlayerSheetMotion.Host() {
            @Override public void onGone() { if (!open) updateCanvas(); }
        }, a.getResources().getDisplayMetrics().density);
        // the Canvas is made ready as each song starts (its video found, its picture resolved, its shift measured)
        CanvasPrep.attach(a, hub, new Runnable() { @Override public void run() { updateCanvas(); } });
        scrim = a.findViewById(R.id.player_scrim);
        queuePanel = a.findViewById(R.id.queue_panel);
        queueTitle = (TextView) a.findViewById(R.id.queue_title);
        autoplayRow = a.findViewById(R.id.autoplay_row);
        autoplayIcon = (ImageView) a.findViewById(R.id.autoplay_icon);
        autoplayTitle = (TextView) a.findViewById(R.id.autoplay_title);
        autoplaySub = (TextView) a.findViewById(R.id.autoplay_sub);
        queueList = (RecyclerView) a.findViewById(R.id.queue_list);
        lyrWrap = a.findViewById(R.id.lyrics_wrap);
        lyricsPanel = (ScrollView) a.findViewById(R.id.lyrics_panel);
        lyricsList = (LyricsList) a.findViewById(R.id.lyrics_list);
        skeleton = (LyricsSkeletonView) a.findViewById(R.id.lyrics_skeleton);
        lyricsEmpty = (TextView) a.findViewById(R.id.lyrics_empty);
        head = a.findViewById(R.id.player_head);
        title = (TextView) a.findViewById(R.id.player_title);
        artist = (TextView) a.findViewById(R.id.player_artist);
        favWrap = a.findViewById(R.id.player_fav_wrap);
        fav = (ImageView) a.findViewById(R.id.player_fav);
        statusRow = (TextView) a.findViewById(R.id.player_lyrics_row);
        lyrTrWrap = a.findViewById(R.id.lyr_tr_wrap);
        lyrGlWrap = a.findViewById(R.id.lyr_gl_wrap);
        lyrTr = (ImageView) a.findViewById(R.id.lyr_tr);
        lyrGl = (ImageView) a.findViewById(R.id.lyr_gl);
        seek = (GlowSeekBar) a.findViewById(R.id.player_seek);
        miniProgress = (MiniGlowProgress) a.findViewById(R.id.mini_progress);
        pos = (TextView) a.findViewById(R.id.player_pos);
        rem = (TextView) a.findViewById(R.id.player_rem);
        // the glow bar and its times lean together with the finger
        seek.setLeanViews(pos, rem);
        seek.setThick();
        transport = a.findViewById(R.id.player_transport);
        prevBtn = (ImageView) a.findViewById(R.id.player_prev);
        nextBtn = (ImageView) a.findViewById(R.id.player_next);
        play = (PlayPauseGlyphView) a.findViewById(R.id.player_play);
        loading = (ProgressBar) a.findViewById(R.id.player_loading);
        actions = a.findViewById(R.id.player_actions);
        lyricsBtn = (ImageView) a.findViewById(R.id.player_lyrics_btn);
        queueBtn = (ImageView) a.findViewById(R.id.player_queue_btn);
        pillWrap = a.findViewById(R.id.player_pill_wrap);
        seg1 = (ImageView) a.findViewById(R.id.player_seg1);
        seg2 = (ImageView) a.findViewById(R.id.player_seg2);
        seg3 = (ImageView) a.findViewById(R.id.player_seg3);
        formatText = (TextView) a.findViewById(R.id.player_format);
        miniArt = (ImageView) a.findViewById(R.id.mini_art);
        miniToggle = (PlayPauseGlyphView) a.findViewById(R.id.mini_toggle);
        miniTitle = (TextView) a.findViewById(R.id.mini_title);
        miniArtist = (TextView) a.findViewById(R.id.mini_artist);
        for (TextView t : new TextView[]{miniTitle, miniArtist}) {
            t.setTextDirection(View.TEXT_DIRECTION_LTR);
            t.setGravity(android.view.Gravity.LEFT);
        }

        // typography: SF Pro as the app's other screens wear it
        title.setTypeface(Fonts.of(a, 700));
        artist.setTypeface(Fonts.of(a, 500));
        statusRow.setTypeface(Fonts.of(a, 500));
        pos.setTypeface(Fonts.of(a, 500));
        rem.setTypeface(Fonts.of(a, 500));
        formatText.setTypeface(Fonts.of(a, 400));
        queueTitle.setTypeface(Fonts.of(a, 700));
        autoplayTitle.setTypeface(Fonts.of(a, 600));
        autoplaySub.setTypeface(Fonts.of(a, 400));
        lyricsList.setSource(new LyricsList.Source() {
            @Override public int position() { return hub.position(); }
        });
        lyricsList.setListener(new LyricsList.Listener() {
            @Override public void onSeek(int ms) { hub.seekTo(ms); }
        });
        lyricsList.setPickListener(new LyricsList.PickListener() {
            @Override public void onPickState(boolean on, int count) { pickStateChanged(on, count); }

            @Override public void onCardFull() {
                Haptics.play(lyricsList, Haptics.Haptic.TAP);
                Notice.show(act, "Card is full");
            }
        });
        lyricsList.setTapGate(new LyricsList.TapGate() {
            @Override public boolean onRowTap(float rawY) { return revealOnLowerTap(rawY); }
        });
        lyricsPanel.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                lyricsList.onUserTouch(e);
                controlsOnDrag(e);
                return false;
            }
        });
        buildPickBar();
        lyricsEmpty.setTypeface(Fonts.of(a, 500));

        // the colour field behind everything: the sleeve, blurred and enlarged
        if (Build.VERSION.SDK_INT >= 31) {
            bg.setRenderEffect(RenderEffect.createBlurEffect(dp(38), dp(38), Shader.TileMode.CLAMP));
        }
        bg.setScaleX(1.35f);
        bg.setScaleY(1.35f);
        backdrop.setBackground(backdropGradient);
        scrim.setBackground(scrimGradient);

        queueAdapter = new QueueAdapter(a, new QueueAdapter.Host() {
            @Override public void onPlay(Song song) {
                int i = hub.queue().indexOf(song);
                if (i >= 0) hub.playIndex(i);
            }

            @Override public void onRemove(Song song) {
                int i = hub.queue().indexOf(song);
                if (i < 0) return;
                dropRow(song);
                hub.removeAt(i);
            }

            @Override public void onMove(Song song, int toPosition) { }

            @Override public void onDragStart(QueueAdapter.VH holder) {
                dragging = true;
                if (touchHelper != null) touchHelper.startDrag(holder);
            }
        });
        queueList.setLayoutManager(new LinearLayoutManager(a));
        queueList.setAdapter(queueAdapter);
        touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            @Override public boolean isLongPressDragEnabled() { return false; }

            @Override public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh, RecyclerView.ViewHolder target) {
                int from = vh.getAdapterPosition(), to = target.getAdapterPosition();
                if (from < 0 || to < 0) return false;
                if (dragStart < 0) dragStart = from;
                dragEnd = to;
                queueAdapter.swap(from, to);
                return true;
            }

            @Override public void onSwiped(RecyclerView.ViewHolder vh, int direction) { }

            @Override public void onSelectedChanged(RecyclerView.ViewHolder vh, int state) {
                super.onSelectedChanged(vh, state);
                if (queueList instanceof IosRecyclerView) ((IosRecyclerView) queueList).setDragLock(state == ItemTouchHelper.ACTION_STATE_DRAG);
                if (vh != null && state == ItemTouchHelper.ACTION_STATE_DRAG) vh.itemView.animate().scaleX(1.03f).scaleY(1.03f).setDuration(120).start();
            }

            @Override public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                vh.itemView.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                int base = hub.index() + 1;
                int from = dragStart, to = dragEnd;
                dragStart = -1;
                dragEnd = -1;
                dragging = false;
                if (from >= 0 && to >= 0 && from != to) hub.move(base + from, base + to);
            }
        });
        touchHelper.attachToRecyclerView(queueList);

        wire();
        pickLoadingLine();
        layer.setUpDrag(new PullDownLayout.UpDrag() {
            @Override public boolean canDrag(float y) {
                return open && !queueOpen && !lyricsOpen && qa < 0.01f && la < 0.01f && creditsPage != null && creditsPage.onPlayer(y);
            }

            @Override public boolean scrolled() { return creditsPage != null && creditsPage.shown(); }

            @Override public void onDrag(float up) { creditsPage.drag(up); }

            @Override public void onRelease(float vy) { creditsPage.release(vy); }
        });
        layer.setCallback(new PullDownLayout.Callback() {
            @Override public boolean canPull(float x, float y) { return pullAllowed(x, y); }

            @Override public void onPull(float dy) { motion.pull(dy); }

            @Override public void onRelease(float dy, float vy) { released(dy, vy); }
        });
        layer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r - l != or - ol || b - t != ob - ot) applyMetrics();
            }
        });
        buildDesign();
        applyMetrics();
        applyTheme();
        updateSegments();
        hub.addListener(this);
        refresh();
    }

    // ------------------------------------------------------------ wiring

    private void wire() {
        mini.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.EXPAND); open(); } });
        watchMiniPull();
        miniToggle.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, hub.isPlaying() ? Haptics.Haptic.PAUSE : Haptics.Haptic.RESUME); hub.toggle(); } });
        play.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, hub.isPlaying() ? Haptics.Haptic.PAUSE : Haptics.Haptic.RESUME); hub.toggle(); armIdle(); } });
        nextBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SKIP_NEXT); if (podcast) hub.skipBy(30000); else hub.next(true); armIdle(); } });
        prevBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SKIP_PREVIOUS); if (podcast) hub.skipBy(-15000); else hub.prev(); armIdle(); } });
        fav.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); showMore(v); } });
        favWrap.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); showMore(v); } });
        lyricsBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, lyricsOpen ? Haptics.Haptic.TAP : Haptics.Haptic.EXPAND); setLyricsOpen(!lyricsOpen); } });
        queueBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, queueOpen ? Haptics.Haptic.TAP : Haptics.Haptic.EXPAND); setQueueOpen(!queueOpen); } });
        statusRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (podcast) { Haptics.play(v, Haptics.Haptic.SELECT); hub.cycleSpeed(); return; }
                if (lyState != LY_NONE) { Haptics.play(v, Haptics.Haptic.TAP); setLyricsOpen(true); }
            }
        });
        autoplayRow.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, autoplay ? Haptics.Haptic.TOGGLE_OFF : Haptics.Haptic.TOGGLE_ON); toggleAutoplay(); } });
        seg1.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (queueOpen) {
                    int rp = hub.repeat();
                    Haptics.play(v, rp == 0 ? Haptics.Haptic.TOGGLE_ON : (rp == 1 ? Haptics.Haptic.SELECT : Haptics.Haptic.TOGGLE_OFF));
                    hub.cycleRepeat();
                } else {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    openOutputPicker();
                }
            }
        });
        seg2.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, hub.isShuffle() ? Haptics.Haptic.TOGGLE_OFF : Haptics.Haptic.TOGGLE_ON); hub.toggleShuffle(); } });
        seg3.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (queueOpen) {
                    Haptics.play(v, autoplay ? Haptics.Haptic.TOGGLE_OFF : Haptics.Haptic.TOGGLE_ON);
                    toggleAutoplay();
                    return;
                }
                Song cur = hub.current();
                if (cur != null) { Haptics.play(v, Haptics.Haptic.TAP); host.onOpenArtist(cur.artist); }
            }
        });
        lyrTr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); shareLyrics(); }
        });
        lyrGl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                DialOriginalDialog.show(act, "Lyrics", "Timed lyrics are provided by LRCLIB.", "Done", null);
            }
        });
        seek.setListener(new GlowSeekBar.Listener() {
            // Haptics: one firm notch for every 2% the playhead crosses, a select when the finger lifts.
            private int scrubNotch = -1;

            private int notchOf(GlowSeekBar bar, int progress) {
                int mx = Math.max(1, bar.getMax());
                return (int) (Math.max(0f, Math.min(1f, progress / (float) mx)) * 50f);
            }

            @Override public void onStart(GlowSeekBar bar) {
                tracking = true;
                scrubNotch = notchOf(bar, bar.getProgress());
            }

            @Override public void onChange(GlowSeekBar bar, int progress, boolean fromUser) {
                if (!fromUser) return;
                showTimes(progress, bar.getMax());
                int notch = notchOf(bar, progress);
                if (scrubNotch >= 0 && notch != scrubNotch) Haptics.play(bar, Haptics.Haptic.BUMP);
                scrubNotch = notch;
            }

            @Override public void onStop(GlowSeekBar bar, int progress) {
                Haptics.play(bar, Haptics.Haptic.SELECT);
                scrubNotch = -1;
                hub.seekTo(progress);
                tracking = false;
            }
        });
        // the pill's playhead keeps moving while the full player is closed
        handler.post(new Runnable() {
            @Override public void run() {
                if (!open && hub.current() != null) miniProgress.setProgress(hub.position(), Math.max(1, hub.duration()));
                handler.postDelayed(this, 500);
            }
        });
    }

    /**
     * The original's MiniPlayerPull: the pill is dragged up into the player, which follows the finger all the way
     * (PlayerDock), and on release a flick or the half-way point decides whether it opens or goes back down.
     * A tap stays a tap.
     */
    private void watchMiniPull() {
        final int slop = android.view.ViewConfiguration.get(act).getScaledTouchSlop();
        mini.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY, anchorY, baseY;
            private boolean pulling;
            private android.view.VelocityTracker tracker;

            /** Screen coordinates, so the pill rising under the finger does not take distance off it. */
            private void track(android.view.MotionEvent e) {
                if (tracker == null) return;
                android.view.MotionEvent raw = android.view.MotionEvent.obtain(e);
                raw.setLocation(e.getRawX(), e.getRawY());
                tracker.addMovement(raw);
                raw.recycle();
            }

            @Override public boolean onTouch(View v, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        pulling = false;
                        if (tracker != null) tracker.recycle();
                        tracker = android.view.VelocityTracker.obtain();
                        track(e);
                        return false;
                    case android.view.MotionEvent.ACTION_MOVE: {
                        track(e);
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!pulling) {
                            // upward, and no flatter than the original's PULL_BIAS
                            if (dy > -slop || Math.abs(dx) > -dy * 1.5f) return false;
                            baseY = v.getTranslationY();
                            if (!revealStart()) return false;
                            pulling = true;
                            anchorY = e.getRawY();
                            v.setPressed(false);
                            v.cancelLongPress();
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                            motion.pull(dock.travel());
                            return true;
                        }
                        float up = anchorY - e.getRawY();
                        motion.pull(dock.travel() - up);
                        // the pill gives a little under the finger, less the further it goes
                        float ease = 72f * d;
                        float lift = up > 0f ? ease * ((float) Math.sqrt(1f + up / ease) - 1f) : 0f;
                        v.setTranslationY(baseY - lift);
                        return true;
                    }
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL: {
                        boolean was = pulling;
                        float vy = 0f;
                        if (was && e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                            track(e);
                            tracker.computeCurrentVelocity(1000);
                            vy = tracker.getYVelocity();
                        }
                        if (tracker != null) { tracker.recycle(); tracker = null; }
                        pulling = false;
                        if (!was) return false;
                        v.setTranslationY(baseY);   // home first: release() measures the pill again
                        released(0f, vy);
                        if (open) {
                            Haptics.play(v, Haptics.Haptic.EXPAND);
                            updateCanvas();
                        }
                        return true;
                    }
                    default:
                        return pulling;
                }
            }
        });
    }

    // ------------------------------------------------------------ geometry

    private float width() {
        int w = layer.getWidth();
        return w > 0 ? w : act.getResources().getDisplayMetrics().widthPixels;
    }

    private float height() {
        int h = layer.getHeight();
        return h > 0 ? h : act.getResources().getDisplayMetrics().heightPixels;
    }

    private float lift() {
        return Math.max(-20f * d, Math.min(40f * d, insetBottom - 20f * d));
    }

    private float thumbTop() { return insetTop + 40f * d; }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }

    private void put(View v, float centerY) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        float h = lp != null && lp.height > 0 ? lp.height : v.getHeight();
        v.setTranslationY(centerY - h / 2f);
    }

    private void applyMetrics() {
        float h = height(), bs = lift();
        // panels: the queue's heading sits under the thumbnail, the verses start under it too
        queuePanel.setPadding(0, Math.round(thumbTop() + 56f * d), 0, Math.round(bs + 352f * d));
        lyrWrap.setPadding(0, Math.round(thumbTop() + 60f * d), 0, lyrWrap.getPaddingBottom());
        applyState();
        canvasFit();
    }

    /** Every moving part, from the one number p: 0 the sleeve and the credits, 1 the thumbnail and a list. */
    private void applyState() {
        float h = height(), w = width(), bs = lift();
        float p = Math.min(1f, qa + la);
        float bottom = h - bs;
        // credits
        float headMain = bottom - 424f * d;
        float headSub = thumbTop() + 27f * d;
        float headY = mix(headMain, headSub, p);
        put(head, headY);
        put(favWrap, headY);
        head.setPivotX(0f);
        head.setPivotY(24f * d);
        head.setScaleX(1f - 0.2f * p);
        head.setScaleY(1f - 0.2f * p);
        head.setTranslationX(66f * d * p);
        // deck
        put(statusRow, bottom - 375f * d);
        put(seek, bottom - 350f * d);
        put(pos, bottom - 335f * d);
        put(rem, bottom - 335f * d);
        put(transport, bottom - 241f * d);
        transport.setPivotX(width() / 2f - 30f * d);
        transport.setPivotY(46f * d);
                put(actions, bottom - 98f * d);
        actions.setPivotX(w / 2f);
        actions.setPivotY(22f * d);
                put(formatText, bottom - 60f * d);
        put(star, headY);
        put(videoChip, headY - 48f * d);
        videoChip.setAlpha(Math.max(0f, 1f - p * 2.5f));
        videoChip.setEnabled(p < 0.2f);
        put(screen, artCenter());
        screen.setAlpha(clipReady ? Math.max(0f, 1f - p * 2.5f) : 0.004f);
        put(starGlass, headY);
        put(grabber, insetTop + 10f * d);
        put(volumeRow, bottom - 142f * d);
        put(fromLine, insetTop + 25f * d);
        fromLine.setAlpha(Math.max(0f, 1f - p * 2f));
        // while the verses are up and the deck has stepped aside it slides down and fades; 0 = in place, 1 = gone
        float hide = (1f - ca) * la;
        float deckA = 1f - hide;
        float slide = hide * 56f * d;
        View[] deck = {statusRow, seek, pos, rem, transport, actions, volumeRow};
        for (int i = 0; i < deck.length; i++) deck[i].setTranslationY(deck[i].getTranslationY() + slide);
        int deckVis = hide > 0.98f ? View.INVISIBLE : View.VISIBLE;
        seek.setVisibility(deckVis);
        pos.setVisibility(deckVis);
        rem.setVisibility(deckVis);
        transport.setVisibility(deckVis);
        actions.setVisibility(deckVis);
        volumeRow.setVisibility(deckVis);
        volumeRow.setAlpha(deckA);
        pos.setAlpha(deckA);
        rem.setAlpha(deckA);
        transport.setAlpha(deckA);
        actions.setAlpha(deckA);
        seek.setAlpha(deckA * seekBase);
        formatText.setAlpha(Math.max(0f, 1f - p * 1.6f) * deckA);
        put(creditsLine, bottom - 34f * d + slide);
        float creditsA = Math.max(0f, 1f - p * 1.6f) * deckA;
        creditsLine.setAlpha(creditsA);
        creditsLine.setVisibility(creditsA > 0.02f ? View.VISIBLE : View.INVISIBLE);
        // the verses take the room the deck leaves
        int padB = Math.round(bs + (360f * (1f - hide) + 40f * hide) * d);
        if (lyrWrap.getPaddingBottom() != padB) lyrWrap.setPadding(0, lyrWrap.getPaddingTop(), 0, padB);
        // the lyrics tools between the verses and the deck
        put(lyrTrWrap, bottom - 388f * d);
        put(lyrGlWrap, bottom - 388f * d);
        lyrTrWrap.setAlpha(la * deckA);
        lyrGlWrap.setAlpha(la * deckA);
        // the sleeve
        artBottom = bottom - 429f * d;
        hero.setGeometry(bottom - 429f * d, 30f * d, thumbTop(), 54f * d);
        hero.setCollapse(p);
        dim.setAlpha(Math.min(1f, 0.22f * p + 0.16f * cv * (1f - p)));
        canvasAlpha();
        scrim.setAlpha(1f - p);
        queuePanel.setAlpha(qa);
        lyrWrap.setAlpha(la);
        lyricsList.setActive((lyricsOpen || la > 0.01f) && lyState == LY_READY);
        queuePanel.setVisibility(qa > 0.001f ? View.VISIBLE : View.GONE);
        lyrWrap.setVisibility(la > 0.001f ? View.VISIBLE : View.GONE);
        boolean toolsOn = la > 0.02f && hide < 0.98f && !picking;
        lyrTrWrap.setVisibility(toolsOn ? View.VISIBLE : View.GONE);
        lyrGlWrap.setVisibility(toolsOn ? View.VISIBLE : View.GONE);
        updateStatusAlpha();
    }

    /**
     * The player and the cards under it are one page: the sleeve and the controls go up with the scroll, while the
     * song's background (its colour, the scrim and the Canvas) stays put behind the glass.
     */
    private void pageScrolled(int y) {
        View over = (View) canvasView.getParent();
        over.setTranslationY(-y);
        hero.setTranslationY(-y);
        canvasView.setTranslationY(y);
        scrim.setTranslationY(y);
        layer.setClipChildren(y <= 0);
    }

    public void setInsets(int top, int bottom) {
        insetTop = top;
        insetBottom = bottom;
        if (creditsPage != null) creditsPage.setInsets(top, bottom);
        applyMetrics();
    }

    // ------------------------------------------------------------ colour

    public void paint(int color) {
        baseColor = color;
        applyTheme();
    }

    public void setAccent(int c) {
        accent = c;
        refresh();
    }

    /** The next songs' covers are fetched ahead, so a skip shows the real picture at once. */
    private void preloadNextArt() {
        List<Song> q = hub.queue();
        int from = hub.index() + 1;
        for (int i = Math.max(0, from); i < q.size() && i < from + 3; i++) {
            ArtLoader.Callback none = new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) { }
            };
            ArtLoader.load(act, q.get(i), ArtLoader.S_ROW, none);
            ArtLoader.load(act, q.get(i), ArtLoader.S_BIG, none);
        }
    }

    /**
     * The player's clear glass has no fill of its own and all but vanishes over a pale or flat sleeve: a thin veil
     * and a hairline keep the buttons' shape readable on any artwork.
     */
    private void plate(int id, float radiusDp) {
        plate(act.findViewById(id), radiusDp);
    }

    private void plate(View v, float radiusDp) {
        if (!(v instanceof LiquidGlassSurface)) return;
        ((LiquidGlassSurface) v).setMenu(false, dark ? 0x4DFFFFFF : 0x1FFFFFFF);
        if (Build.VERSION.SDK_INT >= 23) {
            GradientDrawable edge = new GradientDrawable();
            edge.setCornerRadius(radiusDp * d);
            edge.setColor(0);
            edge.setStroke(Math.max(1, dp(1)), PlayerInk.alpha(ink, 0.14f));
            v.setForeground(edge);
        }
    }

    private void circle(ImageView v) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(dark ? 0x14000000 : 0x26000000);
        g.setStroke(Math.max(1, dp(1)), PlayerInk.alpha(ink, 0.16f));
        v.setBackground(g);
    }

    private void applyTheme() {
        dark = false;   // one look for every sleeve: a deep field with light controls
        // "Controls brightness" of the Song fixes page: light or dark text for this song, over its art and over its Canvas
        int force = CanvasStore.ink(act, hub.current(), canvasShown);
        if (force == CanvasStore.INK_LIGHT) dark = false;
        else if (force == CanvasStore.INK_DARK) dark = true;
        ink = baseColor == 0 && force != CanvasStore.INK_DARK ? 0xFFFFFFFF : PlayerInk.ink(baseColor, dark);
        int soft = PlayerInk.alpha(ink, 0.62f);
        title.setTextColor(ink);
        artist.setTextColor(soft);
        statusRow.setTextColor(soft);
        pos.setTextColor(PlayerInk.alpha(ink, 0.56f));
        rem.setTextColor(PlayerInk.alpha(ink, 0.56f));
        formatText.setTextColor(PlayerInk.alpha(ink, 0.82f));
        if (creditsLine != null) creditsLine.setTextColor(PlayerInk.alpha(ink, 0.62f));
        plate(R.id.player_pill_glass, 24f);
        circle(fav);                    // the "..." and the heart wear the same circle, as in the original
        if (star != null) circle(star);
        queueTitle.setTextColor(ink);
        autoplayTitle.setTextColor(ink);
        autoplaySub.setTextColor(PlayerInk.alpha(ink, 0.7f));
        lyricsEmpty.setTextColor(PlayerInk.alpha(ink, 0.6f));
        skeleton.setInk(ink);
        play.setTint(ink);
        prevBtn.setColorFilter(ink);
        nextBtn.setColorFilter(ink);
        loading.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ink));
        for (ImageView v : new ImageView[]{fav, lyrTr, lyrGl, lyricsBtn, queueBtn, seg1, seg2, seg3}) v.setColorFilter(ink);
        for (ImageView v : new ImageView[]{star, outBtn}) if (v != null) v.setColorFilter(ink);
        autoplayIcon.setColorFilter(ink);
        ViewGroup pill = (ViewGroup) seg1.getParent();
        pill.getChildAt(1).setBackgroundColor(PlayerInk.alpha(ink, 0.25f));
        pill.getChildAt(3).setBackgroundColor(PlayerInk.alpha(ink, 0.25f));
        queueAdapter.setInk(ink);
        seek.setAccentColor(baseColor == 0 ? 0xFFFF9F45 : baseColor, true);
        seek.setInactiveColor(dark ? 0x38000000 : 0x47FFFFFF);
        seek.setInk(ink, dark);
        miniProgress.setColor(baseColor == 0 ? 0xFFFF9F45 : baseColor);
        miniProgress.setCornerDp(24f);
        // the field's darkening grows toward the bottom; a bright sleeve keeps its brightness
        if (dark) backdropGradient.setColors(new int[]{0x00000000, 0x14000000, 0x24000000});
        else backdropGradient.setColors(new int[]{0x80000000, 0x8C000000, 0xA6000000});   // black 50% -> 65%
        float a = dark ? 0f : PlayerInk.scrimAlpha(artLum);
        int s = (Math.round(a * 255f) << 24);
        scrimGradient.setColors(new int[]{0x00000000, s, s});
        applyLyricsColors();
        updateSegments();
        updateAutoplayRow();
    }

    // ------------------------------------------------------------ open / close

    public boolean isOpen() {
        return open;
    }

    /** How far the page under the player is scrolled, to come back to the same place. */
    public int pageScroll() { return creditsPage == null ? 0 : creditsPage.getScrollY(); }

    public void scrollPageTo(final int y) {
        if (creditsPage == null) return;
        creditsPage.post(new Runnable() {
            @Override public void run() { if (open) creditsPage.scrollTo(0, y); }
        });
    }

    public void open() {
        if (open || hub.current() == null) return;
        open = true;
        if (creditsPage != null) creditsPage.setLive(true);
        motion.open();
        handler.removeCallbacks(tick);
        handler.post(tick);
        updateOutput();
        loadLyrics();
        updateProgress();
        updateCanvas();
    }

    /**
     * The original's close (PlayerSheetMotion): the player goes down into the mini player on a critically damped spring
     * (stiffness 195, never bounces, leaves briskly and settles slowly), its cover flying to the pill's own.
     */
    public void close() {
        if (!open) return;
        open = false;
        if (creditsPage != null) { creditsPage.setLive(false); creditsPage.reset(); }
        setQueueOpen(false);
        setLyricsOpen(false);
        handler.removeCallbacks(tick);
        updateCanvas();
        motion.close();
    }

    private static final int SHEET_MS = 600;
    /** How much of its travel the player follows a back swipe down (the original's BACK_PEEK_FRACTION). */
    private static final float BACK_PEEK = 0.3f;
    /** How far up a back swipe on a page the player opened takes the player (the original's REVEAL_FRACTION). */
    private static final float REVEAL_FRACTION = 0.8f;

    /** True while the queue, the lyrics or the lyrics picker are up: they put themselves away before the player goes. */
    public boolean subOpen() {
        return open && (picking || queueOpen || lyricsOpen || (creditsPage != null && creditsPage.shown()));
    }

    /** A back swipe in progress, 0..1: the player follows it part of the way down, as a drag on it would. */
    public void backProgress(float p) {
        if (!open) return;
        motion.backProgress(p);
    }

    /** The back swipe was abandoned: back up to fully open on the same spring. */
    public void backCancel() {
        if (!open) return;
        motion.backCancelled();
    }

    /** A back swipe on a page the player opened starts: the player is raised from the mini player under the finger. */
    public boolean revealStart() {
        if (open || hub.current() == null) return false;
        open = true;
        if (creditsPage != null) creditsPage.setLive(true);
        motion.revealStart();
        handler.removeCallbacks(tick);
        handler.post(tick);
        updateOutput();
        loadLyrics();
        updateProgress();
        return true;
    }

    /** The swipe on the page, 0..1: the player is pulled up most of the way (the original's REVEAL_FRACTION). */
    public void revealProgress(float p) {
        if (!open) return;
        motion.revealProgress(p);
    }

    /** The swipe was let go: the player carries on up to fully open. */
    public void revealCommit() {
        if (!open) return;
        motion.revealCommit();
    }

    /** The swipe was abandoned: the player goes back down into the mini player. */
    public void revealCancel() { close(); }

    /** Back from a page the player opened (a button press, no swipe): the player comes back up, as the original's does. */
    public void reopen() {
        if (revealStart()) revealCommit();
    }

    public boolean onBack() {
        if (!open) return false;
        if (creditsPage != null && creditsPage.shown()) { creditsPage.glide(false); return true; }
        if (picking) { lyricsList.cancelPick(); return true; }
        if (queueOpen) setQueueOpen(false);
        else if (lyricsOpen) setLyricsOpen(false);
        else close();
        return true;
    }

    public void release() {
        hub.removeListener(this);
        handler.removeCallbacks(tick);
        canvasRunning = false;
        CanvasEngine.stop();
    }

    // ------------------------------------------------------------ the Canvas (a music video behind the player)

    private static final float CANVAS_HIDDEN = 0.004f;   // a TextureView only gets its surface while it is drawn
    private boolean canvasRunning;
    private float cv;                                      // 0..1: how much of the Canvas has faded in
    private ValueAnimator cvAnim;
    private int canvasVw = 16, canvasVh = 9;

    private final CanvasEngine.Listener canvasListener = new CanvasEngine.Listener() {
        @Override public void onSize(int w, int h) {
            canvasVw = w;
            canvasVh = h;
            canvasFit();
        }

        @Override public void onState(boolean has) { canvasFade(has ? 1f : 0f); }
    };

    /** Starts or stops the Canvas to match the playing song and whether the player is up. Safe to call often. */
    private void updateCanvas() {
        Song s = hub.current();
        // one video decoder at a time: the Canvas gives way to the song's video, and stops before it starts
        boolean clip = clipOn && s != null && s.id == clipSong;
        boolean want = open && !clip && s != null && CanvasStore.activeId(act, s) != null;
        if (!want && canvasRunning) {
            canvasRunning = false;
            CanvasEngine.stop();
            canvasFade(0f);
        }
        updateClip();
        if (want == canvasRunning) return;
        canvasRunning = want;
        if (want) {
            CanvasEngine.start(act, hub, canvasView, canvasListener, 1080);
            canvasFit();
        } else {
            CanvasEngine.stop();
            canvasFade(0f);
        }
    }

    /** The song's Canvas was picked, switched or undone (from the Song fixes menu). */
    public void canvasChanged() {
        CanvasPrep.refresh(hub.current());
        updateCanvas();
        applyTheme();
    }

    /** True while a Canvas is faded in behind the player (the lyrics' ink has its own choice there). */
    private boolean canvasShown;

    /** "Canvas is out of sync": measures the video against the song again; [done] hears the answer (null: it could not). */
    public void canvasResync(Runnable measuring, CanvasPrep.Callback done) { CanvasEngine.resync(measuring, done); }

    private void canvasFade(float to) {
        boolean shown = to > 0.5f;
        if (shown != canvasShown) {
            canvasShown = shown;
            if (CanvasStore.ink(act, hub.current(), true) != CanvasStore.ink(act, hub.current(), false)) applyTheme();
        }
        if (cvAnim != null) cvAnim.cancel();
        cvAnim = ValueAnimator.ofFloat(cv, to);
        cvAnim.setDuration(to > cv ? 500 : 300);
        cvAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator an) {
                cv = (Float) an.getAnimatedValue();
                float p = Math.min(1f, qa + la);
                dim.setAlpha(Math.min(1f, 0.22f * p + 0.16f * cv * (1f - p)));
                canvasAlpha();
            }
        });
        cvAnim.start();
    }

    private void canvasAlpha() {
        float p = Math.min(1f, qa + la);
        canvasView.setAlpha(Math.max(CANVAS_HIDDEN, cv * (1f - p)));
    }

    /** Centre-crops the picture over the whole player. */
    private void canvasFit() {
        float vw = canvasView.getWidth(), vh = canvasView.getHeight();
        if (vw <= 0 || vh <= 0 || canvasVw <= 0 || canvasVh <= 0) return;
        float videoR = canvasVw / (float) canvasVh, viewR = vw / vh;
        float sx = 1f, sy = 1f;
        if (videoR > viewR) sx = videoR / viewR; else sy = viewR / videoR;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(sx, sy, vw / 2f, vh / 2f);
        canvasView.setTransform(m);
    }

    private boolean pullAllowed(float x, float y) {
        if (!open || (creditsPage != null && creditsPage.shown())) return false;
        float p = Math.min(1f, qa + la);
        float seekTop = height() - lift() - 350f * d - 22f * d;
        if (y > seekTop && !(la > 0.5f && ca < 0.5f)) return false;
        int[] lp = new int[2];
        layer.getLocationInWindow(lp);
        if (qa > 0.5f) {
            int[] l = new int[2];
            queueList.getLocationInWindow(l);
            if (y + lp[1] >= l[1] && queueList.canScrollVertically(-1)) return false;
        }
        if (la > 0.5f && lyricsPanel.getScrollY() > 0) {
            int[] l = new int[2];
            lyricsPanel.getLocationInWindow(l);
            if (y + lp[1] >= l[1]) return false;
        }
        return true;
    }

    private void released(float dy, float vy) {
        if (motion.release(vy)) {
            open = false;
            if (creditsPage != null) creditsPage.setLive(false);
            setQueueOpen(false);
            setLyricsOpen(false);
            handler.removeCallbacks(tick);
            updateCanvas();
        }
    }

    // ------------------------------------------------------------ the two sub-views

    private ValueAnimator travel(float from, float to, final boolean isQueue) {
        ValueAnimator va = ValueAnimator.ofFloat(from, to);
        va.setDuration(420);
        va.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                float v = (Float) a.getAnimatedValue();
                if (isQueue) qa = v; else la = v;
                applyState();
            }
        });
        va.start();
        return va;
    }

    private void setQueueOpen(boolean on) {
        if (queueOpen == on) return;
        if (on) setLyricsOpen(false);
        queueOpen = on;
        if (qAnim != null) qAnim.cancel();
        if (on) {
            queueAdapterFill(true);
            ensureAutoplay();
        }
        qAnim = travel(qa, on ? 1f : 0f, true);
        updateSegments();
        updateStatus();
    }

    private void setLyricsOpen(boolean on) {
        if (lyricsOpen == on) return;
        if (on) setQueueOpen(false);
        lyricsOpen = on;
        if (lAnim != null) lAnim.cancel();
        handler.removeCallbacks(ctlIdle);
        if (cAnim != null) cAnim.cancel();
        if (on) {
            // arrives with the deck in place; it steps aside once you have been reading for a few seconds
            ctlOpen = true;
            ca = 1f;
            armIdle();
        } else {
            // the deck comes back with the verses leaving, on the same fade
            ctlOpen = true;
            lyricsList.cancelPick();
        }
        if (on) loadLyrics();
        lAnim = travel(la, on ? 1f : 0f, false);
        updateLyricsView();
        updateStatus();
    }

    // ------------------------------------------------------------ queue + autoplay

    /** The row goes at once with its animation; the hub's own change that follows finds the list already right. */
    private void dropRow(Song song) {
        for (int k = 0; k < queueAdapter.size(); k++) {
            if (queueAdapter.at(k) == song) { queueAdapter.removeLocal(k); break; }
        }
    }

    private List<Song> upcoming() {
        List<Song> out = new ArrayList<Song>();
        List<Song> q = hub.queue();
        for (int i = hub.index() + 1; i >= 0 && i < q.size(); i++) out.add(q.get(i));
        return out;
    }

    private void queueAdapterFill(boolean scrollTop) {
        if (dragging) return;
        List<Song> up = upcoming();
        if (!queueAdapter.sameAs(up)) {
            queueAdapter.setSongs(up);
            if (scrollTop) queueList.scrollToPosition(0);
        }
        updateAutoplayRow();
    }

    private void updateAutoplayRow() {
        autoplayIcon.setAlpha(autoplay ? 1f : 0.45f);
        autoplayTitle.setAlpha(autoplay ? 1f : 0.6f);
        if (!autoplay) autoplaySub.setText("Turned off");
        else if (queueAdapter.size() == 0) autoplaySub.setText("Similar music will keep playing");
        else autoplaySub.setText("Similar music, selected to play next");
    }

    /** The Settings page's switch: turns autoplay on or off the way the player's own row does. */
    public void setAutoplay(boolean on) { if (autoplay != on) toggleAutoplay(); }

    private void toggleAutoplay() {
        autoplay = !autoplay;
        prefs.edit().putBoolean("autoplay", autoplay).apply();
        autoplayFor = Long.MIN_VALUE;
        updateAutoplayRow();
        updateSegments();
        if (autoplay) ensureAutoplay();
    }

    /** With AutoPlay on and nothing left to play, similar songs from YouTube Music are lined up. */
    private void ensureAutoplay() {
        final Song cur = hub.current();
        if (!autoplay || cur == null || !cur.remote || autoplayBusy || autoplayFor == cur.id) return;
        if (upcoming().size() >= 1) return;
        autoplayFor = cur.id;
        autoplayBusy = true;
        if (SpotifyRecs.on(act) && cur.title != null && cur.artist != null) {
            // Spotify's taste first: what its station plays after this song, found on YouTube Music.
            SpotifyRecs.songsAsync(act, cur.title, cur.artist, 12, new SpotifyRecs.Cb() {
                @Override public void onSongs(List<Song> list) {
                    Song now = hub.current();
                    if (now == null || now.id != cur.id || !autoplay) { autoplayBusy = false; return; }
                    if (list.isEmpty()) { autoplaySearch(cur); return; }
                    autoplayBusy = false;
                    addAutoplay(list);
                }
            });
            return;
        }
        autoplaySearch(cur);
    }

    /** YouTube Music's own idea of similar songs: a search for the artist and title. */
    private void autoplaySearch(final Song cur) {
        String q = ((cur.artist == null ? "" : cur.artist) + " " + (cur.title == null ? "" : cur.title)).trim();
        YtMusic.searchAsync(q, new YtMusic.SearchCb() {
            @Override public void onResult(List<Song> list) {
                autoplayBusy = false;
                Song now = hub.current();
                if (now == null || now.id != cur.id || !autoplay) return;
                addAutoplay(list);
            }

            @Override public void onError(Exception e) { autoplayBusy = false; }
        });
    }

    private void addAutoplay(List<Song> list) {
        list = HideStore.songs(list);
        int added = 0;
        for (int i = 0; i < list.size() && added < 12; i++) {
            Song o = list.get(i);
            if (o == null) continue;
            boolean dup = false;
            List<Song> qs = hub.queue();
            for (int k = 0; k < qs.size() && !dup; k++) {
                Song e = qs.get(k);
                dup = (o.videoId != null && o.videoId.equals(e.videoId)) || o.id == e.id;
            }
            if (dup) continue;
            hub.addLast(o);
            added++;
        }
    }

    // ------------------------------------------------------------ the capsule of three

    private void updateSegments() {
        if (outBtn != null) outBtn.setImageResource(outputExternal ? R.drawable.ic_earbuds : R.drawable.ic_phone);
        boolean qm = queueOpen;
        boolean external = false;
        if (qm) {
            seg1.setImageResource(hub.repeat() == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
            seg3.setImageResource(R.drawable.ic_infinity);
        } else {
            external = outputExternal;
            seg1.setImageResource(external ? R.drawable.ic_earbuds : R.drawable.ic_phone);
            seg3.setImageResource(R.drawable.ic_person);
        }
        seg1.setColorFilter(ink);
        seg2.setColorFilter(ink);
        seg3.setColorFilter(ink);
        float r = 22f * d;
        seg1.setBackground(qm && hub.repeat() != 0 ? lit(new float[]{r, r, 0, 0, 0, 0, r, r}) : null);
        seg2.setBackground(hub.isShuffle() ? lit(new float[]{0, 0, 0, 0, 0, 0, 0, 0}) : null);
        seg3.setBackground(qm && autoplay ? lit(new float[]{0, 0, r, r, r, r, 0, 0}) : null);
        lyricsBtn.setAlpha(lyricsOpen ? 1f : 0.92f);
        queueBtn.setAlpha(queueOpen ? 1f : 0.92f);
    }

    private GradientDrawable lit(float[] radii) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(PlayerInk.alpha(ink, 0.2f));
        g.setCornerRadii(radii);
        return g;
    }

    // ------------------------------------------------------------ where the sound goes

    private boolean outputExternal;
    private String outputName = "This phone";

    private void updateOutput() {
        boolean ext = false;
        String name = "This phone";
        try {
            String own = android.provider.Settings.Global.getString(act.getContentResolver(), "device_name");
            if (own != null && own.trim().length() > 0) name = own.trim();
        } catch (Throwable ignored) { }
        try {
            AudioManager am = (AudioManager) act.getSystemService(Context.AUDIO_SERVICE);
            AudioDeviceInfo[] devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            for (int i = 0; i < devs.length; i++) {
                int t = devs[i].getType();
                if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                        || t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_USB_HEADSET
                        || t == AudioDeviceInfo.TYPE_HEARING_AID || (Build.VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                    ext = true;
                    CharSequence pn = devs[i].getProductName();
                    name = pn == null || pn.length() == 0 ? "Headphones" : pn.toString();
                    break;
                }
            }
        } catch (Throwable ignored) { }
        boolean changed = ext != outputExternal || !name.equals(outputName);
        outputExternal = ext;
        outputName = name;
        if (changed) {
            updateSegments();
            updateCaption();
        }
    }

    private String explicitAsked;
    private android.graphics.drawable.Drawable eMark;

    /** The boxed E before an explicit song's name. A song not marked yet is looked up once, by name. */
    private void explicitBadge(final Song s) {
        boolean on = s.explicit || InnerTube.isExplicit(s.videoId);
        title.setCompoundDrawablePadding(dp(8));
        title.setCompoundDrawables(on ? eMark() : null, null, null, null);
        if (on || s.videoId == null || s.videoId.equals(explicitAsked)) return;
        explicitAsked = s.videoId;
        InnerTube.explicitAsync(s.title + " " + s.artist, new Runnable() {
            @Override public void run() {
                Song now = hub.current();
                if (now != null && s.videoId.equals(now.videoId)) explicitBadge(now);
            }
        });
    }

    private android.graphics.drawable.Drawable eMark() {
        if (eMark != null) return eMark;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final android.graphics.RectF box = new android.graphics.RectF();
        eMark = new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas c) {
                float w = getBounds().width(), line = 1.5f * d;
                p.setColor(PlayerInk.alpha(title.getCurrentTextColor(), 0.75f));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(line);
                box.set(line / 2f, line / 2f, w - line / 2f, w - line / 2f);
                c.drawRoundRect(box, 3f * d, 3f * d, p);
                p.setStyle(Paint.Style.FILL);
                p.setTypeface(Fonts.of(title.getContext(), 700));
                p.setTextSize(w * 0.68f);
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("E", w / 2f, w / 2f - (p.ascent() + p.descent()) / 2f, p);
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(android.graphics.ColorFilter f) { }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
        eMark.setBounds(0, 0, dp(18), dp(18));
        return eMark;
    }

    private void updateCaption() {
        Song s = hub.current();
        if (s == null) return;
        Song playing = hub.current();
        String format = playing == null ? null : YtMusic.formatOf(playing.webUrl);
        if (format == null && playing != null) format = savedFormat(playing);
        formatText.setText(outputExternal || format == null ? outputName : format);
    }

    /** The same line for a downloaded song, worked out from its file, since no stream was resolved for it. */
    private static String savedFormat(Song s) {
        DownloadStore.Entry e = s.videoId == null ? null : DownloadStore.get(s.videoId);
        if (e == null || e.state != DownloadStore.DONE) return null;
        long kbps = e.durationMs > 0 ? e.bytes * 8L / e.durationMs : 0L;
        return ("webm".equals(e.ext) ? "Opus \u00B7 48.0 kHz" : "AAC \u00B7 44.1 kHz")
                + (kbps > 0 ? " \u00B7 " + kbps + " kbps" : "") + " \u00B7 Stereo";
    }

    private void openOutputPicker() {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                act.startActivity(new Intent(android.provider.Settings.Panel.ACTION_VOLUME));
                return;
            }
        } catch (Throwable ignored) { }
        try { act.startActivity(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------ player state

    @Override
    public void onPlayerChanged() {
        refresh();
    }

    private void refresh() {
        final Song s = hub.current();
        boolean visible = s != null;
        if ((mini.getVisibility() == View.VISIBLE) != visible) {
            mini.setVisibility(visible ? View.VISIBLE : View.GONE);
            host.onMiniChanged();
        }
        if (s == null) {
            shownSong = -1;
            if (open) close();
            host.onSongColor(0, 0, 0);
            return;
        }
        boolean playing = hub.isPlaying();
        title.setText(ColorUtil.clean(s.title));
        explicitBadge(s);
        artist.setText(s.artist);
        if (creditsLine != null) creditsLine.setText("Let's explore the creations from: " + s.artist + "  \u203A");
        if (creditsPage != null) creditsPage.setSong(s);
        miniTitle.setText(s.title);
        miniArtist.setText(s.artist);
        updateCaption();
        applyPodcastMode(s);
        updateDesign(s);
        play.setPlaying(playing);
        hero.setPlaying(playing);
        miniToggle.setPlaying(playing);
        boolean busy = hub.isLoading();
        loading.setVisibility(busy ? View.VISIBLE : View.GONE);
        play.setAlpha(busy ? 0f : 1f);
        miniToggle.setAlpha(busy ? 0.45f : 1f);
        seekBase = busy ? 0.5f : 1f;
        seek.setAlpha(seekBase * (1f - (1f - ca) * la));
        seek.setEnabled(!busy);
        seek.setPlaying(playing && !busy);
        updateSegments();
        if (!dragging) queueAdapterFill(false);
        ensureAutoplay();
        if (!podcast && (open || lyricsOpen)) loadLyrics();
        if (podcast) updateStatus();
        updateProgress();
        updateCanvas();
        if (s.id != shownSong) {
            shownSong = s.id;
            preloadNextArt();
            miniArt.setImageDrawable(null);
            ArtLoader.load(act, s, ArtLoader.S_ROW, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (b != null && shownSong == s.id) miniArt.setImageBitmap(b);
                }
            });
            ArtLoader.load(act, s, ArtLoader.S_BIG, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (shownSong != s.id) return;
                    if (b != null) {
                        hero.setBitmap(b, true);
                        try {
                            Bitmap tiny = Bitmap.createScaledBitmap(b, 48, 48, true);
                            fadeBackdrop(tiny);
                        } catch (Throwable ignored) { }
                        artLum = PlayerInk.bandLuminance(b);
                    } else {
                        hero.setBitmap(null, false);
                        bg.setImageDrawable(null);
                        artLum = 0f;
                    }
                    if (b == null) {
                        host.onSongColor(0, 0, 0);
                    } else {
                        SongColors.Result sc = SongColors.of(b);
                        host.onSongColor(ColorUtil.dominant(b), sc.accent, sc.second);
                    }
                }
            });
        }
    }

    private boolean podcast;

    // ------------------------------------------------------------ the new design

    private TextView fromLine;
    private TextView creditsLine;                // under the output line: scrolls on to the credits
    private CreditsPage creditsPage;             // the rest of the player's page
    private ImageView star, outBtn, shufflePill, repeatPill, autoPill, fadePill;
    private View grabber;
    private TextView videoChip;
    private FrameLayout screen;                  // the rounded video card, where the sleeve is
    private android.view.TextureView clipView;
    private TextView qualityBadge;
    private boolean clipOn, clipReady;
    private float artBottom;
    private long clipSong = -1;                  // the song whose clip has been looked up
    private String clipUrl;
    private boolean clipMissing;
    private final VideoEngine.Listener clipListener = new VideoEngine.Listener() {
        @Override public void onSize(int w, int h) {
            int lines = Math.min(w, h);
            qualityBadge.setText(lines >= 1080 ? "FullHD" : lines >= 720 ? "HD" : lines + "p");
            fitScreen();
        }
        @Override public void onState(boolean has) {
            clipReady = has;
            showClip();
            if (!has && VideoEngine.failed()) Notice.show(act, "Couldn't load the video");
        }
    };
    private LiquidGlassSurface starGlass;

    LiquidGlassSurface starGlass() { return starGlass; }

    /** The menu's edge takes the song's own tint. */
    int menuRim() { return PlayerInk.alpha(ink, 0.35f); }
    private LinearLayout volumeRow;

    private void buildDesign() {
        android.view.ViewGroup over = (android.view.ViewGroup) actions.getParent();
        fromLine = new TextView(act);
        fromLine.setTextSize(13);
        fromLine.setTextColor(0xE6FFFFFF);
        fromLine.setGravity(Gravity.CENTER);
        fromLine.setSingleLine(true);
        fromLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fromLine.setPadding(dp(48), 0, dp(48), 0);
        over.addView(fromLine, new FrameLayout.LayoutParams(-1, dp(24)));
        fromLine.setVisibility(View.GONE); // the original shows the sleeve clean here

        creditsLine = new TextView(act);
        creditsLine.setTextSize(12);
        creditsLine.setTypeface(Fonts.of(act, 500));
        creditsLine.setGravity(Gravity.CENTER);
        creditsLine.setSingleLine(true);
        creditsLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        creditsLine.setPadding(dp(28), 0, dp(28), 0);
        over.addView(creditsLine, new FrameLayout.LayoutParams(-1, dp(24)));
        creditsLine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                creditsPage.glide(true);
            }
        });
        springy(creditsLine);

        creditsPage = new CreditsPage(act, new CreditsPage.Host() {
            @Override public void openArtist(String name) { host.onOpenArtist(name); }

            @Override public void openReviews(Song s) { ReviewsScreen.open(act, s); }

            @Override public void explore(String heading, java.util.List<Song> songs) { host.onExplore(heading, songs); }
        });
        creditsPage.setElevation(dp(40));
        final View under = act.findViewById(R.id.player_under);
        creditsPage.attach(under, new CreditsPage.Follow() {
            @Override public void onOffset(int y) { pageScrolled(y); }
        });
        layer.addView(creditsPage, new FrameLayout.LayoutParams(-1, -1));

        View favGlass = act.findViewById(R.id.player_fav_glass);
        if (favGlass != null) favGlass.setVisibility(View.GONE);
        starGlass = new LiquidGlassSurface(act);
        starGlass.setVisibility(View.GONE);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.END);
        gp.setMarginEnd(dp(72));
        over.addView(starGlass, gp);
        grabber = new View(act);
        android.graphics.drawable.GradientDrawable bar = new android.graphics.drawable.GradientDrawable();
        bar.setCornerRadius(dp(3));
        bar.setColor(0xB3FFFFFF);
        grabber.setBackground(bar);
        over.addView(grabber, new FrameLayout.LayoutParams(dp(38), dp(5), Gravity.CENTER_HORIZONTAL));
        star = icon(R.drawable.ic_heart_outline, 7);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.END);
        sp.setMarginEnd(dp(72));
        over.addView(star, sp);
        android.view.ViewGroup.MarginLayoutParams hp = (android.view.ViewGroup.MarginLayoutParams) head.getLayoutParams();
        hp.rightMargin = Math.max(hp.rightMargin, dp(118));
        head.setLayoutParams(hp);
        star.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Song c = hub.current();
                if (c == null) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                YtStore.keep(Item.of(c));
                Prefs.toggleFav(act, c.id);
                updateDesign(c);
                v.setScaleX(0.6f); v.setScaleY(0.6f);
                v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            }
        });

        volumeRow = new LinearLayout(act);
        volumeRow.setGravity(Gravity.CENTER_VERTICAL);
        volumeRow.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        volumeRow.setPadding(dp(30), 0, dp(30), 0);
        volumeRow.addView(new VolumeBar(act), new LinearLayout.LayoutParams(0, dp(32), 1f));
        over.addView(volumeRow, new FrameLayout.LayoutParams(-1, dp(32)));

        // bottom row: lyrics, output, queue
        outBtn = icon(R.drawable.ic_phone, 10);
        ((View) seg1.getParent()).setVisibility(View.VISIBLE);
        ((android.view.ViewGroup) actions).addView(outBtn, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
        outBtn.setVisibility(View.GONE); // the three-part pill replaces it, as in the original
        outBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); openOutputPicker(); }
        });

        // the queue's three switches
        LinearLayout pills = new LinearLayout(act);
        shufflePill = pill(pills, R.drawable.ic_shuffle);
        repeatPill = pill(pills, R.drawable.ic_repeat);
        autoPill = pill(pills, R.drawable.ic_infinity);
        fadePill = pill(pills, R.drawable.ic_repeat);
        fadePill.setImageDrawable(new FadeGlyph());
        shufflePill.setOnClickListener(seg2Click(0));
        repeatPill.setOnClickListener(seg2Click(1));
        autoPill.setOnClickListener(seg2Click(2));
        fadePill.setOnClickListener(seg2Click(3));
        ((android.view.ViewGroup) queuePanel).addView(pills, 0, new LinearLayout.LayoutParams(-1, dp(52)));
        autoplayRow.setVisibility(View.GONE);
        queueTitle.setText("Continue Playing");

        LinearLayout tools = new LinearLayout(act);
        tools.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        tools.setPadding(dp(28), 0, dp(28), 0);
        TextView select = chip("Select");
        TextView add = chip("+ Playlist");
        tools.addView(select);
        tools.addView(add);
        ((android.view.ViewGroup) queuePanel).addView(tools, 1, new LinearLayout.LayoutParams(-1, dp(34)));
        select.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { selectFromQueue(); }
        });
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (hub.current() != null) host.onAddToPlaylist(hub.current()); }
        });


        screen = new FrameLayout(act);
        screen.setVisibility(View.GONE);
        screen.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(14));
            }
        });
        screen.setClipToOutline(true);
        clipView = new android.view.TextureView(act);
        screen.addView(clipView, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout tags = new LinearLayout(act);
        tags.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        TextView full = clipTag("\u26F6");
        full.setContentDescription("Fullscreen");
        full.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.EXPAND); host.onFullVideo(); }
        });
        tags.addView(full, new LinearLayout.LayoutParams(dp(32), dp(28)));
        qualityBadge = clipTag("HD");
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(-2, dp(28));
        qp.leftMargin = dp(6);
        tags.addView(qualityBadge, qp);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        tl.setMargins(dp(10), dp(10), 0, 0);
        screen.addView(tags, tl);
        over.addView(screen, new FrameLayout.LayoutParams(-1, dp(200)));

        videoChip = chip("\u25B6  Video");
        android.graphics.drawable.GradientDrawable vb = new android.graphics.drawable.GradientDrawable();
        vb.setCornerRadius(dp(18));
        vb.setColor(0x26FFFFFF);
        videoChip.setBackground(vb);
        over.addView(videoChip, new FrameLayout.LayoutParams(-2, dp(36), Gravity.CENTER_HORIZONTAL));
        videoChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SELECT); toggleClip(); }
        });
        springy(videoChip);

        for (TextView t : new TextView[]{title, artist}) {
            t.setTextDirection(View.TEXT_DIRECTION_LTR);
            t.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        }
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        title.setHorizontalFadingEdgeEnabled(true);
        title.setFadingEdgeLength(dp(20));
        for (View v : new View[]{play, prevBtn, nextBtn, lyricsBtn, queueBtn, seg1, seg2, seg3, shufflePill, repeatPill, autoPill}) springy(v);
    }

    private TextView chip(String text) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), 0, dp(16), 0);
        return t;
    }

    /** Tick several rows of the queue and take them out together. */
    private void selectFromQueue() {
        final java.util.List<Song> list = new java.util.ArrayList<Song>(hub.queue());
        if (list.isEmpty()) return;
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) names[i] = list.get(i).title;
        final boolean[] ticked = new boolean[names.length];
        new android.app.AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Select")
                .setMultiChoiceItems(names, ticked, new android.content.DialogInterface.OnMultiChoiceClickListener() {
                    @Override public void onClick(android.content.DialogInterface di, int i, boolean on) { ticked[i] = on; }
                })
                .setPositiveButton("Remove", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface di, int w) {
                        // found again by identity: the queue may have moved while the list was open
                        for (int i = list.size() - 1; i >= 0; i--) {
                            if (!ticked[i]) continue;
                            int at = hub.queue().lastIndexOf(list.get(i));
                            if (at >= 0 && at != hub.index()) hub.removeAt(at);
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private ImageView icon(int res, int pad) {
        ImageView v = new ImageView(act);
        v.setImageResource(res);
        v.setColorFilter(0xFFFFFFFF);
        v.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        return v;
    }

    private ImageView pill(LinearLayout row, int res) {
        ImageView v = icon(res, 9);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(22));
        g.setColor(0x26FFFFFF);
        v.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(40), 1f);
        p.setMargins(row.getChildCount() == 0 ? dp(28) : dp(6), 0, row.getChildCount() == 3 ? dp(28) : dp(6), 0);
        row.addView(v, p);
        return v;
    }

    private View.OnClickListener seg2Click(final int which) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.SELECT);
                if (which == 0) hub.toggleShuffle();
                else if (which == 1) hub.cycleRepeat();
                else if (which == 2) toggleAutoplay();
                else hub.toggleFade();
                if (hub.current() != null) updateDesign(hub.current());
            }
        };
    }

    private void lit(ImageView v, boolean on) {
        ((android.graphics.drawable.GradientDrawable) v.getBackground()).setColor(on ? 0xD9FFFFFF : 0x26FFFFFF);
        v.setColorFilter(on ? 0xFF222222 : 0xFFFFFFFF);
    }

    /** Sinks under the finger and springs back; the click itself is left to the view. */
    private void springy(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View x, android.view.MotionEvent e) {
                int a = e.getActionMasked();
                if (a == android.view.MotionEvent.ACTION_DOWN) x.animate().scaleX(0.9f).scaleY(0.9f).setDuration(90).start();
                else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL)
                    x.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(new android.view.animation.OvershootInterpolator(2.5f)).start();
                return false;
            }
        });
    }

    private void updateDesign(Song s) {
        String from = s.album != null && s.album.length() > 0 && !"YouTube Music".equals(s.album) ? s.album : s.artist;
        fromLine.setText(from == null || from.length() == 0 ? "" : "Playing from " + from);
        videoChip.setVisibility(View.GONE);
        updateClip();
        star.setImageResource(Prefs.isFav(act, s.id) ? R.drawable.ic_heart : R.drawable.ic_heart_outline);
        outBtn.setImageResource(outputExternal ? R.drawable.ic_earbuds : R.drawable.ic_phone);
        lit(shufflePill, hub.isShuffle());
        lit(repeatPill, hub.repeat() != 0);
        repeatPill.setImageResource(hub.repeat() == 2 ? R.drawable.ic_repeat_one : R.drawable.ic_repeat);
        lit(autoPill, autoplay);
        lit(fadePill, hub.fade());
    }
    private Drawable songPrev, songNext;

    /** Episodes get -15s / +30s where the track buttons are, a speed line, and no lyrics. */
    private void applyPodcastMode(Song s) {
        boolean on = false;   // the original keeps one set of controls for everything
        if (on == podcast) return;
        podcast = on;
        if (on) {
            songPrev = prevBtn.getDrawable();
            songNext = nextBtn.getDrawable();
            if (lyricsOpen) setLyricsOpen(false);
        }
        prevBtn.setImageDrawable(on ? new SkipGlyph(15, false) : songPrev);
        nextBtn.setImageDrawable(on ? new SkipGlyph(30, true) : songNext);
        lyricsBtn.setEnabled(!on);
        lyricsBtn.setAlpha(on ? 0.35f : 1f);
        if (!on) { lyState = LY_IDLE; updateStatus(); }
    }

    private TextView clipTag(String label) {
        TextView t = new TextView(act);
        t.setText(label);
        t.setTextSize(12);
        t.setTextColor(0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), 0, dp(8), 0);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(8));
        g.setColor(0x80000000);
        t.setBackground(g);
        return t;
    }

    /** The middle of the sleeve's card (see HeroArtView), where the video card sits too. */
    private float artCenter() {
        float bottom = artBottom > 0 ? artBottom : height() - 429f * d;
        return (thumbTop() + 28f * d + bottom - 24f * d) / 2f;
    }

    public boolean clipOn() { return clipOn; }

    public void toggleClip() {
        final Song s = hub.current();
        if (s == null) return;
        if (s.id != clipSong) resetClip(s);
        clipOn = !clipOn;
        if (clipOn && clipUrl == null) {
            // the only place a video is ever looked for: the listener asked for it
            if (clipMissing) Notice.show(act, "No matching video for this song");
            else findClip(s);
        }
        updateCanvas();
    }

    /** "Watch video" was tapped: find this song's music video for the full-screen player. */
    public void fetchClip() {
        final Song s = hub.current();
        if (s == null) return;
        if (s.id != clipSong) resetClip(s);
        if (clipUrl == null && !clipMissing) findClip(s);
    }

    /** A new song starts as audio; nothing of its video is fetched until it is asked for. */
    private void resetClip(Song s) {
        if (VideoEngine.isOn(clipView)) VideoEngine.stop();
        clipSong = s.id;
        clipOn = false;
        clipUrl = null;
        clipMissing = false;
        clipReady = false;
        showClip();
    }

    /** Runs or stops the picture of a video that was asked for. The sound is never touched. */
    private void updateClip() {
        if (screen == null) return;
        final Song s = hub.current();
        if (s == null || !open) {
            if (VideoEngine.isOn(clipView)) VideoEngine.stop();
            clipReady = false;
            showClip();
            return;
        }
        if (s.id != clipSong) {
            resetClip(s);
            return;
        }
        if (!clipOn) {
            if (VideoEngine.isOn(clipView)) VideoEngine.stop();
            clipReady = false;
            showClip();
            return;
        }
        if (clipUrl != null && !VideoEngine.isOn(clipView) && !host.fullVideoOpen()) {
            screen.setVisibility(View.VISIBLE);
            fitScreen();
            screen.setAlpha(0.004f);      // a TextureView only gets its surface while it is drawn
            VideoEngine.start(act, hub, clipView, clipListener, 360);
        }
        screen.setKeepScreenOn(hub.isPlaying());
    }

    private void showClip() {
        boolean want = clipOn && clipUrl != null && open;
        screen.setVisibility(want ? View.VISIBLE : View.GONE);
        screen.setAlpha(clipReady ? 1f : 0.004f);
        hero.setVisibility(want && clipReady ? View.INVISIBLE : View.VISIBLE);
        if (want) fitScreen();
    }

    private static String norm(String x) {
        if (x == null) return "";
        return x.toLowerCase(java.util.Locale.ROOT).replaceAll("\\(.*?\\)|\\[.*?\\]", " ").replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /**
     * The song's own video, or an official one whose length is within 4 s of the song's: a longer cut (an intro,
     * a story) could not stay in step with the sound, so it is not used.
     */
    private void findClip(final Song s) {
        final android.content.SharedPreferences memory = act.getSharedPreferences("song_clips_v3", 0);
        String saved = memory.getString("" + s.id, null);
        if (saved != null) {
            useClip(s, saved);
            return;
        }
        final long length = hub.duration() > 0 ? hub.duration() : s.duration;
        final String name = norm(s.title), by = norm(s.artist);
        final Runnable search = new Runnable() { @Override public void run() {
        YtMusic.videosAsync(s.artist + " " + s.title, new YtMusic.Cb<Object[]>() {
            @Override public void onResult(Object[] out) {
                if (clipSong != s.id) return;
                Song best = null;
                int bestScore = -1;
                for (Object part : out) {
                    if (!(part instanceof YtMusic.AllResult)) continue;
                    for (Song v : ((YtMusic.AllResult) part).videos) {
                        int score = -1;
                        if (s.videoId != null && s.videoId.equals(v.videoId)) score = 100;
                        else if (length > 0 && v.duration > 0 && Math.abs(v.duration - length) <= 4000
                                && name.length() > 0 && norm(v.title).contains(name)) {
                            boolean sameArtist = by.length() > 0 && (norm(v.title).contains(by) || norm(v.artist).contains(by));
                            // The original's rule: the upload calls itself a video, or sits on the artist's own channel.
                            boolean own = by.length() > 0 && norm(v.artist).equals(by);
                            if (sameArtist && (own || VideoTerms.inTitle(v.title)))
                                score = v.title.toLowerCase(java.util.Locale.ROOT).contains("official") ? 3 : 2;
                        }
                        if (score > bestScore) { bestScore = score; best = v; }
                    }
                }
                if (best != null) {
                    memory.edit().putString("" + s.id, best.webUrl).apply();
                    useClip(s, best.webUrl);
                } else {
                    clipMissing = true;
                    if (clipOn) Notice.show(act, "No matching video for this song");
                }
            }
            @Override public void onError(Exception e) {
                if (clipSong == s.id && clipOn) { clipOn = false; clipSong = -1; Notice.show(act, "Couldn't search for the video"); }
            }
        });
        }};
        // As in the original: YouTube's official pairing first, the search only when there is none.
        VideoPair.find(s.videoId, new VideoPair.Done() {
            @Override public void onVideo(String id) {
                if (clipSong != s.id) return;
                if (id == null) { search.run(); return; }
                String url = "https://www.youtube.com/watch?v=" + id;
                memory.edit().putString("" + s.id, url).apply();
                useClip(s, url);
            }
        });
    }

    private void useClip(Song s, String url) {
        clipUrl = url;
        VideoEngine.setClip(s.id, url);
        VideoEngine.prefetch(url, 360);
        updateClip();
    }

    /** The card sits where the sleeve is, 16 dp from the sides, in the picture's own shape. */
    private void fitScreen() {
        if (screen == null || screen.getVisibility() != View.VISIBLE) return;
        float a = VideoEngine.hasPicture() ? VideoEngine.width() / (float) VideoEngine.height() : 16f / 9f;
        int w = Math.round(width()) - dp(32);
        int h = Math.min(Math.round(w / a), Math.round(height() * 0.34f));
        if (h < Math.round(w / a)) w = Math.round(h * a);
        android.view.ViewGroup.LayoutParams lp = screen.getLayoutParams();
        if (lp.height == h && lp.width == w) return;
        lp.width = w;
        lp.height = h;
        ((FrameLayout.LayoutParams) lp).gravity = Gravity.CENTER_HORIZONTAL;
        screen.setLayoutParams(lp);
        put(screen, artCenter());
    }

    /** The original's backdrop change: the old colours dissolve into the new over 900 ms, never through black. */
    private void fadeBackdrop(Bitmap next) {
        android.graphics.drawable.Drawable old = bg.getDrawable();
        if (old instanceof android.graphics.drawable.TransitionDrawable)
            old = ((android.graphics.drawable.TransitionDrawable) old).getDrawable(1);
        android.graphics.ColorMatrix vivid = new android.graphics.ColorMatrix();
        vivid.setSaturation(1.12f);
        bg.setColorFilter(new android.graphics.ColorMatrixColorFilter(vivid));
        bg.animate().cancel();
        bg.setAlpha(1f);
        android.graphics.drawable.Drawable fresh = new android.graphics.drawable.BitmapDrawable(act.getResources(), next);
        if (old == null) {
            bg.setImageDrawable(fresh);
            return;
        }
        android.graphics.drawable.TransitionDrawable mix = new android.graphics.drawable.TransitionDrawable(
                new android.graphics.drawable.Drawable[]{old, fresh});
        mix.setCrossFadeEnabled(false);
        bg.setImageDrawable(mix);
        mix.startTransition(900);
    }

    private void updateProgress() {
        updateClip();
        fitScreen();
        // the pill's own playhead glows along its bottom edge whether or not the player is open
        if (!tracking) miniProgress.setProgress(hub.position(), Math.max(1, hub.duration()));
        if (!open || tracking) return;
        int dur = Math.max(1, hub.duration());
        int p = hub.position();
        seek.setMax(dur);
        seek.setProgress(p);
        showTimes(p, dur);
        syncLyrics(p);
    }

    private void showTimes(int p, int dur) {
        pos.setText(fmt(p));
        rem.setText("-" + fmt(Math.max(0, dur - p)));
    }

    private static String fmt(int ms) {
        int s = ms / 1000;
        int m = s / 60;
        s = s % 60;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }

    // ------------------------------------------------------------ the status line under the credits

    private void pickLoadingLine() {
        loadingLine = LOADING_LINES[random.nextInt(LOADING_LINES.length)];
    }

    private void updateStatusAlpha() {
        // the line is the deck's first row: it stays through both sub-views, and steps aside with the deck
        statusRow.setAlpha(statusAlpha * (1f - (1f - ca) * la));
    }

    private void setStatus(CharSequence text, boolean underline, int icon, boolean shown) {
        float target = shown ? 1f : 0f;
        boolean same = statusText.toString().contentEquals(text) && statusUnderline == underline && statusIcon == icon;
        if (same) {
            if (target != statusAlpha) { statusAlpha = target; statusRow.animate().alpha(target).setDuration(180).start(); }
            return;
        }
        statusText = text;
        statusUnderline = underline;
        statusIcon = icon;
        statusAlpha = target;
        final CharSequence t = text;
        final boolean u = underline;
        final int ic = icon;
        final float a = target;
        statusRow.animate().alpha(0f).setDuration(110).withEndAction(new Runnable() {
            @Override public void run() {
                statusRow.setText(t);
                statusRow.setPaintFlags(u ? statusRow.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG
                        : statusRow.getPaintFlags() & ~Paint.UNDERLINE_TEXT_FLAG);
                statusRow.setCompoundDrawablesWithIntrinsicBounds(ic == 0 ? null : act.getResources().getDrawable(ic), null, null, null);
                statusRow.setCompoundDrawablePadding(dp(8));
                if (statusRow.getCompoundDrawables()[0] != null) statusRow.getCompoundDrawables()[0].setTint(PlayerInk.alpha(ink, 0.62f));
                statusRow.animate().alpha(a).setDuration(180).start();
            }
        }).start();
    }

    private void updateStatus() {
        if (hub.current() == null) return;
        if (podcast) {
            float v = hub.speed();
            String n = v == (int) v ? String.valueOf((int) v) : String.valueOf(v);
            setStatus("Speed  " + n + "\u00D7", false, 0, true);
            return;
        }
        if (lyState == LY_LOADING || lyState == LY_IDLE) {
            setStatus(loadingLine, false, 0, true);
        } else if (lyState == LY_NONE) {
            if (lyricsOpen) setStatus("No lyrics found", true, 0, true);
            else setStatus("", false, 0, false);
        } else if (lyricsOpen) {
            setStatus("", false, 0, false);
        } else if (lyrics != null && lyrics.timed()) {
            int idx = lyrics.indexAt(hub.position());
            String line = idx >= 0 && lyrics.lines[idx].length() > 0 ? lyrics.lines[idx] : "Lyrics";
            setStatus(line, false, idx >= 0 && lyrics.lines[idx].length() > 0 ? 0 : R.drawable.ic_note, true);
        } else {
            setStatus("Lyrics  \u203A", false, R.drawable.ic_note, true);
        }
    }

    // ------------------------------------------------------------ lyrics: the deck steps aside, lines get picked

    private void armIdle() {
        handler.removeCallbacks(ctlIdle);
        if (lyricsOpen && ctlOpen && !picking) handler.postDelayed(ctlIdle, CONTROLS_IDLE_MS);
    }

    private void hideControlsIfIdle() {
        if (!lyricsOpen || !ctlOpen) return;
        // never under a finger on the scrubber, nor under somebody choosing lines
        if (tracking || picking) { armIdle(); return; }
        setControls(false);
    }

    /** Brings the deck back under the verses, or sends it away so the words have the whole screen. */
    private void setControls(boolean on) {
        handler.removeCallbacks(ctlIdle);
        if (!lyricsOpen) { ctlOpen = true; return; }
        if (on == ctlOpen) { if (on) armIdle(); return; }
        ctlOpen = on;
        if (cAnim != null) cAnim.cancel();
        cAnim = ValueAnimator.ofFloat(ca, on ? 1f : 0f);
        cAnim.setDuration(on ? 260 : 220);
        cAnim.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        cAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                ca = (Float) a.getAnimatedValue();
                applyState();
            }
        });
        cAnim.start();
        if (on) armIdle();
    }

    /** Reading on (finger travelling up) hides the deck; coming back (finger travelling down) brings it out again. */
    private void controlsOnDrag(android.view.MotionEvent e) {
        switch (e.getActionMasked()) {
            case android.view.MotionEvent.ACTION_DOWN:
                dragLastY = e.getY();
                dragTravel = 0f;
                break;
            case android.view.MotionEvent.ACTION_MOVE: {
                if (Float.isNaN(dragLastY)) { dragLastY = e.getY(); break; }
                float dy = e.getY() - dragLastY;
                dragLastY = e.getY();
                if (dy == 0f || !lyricsOpen || picking) break;
                if (dragTravel != 0f && (dragTravel > 0f) != (dy > 0f)) dragTravel = 0f;
                dragTravel += dy;
                float slop = 20f * d;
                if (dragTravel <= -slop) { dragTravel = 0f; setControls(false); }
                else if (dragTravel >= slop) { dragTravel = 0f; setControls(true); }
                break;
            }
            case android.view.MotionEvent.ACTION_UP:
            case android.view.MotionEvent.ACTION_CANCEL:
                dragLastY = Float.NaN;
                dragTravel = 0f;
                break;
            default:
                break;
        }
    }

    /** With the deck away, a tap on the lower half of the verses brings it back instead of seeking. */
    private boolean revealOnLowerTap(float rawY) {
        if (!lyricsOpen || ctlOpen || picking) return false;
        int[] l = new int[2];
        lyricsPanel.getLocationOnScreen(l);
        if (rawY < l[1] + lyricsPanel.getHeight() / 2f) return false;
        setControls(true);
        return true;
    }

    private void pickStateChanged(boolean on, int count) {
        boolean was = picking;
        picking = on;
        if (pickShareBtn != null) {
            pickShareBtn.setEnabled(count > 0);
            pickShareBtn.setAlpha(count > 0 ? 1f : 0.4f);
        }
        if (on == was) return;
        if (on) {
            Haptics.play(lyricsList, Haptics.Haptic.SELECT);
            // a pick has the whole panel to itself: the deck goes, and does not time back in
            setControls(false);
            showPickBar(true);
        } else {
            showPickBar(false);
            applyState();
        }
        applyState();
    }

    private void showPickBar(boolean show) {
        if (pickBar == null) return;
        pickBar.animate().cancel();
        if (show) {
            pickBar.setVisibility(View.VISIBLE);
            pickBar.setAlpha(0f);
            pickBar.setTranslationY(dp(18));
            pickBar.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f)).start();
        } else {
            pickBar.animate().alpha(0f).translationY(dp(18)).setDuration(160).withEndAction(new Runnable() {
                @Override public void run() { if (!picking && pickBar != null) pickBar.setVisibility(View.GONE); }
            }).start();
        }
    }

    /** The floating bar while lines are picked: Cancel and Share, over the words (the original's LyricsPickBar). */
    private void buildPickBar() {
        if (!(lyrWrap instanceof FrameLayout)) return;
        pickBar = new LinearLayout(act);
        pickBar.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(0xEB141414);
        bar.setCornerRadius(dp(22));
        pickBar.setBackground(bar);
        pickBar.setPadding(dp(12), dp(12), dp(12), dp(12));
        pickBar.setClickable(true);
        pickBar.setVisibility(View.GONE);

        LinearLayout cancel = pickButton("Cancel", R.drawable.ic_close, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); lyricsList.cancelPick(); }
        });
        pickShareBtn = pickButton("Share", R.drawable.ic_share, true);
        pickShareBtn.setEnabled(false);
        pickShareBtn.setAlpha(0.4f);
        pickShareBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SELECT); shareSelection(); }
        });
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        a1.rightMargin = dp(6);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        a2.leftMargin = dp(6);
        pickBar.addView(cancel, a1);
        pickBar.addView(pickShareBtn, a2);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.setMargins(dp(16), 0, dp(16), dp(12));
        ((FrameLayout) lyrWrap).addView(pickBar, lp);
    }

    private LinearLayout pickButton(String label, int icon, boolean accent) {
        LinearLayout b = new LinearLayout(act);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(accent ? 0xFFFFFFFF : 0x1AFFFFFF);
        b.setBackground(g);
        int fg = accent ? 0xFF121212 : 0xD9FFFFFF;
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setColorFilter(fg);
        b.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = new TextView(act);
        t.setText(label);
        t.setTextColor(fg);
        t.setTextSize(17);
        t.setTypeface(Fonts.of(act, 700));
        t.setSingleLine(true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.leftMargin = dp(10);
        b.addView(t, tp);
        return b;
    }

    /** Hands the chosen lines to the card sheet and leaves the mode. */
    private void shareSelection() {
        final Song s = hub.current();
        java.util.List<LyricsShare.Line> picked = lyricsList.pickedLines();
        if (s == null || picked.isEmpty()) return;
        lyricsList.cancelPick();
        LyricsShare.show(act, s, picked);
    }

    // ------------------------------------------------------------ lyrics

    private void applyLyricsColors() {
        lyricsList.setInk(ink);
        lyricsShownIdx = -2;
        if (lyState == LY_READY) syncLyrics(hub.position());
    }

    private void loadLyrics() {
        final Song s = hub.current();
        if (s == null || s.id == lyricsFor) return;
        lyricsFor = s.id;
        lyrics = null;
        lyState = LY_LOADING;
        lyricsShownIdx = -2;
        pickLoadingLine();
        lyricsList.clear();
        lyricsPanel.scrollTo(0, 0);
        updateLyricsView();
        updateStatus();
        Lyrics.load(s, new Lyrics.Callback() {
            @Override public void onLyrics(Lyrics l) {
                if (lyricsFor != s.id) return;
                lyrics = l;
                lyState = l == null ? LY_NONE : LY_READY;
                lyricsShownIdx = -2;
                lyricsList.setLyrics(l, ink);
                updateLyricsView();
                if (l != null) syncLyrics(hub.position());
                updateStatus();
            }
        });
    }

    private void updateLyricsView() {
        boolean on = lyricsOpen || la > 0.01f;
        skeleton.setVisibility(on && (lyState == LY_LOADING || lyState == LY_IDLE) ? View.VISIBLE : View.GONE);
        lyricsPanel.setVisibility(lyState == LY_READY ? View.VISIBLE : View.GONE);
        lyricsEmpty.setVisibility(lyState == LY_NONE ? View.VISIBLE : View.GONE);
        lyricsList.setActive(on && lyState == LY_READY);
        float a = lyState == LY_READY ? 1f : 0.5f;
        lyrTrWrap.setEnabled(lyState == LY_READY);
        lyrTr.setAlpha(a);
        lyrGl.setAlpha(1f);
    }

    /** The panel keeps its own clock; this only keeps the one-line status under the title current. */
    private void syncLyrics(int posMs) {
        if (lyrics == null) return;
        Song now = hub.current();
        if (now != null) posMs += act.getSharedPreferences("lyric_offset", 0).getInt("" + now.id, 0);
        int idx = lyrics.indexAt(posMs);
        if (idx == lyricsShownIdx) return;
        lyricsShownIdx = idx;
        updateStatus();
    }

    private void shareLyrics() {
        if (lyrics == null || lyrics.lines == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lyrics.lines.length; i++) sb.append(lyrics.lines[i]).append('\n');
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, sb.toString());
        try { act.startActivity(Intent.createChooser(send, "Translate")); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------ options menu

    private void showMore(final View anchor) {
        final Song s = hub.current();
        if (s == null) return;
        // DialActivity's canonical song menu, the same one the track rows open.
        GlassMenu.recedeWith(hero);
        host.onSongMenu(s, anchor);
    }

    private int dp(int v) {
        return (int) (v * d);
    }
}
