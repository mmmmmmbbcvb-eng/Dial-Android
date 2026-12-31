package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.DashPathEffect;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Artist and album pages (YouTube Music), stacked over the pages and under the tab bar. */
public class DetailPage {
    public static final int CUSTOM_COVER_REQUEST = 7701;
    private PlaylistCollageView activePlaylistCollage;
    private String activePlaylistKey;

    public interface Host {
        void songMore(Song s, View anchor);
        void onMoodClick(String label, String query);
        void onShowAllMoods();
        /** An episode was started from the Podcasts page: bring up the video player. */
        void onWatch();
    }

    private final Activity act;
    private final ViewGroup parent;
    private final View sceneRoot;
    private final PlayerHub hub;
    private final Host host;
    private final int insertIndex;
    private final float d;
    private final List<FrameLayout> layers = new ArrayList<FrameLayout>();
    private final List<Origin> origins = new ArrayList<Origin>();

    /** The dial tile a page grows out of and closes back into: where it is, a picture of it, and the tile itself. */
    public static class Origin {
        public android.graphics.Rect r;
        public Bitmap snap;
        public View tile;
        public long at;
        /** Where a tap that was not on a dial tile came from: the page lands on it, but never hides it. */
        public View follow;
        /** The tile's corner radius in px as drawn; 0 means the dial tile's 10dp. */
        public float corner;
    }

    // ------------------------------------------------------------ taps, for pages that open from a row

    private static java.lang.ref.WeakReference<View> lastTap;
    private static long lastTapAt;

    /** Remembers what was tapped, so the page it opens can grow out of it (see originFromTap). */
    public static void noteTap(View v) {
        lastTap = v == null ? null : new java.lang.ref.WeakReference<View>(v);
        lastTapAt = System.currentTimeMillis();
    }

    /** The deepest clickable view under (x, y) on the screen, or null. */
    public static View tapTarget(View root, int x, int y) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        if (x < loc[0] || y < loc[1] || x >= loc[0] + root.getWidth() || y >= loc[1] + root.getHeight()) return null;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View hit = tapTarget(g.getChildAt(i), x, y);
                if (hit != null) return hit;
            }
        }
        return root.isClickable() ? root : null;
    }

    // ------------------------------------------------------------ the original's launch motion (DialLaunch / LaunchMotion)

    private static final float LAND_AT = 0.04f;
    /** How far from its tile a closing page has started to dissolve into it (the page is gone by the time it lands). */
    private static final float CLOSE_FADE = 0.3f;
    /** The page's opacity while a back swipe is held on it (the original: 1 - 0.65 * progress), and when it was let go. */
    private float gestureAlpha = 1f;
    private long gestureAt;
    private static final float CLOSE_DAMPING = 0.7f;
    private static final float CLOSE_PULL = 7f;

    private static float closeSpring(float t) {
        double damped = CLOSE_PULL * Math.sqrt(1.0 - CLOSE_DAMPING * CLOSE_DAMPING);
        double swing = Math.cos(damped * t) + CLOSE_DAMPING / Math.sqrt(1.0 - CLOSE_DAMPING * CLOSE_DAMPING) * Math.sin(damped * t);
        return (float) (1.0 - Math.exp(-CLOSE_DAMPING * CLOSE_PULL * t) * swing);
    }

    /** How far along its way back to its tile a closing page is: 0 full size, 1 at the tile, a little over in the bounce. */
    static float closeCurve(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        return closeSpring(t) - t * (closeSpring(1f) - 1f);
    }

    /** One edge of the launching page: at the tile's edge at 0, the page's at 1, and in the close's bounce (below 0) drawn in towards the tile's centre. */
    private static float launchEdge(float tile, float page, float centre, float p) {
        return p >= 0f ? tile + (page - tile) * p : centre + (tile - centre) * (1f + p);
    }

    /** Set by the dial just before it opens a page; the next layer opened takes it (if it comes within 3 seconds). */
    public static Origin pending;
    private final List<ScrollView> pageScrolls = new ArrayList<ScrollView>();
    private final java.util.WeakHashMap<ImageView, String> imageRequests = new java.util.WeakHashMap<ImageView, String>();
    private int insetTop, insetBottom;
    private View.OnScrollChangeListener scrollWatch;

    public void setScrollWatch(View.OnScrollChangeListener l) { scrollWatch = l; }

    public DetailPage(Activity a, ViewGroup parent, View sceneRoot, int insertIndex, Host host) {
        act = a;
        this.parent = parent;
        this.sceneRoot = sceneRoot;
        this.insertIndex = insertIndex;
        this.host = host;
        hub = PlayerHub.get(a);
        d = a.getResources().getDisplayMetrics().density;
    }

    public boolean isOpen() { return !layers.isEmpty(); }

    private final java.util.HashMap<FrameLayout, Runnable> closeHooks = new java.util.HashMap<FrameLayout, Runnable>();
    private Runnable localReload;

    // ------------------------------------------------------------ pull to refresh (album, playlist, artist)

    /** How far the page can be pulled past its top: it leans on this and never goes beyond. */
    private static final float PULL_LIMIT_DP = 130f;
    /** The mark is full (and a let go refreshes) once the page is shown this far along the limit. */
    private static final float PULL_ARM = 0.68f;
    private static final long REFRESH_SPIN_MS = 1500L;
    private static final long REFRESH_BUILD_MS = 1000L;

    private final java.util.HashMap<FrameLayout, Runnable> reloaders = new java.util.HashMap<FrameLayout, Runnable>();
    private final java.util.HashSet<FrameLayout> reopens = new java.util.HashSet<FrameLayout>();
    /** True while a page is re-opened by a refresh: no launch animation, no "opened" bookkeeping. */
    private boolean quietOpen;
    private long carrySpinUntil;
    private int carryColor = Color.WHITE;       // the mark's colour, kept across a reopening refresh
    private final java.util.HashMap<FrameLayout, ArtistParts.Palette> refreshPals = new java.util.HashMap<FrameLayout, ArtistParts.Palette>();

    /** The pull-to-refresh mark of this page takes its colour from [pal], or from the page's cover. */
    private void tintRefresh(LinearLayout col, ArtistParts.Palette pal) {
        refreshPals.put((FrameLayout) col.getParent().getParent(), pal);
    }

    private static PlaylistCollageView collageIn(View v) {
        if (v instanceof PlaylistCollageView) return (PlaylistCollageView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                PlaylistCollageView c = collageIn(g.getChildAt(i));
                if (c != null) return c;
            }
        }
        return null;
    }

    /** [reopen] true: the refresh opens the same page again over this one; false: the page reloads itself in place. */
    private void registerRefresh(LinearLayout col, Runnable reload, boolean reopen) {
        FrameLayout f = (FrameLayout) col.getParent().getParent();
        reloaders.put(f, reload);
        if (reopen) reopens.add(f); else reopens.remove(f);
    }

    /** The same page again, fading in over the old one, which then goes. Back still closes into the tile it came from. */
    private void reopenQuiet(final FrameLayout old, Runnable open) {
        int at = layers.indexOf(old);
        if (at < 0 || at != layers.size() - 1) return;
        Origin keep = origins.size() > at ? origins.get(at) : null;
        quietOpen = true;
        carrySpinUntil = android.os.SystemClock.uptimeMillis() + REFRESH_SPIN_MS;
        try { open.run(); } finally { quietOpen = false; }
        if (layers.size() != at + 2) return;
        if (origins.size() > at + 1) origins.set(at + 1, keep);
        layers.remove(at);
        if (origins.size() > at) origins.remove(at);
        selectionExits.remove(old);
        old.setClickable(false);
        old.animate().alpha(0f).setDuration(240).withEndAction(new Runnable() {
            @Override public void run() { dropLayer(old); }
        }).start();
    }

    /**
     * Dial's own pull to refresh, on a detail page: the page leans on a limit as it is pulled, the hero grows over the
     * space (heroZoom), and the mark of squares comes down from the top edge, lighting as the pull gets there. Let go
     * with it full and the mark runs round while the page reloads, builds itself back up, and goes back up.
     */
    private final class PullRefresh {
        final FrameLayout f;
        final IosScrollView sv;
        final LinearLayout col;
        final HomeDial.SquareLogo logo;
        final float markH = dp(34);
        boolean busy;
        float hold;
        float lastPull = -1f;
        android.animation.ValueAnimator slide;
        int color = Color.WHITE;
        PlaylistCollageView collage;
        Bitmap artSeen;
        int artColor;

        /** The page's own colour, or 0 while it is not known. */
        int pageColor() {
            ArtistParts.Palette p = refreshPals.get(f);
            if (p != null && (p.accent & 0x00FFFFFF) != 0x00FFFFFF) return p.accent | 0xFF000000;
            if (collage == null) collage = collageIn(col);
            Bitmap b = collage == null ? null : collage.art();
            if (b == null) return 0;
            if (b != artSeen) {
                artSeen = b;
                artColor = ArtistParts.paletteOf(b).accent | 0xFF000000;
            }
            return artColor;
        }

        void tint() {
            int c = pageColor();
            if (c != 0 && c != color) {
                color = c;
                logo.setColor(c);
            }
        }

        PullRefresh(FrameLayout frame, IosScrollView scroller, LinearLayout column) {
            f = frame;
            sv = scroller;
            col = column;
            logo = new HomeDial.SquareLogo(act);
            color = quietOpen ? carryColor : Color.WHITE;
            logo.setColor(color);
            logo.setAlpha(0f);
            logo.setClickable(false);
            f.addView(logo, new FrameLayout.LayoutParams(dp(26), dp(34), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            sv.setTopPullLimit(dp(PULL_LIMIT_DP));
            sv.setOnTopRelease(new IosBounce.Release() {
                @Override public void onRelease(boolean cancelled, float shown) {
                    if (busy || cancelled || !reloaders.containsKey(f)) return;
                    if (shown >= dp(PULL_LIMIT_DP) * PULL_ARM * 0.98f) begin();
                }
            });
            // the page is not on screen yet: this goes into its floating observer and joins the window's when it is
            final android.view.ViewTreeObserver[] seen = new android.view.ViewTreeObserver[1];
            f.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override public boolean onPreDraw() {
                    if (!f.isAttachedToWindow()) {
                        if (seen[0] != null && seen[0].isAlive()) seen[0].removeOnPreDrawListener(this);
                        return true;
                    }
                    seen[0] = f.getViewTreeObserver();
                    frame();
                    return true;
                }
            });
            if (quietOpen) {
                long left = carrySpinUntil - android.os.SystemClock.uptimeMillis();
                carrySpinUntil = 0L;
                if (left > 0L) startBusy(left);
            }
        }

        /** Every frame: where the mark is, from how far the page is pulled (or held down while it refreshes). */
        void frame() {
            boolean can = reloaders.containsKey(f);
            float arm = dp(PULL_LIMIT_DP) * PULL_ARM;
            float p = can ? Math.max(0f, Math.min(1f, col.getTranslationY() / arm)) : 0f;
            float pos = Math.max(hold, p);
            if (pos > 0f) tint();
            if (!busy && Math.abs(p - lastPull) > 0.001f) { lastPull = p; logo.setPull(p); }
            float restY = insetTop + dp(8 + 22) - markH / 2f;
            float hiddenY = -markH - dp(6);
            logo.setTranslationY(hiddenY + (restY - hiddenY) * pos);
            boolean docked = sv.getScrollY() > dp(30);
            logo.setAlpha(docked ? 0f : Math.min(1f, pos * 1.6f));
        }

        void begin() {
            final Runnable reload = reloaders.get(f);
            if (reload == null) return;
            Haptics.play(logo, Haptics.Haptic.RESUME);
            tint();
            carryColor = color;
            if (reopens.contains(f)) {
                startBusy(REFRESH_SPIN_MS);
                f.post(new Runnable() { @Override public void run() { reopenQuiet(f, reload); } });
            } else {
                startBusy(REFRESH_SPIN_MS);
                f.post(reload);
            }
        }

        void startBusy(long ms) {
            busy = true;
            if (slide != null) slide.cancel();
            hold = 1f;
            logo.startRefresh();
            f.postDelayed(new Runnable() {
                @Override public void run() {
                    logo.endRefresh();
                    f.postDelayed(new Runnable() {
                        @Override public void run() { slideUp(); }
                    }, REFRESH_BUILD_MS);
                }
            }, ms);
        }

        void slideUp() {
            slide = android.animation.ValueAnimator.ofFloat(hold, 0f);
            slide.setDuration(300);
            slide.setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f));
            slide.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator an) { hold = (Float) an.getAnimatedValue(); }
            });
            slide.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator an) { hold = 0f; busy = false; lastPull = -1f; }
            });
            slide.start();
        }
    }

    /** What a playlist of yours needs from the app: its songs now, and the two edits only it has. */
    public interface LocalSource {
        List<Song> songs();
        String name();
        void rename();
        void delete();
    }

    /** A playlist that is not the listener's own (a Spotify one): the same page, with its own credit, cover and menu. */
    public interface ReadOnlySource extends LocalSource {
        String credit();
        String cover();
        boolean inSpeedDial();
        void toggleSpeedDial();
    }

    /**
     * Favorites, History, Liked songs, a YouTube Music library list, or a local album / artist: the same page the
     * YouTube playlists get (sleeve, Shuffle / Search / Play, rows), with no Rename, Delete or speed dial.
     */
    public interface ListSource extends ReadOnlySource {
        /** True while the songs are still on their way (shows "Loading" instead of the empty note). */
        boolean loading();
        /** What the page says when the list has no songs. */
        String empty();
        /** "Playlist", "Album" or "Artist": the small word before the track count. */
        String kind();
    }

    /** Re-reads the open local playlist (a song was removed, the name changed) and redraws its page. */
    public void refreshLocal() { if (localReload != null) localReload.run(); }


    public void setInsets(int top, int bottom) {
        insetTop = top;
        insetBottom = bottom;
        int padding = bottomContentPadding();
        for (int i = 0; i < pageScrolls.size(); i++) {
            ScrollView scroll = pageScrolls.get(i);
            scroll.setPadding(scroll.getPaddingLeft(), scroll.getPaddingTop(), scroll.getPaddingRight(), padding);
        }
    }

    private int bottomContentPadding() {
        View mini = act.findViewById(R.id.mini);
        boolean miniVisible = mini != null && mini.getVisibility() == View.VISIBLE;
        return dp(miniVisible ? 154 : 90) + insetBottom;
    }

    /**
     * The original's launch (DialLaunchPage): the page itself, scaled to the tile's width, is shown through a rounded
     * window that starts as the tile and grows to the screen, with the tile's own picture over it fading out. Opening
     * takes 420ms on CubicBezier(0.2, 0, 0, 1); closing takes 600ms on a spring's curve that dips a touch under the
     * tile and settles back onto it. The tile comes back underneath for the last 4%.
     */
    private final java.util.WeakHashMap<FrameLayout, android.animation.ValueAnimator> windowRuns =
            new java.util.WeakHashMap<FrameLayout, android.animation.ValueAnimator>();

    /** One frame of a launching or closing page, so a back swipe can hold the page at any point of its way home. */
    private interface WinFrame {
        void at(float p);
        void release();
        void finish();
    }

    private void animateWindow(final FrameLayout f, final Origin o, final boolean opening, final Runnable done) {
        animateWindow(f, o, opening, done, 0f, null);
    }

    /**
     * [startU] is where in the close's own run to begin (0 from the start; a back swipe let go carries on from where
     * the finger left the page). With [hold] the page is only set up and handed back, to be moved by hand.
     */
    private void animateWindow(final FrameLayout f, final Origin o, final boolean opening, final Runnable done,
                               final float startU, final WinFrame[] hold) {
        // Back pressed while the page is still growing: stop that run first, or its end would snap the page to full
        // size in the middle of the way out.
        android.animation.ValueAnimator prev = windowRuns.get(f);
        if (prev != null) prev.cancel();
        final int W = parent.getWidth(), H = parent.getHeight();
        final android.graphics.Rect t = o.r;
        final float cx = t.exactCenterX(), cy = t.exactCenterY();
        final float tw = Math.max(1, t.width()), th = Math.max(1, t.height());
        final float corner = Math.min(o.corner > 0f ? o.corner : dp(10), Math.min(tw, th) / 2f);
        final float[] win = {0f, 0f, W, 0f};
        final float[] rad = {corner};
        f.setAlpha(1f);
        f.setPivotX(0f);
        f.setPivotY(0f);
        f.setClipToOutline(true);
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline out) {
                out.setRoundRect(0, 0, Math.round(win[2]), Math.max(1, Math.round(win[3])), Math.max(0f, rad[0]));
            }
        });
        final android.graphics.drawable.BitmapDrawable snap = o.snap != null
                ? new android.graphics.drawable.BitmapDrawable(act.getResources(), o.snap) : null;
        if (snap != null) {
            snap.setBounds(0, 0, W, Math.round(W * th / tw));
            f.getOverlay().add(snap);
        }
        final boolean[] landed = {false};
        class Frame implements WinFrame {
            public void release() {
                if (snap != null) f.getOverlay().remove(snap);
            }
            public void finish() {
                f.setAlpha(1f);
                f.setScaleX(1f);
                f.setScaleY(1f);
                f.setTranslationX(0f);
                f.setTranslationY(0f);
                f.setClipToOutline(false);
                f.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            }
            public void at(float p) {                                     // 0 = the tile, 1 = the screen, below 0 = the bounce
                float left = launchEdge(t.left, 0f, cx, p), top = launchEdge(t.top, 0f, cy, p);
                float right = launchEdge(t.right, W, cx, p), bottom = launchEdge(t.bottom, H, cy, p);
                float aw = Math.max(1f, right - left), ah = Math.max(1f, bottom - top);
                float scale = aw / W;
                f.setScaleX(scale);
                f.setScaleY(scale);
                f.setTranslationX(left);
                f.setTranslationY(top);
                win[3] = ah / scale;
                rad[0] = (corner + (0f - corner) * Math.max(p, 0f)) * (1f + Math.min(p, 0f)) / scale;
                f.invalidateOutline();
                if (snap != null) {
                    snap.setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, 1f - (p - LAND_AT) / 0.4f))));
                }
                if (!opening) {
                    // Nothing of the page is left standing over the tile: it dissolves as it arrives, and the tile is
                    // already back underneath, so the page is gone onto it with no gap and no remnant.
                    float held = gestureAlpha + (1f - gestureAlpha) * Math.min(1f, (System.currentTimeMillis() - gestureAt) / 220f);
                    f.setAlpha(Math.min(held, Math.max(0f, Math.min(1f, p / CLOSE_FADE))));
                    if (!landed[0] && p <= CLOSE_FADE) {
                        landed[0] = true;
                        if (o.tile != null) o.tile.setAlpha(1f);
                    }
                }
            }
        }
        final Frame frame = new Frame();
        frame.at(opening ? 0f : 1f - closeCurve(startU));
        if (hold != null) {
            hold[0] = frame;
            return;
        }
        final android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(opening ? 0f : startU, 1f);
        a.setDuration(opening ? 420 : Math.max(1, Math.round(600 * (1f - startU))));
        a.setInterpolator(opening ? new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
                : new android.view.animation.LinearInterpolator());
        final boolean[] ending = {false};
        a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator x) {
                float u = (Float) x.getAnimatedValue();
                float p = opening ? u : 1f - closeCurve(u);
                frame.at(p);
                if (!opening && p <= 0f && !ending[0]) {
                    ending[0] = true;
                    x.end();
                }
            }
        });
        windowRuns.put(f, a);
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator x) {
                cancelled = true;
                if (snap != null) f.getOverlay().remove(snap);
                if (!opening) {
                    if (o.tile != null) o.tile.setAlpha(1f);
                    f.setAlpha(0f);
                    if (done != null) done.run();
                }
            }
            @Override public void onAnimationEnd(android.animation.Animator x) {
                if (cancelled) return;
                if (snap != null) f.getOverlay().remove(snap);
                if (opening) f.setAlpha(1f);
                f.setScaleX(1f);
                f.setScaleY(1f);
                f.setTranslationX(0f);
                f.setTranslationY(0f);
                f.setClipToOutline(false);
                f.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
                if (done != null) done.run();
            }
        });
        a.start();
    }

    /**
     * Where a page opened from something other than a dial tile grows out of: the row, card or button that was just
     * tapped (a picture of it, and where it is), or, when nothing was, a card-sized nub in the middle of the screen.
     * The page never slides in: it always opens out of something, as the original's does.
     */
    private Origin originFromTap() {
        int W = parent.getWidth(), H = parent.getHeight();
        if (W <= 0 || H <= 0) return null;
        View v = lastTap == null ? null : lastTap.get();
        if (v != null && System.currentTimeMillis() - lastTapAt < 1500 && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0
                && v.getWidth() * (long) v.getHeight() < (long) W * H / 2) {
            try {
                int[] a = new int[2], b = new int[2];
                v.getLocationInWindow(a);
                parent.getLocationInWindow(b);
                Origin o = new Origin();
                o.r = new android.graphics.Rect(a[0] - b[0], a[1] - b[1], a[0] - b[0] + v.getWidth(), a[1] - b[1] + v.getHeight());
                o.follow = v;
                o.at = System.currentTimeMillis();
                o.corner = dp(10);
                if (v.getWidth() * (long) v.getHeight() <= 1200L * 1200L) {
                    Bitmap bmp = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
                    v.draw(new android.graphics.Canvas(bmp));
                    o.snap = bmp;
                }
                return o;
            } catch (Throwable ignored) { }
        }
        int side = Math.min(W, H) / 3;
        Origin o = new Origin();
        o.r = new android.graphics.Rect((W - side) / 2, (H - side) / 2, (W + side) / 2, (H + side) / 2);
        o.at = System.currentTimeMillis();
        o.corner = dp(20);
        return o;
    }

    private void dropLayer(FrameLayout top) {
        reloaders.remove(top);
        reopens.remove(top);
        refreshPals.remove(top);
        parent.removeView(top);
        for (int i = pageScrolls.size() - 1; i >= 0; i--) {
            if (pageScrolls.get(i).getParent() == null) pageScrolls.remove(i);
        }
    }

    /** True while the page that holds [col] is still open: a load that finishes after Back must not build into it. */
    private boolean meteredNet() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) act.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            return cm.isActiveNetworkMetered();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean alive(View col) {
        android.view.ViewParent sv = col.getParent();
        return sv != null && sv.getParent() instanceof FrameLayout && layers.contains(sv.getParent());
    }

    public boolean back() {
        if (layers.isEmpty()) return false;
        Runnable leaveSelection = selectionExits.get(layers.get(layers.size() - 1));
        if (leaveSelection != null) { leaveSelection.run(); return true; }
        final FrameLayout top = layers.remove(layers.size() - 1);
        final Origin o = origins.isEmpty() ? null : origins.remove(origins.size() - 1);
        Runnable closedHook = closeHooks.remove(top);
        if (closedHook != null) { try { closedHook.run(); } catch (Throwable ignored) { } }
        // A swipe that was let go on this page: it carries on from how far it had shrunk.
        float u0 = 0f;
        if (swipeKind == 1 && seekFrame != null && seekLayer == top) {
            u0 = seekU;
            seekFrame.release();
        }
        swipeKind = 0;
        seekFrame = null;
        seekLayer = null;
        if (o != null && o.r != null && parent.getWidth() > 0) {
            // Back into the tile (or row, or card) it grew out of, wherever that is now.
            View where = o.tile != null ? o.tile : o.follow;
            if (where != null && where.isShown() && where.getWidth() > 0) {
                int[] a = new int[2], b = new int[2];
                where.getLocationInWindow(a);
                parent.getLocationInWindow(b);
                o.r = new android.graphics.Rect(a[0] - b[0], a[1] - b[1], a[0] - b[0] + where.getWidth(), a[1] - b[1] + where.getHeight());
            }
            final View tile = o.tile;
            animateWindow(top, o, false, new Runnable() {
                @Override public void run() {
                    dropLayer(top);
                    if (tile != null) tile.setAlpha(1f);
                }
            }, u0, null);
            return true;
        }
        if (o != null && o.tile != null) o.tile.setAlpha(1f);
        top.animate().alpha(0f).setDuration(180)
                .setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f))
                .withEndAction(new Runnable() {
                    @Override public void run() { dropLayer(top); }
                }).start();
        return true;
    }

    /** How many pages are open. */
    public int depth() { return layers.size(); }

    // ------------------------------------------------------------ back swipe (the original's launchBack / detailBackProgress)

    /** 0 none yet, 1 the page shrinks back toward the tile it grew out of, 2 the page fades (no tile to go to). */
    private int swipeKind;
    private WinFrame seekFrame;
    private FrameLayout seekLayer;
    /** How far into the close's own run the finger has taken the page. */
    private float seekU;

    /** How much of the way to its tile a page shrinks under a full back swipe (DialLaunch.BACK_REACH). */
    private static final float BACK_REACH = 0.6f;

    /** DialLaunch.backFraction: where in the close's run to seek for a swipe [progress] across, undoing the curve's quick start. */
    private static float backFraction(float progress) {
        float shrunk = Math.max(0f, Math.min(1f, progress)) * BACK_REACH;
        float lo = 0f, hi = 1f;
        for (int i = 0; i < 24; i++) {
            float mid = (lo + hi) / 2f;
            if (closeCurve(mid) < shrunk) lo = mid; else hi = mid;
        }
        return (lo + hi) / 2f;
    }

    /** Whether the swipe on [top] shrinks it toward its tile (1) or only fades it (2). */
    private int beginSwipe(FrameLayout top) {
        Origin o = origins.isEmpty() ? null : origins.get(origins.size() - 1);
        if (BackMotion.reduced() || o == null || o.r == null || parent.getWidth() <= 0 || selectionExits.get(top) != null) return 2;
        View where = o.tile != null ? o.tile : o.follow;
        if (where != null && where.isShown() && where.getWidth() > 0) {
            int[] a = new int[2], b = new int[2];
            where.getLocationInWindow(a);
            parent.getLocationInWindow(b);
            o.r = new android.graphics.Rect(a[0] - b[0], a[1] - b[1], a[0] - b[0] + where.getWidth(), a[1] - b[1] + where.getHeight());
        }
        WinFrame[] hold = new WinFrame[1];
        gestureAlpha = 1f;
        animateWindow(top, o, false, null, 0f, hold);
        if (hold[0] == null) return 2;
        seekFrame = hold[0];
        seekLayer = top;
        seekU = 0f;
        return 1;
    }

    /**
     * A back swipe held on the top page, 0..1. A page that opened out of a tile, row or card shrinks back toward it
     * as the finger goes, in place of the fade the others get; the rest fade (alpha 1 - 0.65 p, no blur).
     */
    public void backProgress(float p) {
        if (layers.isEmpty()) return;
        FrameLayout top = layers.get(layers.size() - 1);
        if (swipeKind == 0) swipeKind = beginSwipe(top);
        if (swipeKind == 1 && seekFrame != null) {
            seekU = backFraction(p);
            seekFrame.at(1f - closeCurve(seekU));
        } else {
            BackSoften.apply(top, p);
        }
    }

    /** The swipe was abandoned: the page grows back (over u * 340 ms) or comes back into focus. */
    public void backCancel() {
        if (layers.isEmpty()) return;
        if (swipeKind == 1 && seekFrame != null) {
            final WinFrame fr = seekFrame;
            final Origin o = origins.isEmpty() ? null : origins.get(origins.size() - 1);
            swipeKind = 0;
            seekFrame = null;
            seekLayer = null;
            BackMotion.back(seekU, new BackMotion.Step() {
                @Override public void at(float u) { fr.at(1f - closeCurve(u)); }
            }, new Runnable() {
                @Override public void run() {
                    fr.release();
                    fr.finish();
                    if (o != null && o.tile != null) o.tile.setAlpha(0f);
                }
            });
            return;
        }
        swipeKind = 0;
        BackSoften.release(layers.get(layers.size() - 1));
    }

    /** The swipe was let go: the page carries on closing from where the finger left it. */
    public boolean backCommit() {
        if (layers.isEmpty()) return false;
        FrameLayout top = layers.get(layers.size() - 1);
        if (swipeKind == 1 && seekFrame != null) {
            gestureAlpha = 1f;
            return back();
        }
        swipeKind = 0;
        gestureAlpha = top.getAlpha();
        gestureAt = System.currentTimeMillis();
        BackSoften.clearBlur(top);
        return back();
    }

    public void closeAll() { while (back()) { } }

    // ------------------------------------------------------------ small helpers

    private int dp(float v) { return Math.round(v * d); }

    private static void round(View v, final float rPx) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rPx); }
        });
    }

    private void img(final String url, int px, final ImageView iv, final Runnable done) {
        if (url == null || url.trim().length() == 0) return;
        imageRequests.put(iv, url);
        Song s = new Song();
        s.remote = true; s.thumbUrl = url; s.videoId = url; s.id = Song.idFor(url);
        ArtLoader.load(act, s, px, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                // Ignore an older request if this view has already been assigned newer art.
                if (b == null || !url.equals(imageRequests.get(iv))) return;
                iv.setImageBitmap(b);
                if (done != null) { iv.setTag(b); done.run(); }
            }
        });
    }

    private TextView text(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(act);
        v.setText(ColorUtil.clean(t));
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setTypeface(Fonts.of(act, bold ? 600 : 400));
        return v;
    }

    private View glassButton(int icon, int sizeDp, View.OnClickListener click) {
        FrameLayout f = new GlassHolder(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(sizeDp / 2f, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setPadding(dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f));
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        f.setOnClickListener(click);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return f;
    }

    /** A full-screen layer: scrolling column + the back / more buttons on top. */
    private View.OnClickListener radioClick;
    /** Set with radioClick on an artist page: whose star stands beside the radio. */
    private YtMusic.Entity starArtist;

    /** The artist radio's capsule with the favourite star ahead of it: star, radio, more. */
    private View artistPill(final YtMusic.Entity e, View.OnClickListener radio, View.OnClickListener more) {
        final StarGlyphView star = new StarGlyphView(act);
        star.setStarred(YtStore.isFavArtist(act, e));
        star.setContentDescription(star.isStarred() ? "Remove from favourites" : "Add to favourites");
        View.OnClickListener toggle = new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = YtStore.toggleFavArtist(act, e);
                Haptics.play(v, now ? Haptics.Haptic.TOGGLE_ON : Haptics.Haptic.TOGGLE_OFF);
                star.toggleTo(now);
                star.setContentDescription(now ? "Remove from favourites" : "Add to favourites");
            }
        };
        return glassPill3(new int[]{0, R.drawable.ic_radio, R.drawable.ic_more_horiz},
                new View.OnClickListener[]{toggle, radio, more}, new ImageView[3], star);
    }

    private LinearLayout newLayer(View.OnClickListener more, final GradientDrawable[] bg) {
        return newLayer(more, bg, R.drawable.ic_back, true);
    }

    private View glassPill(int icon1, View.OnClickListener c1, int icon2, View.OnClickListener c2) {
        FrameLayout f = new GlassHolder(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(dp(22), 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int[] ic = {icon1, icon2};
        View.OnClickListener[] cl = {c1, c2};
        for (int i = 0; i < 2; i++) {
            ImageView iv = new ImageView(act);
            iv.setImageResource(ic[i]);
            iv.setPadding(dp(11), dp(11), dp(11), dp(11));
            iv.setOnClickListener(cl[i]);
            row.addView(iv, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        f.addView(row, new FrameLayout.LayoutParams(-1, -1));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(116), dp(44)));
        return f;
    }

    /** Points every glass pane under [v] at [page] as the picture it blurs. */
    private static void sampleOwnPage(View v, View page) {
        if (v instanceof LiquidGlassSurface) ((LiquidGlassSurface) v).setBackdropRoot(page);
        if (!(v instanceof ViewGroup)) return;
        ViewGroup g = (ViewGroup) v;
        for (int i = 0; i < g.getChildCount(); i++) sampleOwnPage(g.getChildAt(i), page);
    }

    private LinearLayout newLayer(View.OnClickListener more, final GradientDrawable[] bg, int backIcon, boolean showBack) {
        final FrameLayout f = new FrameLayout(act);
        bg[0] = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF202020, 0xFF000000, 0xFF000000});
        f.setBackground(bg[0]);
        f.setClickable(true);
        ScrollView sv = new IosScrollView(act);
        sv.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        // The column is pulled down past the top on a rubber band: the hero grows up over that space (heroZoom),
        // so the scroller must not clip the column to its own (moved) bounds or the picture is cut flat at its top.
        sv.setClipChildren(false);
        sv.setPadding(0, 0, 0, bottomContentPadding());
        pageScrolls.add(sv);
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) { if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy); }
        });
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col, new ViewGroup.LayoutParams(-1, -2));
        f.addView(sv, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), insetTop + dp(8), dp(14), 0);
        if (showBack) bar.addView(glassButton(backIcon, 44, new View.OnClickListener() {
            @Override public void onClick(View v) { back(); }
        }));
        View sp = new View(act);
        bar.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        if (topRight != null) { bar.addView(topRight); topRight = null; }
        else if (more != null && radioClick != null) bar.addView(artistPill(starArtist, radioClick, more));
        else if (more != null) bar.addView(glassButton(R.drawable.ic_more_horiz, 44, more));
        f.addView(bar, new FrameLayout.LayoutParams(-1, -2));
        // The bar's glass looks through to this page only. Sampling the app's root let the tab underneath and the
        // song's ambient colours show in the top buttons (a red and blue blot over a black and white photo).
        // The page holds the glass itself: GlassHolder and LiquidGlassSurface draw nothing while it is recorded.
        sampleOwnPage(bar, f);
        new PullRefresh(f, (IosScrollView) sv, col);

        radioClick = null;
        starArtist = null;
        Origin launch = pending;
        pending = null;
        if (launch != null && System.currentTimeMillis() - launch.at > 3000) launch = null;
        if (launch == null && !quietOpen) launch = originFromTap();
        if (quietOpen) launch = null;
        parent.addView(f, Math.min(parent.getChildCount(), insertIndex + layers.size()), new FrameLayout.LayoutParams(-1, -1));
        layers.add(f);
        origins.add(launch);
        if (launch != null && parent.getWidth() > 0) {
            if (launch.tile != null) launch.tile.setAlpha(0f);
            f.setAlpha(1f);
            animateWindow(f, launch, true, null);
        } else {
            f.setAlpha(0f);
            f.animate().alpha(1f).setDuration(200).start();
        }
        return col;
    }

    private ProgressBar spinner(LinearLayout col, int topDp) {
        ProgressBar p = new ProgressBar(act);
        p.setIndeterminate(true);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.topMargin = dp(topDp);
        col.addView(p, lp);
        return p;
    }

    private TextView section(LinearLayout col, String title) {
        TextView t = text(title, 22, Color.WHITE, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(20), dp(26), dp(20), dp(10));
        col.addView(t, lp);
        return t;
    }

    private void actions(LinearLayout col, final List<Song> songs, int tint) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(16), dp(16), 0);
        row.addView(glassButton(R.drawable.ic_shuffle, 48, new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(true); hub.playList(new ArrayList<Song>(songs), (int) (Math.random() * songs.size())); }
        }));
        TextView play = text("Play", 16, 0xFF111111, true);
        play.setGravity(Gravity.CENTER);
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(dp(24));
        pill.setColor(tint);
        play.setBackground(pill);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.RESUME); hub.setShuffle(false); hub.playList(new ArrayList<Song>(songs), 0); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.leftMargin = dp(10);
        row.addView(play, lp);
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------ the original's album / playlist track list

    private static final int GREEN_PLUS = 0xFF34D058;

    /** The page's "+" button: whether the list is kept, flipping it, and what to say about it. */
    private interface Follow {
        boolean on();
        boolean toggle();
        String said(boolean now);
    }

    /** Pages that are in selection mode, keyed by their layer, so Back leaves the mode before it leaves the page. */
    private final java.util.HashMap<FrameLayout, Runnable> selectionExits = new java.util.HashMap<FrameLayout, Runnable>();

    /** The small play triangle before a play count: drawn, so no font can turn it into a coloured glyph. */
    private static final class TriangleDrawable extends android.graphics.drawable.Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        TriangleDrawable(int color) {
            p.setColor(color);
            p.setStyle(Paint.Style.FILL);
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            path.reset();
            path.moveTo(b.left, b.top);
            path.lineTo(b.right, b.top + b.height() / 2f);
            path.lineTo(b.left, b.bottom);
            path.close();
            c.drawPath(path, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }

        @Override public void setColorFilter(android.graphics.ColorFilter f) { p.setColorFilter(f); }

        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** The selection circle at the start of a row: an open ring, or the accent filled with a tick. */
    private static final class SelectDot extends View {
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path tickPath = new Path();
        private boolean checked;

        SelectDot(android.content.Context c) {
            super(c);
            float dens = c.getResources().getDisplayMetrics().density;
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.6f * dens);
            ring.setColor(0xB3FFFFFF);
            fill.setStyle(Paint.Style.FILL);
            tick.setStyle(Paint.Style.STROKE);
            tick.setStrokeWidth(2f * dens);
            tick.setColor(Color.WHITE);
            tick.setStrokeCap(Paint.Cap.ROUND);
            tick.setStrokeJoin(Paint.Join.ROUND);
        }

        void set(boolean on, int accent) {
            boolean changed = on != checked;
            checked = on;
            fill.setColor(accent);
            invalidate();
            if (changed && on) {
                setScaleX(0.78f);
                setScaleY(0.78f);
                animate().scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(2f)).start();
            }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f, cx = w / 2f, cy = h / 2f;
            if (checked) {
                c.drawCircle(cx, cy, r, fill);
                tickPath.reset();
                tickPath.moveTo(cx - r * 0.42f, cy + r * 0.02f);
                tickPath.lineTo(cx - r * 0.1f, cy + r * 0.34f);
                tickPath.lineTo(cx + r * 0.46f, cy - r * 0.3f);
                c.drawPath(tickPath, tick);
            } else {
                c.drawCircle(cx, cy, r - ring.getStrokeWidth() / 2f, ring);
            }
        }
    }

    /** One drawn track row, kept so it can follow the song that plays, the accent and the selection. */
    private final class RowRef {
        Song song;
        LinearLayout row;
        FrameLayout slot;
        SelectDot dot;
        TextView num, title, sub, badge;
        ImageView state, like;
        WaveBars wave;
    }

    /**
     * The track rows of one album or playlist page, as the original draws them: number, title with the outlined E,
     * the artist and the play count straight under it with no gap, the length at the end, no menu button; a playlist's
     * rows also carry the song's own picture before the name (albums have none: one cover for all). The row of the song that plays carries the accent; Multi-select puts a circle in front of each.
     */
    private final class RowSet {
        final List<RowRef> refs = new ArrayList<RowRef>();
        final java.util.LinkedHashSet<Long> picked = new java.util.LinkedHashSet<Long>();
        boolean selecting;
        /** Playlist pages: the song's own picture sits between the number and the name (albums share one cover, so none). */
        boolean art;
        int accent = 0xFF6FB6C8;
        Runnable onMode;
        private final FrameLayout layer;
        private final View column;

        RowSet(View col) {
            column = col;
            layer = (FrameLayout) col.getParent().getParent();
            final PlayerHub.Listener[] self = new PlayerHub.Listener[1];
            self[0] = new PlayerHub.Listener() {
                @Override public void onPlayerChanged() {
                    if (!alive(column)) {
                        new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                            @Override public void run() { hub.removeListener(self[0]); }
                        });
                        return;
                    }
                    refresh();
                }
            };
            hub.addListener(self[0]);
        }

        void clear() { refs.clear(); }

        void refresh() {
            for (int i = 0; i < refs.size(); i++) apply(refs.get(i));
        }

        /** The E marks arrived after the rows were drawn: show them on every row of a song that carries one. */
        void refreshBadges() {
            for (int i = 0; i < refs.size(); i++) {
                RowRef r = refs.get(i);
                r.badge.setVisibility(r.song.explicit || InnerTube.isExplicit(r.song.videoId) ? View.VISIBLE : View.GONE);
            }
        }

        void apply(RowRef r) {
            Song cur = hub.current();
            boolean isCur = cur != null && cur.id == r.song.id;
            boolean isPicked = picked.contains(Long.valueOf(r.song.id));
            int ink = isCur ? accent : Color.WHITE;
            r.title.setTextColor(ink);
            tintBadge(r.badge, ink);
            r.num.setVisibility(isCur ? View.INVISIBLE : View.VISIBLE);
            boolean waving = isCur && hub.isPlaying();
            r.state.setVisibility(isCur && !waving ? View.VISIBLE : View.GONE);
            r.wave.setVisibility(waving ? View.VISIBLE : View.GONE);
            r.state.setImageResource(R.drawable.ic_play);
            r.state.setColorFilter(accent);
            r.like.setColorFilter(accent);
            r.like.setVisibility(Prefs.isFav(act, r.song.id) ? View.VISIBLE : View.GONE);
            r.dot.set(isPicked, accent);
            int wash = (isPicked || isCur) ? 0x24 : 0;      // activeTint at 14%
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            g.setColor(wash == 0 ? Color.TRANSPARENT : ((accent & 0x00FFFFFF) | (wash << 24)));
            r.row.setBackground(g);
        }

        private void slotTo(final RowRef r, boolean on, boolean animate) {
            final int to = on ? dp(36) : 0;
            final LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) r.slot.getLayoutParams();
            if (!animate || lp.width == to) {
                lp.width = to;
                r.slot.setLayoutParams(lp);
                return;
            }
            android.animation.ValueAnimator va = android.animation.ValueAnimator.ofInt(lp.width, to);
            va.setDuration(260);
            va.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0.61f, 0.36f, 1f));
            va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                    lp.width = ((Integer) an.getAnimatedValue()).intValue();
                    r.slot.setLayoutParams(lp);
                }
            });
            va.start();
        }

        void begin(Song first) {
            selecting = true;
            picked.clear();
            if (first != null) picked.add(Long.valueOf(first.id));
            selectionExits.put(layer, new Runnable() { @Override public void run() { end(); } });
            for (int i = 0; i < refs.size(); i++) {
                slotTo(refs.get(i), true, true);
                apply(refs.get(i));
            }
            if (onMode != null) onMode.run();
        }

        void end() {
            selecting = false;
            picked.clear();
            selectionExits.remove(layer);
            for (int i = 0; i < refs.size(); i++) {
                slotTo(refs.get(i), false, true);
                apply(refs.get(i));
            }
            if (onMode != null) onMode.run();
        }

        void toggle(RowRef r) {
            Long k = Long.valueOf(r.song.id);
            if (!picked.remove(k)) picked.add(k);
            apply(r);
            if (onMode != null) onMode.run();
        }

        void selectAll(List<Song> all) {
            for (int i = 0; i < all.size(); i++) picked.add(Long.valueOf(all.get(i).id));
            refresh();
            if (onMode != null) onMode.run();
        }

        List<Song> pickedOf(List<Song> all) {
            List<Song> out = new ArrayList<Song>();
            for (int i = 0; i < all.size(); i++) if (picked.contains(Long.valueOf(all.get(i).id))) out.add(all.get(i));
            return out;
        }

        View add(final Song s, final List<Song> queue, final int index, int number) {
            final RowRef r = new RowRef();
            r.song = s;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), 0, dp(8), 0);             // the page gutter less the press inset, both ends
            r.row = row;
            // insetRowPress(): the wash under a finger, rounded 14dp, over the row's whole height
            GradientDrawable pressMask = new GradientDrawable();
            pressMask.setColor(Color.WHITE);
            pressMask.setCornerRadius(dp(14));
            row.setForeground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x1AFFFFFF), null, pressMask));

            // the selection circle comes in from the start of the row and pushes the rest along
            r.slot = new FrameLayout(act);
            r.dot = new SelectDot(act);
            r.slot.addView(r.dot, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER_VERTICAL));
            row.addView(r.slot, new LinearLayout.LayoutParams(selecting ? dp(36) : 0, -1));

            // Numbered rows (an album's tracks): the number centred in a 24dp box. A playlist's rows have none:
            // the song's picture stands first and carries the playing mark over it.
            r.num = tv(number > 0 ? String.valueOf(number) : "", 16, 0x99FFFFFF, 400, 0f);
            r.num.setGravity(Gravity.CENTER);
            r.state = new ImageView(act);
            r.state.setVisibility(View.GONE);
            boolean numbered = number > 0 || !art;
            if (numbered) {
                FrameLayout nf = new FrameLayout(act);
                nf.addView(r.num, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
                nf.addView(r.state, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                r.wave = new WaveBars(act, false);
                r.wave.setVisibility(View.GONE);
                nf.addView(r.wave, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
                row.addView(nf, new LinearLayout.LayoutParams(dp(24), -1));       // TRACK_NUMBER_WIDTH
            }

            // playlists: the song's picture right before its name, 52dp, 8dp corners, the 1dp hairline
            ImageView pic = null;
            if (art) {
                pic = new ImageView(act);
                pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                pic.setBackgroundColor(0xFF1C1C1E);
                round(pic, dp(8));
                GradientDrawable hair = new GradientDrawable();
                hair.setColor(Color.TRANSPARENT);
                hair.setCornerRadius(dp(8));
                hair.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
                pic.setForeground(hair);
                FrameLayout pf = new FrameLayout(act);
                pf.addView(pic, new FrameLayout.LayoutParams(-1, -1));
                if (!numbered) {
                    // Over the picture: the moving bars while playing, a play mark while paused.
                    GradientDrawable plate = new GradientDrawable();
                    plate.setColor(0x85000000);
                    plate.setCornerRadius(dp(7));
                    r.state.setBackground(plate);
                    r.state.setPadding(dp(4), dp(4), dp(4), dp(4));
                    pf.addView(r.state, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
                    r.wave = new WaveBars(act);
                    r.wave.setVisibility(View.GONE);
                    pf.addView(r.wave, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
                }
                row.addView(pf, new LinearLayout.LayoutParams(dp(52), dp(52)));
                final ImageView target = pic;
                target.setAlpha(0f);
                ArtLoader.load(act, s, ArtLoader.S_ROW, new ArtLoader.Callback() {
                    @Override public void onArt(Bitmap b) {
                        if (b == null) return;
                        target.setImageBitmap(b);
                        target.animate().alpha(SpotifyApi.isUnresolved(s) ? 0.5f : 1f).setDuration(160).start();
                    }
                });
            }

            // name and artist: one block, the artist directly under the name
            LinearLayout tx = new LinearLayout(act);
            tx.setOrientation(LinearLayout.VERTICAL);
            tx.setGravity(Gravity.CENTER_VERTICAL);
            r.badge = eBadge(s.explicit || InnerTube.isExplicit(s.videoId));
            r.title = line(s.title == null ? "" : s.title, 16, Color.WHITE, 600, 22f);
            LinearLayout tl = new LinearLayout(act);
            tl.setOrientation(LinearLayout.HORIZONTAL);
            tl.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.rightMargin = dp(6);
            tl.addView(r.badge, bp);
            tl.addView(r.title, new LinearLayout.LayoutParams(0, -2, 1f));
            r.sub = line("", 14, 0x99FFFFFF, 400, 18f);
            r.sub.setText(subLine(s));
            tx.addView(tl, new LinearLayout.LayoutParams(-1, -2));
            tx.addView(r.sub, new LinearLayout.LayoutParams(-1, -2));
            // A Spotify song not yet matched on YouTube Music waits at half strength.
            if (SpotifyApi.isUnresolved(s)) tx.setAlpha(0.5f);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.leftMargin = numbered ? dp(16) : dp(14);     // the page gutter after a number, 14dp after a picture
            row.addView(tx, tp);

            r.like = new ImageView(act);
            r.like.setImageResource(R.drawable.ic_thumb_up_filled);
            r.like.setVisibility(View.GONE);
            LinearLayout.LayoutParams lkp = new LinearLayout.LayoutParams(dp(16), dp(16));
            lkp.leftMargin = dp(8);
            row.addView(r.like, lkp);
            if (s.duration > 0) {
                TextView du = tv(fmt(s.duration), 12, 0x99FFFFFF, 600, 0f);
                LinearLayout.LayoutParams dpp = new LinearLayout.LayoutParams(-2, -2);
                dpp.leftMargin = dp(8);
                row.addView(du, dpp);
            }

            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (selecting) { Haptics.play(v, Haptics.Haptic.SELECT); toggle(r); return; }
                    hub.setShuffle(false);
                    hub.playList(new ArrayList<Song>(queue), index);
                }
            });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    if (selecting) { Haptics.play(v, Haptics.Haptic.SELECT); toggle(r); return true; }
                    GlassMenu.holdNext = true;
                    try { host.songMore(s, v); } finally { GlassMenu.holdNext = false; }
                    return true;
                }
            });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(60));
            rp.leftMargin = dp(8);
            rp.rightMargin = dp(8);
            row.setLayoutParams(rp);
            refs.add(r);
            apply(r);
            return row;
        }
    }

    /** One line of a row as the original sets it: no font padding, a fixed line height, one line, flush to the start. */
    private TextView line(String t, float sp, int color, int weight, float lineSp) {
        TextView v = tv(t, sp, color, weight, 0f);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        v.setHeight(Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, lineSp, act.getResources().getDisplayMetrics())));
        return v;
    }

    /** The catalogue's outlined E for explicit songs: 11sp, a 1dp line, 2dp corners, shown only where the song carries it. */
    private TextView eBadge(boolean show) {
        TextView b = tv("E", 11, Color.WHITE, 500, 0f);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(3), dp(1), dp(3), dp(1));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(2));
        g.setColor(Color.TRANSPARENT);
        b.setBackground(g);
        tintBadge(b, Color.WHITE);
        b.setVisibility(show ? View.VISIBLE : View.GONE);
        return b;
    }

    private void tintBadge(TextView b, int color) {
        b.setTextColor(color);
        if (b.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) b.getBackground()).setStroke(Math.max(1, dp(1)), (color & 0x00FFFFFF) | 0xB8000000);
        }
    }

    /** "12M", "185K", "1.8M": from ten up the number is whole, below it has one decimal, always rounded down. */
    private static String playsText(long n) {
        if (n >= 1000000000L) return shortCount(n / 1e9, "B");
        if (n >= 1000000L) return shortCount(n / 1e6, "M");
        if (n >= 1000L) return shortCount(n / 1e3, "K");
        return String.valueOf(n);
    }

    private static String shortCount(double v, String unit) {
        if (v >= 10) return ((long) Math.floor(v)) + unit;
        double one = Math.floor(v * 10d) / 10d;
        String s = String.format(java.util.Locale.US, "%.1f", one);
        if (s.endsWith(".0")) s = s.substring(0, s.length() - 2);
        return s + unit;
    }

    /** The artist, then a dot, the play triangle and the play count; the artist alone where there is no count. */
    private CharSequence subLine(Song s) {
        String a = s.artist == null ? "" : ColorUtil.clean(s.artist);
        if (s.views <= 0) return a;
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(a);
        if (a.length() > 0) b.append(" \u00B7 ");
        int at = b.length();
        b.append(" ");
        TriangleDrawable tri = new TriangleDrawable(0x99FFFFFF);
        tri.setBounds(0, 0, dp(8), dp(9));
        b.setSpan(new android.text.style.ImageSpan(tri, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE),
                at, at + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        b.append(" ").append(playsText(s.views));
        return b;
    }

    /** What the top-right menu offers while songs are being picked. */
    private void selectionMenu(View anchor, final RowSet rows, final List<Song> all) {
        GlassMenu.Spec spec = new GlassMenu.Spec();
        int n = rows.picked.size();
        spec.title = n + (n == 1 ? " song selected" : " songs selected");
        spec.sub = "Multi-select";
        spec.labels = new String[]{"Play next", "Add to queue", "Select all", "Done"};
        spec.icons = new int[]{R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_check, R.drawable.ic_close};
        GlassMenu.show(act, anchor, spec, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                List<Song> chosen = rows.pickedOf(all);
                if (i == 0 || i == 1) {
                    if (chosen.isEmpty()) { Notice.show(act, "Select songs first"); return; }
                    if (i == 0) { for (int k = chosen.size() - 1; k >= 0; k--) hub.addNext(chosen.get(k)); Notice.show(act, "Will play next"); }
                    else { for (int k = 0; k < chosen.size(); k++) hub.addLast(chosen.get(k)); Notice.show(act, "Added to queue"); }
                    rows.end();
                } else if (i == 2) {
                    rows.selectAll(all);
                } else {
                    rows.end();
                }
            }
        });
    }

    /**
     * The sleeve grows as the page is pulled down past its top, like the original's: the hero layers scale about
     * their foot by just as much as the page has been pulled, so nothing opens up above the picture.
     */
    private void heroZoom(final ScrollView scroller, final LinearLayout col, final int heroH, final View... layers) {
        final android.view.ViewTreeObserver vto = scroller.getViewTreeObserver();
        vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (!scroller.isAttachedToWindow()) {
                    if (vto.isAlive()) vto.removeOnPreDrawListener(this);
                    return true;
                }
                float pull = Math.max(0f, col.getTranslationY());
                float s = 1f + pull / Math.max(1f, (float) heroH) * 1.05f;
                for (int i = 0; i < layers.length; i++) {
                    View v = layers[i];
                    if (v == null) continue;
                    v.setPivotX(v.getWidth() / 2f);
                    v.setPivotY(heroH);
                    v.setScaleX(s);
                    v.setScaleY(s);
                }
                return true;
            }
        });
    }

    /**
     * Shuffle, Play and "+": one centred row of 50dp circles around a 150dp Play pill, 10dp apart. The "+" keeps the
     * list (it turns into a tick, through a green plus); without a [follow] the row is just Shuffle and Play.
     */
    private View albumControls(final LinearLayout holder, final List<Song> songs, final List<PaletteUser> users,
                               ArtistParts.Palette pal, final Follow follow) {
        final int circle = dp(50), gap = dp(12);            // RELEASE_PILL_HEIGHT, RELEASE_PILL_GAP
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(dp(24), 0, dp(24), 0);               // HEADER_GUTTER; the 14dp foot is the header's own
        row.addView(glassBox(R.drawable.ic_shuffle, circle, circle, 22, new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(true); hub.playList(new ArrayList<Song>(songs), (int) (Math.random() * songs.size())); }
        }), new LinearLayout.LayoutParams(circle, circle));

        LinearLayout play = new LinearLayout(act);
        play.setOrientation(LinearLayout.HORIZONTAL);
        play.setGravity(Gravity.CENTER);
        ImageView pi = new ImageView(act);
        pi.setImageResource(R.drawable.ic_play);
        pi.setColorFilter(Color.WHITE);
        play.addView(pi, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView pt = tv("Play", 16, Color.WHITE, 600, -0.0125f);
        LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(-2, -2);
        ptp.leftMargin = dp(8);
        play.addView(pt, ptp);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(25));
        play.setBackground(fill);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { fill.setColor((p.accent & 0x00FFFFFF) | 0xB3000000); } });
        fill.setColor((pal.accent & 0x00FFFFFF) | 0xB3000000);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.RESUME); hub.setShuffle(false); hub.playList(new ArrayList<Song>(songs), 0); }
        });
        // Play takes 42% of the row (60% of that on a tablet) and stays in its middle, as ReleaseActionsRow lays it.
        int rowW = act.getResources().getDisplayMetrics().widthPixels - dp(48);
        boolean tablet = act.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        int playW = Math.round(rowW * (tablet ? 0.42f * 0.6f : 0.42f));
        playW = Math.max(0, Math.min(playW, rowW - 2 * (circle + gap)));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(playW, circle);
        plp.leftMargin = gap;
        row.addView(play, plp);

        if (follow != null) {
            View plus = glassBox(R.drawable.ic_plus, circle, circle, 22, null);
            final ImageView icon = (ImageView) ((FrameLayout) plus).getChildAt(1);
            icon.setColorFilter(Color.WHITE);
            if (follow.on()) icon.setImageResource(R.drawable.ic_check);
            plus.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.SELECT);
                    final boolean now = follow.toggle();
                    if (now) icon.setColorFilter(GREEN_PLUS);
                    icon.animate().cancel();
                    icon.animate().scaleX(0.55f).scaleY(0.55f).setDuration(120).withEndAction(new Runnable() {
                        @Override public void run() {
                            icon.setImageResource(now ? R.drawable.ic_check : R.drawable.ic_plus);
                            icon.setColorFilter(Color.WHITE);
                            icon.animate().scaleX(1f).scaleY(1f).setDuration(240)
                                    .setInterpolator(new android.view.animation.OvershootInterpolator(2.4f)).start();
                        }
                    }).start();
                    Notice.show(act, follow.said(now));
                }
            });
            LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(circle, circle);
            xp.leftMargin = gap;
            row.addView(plus, xp);
        } else {
            // Nothing to save: the place stays held so Play keeps the middle of the row.
            View hold = new View(act);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(circle, circle);
            hp.leftMargin = gap;
            row.addView(hold, hp);
        }
        holder.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private View songRow(final Song s, final List<Song> queue, final int index, int number) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), 0, dp(4), 0);
        if (number > 0) {
            TextView n = text(String.valueOf(number), 14, 0x80FFFFFF, false);
            n.setGravity(Gravity.CENTER);
            row.addView(n, new LinearLayout.LayoutParams(dp(24), -2));
        }
        // Dial's original track rows keep the artwork beside the title, including numbered album tracks.
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0x22FFFFFF);
        round(art, dp(8));
        img(s.thumbUrl, ArtLoader.S_ROW, art, null);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(48), dp(48));
        ap.rightMargin = dp(12);
        row.addView(art, ap);
        ArtLoader.shape(art, s.thumbUrl);
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(s.title, 16, Color.WHITE, true);
        t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
        TextView a = text(s.artist == null ? "" : s.artist, 14, 0x99FFFFFF, false);
        a.setSingleLine(true); a.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t); tx.addView(a);
        // A Spotify song not yet matched on YouTube Music waits at half strength.
        if (SpotifyApi.isUnresolved(s)) { tx.setAlpha(0.5f); art.setAlpha(0.5f); }
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = number > 0 ? dp(8) : 0;
        row.addView(tx, tp);
        if (s.duration > 0) {
            TextView du = text(fmt(s.duration), 12, 0x80FFFFFF, true);
            row.addView(du, new LinearLayout.LayoutParams(-2, -2));
        }
        ImageView more = new ImageView(act);
        more.setImageResource(R.drawable.ic_more_vert);
        more.setColorFilter(0x99FFFFFF);
        more.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));
        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.songMore(s, v); }
        });
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(false); hub.playList(new ArrayList<Song>(queue), index); }
        });
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(64)));
        return row;
    }

    private void artistActions(final LinearLayout col, final List<Song> songs, int tint) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(22), dp(4), dp(22), 0);
        View sh = glassButton(R.drawable.ic_shuffle, 64, new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(true); hub.playList(new ArrayList<Song>(songs), (int) (Math.random() * songs.size())); }
        });
        row.addView(sh, new LinearLayout.LayoutParams(dp(106), dp(64)));
        View se = glassButton(R.drawable.ic_search, 64, new View.OnClickListener() {
            @Override public void onClick(View v) {
                View c = col.getParent() instanceof View ? (View) col.getParent() : null;
                if (c instanceof ScrollView) ((ScrollView) c).smoothScrollTo(0, col.getHeight() / 2);
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(50), dp(50));
        sp.leftMargin = dp(12);
        row.addView(se, sp);
        TextView play = text("Play", 20, 0xFF111111, true);
        play.setGravity(Gravity.CENTER);
        GradientDrawable pill = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{ColorUtil.mix(tint, 0xFFFFFFFF, 0.12f), ColorUtil.mix(tint, 0xFF000000, 0.15f)});
        pill.setCornerRadius(dp(32));
        play.setBackground(pill);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.RESUME); hub.setShuffle(false); hub.playList(new ArrayList<Song>(songs), 0); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(64), 1f);
        lp.leftMargin = dp(12);
        row.addView(play, lp);
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void recentAlbum(LinearLayout col, final YtMusic.Entity al) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setCornerRadius(dp(40));
        bgd.setColor(0x33FFFFFF);
        bgd.setStroke(dp(1), 0x26FFFFFF);
        card.setBackground(bgd);
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0x22FFFFFF);
        round(art, dp(14));
        img(al.thumb, ArtLoader.S_ROW, art, null);
        card.addView(art, new LinearLayout.LayoutParams(dp(112), dp(112)));
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14), 0, 0, 0);
        tx.addView(text(al.sub == null ? "Album" : al.sub.replace("\u2022", "\u00B7"), 16, 0xCCFFFFFF, false));
        TextView t = text(al.name, 22, Color.WHITE, true);
        t.setMaxLines(3); t.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t);
        tx.addView(text("Recent Album", 16, 0xB3FFFFFF, false));
        card.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openAlbum(al); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(24), dp(16), 0);
        col.addView(card, lp);
    }

    /** Top songs: pages of 4 rows, with the next page peeking in, snapping like the original. */
    private View songPager(final List<Song> songs) {
        final HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        final int pageW = act.getResources().getDisplayMetrics().widthPixels - dp(40);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, 0, dp(40), 0);
        int n = Math.min(12, songs.size());
        for (int start = 0; start < n; start += 4) {
            LinearLayout group = new LinearLayout(act);
            group.setOrientation(LinearLayout.VERTICAL);
            for (int i = start; i < Math.min(n, start + 4); i++) group.addView(songRow(songs.get(i), songs, i, 0));
            row.addView(group, new LinearLayout.LayoutParams(pageW, -2));
        }
        hs.addView(row);
        hs.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent ev) {
                if (ev.getAction() == android.view.MotionEvent.ACTION_UP || ev.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                    hs.postDelayed(new Runnable() {
                        @Override public void run() { hs.smoothScrollTo(Math.round(hs.getScrollX() / (float) pageW) * pageW, 0); }
                    }, 60);
                }
                return false;
            }
        });
        return hs;
    }

    private static String fmt(long ms) {
        long s = ms / 1000, m = s / 60;
        s %= 60;
        return m + ":" + (s < 10 ? "0" : "") + s;
    }

    private static String countText(long n) {
        if (n >= 1000000) return String.format(java.util.Locale.US, "%.1fM", n / 1000000f);
        if (n >= 1000) return String.format(java.util.Locale.US, "%.1fK", n / 1000f);
        return String.valueOf(n);
    }

    private int lightOf(Bitmap b) {
        if (b == null) return 0xFFF2F2F2;
        return ColorUtil.light(ColorUtil.dominant(b));
    }

    // ------------------------------------------------------------ artist

    /** Opens a feed card (artist, album, playlist or song) from a dial tile. */
    public void openCardAlone(InnerTube.Card c) {
        List<InnerTube.Card> one = new ArrayList<InnerTube.Card>();
        one.add(c);
        openCard(c, one, 0);
    }

    // ------------------------------------------------------------ artist (Dial's DetailScreen, artist branch)

    private interface PaletteUser { void use(ArtistParts.Palette p); }

    /**
     * PageEntrance: slot n sets off n x 65ms after the page's first draw and takes 520ms; the block rises 22dp
     * while fading in (opaque by 62% of the way, so its settling is seen), on Dial's own (.22, .61, .36, 1).
     */
    private void enter(final View v, int slot) {
        final float rise = dp(22);
        v.setAlpha(0f);
        v.setTranslationY(rise);
        final android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(520);
        a.setStartDelay(Math.max(0, Math.min(11, slot)) * 65L);
        a.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0.61f, 0.36f, 1f));
        a.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                float f = (Float) an.getAnimatedValue();
                v.setAlpha(Math.min(1f, f * 1.6f));
                v.setTranslationY((1f - f) * rise);
            }
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator an) { v.setAlpha(1f); v.setTranslationY(0f); }
        });
        a.start();
    }

    /**
     * rememberArtistStats: the artist's two counts as their badges show them. Subscribers are there from the page's
     * data (YouTube Music's), monthly listeners from the artist's header; each badge is up from the first frame with
     * a squiggle, and is given 10 seconds before it says "Failed to fetch." (a number that comes late still shows).
     * A tap on a failed badge looks again, with the squiggle shown at least 700ms.
     */
    private final class StatLook {
        private static final long TIMEOUT_MS = 10000L, RETRY_MIN_MS = 700L;
        final ArtistStatBadges.Badge subs, mon;
        final View col;
        final String id;
        private boolean retrying;
        private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        private final Runnable giveUp = new Runnable() { @Override public void run() { fail(); } };

        StatLook(View col, ArtistStatBadges row, long subscribers, String channelId) {
            this.col = col;
            this.id = channelId;
            boolean online = channelId != null;
            subs = row.add(R.drawable.ic_person, "", " subscribers");
            mon = row.add(R.drawable.ic_graphic_eq, "", " monthly listeners");
            if (subscribers > 0) subs.init(ArtistStatBadges.NUMBER, statCount(subscribers));
            else subs.init(online ? ArtistStatBadges.LOADING : ArtistStatBadges.GONE, null);
            mon.init(online ? ArtistStatBadges.LOADING : ArtistStatBadges.GONE, null);
            subs.setOnRetry(new Runnable() { @Override public void run() { retry(subs); } });
            mon.setOnRetry(new Runnable() { @Override public void run() { retry(mon); } });
            if (online) ui.postDelayed(giveUp, TIMEOUT_MS);
        }

        /** The artist's header, as it came: each number that is in it shows; what is not has failed. */
        void apply(InnerTube.Page page) {
            if (!alive(col)) return;
            if (page != null) {
                String m = InnerTube.monthlyListeners(page.raw);
                if (m != null) mon.set(ArtistStatBadges.NUMBER, m);
                String sc = InnerTube.subscriberCount(page.raw);
                if (sc != null && subs.state() != ArtistStatBadges.NUMBER) subs.set(ArtistStatBadges.NUMBER, sc);
            }
            fail();
        }

        /** The lookup is over (or out of time): a badge still looking says it failed. */
        void fail() {
            if (!alive(col)) return;
            ui.removeCallbacks(giveUp);
            if (subs.state() == ArtistStatBadges.LOADING) subs.set(ArtistStatBadges.FAILED, null);
            if (mon.state() == ArtistStatBadges.LOADING) mon.set(ArtistStatBadges.FAILED, null);
        }

        private void retry(ArtistStatBadges.Badge b) {
            if (retrying || b.state() != ArtistStatBadges.FAILED || id == null) return;
            retrying = true;
            b.set(ArtistStatBadges.LOADING, null);
            final long t0 = System.currentTimeMillis();
            ui.removeCallbacks(giveUp);
            ui.postDelayed(giveUp, TIMEOUT_MS);
            InnerTube.browseAsync(id, null, new YtMusic.Cb<InnerTube.Page>() {
                @Override public void onResult(final InnerTube.Page page) { later(t0, page); }
                @Override public void onError(Exception ex) { later(t0, null); }
            });
        }

        private void later(long t0, final InnerTube.Page page) {
            long wait = Math.max(0L, RETRY_MIN_MS - (System.currentTimeMillis() - t0));
            ui.postDelayed(new Runnable() {
                @Override public void run() { retrying = false; apply(page); }
            }, wait);
        }
    }

    /** "180K", "3.75M": a count to three figures, without a tail of zeros. */
    private static String statCount(long n) {
        double v; String unit;
        if (n >= 1000000L) { v = n / 1000000d; unit = "M"; }
        else if (n >= 1000L) { v = n / 1000d; unit = "K"; }
        else return String.valueOf(n);
        String t = v >= 100 ? String.format(java.util.Locale.US, "%.0f", v)
                : v >= 10 ? String.format(java.util.Locale.US, "%.1f", v)
                : String.format(java.util.Locale.US, "%.2f", v);
        if (t.indexOf('.') >= 0) t = t.replaceAll("0+$", "").replaceAll("\\.$", "");
        return t + unit;
    }

    /** Dial's type scale: weight as a number, tracking in em. */
    private Typeface weight(int w) { return Fonts.of(act, w); }

    private TextView tv(String t, float sp, int color, int w, float trackingEm) {
        TextView v = new TextView(act);
        v.setText(ColorUtil.clean(t));
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setTypeface(weight(w));
        v.setLetterSpacing(trackingEm);
        v.setIncludeFontPadding(false);
        return v;
    }

    /** headlineMedium: 22sp W700, -0.4sp; 16 in from the sides, 10 above, 8 below; "Show all" in the accent. */
    private void heading(LinearLayout target, String title, final View.OnClickListener showAll,
                         final List<PaletteUser> users, ArtistParts.Palette pal) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(10), dp(16), dp(8));
        TextView t = tv(title, 22, Color.WHITE, 700, -0.018f);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (showAll != null) {
            final TextView all = tv("Show all", 14, Color.WHITE, 500, 0f);
            all.setPadding(dp(12), dp(4), 0, dp(4));
            all.setOnClickListener(showAll);
            users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { all.setTextColor(p.accent); } });
            all.setTextColor(pal.accent);
            row.addView(all, new LinearLayout.LayoutParams(-2, -2));
        }
        target.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private ImageView artView(final List<PaletteUser> users, ArtistParts.Palette pal, float radiusDp) {
        final ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(pal.elevated);
        round(art, dp(radiusDp));
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { art.setBackgroundColor(p.elevated); } });
        return art;
    }

    /** One capsule of header glass; [wPx] by [hPx] with a centred icon. */
    private View glassBox(int icon, int wPx, int hPx, float iconDp, View.OnClickListener click) {
        FrameLayout f = new GlassHolder(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(hPx / d / 2f, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        f.addView(iv, new FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER));
        f.setOnClickListener(click);
        f.setLayoutParams(new LinearLayout.LayoutParams(wPx, hPx));
        return f;
    }

    /**
     * Shuffle (icon only), the round Search and Play, one 50dp row 24dp in from the sides: Play keeps half of
     * it, Shuffle takes what the circle and the two 12dp gaps leave. Play is the page's accent at 70%, white.
     */
    /** What an album or playlist page does with the text typed into its search. */
    private interface TrackFilter { void query(String q); }

    private View artistControls(final LinearLayout col, final List<Song> songs, final List<PaletteUser> users, ArtistParts.Palette pal) {
        return artistControls(col, songs, users, pal, null);
    }

    /**
     * The Search circle opens out into a field in the place of Shuffle / Search / Play and the track rows narrow
     * to what is typed (the original's DetailSearchField); the cross puts the row back.
     */
    private void openTrackSearch(final LinearLayout holder, final View controlsRow, final TrackFilter filter) {
        final android.view.inputmethod.InputMethodManager imm =
                (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        // the same room above and below as the row it stands in for, or what follows climbs over the field
        box.setPadding(dp(24), controlsRow.getPaddingTop(), dp(24), controlsRow.getPaddingBottom());
        final android.widget.EditText field = new android.widget.EditText(act);
        field.setHint("Search");
        field.setHintTextColor(0x88FFFFFF);
        field.setTextColor(Color.WHITE);
        field.setTextSize(16);
        field.setTypeface(Fonts.of(act, 400));
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        field.setPadding(dp(18), 0, dp(18), 0);
        GradientDrawable fb = new GradientDrawable();
        fb.setCornerRadius(dp(25));
        fb.setColor(0x24FFFFFF);
        fb.setStroke(dp(1), 0x1FFFFFFF);
        field.setBackground(fb);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence x, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence x, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable e) { filter.query(e.toString().trim().toLowerCase(java.util.Locale.getDefault())); }
        });
        field.setOnEditorActionListener(new android.widget.TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(android.widget.TextView v, int id, android.view.KeyEvent ev) {
                if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
                return true;
            }
        });
        box.addView(field, new LinearLayout.LayoutParams(0, dp(50), 1f));
        View close = glassBox(R.drawable.ic_close, dp(50), dp(50), 20, new View.OnClickListener() {
            @Override public void onClick(final View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
                field.setText("");
                filter.query("");
                box.animate().alpha(0f).scaleX(0.4f).setDuration(180).withEndAction(new Runnable() {
                    @Override public void run() {
                        holder.removeView(box);
                        controlsRow.setVisibility(View.VISIBLE);
                        controlsRow.setAlpha(0f);
                        controlsRow.animate().alpha(1f).setDuration(180).start();
                    }
                }).start();
            }
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(50), dp(50));
        cp.leftMargin = dp(12);
        box.addView(close, cp);
        box.setAlpha(0f);
        box.setScaleX(0.4f);
        box.setPivotX(dp(24 + 12 + 50));
        holder.addView(box, new LinearLayout.LayoutParams(-1, -2));
        if (filter instanceof OpeningFilter) ((OpeningFilter) filter).opened();
        controlsRow.animate().alpha(0f).setDuration(140).withEndAction(new Runnable() {
            @Override public void run() { controlsRow.setVisibility(View.GONE); }
        }).start();
        box.animate().alpha(1f).scaleX(1f).setDuration(240).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        field.requestFocus();
        field.postDelayed(new Runnable() {
            @Override public void run() { if (imm != null) imm.showSoftInput(field, 0); }
        }, 120);
    }

    /** A search that also wants to know when its field has opened. */
    private abstract static class OpeningFilter implements TrackFilter { abstract void opened(); }

    /** Lower case, and Arabic without its marks, with the letters people type either way made one. */
    private static String fold(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(java.util.Locale.getDefault());
        StringBuilder b = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ((ch >= '\u064B' && ch <= '\u065F') || ch == '\u0670' || ch == '\u0640') continue;
            if (ch == '\u0623' || ch == '\u0625' || ch == '\u0622') ch = '\u0627';
            else if (ch == '\u0629') ch = '\u0647';
            else if (ch == '\u0649') ch = '\u064A';
            b.append(ch);
        }
        return b.toString();
    }

    /**
     * The artist page's search: the field takes the controls' place and docks under the top bar, the rest of
     * the page steps aside, and the artist's matching songs are listed - those on the page at once, then
     * whatever YouTube Music finds of theirs for the same words.
     */
    private OpeningFilter artistSearch(final LinearLayout col, final LinearLayout topBox, final LinearLayout controlsBox,
                                       final String artist, final List<Song> loaded, final ArtistParts.Palette pal) {
        final LinearLayout results = new LinearLayout(act);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(dp(16), 0, dp(16), dp(160));
        results.setMinimumHeight(act.getResources().getDisplayMetrics().heightPixels);   // room to stay docked
        results.setVisibility(View.GONE);
        final java.util.LinkedHashMap<View, Integer> hidden = new java.util.LinkedHashMap<View, Integer>();
        final String[] typed = {""};
        final Runnable[] pending = {null};
        return new OpeningFilter() {
            @Override void opened() {
                controlsBox.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (!(col.getParent() instanceof ScrollView)) return;
                        ((ScrollView) col.getParent()).smoothScrollTo(0, Math.max(0, topBox.getTop() - insetTop - dp(66)));
                    }
                }, 260);
            }

            @Override public void query(final String q) {
                if (q.equals(typed[0])) return;
                typed[0] = q;
                if (pending[0] != null) results.removeCallbacks(pending[0]);
                pending[0] = null;
                if (q.length() == 0) {
                    results.setVisibility(View.GONE);
                    results.removeAllViews();
                    for (java.util.Map.Entry<View, Integer> h : hidden.entrySet()) h.getKey().setVisibility(h.getValue().intValue());
                    hidden.clear();
                    return;
                }
                if (results.getParent() == null) topBox.addView(results, new LinearLayout.LayoutParams(-1, -2));
                for (int i = 0; i < topBox.getChildCount(); i++) {
                    View v = topBox.getChildAt(i);
                    if (v != controlsBox && v != results) hide(v);
                }
                for (int i = col.indexOfChild(topBox) + 1; i < col.getChildCount(); i++) hide(col.getChildAt(i));
                results.setVisibility(View.VISIBLE);
                final String want = fold(q);
                final List<Song> found = new ArrayList<Song>();
                for (int i = 0; i < loaded.size(); i++) {
                    if (fold(loaded.get(i).title).contains(want)) found.add(loaded.get(i));
                }
                show(found, true);
                pending[0] = new Runnable() {
                    @Override public void run() {
                        YtMusic.searchAsync(artist + " " + q, new YtMusic.SearchCb() {
                            @Override public void onResult(List<Song> more) {
                                if (!q.equals(typed[0]) || !alive(col)) return;
                                java.util.HashSet<String> seen = new java.util.HashSet<String>();
                                for (int i = 0; i < found.size(); i++) seen.add(fold(found.get(i).title));
                                for (int i = 0; i < more.size(); i++) {
                                    Song s = more.get(i);
                                    if (!fold(s.artist).contains(fold(artist)) || !fold(s.title).contains(want)) continue;
                                    if (seen.add(fold(s.title))) found.add(s);
                                }
                                show(found, false);
                            }
                            @Override public void onError(Exception ex) {
                                if (q.equals(typed[0]) && alive(col)) show(found, false);
                            }
                        });
                    }
                };
                results.postDelayed(pending[0], 350);
            }

            private void hide(View v) {
                if (!hidden.containsKey(v)) hidden.put(v, Integer.valueOf(v.getVisibility()));
                v.setVisibility(View.GONE);
            }

            private void show(List<Song> list, boolean searching) {
                results.removeAllViews();
                List<Song> snap = new ArrayList<Song>(list);
                List<PaletteUser> own = new ArrayList<PaletteUser>();     // redrawn on every letter: not kept by the page
                for (int i = 0; i < snap.size(); i++) results.addView(compactRow(snap.get(i), snap, i, own, pal));
                if (searching || snap.isEmpty()) {
                    TextView note = tv(searching ? "Searching\u2026" : "No songs found.", 14, 0x99FFFFFF, 400, 0f);
                    note.setGravity(Gravity.CENTER);
                    note.setPadding(0, dp(18), 0, dp(18));
                    results.addView(note, new LinearLayout.LayoutParams(-1, -2));
                }
            }
        };
    }

    private static boolean matches(Song s, String q) {
        if (q == null || q.length() == 0) return true;
        String t = s.title == null ? "" : s.title.toLowerCase(java.util.Locale.getDefault());
        String a = s.artist == null ? "" : s.artist.toLowerCase(java.util.Locale.getDefault());
        return t.contains(q) || a.contains(q);
    }

    private View artistControls(final LinearLayout col, final List<Song> songs, final List<PaletteUser> users, ArtistParts.Palette pal, final TrackFilter filter) {
        int sw = act.getResources().getDisplayMetrics().widthPixels;
        int width = sw - dp(48), gap = dp(12), circle = dp(50);
        int playW = (width - gap) / 2;
        int shuffleW = Math.max(0, width - playW - circle - 2 * gap);
        final LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), 0, dp(24), dp(22));
        row.addView(glassBox(R.drawable.ic_shuffle, shuffleW, circle, 22, new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(true); hub.playList(new ArrayList<Song>(songs), (int) (Math.random() * songs.size())); }
        }));
        View se = glassBox(R.drawable.ic_search, circle, circle, 20, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (filter != null) { Haptics.play(v, Haptics.Haptic.TAP); openTrackSearch(col, row, filter); return; }
                View c = col;
                while (c != null && !(c instanceof ScrollView)) c = c.getParent() instanceof View ? (View) c.getParent() : null;
                if (c instanceof ScrollView) {
                    LinearLayout inner = (LinearLayout) ((ScrollView) c).getChildAt(0);
                    ((ScrollView) c).smoothScrollTo(0, inner.getHeight() / 2);
                }
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(circle, circle);
        sp.leftMargin = gap;
        row.addView(se, sp);

        final LinearLayout play = new LinearLayout(act);
        play.setOrientation(LinearLayout.HORIZONTAL);
        play.setGravity(Gravity.CENTER);
        ImageView pi = new ImageView(act);
        pi.setImageResource(R.drawable.ic_play);
        pi.setColorFilter(Color.WHITE);
        play.addView(pi, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView pt = tv("Play", 16, Color.WHITE, 600, -0.0125f);
        LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(-2, -2);
        ptp.leftMargin = dp(8);
        play.addView(pt, ptp);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(25));
        play.setBackground(fill);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { fill.setColor((p.accent & 0x00FFFFFF) | 0xB3000000); } });
        fill.setColor((pal.accent & 0x00FFFFFF) | 0xB3000000);
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.RESUME); hub.setShuffle(false); hub.playList(new ArrayList<Song>(songs), 0); }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(playW, circle);
        lp.leftMargin = gap;
        row.addView(play, lp);
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** TopReleaseCard: a white-veil panel, 28dp corners; the sleeve, what it is, its title, "Recent Album". */
    private View releaseCard(LinearLayout col, final YtMusic.Entity al, List<PaletteUser> users, ArtistParts.Palette pal) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setCornerRadius(dp(28));
        bgd.setColor(0x12FFFFFF);
        bgd.setStroke(dp(1), 0x1AFFFFFF);
        card.setBackground(bgd);
        final ImageView art = artView(users, pal, 12);
        final GradientDrawable cardBg = bgd;
        GradientDrawable edge = new GradientDrawable();
        edge.setCornerRadius(dp(12));
        edge.setColor(Color.TRANSPARENT);
        edge.setStroke(dp(1), 0x37FFFFFF);
        art.setForeground(edge);
        // the card wears its own sleeve's colour
        img(al.thumb, ArtLoader.S_ROW, art, new Runnable() {
            @Override public void run() {
                if (!(art.getTag() instanceof Bitmap)) return;
                int c = ArtistParts.paletteOf((Bitmap) art.getTag()).elevated;
                cardBg.setColor((c & 0x00FFFFFF) | 0xE6000000);
            }
        });
        card.addView(art, new LinearLayout.LayoutParams(dp(88), dp(88)));
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14), 0, 0, 0);
        TextView kind = tv(al.sub == null ? "Album" : al.sub.replace("\u2022", "\u00B7"), 14, 0xCCFFFFFF, 400, 0f);
        kind.setSingleLine(true); kind.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(kind);
        TextView t = tv(al.name, 20, Color.WHITE, 700, -0.015f);
        t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t);
        String k = al.sub == null ? "" : al.sub.toLowerCase();
        String label = k.contains("single") ? "Recent Single" : k.matches(".*\\bep\\b.*") ? "Recent EP" : "Recent Album";
        TextView lb = tv(label, 14, 0xCCFFFFFF, 400, 0f);
        lb.setSingleLine(true);
        tx.addView(lb);
        card.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        // the library button: a 40dp veil circle holding the original's follow glyph (a plus that turns green,
        // folds into a tick with its ring of sparks, and settles to white)
        final FollowGlyphView lib = new FollowGlyphView(act);
        GradientDrawable lb2 = new GradientDrawable();
        lb2.setShape(GradientDrawable.OVAL);
        lb2.setColor(0x12FFFFFF);
        lb2.setStroke(dp(1), 0x1AFFFFFF);
        lib.setBackground(lb2);
        final boolean[] saved = {YtStore.isSaved(act, al)};
        lib.setFollowed(saved[0], false);
        lib.setContentDescription(saved[0] ? "Remove from library" : "Add to library");
        lib.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saved[0] = YtStore.toggleSaved(act, al);
                Haptics.play(v, saved[0] ? Haptics.Haptic.TOGGLE_ON : Haptics.Haptic.TOGGLE_OFF);
                lib.setFollowed(saved[0], true);
                lib.setContentDescription(saved[0] ? "Remove from library" : "Add to library");
            }
        });
        LinearLayout.LayoutParams libp = new LinearLayout.LayoutParams(dp(40), dp(40));
        libp.leftMargin = dp(10);
        card.addView(lib, libp);
        card.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openAlbum(al); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), 0, dp(16), dp(22));
        col.addView(card, lp);
        return card;
    }

    /** CompactSongRow: 48dp art (7dp corners), 12dp, title 16sp W600 / artist 14sp, the more button. */
    private View compactRow(final Song s, final List<Song> queue, final int index, final List<PaletteUser> users, ArtistParts.Palette pal) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));
        ImageView art = artView(users, pal, 7);
        img(s.thumbUrl, ArtLoader.S_ROW, art, null);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(48), dp(48));
        ap.rightMargin = dp(12);
        row.addView(art, ap);
        ArtLoader.shape(art, s.thumbUrl);
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        final TextView t = tv(s.title, 16, Color.WHITE, 600, -0.0125f);
        t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
        Song cur = hub.current();
        final boolean isCur = cur != null && cur.id == s.id;
        if (isCur) {
            users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { t.setTextColor(p.accent); } });
            t.setTextColor(pal.accent);
        }
        TextView a = tv(s.artist == null ? "" : s.artist, 14, 0xCCFFFFFF, 400, 0f);
        a.setSingleLine(true); a.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t); tx.addView(a);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView more = new ImageView(act);
        more.setImageResource(R.drawable.ic_more_vert);
        more.setColorFilter(0xCCFFFFFF);
        more.setPadding(dp(10), dp(10), dp(10), dp(10));
        row.addView(more, new LinearLayout.LayoutParams(dp(40), dp(40)));
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.songMore(s, v); } });
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hub.setShuffle(false); hub.playList(new ArrayList<Song>(queue), index); }
        });
        return row;
    }

    /** Top songs: columns of four, 88% of the page wide (400dp at most), 12dp apart, snapping; twenty at most. */
    private View topSongs(final List<Song> songs, List<PaletteUser> users, ArtistParts.Palette pal) {
        final HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        int sw = act.getResources().getDisplayMetrics().widthPixels;
        final int colW = Math.min(Math.round(sw * 0.88f), dp(400));
        final int step = colW + dp(12);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final List<Song> top = new ArrayList<Song>(songs.subList(0, Math.min(20, songs.size())));
        for (int start = 0; start < top.size(); start += 4) {
            LinearLayout group = new LinearLayout(act);
            group.setOrientation(LinearLayout.VERTICAL);
            for (int i = start; i < Math.min(top.size(), start + 4); i++) group.addView(compactRow(top.get(i), top, i, users, pal));
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(colW, -2);
            if (start + 4 < top.size()) gp.rightMargin = dp(12);
            row.addView(group, gp);
        }
        hs.addView(row);
        hs.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent ev) {
                if (ev.getAction() == android.view.MotionEvent.ACTION_UP || ev.getAction() == android.view.MotionEvent.ACTION_CANCEL) {
                    hs.postDelayed(new Runnable() {
                        @Override public void run() { hs.smoothScrollTo(Math.round(hs.getScrollX() / (float) step) * step, 0); }
                    }, 60);
                }
                return false;
            }
        });
        return hs;
    }

    /** What a shelf card needs, whether it came from an album list or from the artist's own page. */
    private static final class Tile {
        String title, sub, thumb;
        boolean wide;
        Runnable open;
        /** An artist card: a circle, the name centred under it; [photoOf] + [photoTitles] look up the artist's own photo. */
        boolean round;
        String photoOf;
        List<String> photoTitles;
    }

    /** SectionCard: square art with 10dp corners, 8dp, title 16sp W600, subtitle 14sp - one line each. */
    private View tileView(final Tile t, int widthPx, int heightPx, List<PaletteUser> users, ArtistParts.Palette pal) {
        LinearLayout cell = new LinearLayout(act);
        cell.setOrientation(LinearLayout.VERTICAL);
        final ImageView art = artView(users, pal, t.round ? widthPx / (float) dp(1) / 2f : 10);
        img(t.thumb, ArtLoader.S_TILE, art, null);
        if (t.round && t.photoOf != null) {
            ArtistPhotos.find(t.photoOf, t.photoTitles, new ArtistPhotos.Cb() {
                @Override public void onPhoto(String url) {
                    if (url != null) img(ArtistPhotos.squareAt(url, 500), ArtLoader.S_TILE, art, null);
                }
            });
        }
        cell.addView(art, new LinearLayout.LayoutParams(widthPx, heightPx));
        TextView a = tv(t.title, 16, Color.WHITE, 600, -0.0125f);
        a.setSingleLine(true); a.setEllipsize(TextUtils.TruncateAt.END);
        if (t.round) a.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(widthPx, -2);
        tp.topMargin = dp(8);
        cell.addView(a, tp);
        TextView b = tv(t.sub == null ? "" : t.sub, 14, 0xCCFFFFFF, 400, 0f);
        b.setSingleLine(true); b.setEllipsize(TextUtils.TruncateAt.END);
        if (t.round) b.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.addView(b, new LinearLayout.LayoutParams(widthPx, -2));
        cell.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (t.open != null) t.open.run(); } });
        return cell;
    }

    /** The names in a song's artist line: "A, B & C" and "A feat. B" are separate artists; "Simon & Garfunkel" is one. */
    private static List<String> artistNames(String line) {
        List<String> out = new ArrayList<String>();
        if (line == null) return out;
        String clean = ColorUtil.clean(line);
        if (clean == null) return out;
        String[] parts = clean.split("\\s*,\\s*|\\s+(?:feat\\.?|ft\\.?|featuring)\\s+", -1);
        boolean list = parts.length > 1;
        for (int i = 0; i < parts.length; i++) {
            String[] sub = list && i == parts.length - 1 ? parts[i].split("\\s+&\\s+", -1) : new String[]{parts[i]};
            for (int j = 0; j < sub.length; j++) {
                String n = sub[j].trim();
                if (n.length() > 0) out.add(n);
            }
        }
        return out;
    }

    /**
     * Apple Music's "The artists on this list": under a playlist's songs, a shelf of round artist cards - the
     * artists of its songs, the ones with most songs first. A card opens that artist's page; "Show all" past five.
     */
    private void artistsOnList(LinearLayout target, List<Song> songs, final List<PaletteUser> users,
                               ArtistParts.Palette pal, final View col, int[] washRef) {
        final java.util.LinkedHashMap<String, Tile> byKey = new java.util.LinkedHashMap<String, Tile>();
        final java.util.HashMap<String, Integer> counts = new java.util.HashMap<String, Integer>();
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            List<String> names = artistNames(s.artist);
            for (int k = 0; k < names.size(); k++) {
                final String name = names.get(k);
                String key = name.toLowerCase(java.util.Locale.getDefault());
                Tile t = byKey.get(key);
                if (t == null) {
                    t = new Tile();
                    t.title = name;
                    t.sub = "Artist";
                    t.round = true;
                    t.photoOf = name;
                    t.photoTitles = new ArrayList<String>();
                    t.open = new Runnable() {
                        @Override public void run() {
                            YtMusic.findArtistAsync(name, new YtMusic.Cb<YtMusic.Entity>() {
                                @Override public void onResult(YtMusic.Entity found) { if (alive(col)) openArtist(found); }
                                @Override public void onError(Exception ex) { if (alive(col)) Notice.show(act, "Couldn't find this artist."); }
                            });
                        }
                    };
                    byKey.put(key, t);
                    counts.put(key, Integer.valueOf(0));
                }
                counts.put(key, Integer.valueOf(counts.get(key).intValue() + 1));
                if (t.thumb == null && s.thumbUrl != null && s.thumbUrl.trim().length() > 0) t.thumb = s.thumbUrl;
                if (s.title != null && t.photoTitles.size() < 12) t.photoTitles.add(s.title);
            }
        }
        if (byKey.isEmpty()) return;
        List<String> keys = new ArrayList<String>(byKey.keySet());
        java.util.Collections.sort(keys, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) { return counts.get(b).intValue() - counts.get(a).intValue(); }
        });
        List<Tile> tiles = new ArrayList<Tile>();
        for (int i = 0; i < keys.size(); i++) tiles.add(byKey.get(keys.get(i)));
        artistShelf(target, "The artists on this list", tiles, users, pal, washRef, new int[]{0});
    }

    /** An artist shelf: 22dp above, the heading, five 150dp cards 14dp apart, "Show all" past five. */
    private void artistShelf(LinearLayout target, final String title, final List<Tile> tiles,
                             final List<PaletteUser> users, final ArtistParts.Palette pal, final int[] washRef, int[] slotRef) {
        if (tiles.isEmpty()) return;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(22), 0, 0);
        boolean more = tiles.size() > 5;
        heading(box, title, more ? new View.OnClickListener() {
            @Override public void onClick(View v) { openTileGrid(title, tiles, washRef[0]); }
        } : null, users, pal);
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int n = Math.min(5, tiles.size());
        for (int i = 0; i < n; i++) {
            Tile t = tiles.get(i);
            int w = t.wide ? dp(240) : dp(150), h = t.wide ? dp(135) : dp(150);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            if (i < n - 1) cp.rightMargin = dp(14);
            row.addView(tileView(t, w, h, users, pal), cp);
        }
        hs.addView(row);
        box.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        target.addView(box, new LinearLayout.LayoutParams(-1, -2));
        enter(box, slotRef[0]++);
    }

    /** "Show all": every card of the shelf in a grid, two across, on the page's own colour. */
    private void openTileGrid(String title, List<Tile> tiles, int wash) {
        final GradientDrawable[] bg = new GradientDrawable[1];
        LinearLayout col = newLayer(null, bg);
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
        final List<PaletteUser> none = new ArrayList<PaletteUser>();
        final ArtistParts.Palette pal = new ArtistParts.Palette();
        View top = new View(act);
        col.addView(top, new LinearLayout.LayoutParams(-1, insetTop + dp(64)));
        TextView t = tv(title, 22, Color.WHITE, 700, -0.018f);
        t.setPadding(dp(16), dp(10), dp(16), dp(12));
        col.addView(t, new LinearLayout.LayoutParams(-1, -2));
        int sw = act.getResources().getDisplayMetrics().widthPixels;
        int cell = (sw - dp(32) - dp(14)) / 2;
        for (int i = 0; i < tiles.size(); i += 2) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(dp(16), 0, dp(16), dp(20));
            for (int j = i; j < Math.min(tiles.size(), i + 2); j++) {
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(cell, -2);
                if (j == i) cp.rightMargin = dp(14);
                row.addView(tileView(tiles.get(j), cell, cell, none, pal), cp);
            }
            col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    /** AboutSection: "About the artist" 16sp W600, the text 16sp W500 in three lines with More. */
    private void aboutSection(LinearLayout col, String about, final List<PaletteUser> users, ArtistParts.Palette pal) {
        aboutSection(col, about, users, pal, "About the artist", 16, 28);
    }

    private void aboutSection(LinearLayout col, String about, final List<PaletteUser> users, ArtistParts.Palette pal,
                              String heading, int gutterDp, int topDp) {
        boolean hasText = about != null && about.trim().length() > 0;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(topDp), 0, 0);
        TextView h = tv(heading, 16, Color.WHITE, 600, -0.0125f);
        h.setPadding(dp(gutterDp), dp(2), dp(gutterDp), dp(6));
        box.addView(h, new LinearLayout.LayoutParams(-1, -2));
        if (hasText) {
            final TextView body = tv(about.trim(), 16, 0xCCFFFFFF, 500, 0f);
            body.setMaxLines(3);
            body.setEllipsize(TextUtils.TruncateAt.END);
            body.setPadding(dp(gutterDp), 0, dp(gutterDp), 0);
            // the text sits in a clipping frame whose height is what animates (Compose's animateContentSize)
            final FrameLayout clip = new FrameLayout(act);
            clip.setClipChildren(true);
            clip.addView(body, new FrameLayout.LayoutParams(-1, -2));
            box.addView(clip, new LinearLayout.LayoutParams(-1, -2));
            final TextView toggle = tv("More", 14, pal.accent, 500, 0f);
            toggle.setPadding(dp(gutterDp), dp(4), dp(gutterDp), dp(4));
            toggle.setVisibility(View.GONE);
            users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p) { toggle.setTextColor(p.accent); } });
            box.addView(toggle, new LinearLayout.LayoutParams(-2, -2));
            final boolean[] open = {false};
            final android.animation.ValueAnimator[] running = new android.animation.ValueAnimator[1];
            View.OnClickListener flip = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    // from wherever the frame is now (a tap mid-way turns it round), to the height the text will have
                    final int from = clip.getHeight();
                    if (running[0] != null) running[0].cancel();
                    open[0] = !open[0];
                    body.setMaxLines(open[0] ? Integer.MAX_VALUE : 3);
                    toggle.setText(open[0] ? "Less" : "More");
                    int w = clip.getWidth();
                    if (from <= 0 || w <= 0 || AppSettings.reduceNow) {
                        clip.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                        clip.requestLayout();
                        return;
                    }
                    body.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    final int to = body.getMeasuredHeight();
                    final ViewGroup.LayoutParams lp = clip.getLayoutParams();
                    lp.height = from;
                    clip.setLayoutParams(lp);
                    android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(0f, 1f);
                    va.setDuration(560);
                    va.setInterpolator(new SpringInterpolator(1f, 400f, 560));      // spring(), StiffnessMediumLow
                    va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(android.animation.ValueAnimator an) {
                            float f = (Float) an.getAnimatedValue();
                            lp.height = Math.round(from + (to - from) * f);
                            clip.setLayoutParams(lp);
                        }
                    });
                    va.addListener(new android.animation.AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(android.animation.Animator an) {
                            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                            clip.setLayoutParams(lp);
                        }
                        @Override public void onAnimationCancel(android.animation.Animator an) { }
                    });
                    running[0] = va;
                    va.start();
                }
            };
            toggle.setOnClickListener(flip);
            body.setOnClickListener(flip);
            // "More" only where the clipped text really lost something.
            body.post(new Runnable() {
                @Override public void run() {
                    android.text.Layout l = body.getLayout();
                    if (l != null && l.getLineCount() > 0 && l.getEllipsisCount(l.getLineCount() - 1) > 0) toggle.setVisibility(View.VISIBLE);
                }
            });
        }
        col.addView(box, new LinearLayout.LayoutParams(-1, -2));
        box.setVisibility(hasText ? View.VISIBLE : View.GONE);
    }

    public void openArtist(final YtMusic.Entity e) {
        if (!quietOpen) YtStore.noteOpened(act, e);
        final GradientDrawable[] bg = new GradientDrawable[1];
        final List<Song> loaded = new ArrayList<Song>();
        final StatLook[] lookRef = new StatLook[1];
        starArtist = e;
        radioClick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (loaded.isEmpty()) return;
                hub.setShuffle(true);
                hub.playList(new ArrayList<Song>(loaded), (int) (Math.random() * loaded.size()));
            }
        };
        final LinearLayout col = newLayer(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String[] labels = {"Shuffle play", "Share"};
                int[] icons = {R.drawable.ic_shuffle, R.drawable.ic_share};
                GlassMenu.show(act, v, labels, icons, new GlassMenu.Pick() {
                    @Override public void onPick(int i) {
                        if (i == 0) { if (!loaded.isEmpty()) { hub.setShuffle(true); hub.playList(new ArrayList<Song>(loaded), 0); } }
                        else shareText(e.name + (e.url != null ? "\n" + e.url : ""));
                    }
                });
            }
        }, bg);
        col.setBackgroundColor(Color.TRANSPARENT);
        registerRefresh(col, new Runnable() { @Override public void run() { openArtist(e); } }, true);

        // the page's palette, re-read from every picture the hero shows
        final ArtistParts.Palette pal = new ArtistParts.Palette();
        tintRefresh(col, pal);
        final List<PaletteUser> users = new ArrayList<PaletteUser>();
        final int[] washRef = {Color.BLACK};
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
        // Settings > Artist ambient background: the page takes the artist photo's wash as its colour, the way the
        // original's artist page does (palette.wash behind the whole page, the photo's foot dissolving into it).
        final boolean washOn = AppSettings.flag(act, AppSettings.ARTIST_AMBIENT, true);
        final int[] pageCol = {Color.BLACK};

        final int sw = act.getResources().getDisplayMetrics().widthPixels;
        final int heroH = Math.round(sw / 0.95f);          // ARTIST_PHOTO_RATIO
        // The list item is the art's height less 20dp (44 drop, 64 lift); the picture runs on under what follows.
        final FrameLayout head = new FrameLayout(act);
        head.setClipChildren(false);
        final ImageView pic = new ImageView(act);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.setBackgroundColor(pal.elevated);
        head.addView(pic, new FrameLayout.LayoutParams(-1, heroH));
        // Apple Music's moving artist cover: a silent loop over the photo, under the foot and the name.
        final ArtistMotionView motion = new ArtistMotionView(act);
        head.addView(motion, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.SoftFoot soft = new ArtistParts.SoftFoot(act);
        head.addView(soft, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.FootFade fade = new ArtistParts.FootFade(act, !washOn);   // wash on: the original's foot, ending on the wash
        head.addView(fade, new FrameLayout.LayoutParams(-1, heroH));
        // displayLarge: 34sp W800, -0.8sp; centred, two lines at most, 24dp in; the name rests on the foot
        final TextView name = tv(e.name, 34, Color.WHITE, 800, -0.024f);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(24), dp(14), dp(24), dp(7));
        head.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        // The artist's own title logo (Apple Music's artistLogo) stands in for the name once it has loaded;
        // an artist with none keeps the plain name. nameShow / logoIn are read by dockUpdate below.
        final float[] nameShow = {1f};
        final float[] logoIn = {0f};
        final ImageView logoView = new ImageView(act);
        logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        logoView.setAlpha(0f);
        logoView.setVisibility(View.GONE);
        FrameLayout.LayoutParams logoLp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        logoLp.bottomMargin = dp(10);
        head.addView(logoView, logoLp);
        col.addView(head, new LinearLayout.LayoutParams(-1, heroH - dp(20)));
        col.setClipChildren(false);

        // The name docks in the top bar as the controls come up under it: it leaves its place in the header,
        // shrinks from displayLarge (34sp) to headlineMedium (22sp) and travels in beside the back button.
        final View layer = (View) col.getParent().getParent();
        final ScrollView scroller = (ScrollView) col.getParent();
        heroZoom(scroller, col, heroH, pic, motion, soft, fade);
        final TextView dockTitle = tv(e.name, 22, Color.WHITE, 700, -0.018f);
        dockTitle.setSingleLine(true);
        dockTitle.setEllipsize(TextUtils.TruncateAt.END);
        dockTitle.setAlpha(0f);
        final float startScale = 34f / 22f;
        final int dockLeft = dp(14 + 44 + 12);
        final int slotW = Math.max(dp(60), sw - dockLeft - dp(14 + 116 + 12));
        ((FrameLayout) layer).addView(dockTitle, new FrameLayout.LayoutParams(slotW, -2));
        dockTitle.setPivotX(0f);
        dockTitle.setPivotY(0f);
        final View[] dockRef = {head};
        final Runnable dockUpdate = new Runnable() {
            @Override public void run() {
                int sy = scroller.getScrollY();
                View ref = dockRef[0];
                int refTop = ref == head ? head.getBottom() : ref.getTop();
                float pinTop = insetTop + dp(8 + 44 + 6);
                float overshoot = pinTop - (refTop - sy);
                float range = dp(110);
                float prog = ref == head && head.getBottom() <= 0 ? 0f : Math.max(0f, Math.min(1f, (overshoot + range) / range));
                android.text.Layout lay = name.getLayout();
                TextView nm = name;
                motion.setOnScreen(sy < heroH - dp(40));       // scrolled off: the loop holds
                float lineLeft = lay == null ? nm.getPaddingLeft() : nm.getPaddingLeft() + lay.getLineLeft(0);
                float lineTop = nm.getPaddingTop();
                float natX = lineLeft, natY = head.getTop() + nm.getTop() + lineTop - sy;
                float barTop = insetTop + dp(8) + dp(22) - dockTitle.getHeight() / 2f;
                float handOver = Math.max(0f, Math.min(1f, prog / 0.25f));
                // the header's own copy
                nm.setPivotX(lineLeft);
                nm.setPivotY(lineTop);
                nm.setTranslationX((dockLeft - natX) * prog);
                nm.setTranslationY((barTop - natY) * prog);
                float k = 1f + (22f / 34f - 1f) * prog;
                nm.setScaleX(k); nm.setScaleY(k);
                // the two copies differ in weight and size, so they swap rather than cross-fade: shown together
                // half way they read as a doubled name
                boolean barCopy = prog >= 0.125f;
                nm.setAlpha(barCopy ? 0f : nameShow[0]);
                logoView.setAlpha(logoIn[0] * (1f - handOver));
                // the bar's copy: over it the whole way in, alone once it is there
                float sc = startScale + (1f - startScale) * prog;
                dockTitle.setScaleX(sc); dockTitle.setScaleY(sc);
                dockTitle.setTranslationX(natX + (dockLeft - natX) * prog);
                dockTitle.setTranslationY(natY + (barTop - natY) * prog);
                // under an artist's title logo the words fade in as the logo fades out
                dockTitle.setAlpha(logoIn[0] > 0f ? handOver : barCopy ? 1f : 0f);
            }
        };
        scroller.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy);
                dockUpdate.run();
            }
        });
        col.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or2, int ob) { dockUpdate.run(); }
        });
        final int[] slot = {0};

        // once the moving cover plays, the page takes its colours from the video, not the photo under it
        final Bitmap[] clip = {null};
        final Runnable repaint = new Runnable() {
            @Override public void run() {
                Bitmap b = clip[0] != null ? clip[0] : pic.getTag() instanceof Bitmap ? (Bitmap) pic.getTag() : null;
                if (b == null) return;
                ArtistParts.Palette np = ArtistParts.paletteOf(b);
                pal.wash = np.wash; pal.elevated = np.elevated; pal.accent = np.accent;
                if (washOn) {
                    // set together with the foot's wash below, so no seam shows between the photo and the page
                    washRef[0] = pal.wash;
                    pageCol[0] = pal.wash;
                    bg[0].setColors(new int[]{pal.wash, pal.wash, pal.wash});
                } else {
                    washRef[0] = Color.BLACK;
                    bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
                }
                fade.setWash(pal.wash);
                soft.setBitmap(b);
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
            }
        };
        motion.setOnFrame(new ArtistMotionView.OnFrame() {
            @Override public void onFrame(Bitmap frame) {
                if (!alive(col)) return;
                final int from = pal.wash;
                clip[0] = frame;
                repaint.run();
                // cross over from the photo's colour rather than jumping to the video's
                android.animation.ValueAnimator va = android.animation.ValueAnimator.ofObject(
                        new android.animation.ArgbEvaluator(), from, pal.wash);
                va.setDuration(450);
                va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                        int c = (Integer) a.getAnimatedValue();
                        if (washOn) bg[0].setColors(new int[]{c, c, c});
                        fade.setWash(c);
                    }
                });
                va.start();
            }
        });
        img(e.thumb, ArtLoader.S_BIG, pic, repaint);
        // seen before: the loop starts with the page instead of after the artist has been read and looked up again
        final String motionKey = "artist:" + (e.url != null ? e.url : e.name);
        if (AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true))) {
            String last = ArtistMotion.recall(act.getCacheDir(), motionKey);
            if (last != null) motion.start(last);
            else AlbumMotion.warm();
        }
        final View p = Skeletons.show(col, Skeletons.artist(act));

        YtMusic.artistAsync(e, new YtMusic.Cb<YtMusic.ArtistData>() {
            @Override public void onResult(final YtMusic.ArtistData a) {
                if (!alive(col)) return;
                col.removeView(p);
                ArtistCache.sync(act, a);
                String artistPhoto = a.thumb;
                if (artistPhoto == null || artistPhoto.trim().length() == 0) artistPhoto = e.thumb;
                if ((artistPhoto == null || artistPhoto.trim().length() == 0) && !a.songs.isEmpty()) artistPhoto = a.songs.get(0).thumbUrl;
                if (artistPhoto != null && artistPhoto.trim().length() > 0) img(artistPhoto, ArtLoader.S_BIG, pic, repaint);
                final boolean haveFallback = artistPhoto != null && artistPhoto.trim().length() > 0;
                // Dial's own artist photo: Apple Music's portrait, only when it provably is this artist.
                ArtistPhotos.find(e.name, ArtistPhotos.titlesOf(a.songs, a.albums), new ArtistPhotos.Cb() {
                    @Override public void onPhoto(String url) {
                        if (!alive(col)) return;
                        if (url != null) {
                            img(ArtistPhotos.squareAt(url, 1000), ArtLoader.S_BIG, pic, repaint);
                        } else if (!haveFallback) {
                            // No picture anywhere: close the empty hero so the page does not open on a void.
                            int h = dp(170);
                            ViewGroup.LayoutParams lp = head.getLayoutParams();
                            if (lp != null) { lp.height = h; head.setLayoutParams(lp); }
                            ViewGroup.LayoutParams pl = pic.getLayoutParams();
                            if (pl != null) { pl.height = h; pic.setLayoutParams(pl); }
                            soft.setVisibility(View.GONE);
                            fade.setVisibility(View.GONE);
                        }
                    }
                });
                // The artist's title logo, drawn in place of the name when Apple has one for this artist.
                final int logoPageW = sw;
                final int logoMaxH = Math.round(heroH * 0.30f);          // ARTIST_LOGO_MAX_HEIGHT
                ArtistLogo.keepIn(act.getCacheDir());
                ArtistLogo.find(e.name, ArtistPhotos.titlesOf(a.songs, a.albums), new ArtistLogo.Cb() {
                    @Override public void onLogo(Bitmap lb) {
                        if (lb == null || !alive(col) || lb.getWidth() <= 0 || lb.getHeight() <= 0) return;
                        float aspect = lb.getWidth() / (float) lb.getHeight();
                        int lw = Math.round(logoPageW * 0.82f);                  // ARTIST_LOGO_WIDTH
                        int lh = Math.round(lw / aspect);
                        if (lh > logoMaxH) { lh = logoMaxH; lw = Math.round(lh * aspect); }
                        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) logoView.getLayoutParams();
                        lp.width = Math.max(1, lw); lp.height = Math.max(1, lh);
                        logoView.setLayoutParams(lp);
                        logoView.setImageBitmap(lb);
                        logoView.setVisibility(View.VISIBLE);
                        // the logo fades in over the name rather than replacing it outright
                        android.animation.ValueAnimator fadeIn = android.animation.ValueAnimator.ofFloat(0f, 1f);
                        fadeIn.setDuration(320);
                        fadeIn.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                            @Override public void onAnimationUpdate(android.animation.ValueAnimator va) {
                                float v = ((Float) va.getAnimatedValue()).floatValue();
                                logoIn[0] = v;
                                nameShow[0] = 1f - v;
                                dockUpdate.run();
                            }
                        });
                        fadeIn.start();
                    }
                });
                // The moving cover: only where the person wants it, motion is not reduced, and the network is not
                // metered (unless they allowed it). Heavy, so it asks nothing until all of that is settled.
                if (AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                        && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true))) {
                    ArtistMotion.find(e.name, ArtistPhotos.titlesOf(a.songs, a.albums), new ArtistMotion.Cb() {
                        @Override public void onMotion(String hls) {
                            if (hls == null || !alive(col)) return;
                            ArtistMotion.remember(act.getCacheDir(), motionKey, hls);
                            motion.start(hls);
                        }
                    });
                } else {
                    MotionLog.add("artist " + e.name + ": not asked (covers " + AppSettings.flag(act, AppSettings.ARTIST_MOTION, true)
                            + ", reduce motion " + AppSettings.reduceMotion(act) + ", metered " + meteredNet() + ")");
                }
                List<Song> songs = a.songs;
                loaded.clear(); loaded.addAll(songs);
                // The top of the page (Play, the counts, the newest release, Top songs) keeps its place whether or
                // not the search behind it answered: what it left empty is filled from the artist's own page below.
                final LinearLayout topBox = new LinearLayout(act);
                topBox.setOrientation(LinearLayout.VERTICAL);
                topBox.setClipChildren(false);   // the count badges are lifted 10dp above their own row
                final LinearLayout controlsBox = new LinearLayout(act);
                controlsBox.setOrientation(LinearLayout.VERTICAL);
                topBox.addView(controlsBox, new LinearLayout.LayoutParams(-1, -2));
                // the counts under Play, an item of their own: they scroll on with the page
                ArtistStatBadges statRow = new ArtistStatBadges(act);
                topBox.addView(statRow, new LinearLayout.LayoutParams(-1, -2));
                lookRef[0] = new StatLook(col, statRow, a.subscribers, channelId(e.url));
                final LinearLayout releaseBox = new LinearLayout(act);
                releaseBox.setOrientation(LinearLayout.VERTICAL);
                topBox.addView(releaseBox, new LinearLayout.LayoutParams(-1, -2));
                final LinearLayout songsBox = new LinearLayout(act);
                songsBox.setOrientation(LinearLayout.VERTICAL);
                topBox.addView(songsBox, new LinearLayout.LayoutParams(-1, -2));
                col.addView(topBox, new LinearLayout.LayoutParams(-1, -2));
                final ArtistFill topFill = new ArtistFill() {
                    private boolean filled;
                    @Override public boolean needsAlbums() { return a.albums.isEmpty(); }
                    @Override public void songs(List<Song> list) {
                        if (filled || list.isEmpty()) return;
                        filled = true;
                        loaded.clear(); loaded.addAll(list);
                        artistControls(controlsBox, list, users, pal,
                                artistSearch(col, topBox, controlsBox, e.name, loaded, pal));
                        dockRef[0] = topBox;
                        heading(songsBox, "Top songs", null, users, pal);
                        songsBox.addView(topSongs(list, users, pal), new LinearLayout.LayoutParams(-1, -2));
                        enter(songsBox, slot[0]++);
                    }
                };
                if (!a.albums.isEmpty()) enter(releaseCard(releaseBox, a.albums.get(0), users, pal), slot[0]++);
                topFill.songs(songs);
                // shelves, then About closes the page
                final LinearLayout shelves = new LinearLayout(act);
                shelves.setOrientation(LinearLayout.VERTICAL);
                col.addView(shelves, new LinearLayout.LayoutParams(-1, -2));
                if (!a.albums.isEmpty()) {
                    List<Tile> tiles = new ArrayList<Tile>();
                    for (int i = 0; i < a.albums.size(); i++) {
                        final YtMusic.Entity al = a.albums.get(i);
                        Tile t = new Tile();
                        t.title = al.name; t.sub = al.sub; t.thumb = al.thumb;
                        t.open = new Runnable() { @Override public void run() { if (al.kind == YtMusic.Entity.ALBUM) openAlbum(al); else openArtist(al); } };
                        tiles.add(t);
                    }
                    artistShelf(shelves, "Albums", tiles, users, pal, washRef, slot);
                }
                final LinearLayout aboutBox = new LinearLayout(act);
                aboutBox.setOrientation(LinearLayout.VERTICAL);
                col.addView(aboutBox, new LinearLayout.LayoutParams(-1, -2));
                aboutSection(aboutBox, a.description, users, pal);
                enter(aboutBox, slot[0]++);
                addArtistExtras(col, shelves, e, users, pal, washRef, lookRef[0], slot, topFill);
                addConcertsShelf(col, shelves, e, users, pal, slot);
                dockUpdate.run();
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
            }
            @Override public void onError(Exception ex) {
                if (!alive(col)) return;
                col.removeView(p);
                YtMusic.ArtistData d = new YtMusic.ArtistData();
                d.name = e.name;
                d.thumb = e.thumb;
                onResult(d);
            }
        });
    }

    private View entityStrip(List<YtMusic.Entity> list) {
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < list.size(); i++) {
            final YtMusic.Entity e = list.get(i);
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.VERTICAL);
            ImageView art = new ImageView(act);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackgroundColor(0x22FFFFFF);
            round(art, dp(10));
            img(e.thumb, ArtLoader.S_TILE, art, null);
            cell.addView(art, new LinearLayout.LayoutParams(dp(150), dp(150)));
            TextView t = text(e.name, 13, Color.WHITE, false);
            t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(150), -2);
            tp.topMargin = dp(8);
            cell.addView(t, tp);
            TextView s = text(e.sub == null ? "" : e.sub, 12, 0x99FFFFFF, false);
            s.setSingleLine(true); s.setEllipsize(TextUtils.TruncateAt.END);
            cell.addView(s, new LinearLayout.LayoutParams(dp(150), -2));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { if (e.kind == YtMusic.Entity.ALBUM) openAlbum(e); else openArtist(e); }
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(12);
            row.addView(cell, cp);
        }
        hs.addView(row);
        return hs;
    }

    /** Used by Home and Search to lay out a shelf of albums or artists. */
    public View strip(List<YtMusic.Entity> list) { return entityStrip(list); }

    // ------------------------------------------------------------ album

    /** Where [v] sits inside [ancestor], from the layout alone (no running animation in it). */
    private static int topIn(View v, View ancestor) {
        int y = 0;
        View c = v;
        while (c != null && c != ancestor) { y += c.getTop(); c = c.getParent() instanceof View ? (View) c.getParent() : null; }
        return y;
    }

    private static int leftIn(View v, View ancestor) {
        int x = 0;
        View c = v;
        while (c != null && c != ancestor) { x += c.getLeft(); c = c.getParent() instanceof View ? (View) c.getParent() : null; }
        return x;
    }

    /** Dial's release page (DetailScreen, album branch): the sleeve full-bleed, its foot melting into the page. */
    public void openAlbum(final YtMusic.Entity e) {
        if (!quietOpen) YtStore.noteOpened(act, e);
        final boolean isPlaylist = e.sub != null && e.sub.startsWith("Playlist");
        final GradientDrawable[] bg = new GradientDrawable[1];
        final List<Song> loaded = new ArrayList<Song>();
        final RowSet[] rowsRef = new RowSet[1];
        final View.OnClickListener albumMore = new View.OnClickListener() {
            @Override public void onClick(final View v) {
                if (loaded.isEmpty()) return;
                if (rowsRef[0] != null && rowsRef[0].selecting) { selectionMenu(v, rowsRef[0], loaded); return; }
                final String pinKey = e.url == null ? e.name : e.url;
                GlassMenu.Spec spec = new GlassMenu.Spec();
                spec.title = e.name;
                spec.sub = isPlaylist ? "Playlist" : "Album";
                spec.art = loaded.get(0);
                if (isPlaylist) {
                    spec.labels = new String[]{"AI Mix (beta)", "Play next", "Add to queue", "Download all", "Share", "Pin", "Add to speed dial", "Custom cover", "Animated backdrop", "Multi-select"};
                    spec.icons = new int[]{R.drawable.ic_ai_mix, R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_share, R.drawable.ic_pin, R.drawable.ic_pin, R.drawable.ic_plus, R.drawable.ic_sparkle, R.drawable.ic_check};
                    spec.descs = new String[]{null, null, null, null, null, null, null, null, Prefs.isPlaylistBackdropOn(act, e.url) ? "On" : "Off", null};
                } else {
                    spec.labels = new String[]{"AI Mix (beta)", "Play next", "Add to queue", "Download all", "Share", Prefs.isPinned(act, "album", pinKey) ? "Remove from speed dial" : "Add to speed dial", "Multi-select"};
                    spec.icons = new int[]{R.drawable.ic_ai_mix, R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_share, R.drawable.ic_pin, R.drawable.ic_check};
                }
                GlassMenu.show(act, v, spec, new GlassMenu.Pick() {
                    @Override public void onPick(int i) {
                        if (!isPlaylist) {
                            if (i == 0) { Notice.show(act, "AI Mix (beta)"); }
                            else if (i == 1) { for (int k = loaded.size() - 1; k >= 0; k--) hub.addNext(loaded.get(k)); Notice.show(act, "Will play next"); }
                            else if (i == 2) { for (int k = 0; k < loaded.size(); k++) hub.addLast(loaded.get(k)); Notice.show(act, "Added to queue"); }
                            else if (i == 3) {
                                int n = Downloads.enqueueAll(act, new ArrayList<Song>(loaded));
                                Notice.show(act, n > 0 ? "Downloading " + n + (n == 1 ? " song" : " songs") : "Already downloaded");
                            }
                            else if (i == 4) { shareText(e.name + (e.url != null ? "\n" + e.url : "")); }
                            else if (i == 5) {
                                if (Prefs.isPinned(act, "album", pinKey)) { Prefs.unpin(act, "album", pinKey); Notice.show(act, "Removed from speed dial"); }
                                else { Prefs.pin(act, "album", pinKey); Notice.show(act, "Added to speed dial"); }
                            }
                            else if (i == 6 && rowsRef[0] != null) { rowsRef[0].begin(null); }
                            return;
                        }
                        if (i == 0) { Notice.show(act, "AI Mix (beta)"); }
                        else if (i == 1) { for (int k = loaded.size() - 1; k >= 0; k--) hub.addNext(loaded.get(k)); Notice.show(act, "Will play next"); }
                        else if (i == 2) { for (int k = 0; k < loaded.size(); k++) hub.addLast(loaded.get(k)); Notice.show(act, "Added to queue"); }
                        else if (i == 3) { Notice.show(act, "Download all queued"); }
                        else if (i == 4) { shareText(e.name + (e.url != null ? "\n" + e.url : "")); }
                        else if (i == 5 || i == 6) {
                            String key = e.url == null ? e.name : e.url;
                            String type = i == 5 ? "album" : "playlist";
                            if (Prefs.isPinned(act, type, key)) { Prefs.unpin(act, type, key); Notice.show(act, i == 5 ? "Unpinned" : "Removed from speed dial"); }
                            else { Prefs.pin(act, type, key); Notice.show(act, i == 5 ? "Pinned" : "Added to speed dial"); }
                        }
                        else if (i == 7) {
                            Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            in.setType("image/*"); in.addCategory(Intent.CATEGORY_OPENABLE);
                            act.startActivityForResult(in, CUSTOM_COVER_REQUEST);
                        }
                        else if (i == 8) {
                            boolean on = Prefs.isPlaylistBackdropOn(act, e.url);
                            Prefs.setPlaylistBackdropOn(act, e.url, !on);
                            if (activePlaylistCollage != null) activePlaylistCollage.setAnimated(!on);
                            Notice.show(act, !on ? "Animated backdrop On" : "Animated backdrop Off");
                        }
                        else if (i == 9 && rowsRef[0] != null) { rowsRef[0].begin(null); }
                    }
                });
            }
        };
        // Sort: Date added (the arrow flips it), Default order, A to Z, Z to A. Kept per page.
        final String sortKey = "dsort_" + (e.url != null ? e.url : e.name);
        final int[] sortMode = {0};
        try { sortMode[0] = Integer.parseInt(Prefs.getRaw(act, sortKey, "0")); } catch (Exception ignored) { }
        final Runnable[] relayTracks = new Runnable[1];
        View.OnClickListener albumSort = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (loaded.isEmpty()) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                songSortMenu(v, sortMode, new Runnable() {
                    @Override public void run() {
                        Prefs.putRaw(act, sortKey, String.valueOf(sortMode[0]));
                        if (relayTracks[0] != null) relayTracks[0].run();
                    }
                });
            }
        };
        // top bar: sort and more, the original's two-icon capsule; the "+" under the title keeps the list
        final boolean[] followed = {YtStore.isSaved(act, e)};
        final Follow albumFollow = new Follow() {
            @Override public boolean on() { return followed[0]; }
            @Override public boolean toggle() { followed[0] = YtStore.toggleSaved(act, e); return followed[0]; }
            @Override public String said(boolean now) { return now ? "Added to library" : "Removed from library"; }
        };
        topRight = glassPill(R.drawable.ic_sort, albumSort, R.drawable.ic_more_horiz, albumMore);
        final String[] trackQuery = {""};
        final LinearLayout col = newLayer(albumMore, bg);
        col.setBackgroundColor(Color.TRANSPARENT);
        col.setClipChildren(false);
        registerRefresh(col, new Runnable() { @Override public void run() { openAlbum(e); } }, true);

        final ArtistParts.Palette pal = new ArtistParts.Palette();
        tintRefresh(col, pal);
        final List<PaletteUser> users = new ArrayList<PaletteUser>();
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
        final RowSet rows = new RowSet(col);
        rowsRef[0] = rows;
        rows.accent = pal.accent | 0xFF000000;
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { rows.accent = p2.accent | 0xFF000000; rows.refresh(); } });

        final int sw = act.getResources().getDisplayMetrics().widthPixels;
        final int heroH = Math.round(sw / 0.92f);             // SLEEVE_RATIO
        final FrameLayout head = new FrameLayout(act);
        head.setClipChildren(false);
        final boolean playlistPage = isPlaylist;
        final ImageView cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackgroundColor(pal.elevated);
        final PlaylistCollageView collage = playlistPage ? new PlaylistCollageView(act) : null;
        activePlaylistCollage = collage;
        activePlaylistKey = e.url;
        if (collage != null) {
            collage.setAnimated(Prefs.isPlaylistBackdropOn(act, e.url));
            String savedCover = Prefs.playlistCustomCover(act, e.url);
            if (savedCover != null && savedCover.length() > 0) collage.setCustomMain(Uri.parse(savedCover));
            else collage.setMainUrl(e.thumb);
            head.addView(collage, new FrameLayout.LayoutParams(-1, heroH));
        } else {
            head.addView(cover, new FrameLayout.LayoutParams(-1, heroH));
        }
        // Apple Music's moving sleeve: a silent loop over the still, once the catalog says the album has one
        final ArtistMotionView albumMotion = collage == null ? new ArtistMotionView(act) : null;
        if (albumMotion != null) head.addView(albumMotion, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.SoftFoot soft = new ArtistParts.SoftFoot(act);
        head.addView(soft, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.FootFade fade = new ArtistParts.FootFade(act, false);
        head.addView(fade, new FrameLayout.LayoutParams(-1, heroH));
        // the foot ends on the cover's own colour (not on black), and the page under it wears the same
        final String motionKey = "album:" + (e.url != null ? e.url : e.name);
        if (albumMotion != null && AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true))) {
            String last = ArtistMotion.recall(act.getCacheDir(), motionKey);
            if (last != null) albumMotion.start(last);
            else AlbumMotion.warm();
        }

        // the text column rests on the foot of the sleeve: title, credit, meta, then the controls; 14dp underneath
        final LinearLayout info = new LinearLayout(act);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setPadding(0, 0, 0, dp(14));
        final TextView title = tv(e.name, 22, Color.WHITE, 700, -0.018f);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(24), 0, dp(24), 0);
        info.addView(title, new LinearLayout.LayoutParams(-1, -2));
        String creditStart = e.sub != null && e.sub.contains("\u2022") ? e.sub.substring(e.sub.indexOf('\u2022') + 1).trim() : "";
        final TextView credit = tv(creditStart, 16, pal.accent, 600, -0.0125f);
        credit.setGravity(Gravity.CENTER);
        credit.setSingleLine(true);
        credit.setEllipsize(TextUtils.TruncateAt.END);
        credit.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(-1, -2);
        crp.topMargin = dp(2);
        info.addView(credit, crp);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { credit.setTextColor(p2.accent); } });
        final TextView meta = tv(isPlaylist ? "PLAYLIST" : "ALBUM", 11, 0xCCFFFFFF, 600, 0.064f);   // labelSmall, 0.7sp tracking
        meta.setGravity(Gravity.CENTER);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = dp(5);
        info.addView(meta, mp);
        final LinearLayout controlsHolder = new LinearLayout(act);
        controlsHolder.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
        chp.topMargin = dp(14);
        info.addView(controlsHolder, chp);
        head.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        col.addView(head, new LinearLayout.LayoutParams(-1, heroH + dp(44)));      // HEADER_DROP

        // once the moving sleeve plays, the colours come from the video, not from the still under it
        final Bitmap[] clip = {null};
        final Runnable repaint = new Runnable() {
            @Override public void run() {
                Bitmap b = clip[0] != null ? clip[0] : cover.getTag() instanceof Bitmap ? (Bitmap) cover.getTag() : null;
                if (b == null) return;
                ArtistParts.Palette np = ArtistParts.paletteOf(b);
                pal.wash = np.wash; pal.elevated = np.elevated; pal.accent = np.accent;
                bg[0].setColors(new int[]{pal.wash, pal.wash, pal.wash});
                fade.setWash(pal.wash);
                soft.setBitmap(b);
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
            }
        };
        if (albumMotion != null) albumMotion.setOnFrame(new ArtistMotionView.OnFrame() {
            @Override public void onFrame(Bitmap frame) {
                if (!alive(col)) return;
                final int from = clip[0] == null && !(cover.getTag() instanceof Bitmap) ? Color.BLACK : pal.wash | 0xFF000000;
                clip[0] = frame;
                repaint.run();
                android.animation.ValueAnimator va = android.animation.ValueAnimator.ofObject(
                        new android.animation.ArgbEvaluator(), from, pal.wash);
                va.setDuration(450);
                va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                    @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                        int c = (Integer) a.getAnimatedValue();
                        bg[0].setColors(new int[]{c, c, c});
                        fade.setWash(c);
                    }
                });
                va.start();
            }
        });
        img(e.thumb, ArtLoader.S_BIG, cover, repaint);

        // the title docks in the top bar as the controls come up under it (startScale 1: it is already 22sp)
        final View layer = (View) col.getParent().getParent();
        final ScrollView scroller = (ScrollView) col.getParent();
        heroZoom(scroller, col, heroH, collage != null ? (View) collage : (View) cover, albumMotion, soft, fade);
        final TextView dockTitle = tv(e.name, 22, Color.WHITE, 700, -0.018f);
        dockTitle.setSingleLine(true);
        dockTitle.setEllipsize(TextUtils.TruncateAt.END);
        dockTitle.setAlpha(0f);
        final int dockLeft = dp(14 + 44 + 12);
        final int slotW = Math.max(dp(60), sw - dockLeft - dp(14 + 116 + 12));
        ((FrameLayout) layer).addView(dockTitle, new FrameLayout.LayoutParams(slotW, -2));
        dockTitle.setPivotX(0f);
        dockTitle.setPivotY(0f);
        final Runnable dockUpdate = new Runnable() {
            @Override public void run() {
                if (controlsHolder.getChildCount() == 0) return;
                int sy = scroller.getScrollY();
                float pinTop = insetTop + dp(8 + 44 + 6);
                float rowTop = topIn(controlsHolder, col) - sy;
                float range = dp(110);
                float prog = Math.max(0f, Math.min(1f, (pinTop - rowTop + range) / range));
                android.text.Layout lay = title.getLayout();
                float lineLeft = leftIn(title, col) + title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0));
                float natY = topIn(title, col) - sy;
                float barTop = insetTop + dp(8) + dp(22) - dockTitle.getHeight() / 2f;
                float handOver = Math.max(0f, Math.min(1f, prog / 0.25f));
                title.setPivotX(title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0)));
                title.setPivotY(0f);
                title.setTranslationX((dockLeft - lineLeft) * prog);
                title.setTranslationY((barTop - natY) * prog);
                title.setAlpha(1f - handOver);
                // the details fade away well before the name arrives
                float det = 1f - Math.max(0f, Math.min(1f, prog / 0.6f));
                credit.setAlpha(det);
                meta.setAlpha(det);
                dockTitle.setTranslationX(lineLeft + (dockLeft - lineLeft) * prog);
                dockTitle.setTranslationY(natY + (barTop - natY) * prog);
                dockTitle.setAlpha(prog <= 0f ? 0f : handOver);
            }
        };
        scroller.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy);
                dockUpdate.run();
            }
        });
        col.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or2, int ob) { dockUpdate.run(); }
        });
        final int[] slot = {0};
        final View p = Skeletons.show(col, Skeletons.album(act));

        YtMusic.albumAsync(e, new YtMusic.Cb<YtMusic.AlbumData>() {
            @Override public void onResult(YtMusic.AlbumData a) {
                if (!alive(col)) return;
                col.removeView(p);
                loaded.addAll(a.tracks);
                if (collage != null) collage.setSongs(a.tracks);
                String releaseArt = a.thumb != null && a.thumb.length() > 0 ? a.thumb : e.thumb;
                for (int trackIndex = 0; trackIndex < a.tracks.size(); trackIndex++) {
                    Song track = a.tracks.get(trackIndex);
                    if (track.thumbUrl == null || track.thumbUrl.trim().length() == 0) track.thumbUrl = releaseArt;
                }
                title.setText(ColorUtil.clean(a.name));
                dockTitle.setText(ColorUtil.clean(a.name));
                final String artistName = a.artist != null && a.artist.length() > 0 ? a.artist : creditStart;
                if (artistName.length() > 0) {
                    credit.setText(ColorUtil.clean(artistName));
                    credit.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            YtMusic.findArtistAsync(artistName, new YtMusic.Cb<YtMusic.Entity>() {
                                @Override public void onResult(YtMusic.Entity found) { if (alive(col)) openArtist(found); }
                                @Override public void onError(Exception ex) { if (alive(col)) Notice.show(act, "Couldn't find this artist."); }
                            });
                        }
                    });
                }
                // headerLines: KIND - tracks - playtime, in capitals
                long mins = a.totalMs / 60000L;
                final boolean albumLike = !isPlaylist || (e.url != null && e.url.contains("OLAK5uy"));
                rows.art = !albumLike;
                StringBuilder m = new StringBuilder(albumLike ? "Album" : "Playlist");
                if (albumLike && a.year != null) m.append(" \u2022 ").append(a.year);
                if (!a.tracks.isEmpty()) m.append(" \u2022 ").append(a.tracks.size()).append(a.tracks.size() == 1 ? " track" : " tracks");
                if (mins > 0) m.append(" \u2022 ").append(mins < 60 ? mins + " min" : (mins / 60) + "h " + (mins % 60) + "m");
                meta.setText(m.toString().toUpperCase(java.util.Locale.getDefault()));
                if (collage == null && a.thumb != null && a.thumb.length() > 0) img(a.thumb, ArtLoader.S_BIG, cover, repaint);
                // Shuffle, Search, Play - the same row as the artist's, inside the header
                if (!a.tracks.isEmpty()) {
                    albumControls(controlsHolder, a.tracks, users, pal, albumFollow);
                    // which of the songs carry the outlined E: asked of YouTube Music's own search, marked as they arrive
                    InnerTube.explicitAsync((a.name == null ? e.name : a.name) + " " + artistName, new Runnable() {
                        @Override public void run() { if (alive(col)) rows.refreshBadges(); }
                    });
                }
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                // YouTube's note on the release, then the tracks
                // The box is always in the column (hidden while empty) so Apple's note can fill it later without
                // moving the track rows that are placed after it.
                final LinearLayout aboutBox = new LinearLayout(act);
                aboutBox.setOrientation(LinearLayout.VERTICAL);
                aboutBox.setVisibility(View.GONE);
                col.addView(aboutBox, new LinearLayout.LayoutParams(-1, -2));
                final boolean ytNote = a.description != null && a.description.trim().length() > 0;
                if (ytNote) {
                    aboutSection(aboutBox, a.description, users, pal, "About the album", 16, 0);
                    aboutBox.setVisibility(View.VISIBLE);
                    enter(aboutBox, slot[0]++);
                }
                // Apple Music's catalog: the album's moving sleeve and, where YouTube has no note, Apple's own.
                // The same lookup also brings Apple's "You might also like", shown under the tracks.
                final LinearLayout alsoBox = new LinearLayout(act);
                alsoBox.setOrientation(LinearLayout.VERTICAL);
                if (albumLike && albumMotion != null && artistName.length() > 0) {
                    final boolean wantVideo = AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                            && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true));
                    AlbumMotion.find(a.name != null && a.name.length() > 0 ? a.name : e.name, artistName, new AlbumMotion.Early() {
                        @Override public void onVideo(String video, String alt) {
                            if (!wantVideo || !alive(col)) return;
                            ArtistMotion.remember(act.getCacheDir(), motionKey, video);
                            albumMotion.start(video, alt);
                        }
                    }, new AlbumMotion.Cb() {
                        @Override public void onInfo(AlbumMotion.Info info) {
                            if (info == null || !alive(col)) return;
                            if (wantVideo && info.video != null) {
                                ArtistMotion.remember(act.getCacheDir(), motionKey, info.video);
                                albumMotion.start(info.video, info.alt);
                            }
                            if (!ytNote && info.notes != null) {
                                aboutSection(aboutBox, info.notes, users, pal, "About the album", 16, 0);
                                aboutBox.setVisibility(View.VISIBLE);
                                enter(aboutBox, 0);
                            }
                            if (info.related != null && !info.related.isEmpty() && alsoBox.getChildCount() == 0) {
                                List<Tile> tiles = new ArrayList<Tile>();
                                for (int i = 0; i < info.related.size(); i++) {
                                    final AlbumMotion.Rel r = info.related.get(i);
                                    Tile t = new Tile();
                                    t.title = r.name;
                                    t.sub = r.artist;
                                    t.thumb = r.art;
                                    t.open = new Runnable() {
                                        @Override public void run() {
                                            // Apple's album, opened as its YouTube Music release
                                            YtMusic.findAlbumAsync(r.name, r.artist, new YtMusic.Cb<YtMusic.Entity>() {
                                                @Override public void onResult(YtMusic.Entity found) { if (alive(col)) openAlbum(found); }
                                                @Override public void onError(Exception ex) { if (alive(col)) Notice.show(act, "Couldn't find this album."); }
                                            });
                                        }
                                    };
                                    tiles.add(t);
                                }
                                artistShelf(alsoBox, "You might also like", tiles, users, pal, new int[]{pal.wash}, new int[]{0});
                                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                            }
                        }
                    });
                }
                final List<Song> tracks = a.tracks;
                // under the tracks (they are placed before it): the artists on the list, then "You might also like"
                final LinearLayout tailBox = new LinearLayout(act);
                tailBox.setOrientation(LinearLayout.VERTICAL);
                if (!albumLike) {
                    LinearLayout artistsBox = new LinearLayout(act);
                    artistsBox.setOrientation(LinearLayout.VERTICAL);
                    artistsOnList(artistsBox, tracks, users, pal, col, new int[]{pal.wash});
                    tailBox.addView(artistsBox, new LinearLayout.LayoutParams(-1, -2));
                    for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                }
                tailBox.addView(alsoBox, new LinearLayout.LayoutParams(-1, -2));
                col.addView(tailBox, new LinearLayout.LayoutParams(-1, -2));
                final int firstAt = col.getChildCount() - 1;
                final List<View> trackRows = new ArrayList<View>();
                final boolean[] firstRun = {true};
                relayTracks[0] = new Runnable() {
                    @Override public void run() {
                        for (int i = 0; i < trackRows.size(); i++) col.removeView(trackRows.get(i));
                        trackRows.clear();
                        rows.clear();
                        List<Integer> order = new ArrayList<Integer>();
                        List<Integer> all = sortOrder(tracks, sortMode[0]);
                        for (int i = 0; i < all.size(); i++) if (matches(tracks.get(all.get(i).intValue()), trackQuery[0])) order.add(all.get(i));
                        List<Song> queue = new ArrayList<Song>();
                        for (int i = 0; i < order.size(); i++) queue.add(tracks.get(order.get(i).intValue()));
                        if (queue.isEmpty() && trackQuery[0].length() > 0) {
                            TextView none = text("No songs match \u201C" + trackQuery[0] + "\u201D", 15, 0x99FFFFFF, false);
                            none.setGravity(Gravity.CENTER);
                            none.setPadding(dp(32), dp(32), dp(32), 0);
                            col.addView(none, firstAt, new LinearLayout.LayoutParams(-1, -2));
                            trackRows.add(none);
                        }
                        for (int i = 0; i < queue.size(); i++) {
                            // a track keeps the number it has on the release, whatever the order shown
                            View row = rows.add(queue.get(i), queue, i, rows.art ? 0 : order.get(i).intValue() + 1);   // only an album's tracks are numbered
                            col.addView(row, firstAt + i);
                            trackRows.add(row);
                            if (firstRun[0]) enter(row, slot[0]++);
                        }
                        firstRun[0] = false;
                    }
                };
                relayTracks[0].run();
                dockUpdate.run();
            }
            @Override public void onError(Exception ex) {
                if (!alive(col)) return;
                col.removeView(p);
                TextView t = text("Couldn't load this album.\nCheck your connection and try again.", 15, 0x99FFFFFF, false);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(32), dp(40), dp(32), 0);
                col.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }



    /**
     * A playlist of yours (made here, or imported from Spotify) on the same page the YouTube playlists get: the
     * collage sleeve full-bleed, title and meta over its foot, Shuffle / Search / Play, then numbered rows.
     */
    public void openLocalPlaylist(final String key, final String name, final LocalSource src, final Runnable onClosed) {
        final GradientDrawable[] bg = new GradientDrawable[1];
        final List<Song> loaded = new ArrayList<Song>();
        final String[] curName = {name};
        final RowSet[] rowsRef = new RowSet[1];
        final Runnable[] relayLocal = new Runnable[1];
        // A page opened over another local page (an album from a playlist) gives the reload, the collage and the key back when it closes.
        final Runnable prevReload = localReload;
        final PlaylistCollageView prevCollage = activePlaylistCollage;
        final String prevKey = activePlaylistKey;
        final String lKey = "dsort_" + key;
        final int[] lSort = {0};
        try { lSort[0] = Integer.parseInt(Prefs.getRaw(act, lKey, "0")); } catch (Exception ignored) { }
        final View.OnClickListener localSort = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (loaded.isEmpty()) return;
                Haptics.play(v, Haptics.Haptic.TAP);
                songSortMenu(v, lSort, new Runnable() {
                    @Override public void run() {
                        Prefs.putRaw(act, lKey, String.valueOf(lSort[0]));
                        if (relayLocal[0] != null) relayLocal[0].run();
                    }
                });
            }
        };
        final View.OnClickListener localMore = new View.OnClickListener() {
            @Override public void onClick(final View v) {
                if (rowsRef[0] != null && rowsRef[0].selecting) { selectionMenu(v, rowsRef[0], loaded); return; }
                GlassMenu.Spec spec = new GlassMenu.Spec();
                spec.title = curName[0];
                final boolean plain = src instanceof ListSource;
                spec.sub = plain ? ((ListSource) src).kind() : "Playlist";
                spec.art = loaded.isEmpty() ? null : loaded.get(0);
                final ReadOnlySource ro = src instanceof ReadOnlySource && !plain ? (ReadOnlySource) src : null;
                spec.labels = new String[]{"Play next", "Add to queue", "Download all", "Rename", "Delete playlist", "Custom cover", "Animated backdrop", "Multi-select"};
                spec.icons = new int[]{R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_edit, R.drawable.ic_trash, R.drawable.ic_plus, R.drawable.ic_sparkle, R.drawable.ic_check};
                spec.descs = new String[]{null, null, null, null, null, null, Prefs.isPlaylistBackdropOn(act, key) ? "On" : "Off", null};
                if (ro != null) {
                    // Rename and Delete are for playlists of yours; a Spotify one has Add to speed dial instead.
                    spec.labels = new String[]{"Play next", "Add to queue", "Download all", ro.inSpeedDial() ? "Remove from speed dial" : "Add to speed dial", "Custom cover", "Animated backdrop", "Multi-select"};
                    spec.icons = new int[]{R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_pin, R.drawable.ic_plus, R.drawable.ic_sparkle, R.drawable.ic_check};
                    spec.descs = new String[]{null, null, null, null, null, Prefs.isPlaylistBackdropOn(act, key) ? "On" : "Off", null};
                } else if (plain) {
                    // Nothing to rename or delete, and no speed dial: the songs, the cover, the backdrop, picking.
                    spec.labels = new String[]{"Play next", "Add to queue", "Download all", "Custom cover", "Animated backdrop", "Multi-select"};
                    spec.icons = new int[]{R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_plus, R.drawable.ic_sparkle, R.drawable.ic_check};
                    spec.descs = new String[]{null, null, null, null, Prefs.isPlaylistBackdropOn(act, key) ? "On" : "Off", null};
                }
                GlassMenu.show(act, v, spec, new GlassMenu.Pick() {
                    @Override public void onPick(int raw) {
                        if (ro != null && raw == 3) { ro.toggleSpeedDial(); return; }
                        int i = ro != null && raw > 3 ? raw + 1 : (plain && raw > 2 ? raw + 2 : raw);
                        if (i == 0) { for (int k = loaded.size() - 1; k >= 0; k--) hub.addNext(loaded.get(k)); Notice.show(act, "Will play next"); }
                        else if (i == 1) { for (int k = 0; k < loaded.size(); k++) hub.addLast(loaded.get(k)); Notice.show(act, "Added to queue"); }
                        else if (i == 2) {
                            int n = Downloads.enqueueAll(act, new ArrayList<Song>(loaded));
                            Notice.show(act, n > 0 ? "Downloading " + n + (n == 1 ? " song" : " songs") : "Already downloaded");
                        }
                        else if (i == 3) src.rename();
                        else if (i == 4) src.delete();
                        else if (i == 5) {
                            Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            in.setType("image/*"); in.addCategory(Intent.CATEGORY_OPENABLE);
                            act.startActivityForResult(in, CUSTOM_COVER_REQUEST);
                        }
                        else if (i == 6) {
                            boolean on = Prefs.isPlaylistBackdropOn(act, key);
                            Prefs.setPlaylistBackdropOn(act, key, !on);
                            if (activePlaylistCollage != null) activePlaylistCollage.setAnimated(!on);
                            Notice.show(act, !on ? "Animated backdrop On" : "Animated backdrop Off");
                        }
                        else if (i == 7 && rowsRef[0] != null) {
                            rowsRef[0].begin(null);
                        }
                    }
                });
            }
        };
        topRight = glassPill(R.drawable.ic_sort, localSort, R.drawable.ic_more_horiz, localMore);
        final LinearLayout col = newLayer(localMore, bg);
        col.setBackgroundColor(Color.TRANSPARENT);
        col.setClipChildren(false);
        registerRefresh(col, new Runnable() { @Override public void run() { if (localReload != null) localReload.run(); } }, false);
        final FrameLayout layerFrame = (FrameLayout) col.getParent().getParent();
        closeHooks.put(layerFrame, new Runnable() {
            @Override public void run() {
                localReload = prevReload;
                activePlaylistCollage = prevCollage;
                activePlaylistKey = prevKey;
                if (onClosed != null) onClosed.run();
            }
        });

        final ArtistParts.Palette pal = new ArtistParts.Palette();
        tintRefresh(col, pal);
        final List<PaletteUser> users = new ArrayList<PaletteUser>();
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});

        final int sw = act.getResources().getDisplayMetrics().widthPixels;
        final int heroH = Math.round(sw / 0.92f);
        final RowSet rows = new RowSet(col);
        rows.art = true;
        rowsRef[0] = rows;
        rows.accent = pal.accent | 0xFF000000;
        final FrameLayout head = new FrameLayout(act);
        head.setClipChildren(false);
        final PlaylistCollageView collage = new PlaylistCollageView(act);
        activePlaylistCollage = collage;
        activePlaylistKey = key;
        collage.setAnimated(Prefs.isPlaylistBackdropOn(act, key));
        String savedCover = Prefs.playlistCustomCover(act, key);
        final String ownCover = src instanceof ReadOnlySource ? ((ReadOnlySource) src).cover() : null;
        if (savedCover != null && savedCover.length() > 0) collage.setCustomMain(Uri.parse(savedCover));
        else if (ownCover != null && ownCover.length() > 0) collage.setMainUrl(ownCover);
        head.addView(collage, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.SoftFoot soft = new ArtistParts.SoftFoot(act);
        head.addView(soft, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.FootFade fade = new ArtistParts.FootFade(act, true);
        head.addView(fade, new FrameLayout.LayoutParams(-1, heroH));

        final LinearLayout info = new LinearLayout(act);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setPadding(0, 0, 0, dp(14));
        final TextView title = tv(name, 22, Color.WHITE, 700, -0.018f);
        title.setGravity(Gravity.CENTER);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(24), 0, dp(24), 0);
        info.addView(title, new LinearLayout.LayoutParams(-1, -2));
        final TextView credit = tv(src instanceof ReadOnlySource ? ((ReadOnlySource) src).credit() : "On this device", 16, pal.accent, 600, -0.0125f);
        credit.setGravity(Gravity.CENTER);
        credit.setSingleLine(true);
        credit.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(-1, -2);
        crp.topMargin = dp(2);
        info.addView(credit, crp);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { credit.setTextColor(p2.accent); } });
        final TextView meta = tv("PLAYLIST", 11, 0xCCFFFFFF, 600, 0.064f);
        meta.setGravity(Gravity.CENTER);
        meta.setSingleLine(true);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        meta.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = dp(5);
        info.addView(meta, mp);
        final LinearLayout controlsHolder = new LinearLayout(act);
        controlsHolder.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
        chp.topMargin = dp(14);
        info.addView(controlsHolder, chp);
        head.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        col.addView(head, new LinearLayout.LayoutParams(-1, heroH + dp(44)));

        // A library artist gets the same moving cover and title logo as the online artist page.
        final boolean artistPage = src instanceof ListSource && "Artist".equals(((ListSource) src).kind())
                && !AppSettings.flag(act, "offline_only", false);
        final boolean albumPage = src instanceof ListSource && "Album".equals(((ListSource) src).kind())
                && !AppSettings.flag(act, "offline_only", false);
        // a cover the person chose themselves is never covered by a video
        final boolean moving = (artistPage || albumPage) && (savedCover == null || savedCover.length() == 0);
        final ArtistMotionView motion = new ArtistMotionView(act);
        final ImageView logoView = new ImageView(act);
        if (moving) head.addView(motion, 1, new FrameLayout.LayoutParams(-1, heroH));
        if (artistPage) {
            logoView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            logoView.setVisibility(View.GONE);
            // the logo stands where the name is: both share one box, so no gap is left under the logo
            FrameLayout nameBox = new FrameLayout(act);
            info.removeView(title);
            nameBox.addView(logoView, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            nameBox.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
            info.addView(nameBox, 0, new LinearLayout.LayoutParams(-1, -2));
        }

        // the title docks in the top bar as the controls come up under it
        final View layer = (View) col.getParent().getParent();
        final ScrollView scroller = (ScrollView) col.getParent();
        if (moving) heroZoom(scroller, col, heroH, collage, motion, soft, fade);
        else heroZoom(scroller, col, heroH, collage, soft, fade);
        final TextView dockTitle = tv(name, 22, Color.WHITE, 700, -0.018f);
        dockTitle.setSingleLine(true);
        dockTitle.setEllipsize(TextUtils.TruncateAt.END);
        dockTitle.setAlpha(0f);
        final int dockLeft = dp(14 + 44 + 12);
        final int slotW = Math.max(dp(60), sw - dockLeft - dp(14 + 116 + 12));
        ((FrameLayout) layer).addView(dockTitle, new FrameLayout.LayoutParams(slotW, -2));
        dockTitle.setPivotX(0f);
        dockTitle.setPivotY(0f);
        final Runnable dockUpdate = new Runnable() {
            @Override public void run() {
                if (controlsHolder.getChildCount() == 0) return;
                int sy = scroller.getScrollY();
                if (moving) motion.setOnScreen(sy < heroH - dp(40));
                float pinTop = insetTop + dp(8 + 44 + 6);
                float rowTop = topIn(controlsHolder, col) - sy;
                float range = dp(110);
                float prog = Math.max(0f, Math.min(1f, (pinTop - rowTop + range) / range));
                android.text.Layout lay = title.getLayout();
                float lineLeft = leftIn(title, col) + title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0));
                float natY = topIn(title, col) - sy;
                float barTop = insetTop + dp(8) + dp(22) - dockTitle.getHeight() / 2f;
                float handOver = Math.max(0f, Math.min(1f, prog / 0.25f));
                title.setPivotX(title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0)));
                title.setPivotY(0f);
                title.setTranslationX((dockLeft - lineLeft) * prog);
                title.setTranslationY((barTop - natY) * prog);
                boolean hasLogo = logoView.getVisibility() == View.VISIBLE;
                title.setAlpha(hasLogo ? 0f : 1f - handOver);
                logoView.setAlpha(1f - handOver);
                float det = 1f - Math.max(0f, Math.min(1f, prog / 0.6f));
                credit.setAlpha(det);
                meta.setAlpha(det);
                dockTitle.setTranslationX(lineLeft + (dockLeft - lineLeft) * prog);
                dockTitle.setTranslationY(natY + (barTop - natY) * prog);
                dockTitle.setAlpha(prog <= 0f ? 0f : handOver);
            }
        };
        scroller.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy);
                dockUpdate.run();
            }
        });
        col.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or2, int ob) { dockUpdate.run(); }
        });

        final String[] localQuery = {""};
        final boolean[] filledOnce = {false};
        final boolean[] hadRows = {false};
        final boolean[] artAsked = {false};
        final Runnable fill = new Runnable() {
            @Override public void run() {
                if (!alive(col)) return;
                // everything under the header goes, then is built again from the playlist as it is now
                while (col.getChildCount() > 1) col.removeViewAt(1);
                controlsHolder.removeAllViews();
                users.clear();
                users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { credit.setTextColor(p2.accent); } });
                users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { rows.accent = p2.accent | 0xFF000000; rows.refresh(); } });
                final List<Song> songs = new ArrayList<Song>(src.songs());
                localQuery[0] = "";
                loaded.clear();
                loaded.addAll(songs);
                String nm = src.name();
                if (nm != null && nm.length() > 0) { curName[0] = nm; title.setText(nm); dockTitle.setText(nm); }
                long ms = 0;
                String first = null;
                for (int i = 0; i < songs.size(); i++) {
                    ms += Math.max(0L, songs.get(i).duration);
                    if (first == null && songs.get(i).thumbUrl != null && songs.get(i).thumbUrl.trim().length() > 0) first = songs.get(i).thumbUrl;
                }
                String saved = Prefs.playlistCustomCover(act, key);
                if ((saved == null || saved.length() == 0) && first != null && (ownCover == null || ownCover.length() == 0)) collage.setMainUrl(first);
                collage.setSongs(songs);
                if (artistPage && !artAsked[0] && !songs.isEmpty()) {
                    artAsked[0] = true;
                    List<String> titles = new ArrayList<String>();
                    for (int i = 0; i < songs.size(); i++) {
                        String t = songs.get(i).title;
                        if (t == null) continue;
                        titles.add(t);
                        // downloaded files are often named "Artist - Title"
                        int dash = t.indexOf(" - ");
                        if (dash > 0) titles.add(t.substring(dash + 3));
                        if (songs.get(i).album != null) titles.add(songs.get(i).album);
                    }
                    ArtistLogo.keepIn(act.getCacheDir());
                    ArtistLogo.find(curName[0], titles, new ArtistLogo.Cb() {
                        @Override public void onLogo(Bitmap lb) {
                            if (lb == null || !alive(col) || lb.getWidth() <= 0 || lb.getHeight() <= 0) return;
                            float aspect = lb.getWidth() / (float) lb.getHeight();
                            int lw = Math.round(sw * 0.82f);
                            int lh = Math.round(lw / aspect);
                            int max = Math.round(heroH * 0.30f);
                            if (lh > max) { lh = max; lw = Math.round(lh * aspect); }
                            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) logoView.getLayoutParams();
                            lp.width = Math.max(1, lw); lp.height = Math.max(1, lh);
                            logoView.setLayoutParams(lp);
                            logoView.setImageBitmap(lb);
                            logoView.setVisibility(View.VISIBLE);
                            dockUpdate.run();
                        }
                    });
                    if (moving && AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                            && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true))) {
                        ArtistMotion.find(curName[0], titles, new ArtistMotion.Cb() {
                            @Override public void onMotion(String hls) {
                                if (hls != null && alive(col)) motion.start(hls);
                            }
                        });
                    }
                }
                if (albumPage && moving && !artAsked[0] && !songs.isEmpty() && songs.get(0).artist != null
                        && AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                        && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true))) {
                    artAsked[0] = true;
                    AlbumMotion.find(curName[0], songs.get(0).artist, new AlbumMotion.Cb() {
                        @Override public void onInfo(AlbumMotion.Info info) {
                            if (info != null && info.video != null && alive(col)) motion.start(info.video, info.alt);
                        }
                    });
                }
                long mins = ms / 60000L;
                StringBuilder m = new StringBuilder(src instanceof ListSource ? ((ListSource) src).kind() : "Playlist");
                m.append(" \u2022 ").append(songs.size()).append(songs.size() == 1 ? " track" : " tracks");
                if (mins > 0) m.append(" \u2022 ").append(mins < 60 ? mins + " min" : (mins / 60) + "h " + (mins % 60) + "m");
                meta.setText(m.toString().toUpperCase(java.util.Locale.getDefault()));
                if (!songs.isEmpty()) {
                    // a Spotify list can go to the speed dial from the "+"; a playlist of yours has no "+"
                    final ReadOnlySource roSrc = src instanceof ReadOnlySource ? (ReadOnlySource) src : null;
                    Follow localFollow = roSrc == null ? null : new Follow() {
                        @Override public boolean on() { return roSrc.inSpeedDial(); }
                        @Override public boolean toggle() { roSrc.toggleSpeedDial(); return roSrc.inSpeedDial(); }
                        @Override public String said(boolean now) { return now ? "Added to speed dial" : "Removed from speed dial"; }
                    };
                    albumControls(controlsHolder, songs, users, pal, localFollow);
                } else {
                    String emptyNote = "No songs yet.\nUse Add to playlist on any song.";
                    if (src instanceof ListSource) {
                        ListSource ls = (ListSource) src;
                        emptyNote = ls.loading() ? "Loading\u2026" : ls.empty();
                    }
                    TextView none = text(emptyNote, 15, 0x99FFFFFF, false);
                    none.setGravity(Gravity.CENTER);
                    none.setPadding(dp(32), dp(24), dp(32), 0);
                    col.addView(none, new LinearLayout.LayoutParams(-1, -2));
                }
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                final int firstAt = col.getChildCount();
                final List<View> rowViews = new ArrayList<View>();
                // A Spotify list is filled in as its songs are matched: only the first fill rises in.
                // A list whose songs were still loading rises in when they arrive.
                final boolean[] firstRun = {!(src instanceof ReadOnlySource && filledOnce[0]) || (src instanceof ListSource && !hadRows[0])};
                filledOnce[0] = true;
                if (!songs.isEmpty()) hadRows[0] = true;
                relayLocal[0] = new Runnable() {
                    @Override public void run() {
                        for (int i = 0; i < rowViews.size(); i++) col.removeView(rowViews.get(i));
                        rowViews.clear();
                        rows.clear();
                        List<Song> shown = new ArrayList<Song>();
                        List<Integer> nums = new ArrayList<Integer>();
                        List<Integer> sorted = sortOrder(songs, lSort[0]);
                        for (int i = 0; i < sorted.size(); i++) {
                            int at = sorted.get(i).intValue();
                            if (matches(songs.get(at), localQuery[0])) { shown.add(songs.get(at)); nums.add(Integer.valueOf(at + 1)); }
                        }
                        if (shown.isEmpty() && localQuery[0].length() > 0) {
                            TextView none = text("No songs match \u201C" + localQuery[0] + "\u201D", 15, 0x99FFFFFF, false);
                            none.setGravity(Gravity.CENTER);
                            none.setPadding(dp(32), dp(32), dp(32), 0);
                            col.addView(none, firstAt, new LinearLayout.LayoutParams(-1, -2));
                            rowViews.add(none);
                        }
                        for (int i = 0; i < shown.size(); i++) {
                            View row = rows.add(shown.get(i), shown, i, rows.art ? 0 : nums.get(i).intValue());
                            col.addView(row, firstAt + i);
                            rowViews.add(row);
                            if (firstRun[0]) enter(row, i);
                        }
                        firstRun[0] = false;
                    }
                };
                relayLocal[0].run();
                if (!songs.isEmpty()) {
                    // the artists on the list: last, under the rows (the rows are placed before it)
                    LinearLayout artistsBox = new LinearLayout(act);
                    artistsBox.setOrientation(LinearLayout.VERTICAL);
                    artistsOnList(artistsBox, songs, users, pal, col, new int[]{pal.wash});
                    if (artistsBox.getChildCount() > 0) {
                        col.addView(artistsBox, new LinearLayout.LayoutParams(-1, -2));
                        for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                    }
                }
                dockUpdate.run();
            }
        };
        localReload = fill;
        fill.run();
    }

    public void onCustomCoverResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != CUSTOM_COVER_REQUEST || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (activePlaylistKey == null) return;
        Prefs.setPlaylistCustomCover(act, activePlaylistKey, uri.toString());
        if (activePlaylistCollage != null) activePlaylistCollage.setCustomMain(uri);
        Notice.show(act, "Custom cover set");
    }

    // ------------------------------------------------------------ upcoming concerts

    private static final int CONCERTS_PAGE = 12;

    /**
     * "Upcoming concerts" on an artist's page: a shelf of glass cards with the artist's next shows, right under
     * Top songs, as Apple Music's artist page has it. Nothing is added when no source is set up or there are no
     * shows; "Show all" (past two shows) opens the artist's full list.
     */
    private void addConcertsShelf(final LinearLayout col, final LinearLayout shelves, final YtMusic.Entity e,
                                  final List<PaletteUser> users, final ArtistParts.Palette pal, final int[] slot) {
        if (e == null || e.name == null || !Concerts.configured(act)) return;
        Concerts.forArtist(act, e.name, "", new Concerts.OneCb() {
            @Override public void onResult(List<Concerts.Concert> list) {
                if (list.isEmpty() || !alive(col)) return;
                LinearLayout box = new LinearLayout(act);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(0, dp(22), 0, 0);
                heading(box, "Upcoming concerts", list.size() > 2 ? new View.OnClickListener() {
                    @Override public void onClick(View v) { openConcerts(e.name); }
                } : null, users, pal);
                HorizontalScrollView hs = new IosHScrollView(act);
                hs.setHorizontalScrollBarEnabled(false);
                hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
                hs.setClipToPadding(false);
                hs.setPadding(dp(16), 0, dp(16), 0);
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                int n = Math.min(6, list.size());
                for (int i = 0; i < n; i++) {
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(292), -2);
                    if (i < n - 1) cp.rightMargin = dp(12);
                    row.addView(ConcertsUi.card(act, sceneRoot, list.get(i), pal.accent, false, 292), cp);
                }
                hs.addView(row);
                box.addView(hs, new LinearLayout.LayoutParams(-1, -2));
                shelves.addView(box, 0, new LinearLayout.LayoutParams(-1, -2));
                enter(box, slot[0]++);
            }
        });
    }

    /**
     * Apple Music's "All upcoming concerts": a page of glass cards with the shows of the artists you listen to
     * (or only of [onlyArtist]), soonest first, grouped by month, with a Worldwide / your-country switch. The
     * shows come from the sources set up with Concerts (Ticketmaster, Bandsintown); without one the page says
     * how to add it.
     */
    public void openConcerts(final String onlyArtist) {
        final GradientDrawable[] bg = new GradientDrawable[1];
        final LinearLayout col = newLayer(null, bg);
        bg[0].setColors(new int[]{0xFF1A0F1E, 0xFF07050A, 0xFF000000});
        // two soft blobs of colour behind the glass, so it has something to bend
        if (col.getParent() != null && col.getParent().getParent() instanceof FrameLayout) {
            FrameLayout fl = (FrameLayout) col.getParent().getParent();
            View b1 = ConcertsUi.blob(act, ConcertsUi.BRAND, 360);
            FrameLayout.LayoutParams l1 = (FrameLayout.LayoutParams) b1.getLayoutParams();
            l1.gravity = Gravity.TOP | Gravity.END;
            l1.topMargin = -dp(120);
            l1.rightMargin = -dp(130);
            fl.addView(b1, 0, l1);
            View b2 = ConcertsUi.blob(act, 0xFF7A4DFF, 320);
            FrameLayout.LayoutParams l2 = (FrameLayout.LayoutParams) b2.getLayoutParams();
            l2.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
            l2.leftMargin = -dp(170);
            fl.addView(b2, 1, l2);
        }

        col.addView(new View(act), new LinearLayout.LayoutParams(-1, insetTop + dp(64)));
        TextView title = StatsUi.text(act, onlyArtist == null ? "Upcoming concerts" : onlyArtist, 32, Color.WHITE, 700);
        title.setPadding(dp(16), 0, dp(16), 0);
        col.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView sub = StatsUi.text(act, onlyArtist == null ? "Shows by the artists you listen to" : "Upcoming concerts", 14.5f, 0x99FFFFFF, 400);
        sub.setPadding(dp(16), dp(4), dp(16), 0);
        col.addView(sub, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        final List<Concerts.Concert> cur = new ArrayList<Concerts.Concert>();
        final String[] cc = {""};
        final int[] gen = {0};
        final int[] limit = {CONCERTS_PAGE};
        final int[] progress = {0, 0};
        final boolean[] loading = {false};
        final boolean[] noArtists = {false};
        final boolean[] first = {true};
        final Runnable[] paint = new Runnable[1];
        final Runnable[] load = new Runnable[1];

        final View.OnClickListener editKeys = new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                ConcertsUi.askKeys(act, ConcertsUi.BRAND, new Runnable() {
                    @Override public void run() { if (alive(col)) load[0].run(); }
                });
            }
        };

        final String home = Concerts.deviceCountry();
        if (home.length() > 0) {
            GlassSegmented seg = new GlassSegmented(act, new String[]{"Worldwide", Concerts.countryName(home)}, 0, sceneRoot,
                    new GlassSegmented.OnSelect() {
                        @Override public void onSelect(int i) {
                            cc[0] = i == 1 ? home : "";
                            load[0].run();
                        }
                    });
            LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, dp(42));
            gp.setMargins(dp(16), dp(18), dp(16), 0);
            col.addView(seg, gp);
        }
        body.setPadding(dp(16), dp(16), dp(16), 0);
        col.addView(body, new LinearLayout.LayoutParams(-1, -2));

        paint[0] = new Runnable() {
            @Override public void run() {
                if (!alive(col)) return;
                body.removeAllViews();
                if (!Concerts.configured(act)) {
                    body.addView(ConcertsUi.message(act, sceneRoot, "Connect a concerts source",
                            "Apple Music's concert listings come from ticketing partners. Add a free Ticketmaster key"
                                    + " (and, if you like, a Bandsintown app id) and Dial lists the upcoming shows of the artists you listen to.",
                            "Add key", editKeys), new LinearLayout.LayoutParams(-1, -2));
                    return;
                }
                if (loading[0]) {
                    body.addView(ConcertsUi.loading(act, sceneRoot, progress[1] > 1
                            ? "Looking for concerts • " + progress[0] + " of " + progress[1] : "Looking for concerts…"),
                            new LinearLayout.LayoutParams(-1, -2));
                } else if (cur.isEmpty()) {
                    String why;
                    if (onlyArtist != null) why = onlyArtist + " has no shows listed" + (cc[0].length() > 0 ? " in " + Concerts.countryName(cc[0]) : "") + ".";
                    else if (noArtists[0]) why = "Play some music first: concerts are looked up for the artists you listen to.";
                    else why = "None of the artists you listen to has a show coming up" + (cc[0].length() > 0 ? " in " + Concerts.countryName(cc[0]) + ". Try Worldwide." : ".");
                    body.addView(ConcertsUi.message(act, sceneRoot, "No upcoming concerts", why, null, null), new LinearLayout.LayoutParams(-1, -2));
                }
                int n = Math.min(limit[0], cur.size());
                int lastMonth = -1;
                for (int i = 0; i < n; i++) {
                    Concerts.Concert c = cur.get(i);
                    int mk = Concerts.year(c) * 12 + Concerts.month(c);
                    if (mk != lastMonth) {
                        lastMonth = mk;
                        TextView h = ConcertsUi.monthHeader(act, c);
                        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
                        hp.topMargin = dp(i == 0 ? (loading[0] ? 20 : 4) : 26);
                        hp.bottomMargin = dp(10);
                        body.addView(h, hp);
                    }
                    View card = ConcertsUi.card(act, sceneRoot, c, ConcertsUi.BRAND, onlyArtist == null, -1);
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
                    cp.bottomMargin = dp(10);
                    body.addView(card, cp);
                    if (first[0]) StatsUi.rise(card, Math.min(i, 8) * 55L);
                }
                if (!cur.isEmpty()) first[0] = false;
                if (cur.size() > n) {
                    View more = StatsUi.glassLabel(act, sceneRoot, "Show more", 0, 40, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            Haptics.play(v, Haptics.Haptic.TAP);
                            limit[0] += CONCERTS_PAGE;
                            paint[0].run();
                        }
                    });
                    LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-2, dp(40));
                    mp.gravity = Gravity.CENTER_HORIZONTAL;
                    mp.topMargin = dp(10);
                    body.addView(more, mp);
                }
                View keys = StatsUi.glassLabel(act, sceneRoot, "Concert sources", R.drawable.ic_ticket, 36, editKeys);
                LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(-2, dp(36));
                kp.gravity = Gravity.CENTER_HORIZONTAL;
                kp.topMargin = dp(24);
                body.addView(keys, kp);
            }
        };

        load[0] = new Runnable() {
            @Override public void run() {
                final int my = ++gen[0];
                cur.clear();
                limit[0] = CONCERTS_PAGE;
                first[0] = true;
                noArtists[0] = false;
                if (!Concerts.configured(act)) { loading[0] = false; paint[0].run(); return; }
                loading[0] = true;
                progress[0] = 0;
                progress[1] = 0;
                paint[0].run();
                if (onlyArtist != null) {
                    Concerts.forArtist(act, onlyArtist, cc[0], new Concerts.OneCb() {
                        @Override public void onResult(List<Concerts.Concert> list) {
                            if (my != gen[0]) return;
                            cur.clear();
                            cur.addAll(list);
                            loading[0] = false;
                            paint[0].run();
                        }
                    });
                    return;
                }
                List<String> artists = Concerts.myArtists(act, 14);
                noArtists[0] = artists.isEmpty();
                progress[1] = artists.size();
                Concerts.forArtists(act, artists, cc[0], new Concerts.ManyCb() {
                    @Override public void onBatch(List<Concerts.Concert> all, int done, int total) {
                        if (my != gen[0]) return;
                        boolean changed = all.size() != cur.size();
                        cur.clear();
                        cur.addAll(all);
                        progress[0] = done;
                        progress[1] = total;
                        boolean wasLoading = loading[0];
                        loading[0] = done < total;
                        // the list is redrawn when it grew and at the end, not for every artist that had nothing
                        if (changed || wasLoading != loading[0] || done == total) paint[0].run();
                    }
                });
            }
        };
        load[0].run();
    }

    // ------------------------------------------------------------ YouTube Music shelves (home, moods, artist extras)

    private static String channelId(String url) {
        if (url == null) return null;
        int i = url.indexOf("/channel/");
        if (i < 0) return url.startsWith("UC") ? url : null;
        String id = url.substring(i + 9);
        int q = id.indexOf('?');
        return q > 0 ? id.substring(0, q) : id;
    }

    /** Videos, singles, live performances, "fans might also like"... from the artist's own YouTube Music page. */
    /** What an artist page takes from the artist's YouTube Music page when the search gave nothing. */
    private interface ArtistFill {
        boolean needsAlbums();
        void songs(List<Song> list);
    }

    private void addArtistExtras(final LinearLayout col, final LinearLayout shelves, YtMusic.Entity e,
                                 final List<PaletteUser> users, final ArtistParts.Palette pal, final int[] washRef,
                                 final StatLook look, final int[] slot, final ArtistFill fill) {
        final String artistName = e.name;
        String id = channelId(e.url);
        if (id == null) return;
        final View wait = Skeletons.show(shelves, Skeletons.shelf(act, 1));
        InnerTube.browseAsync(id, null, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                Skeletons.remove(shelves, wait);
                if (!(col.getParent() instanceof ScrollView) || col.getParent().getParent() == null) return;
                if (!layers.contains(col.getParent().getParent())) return;
                if (look != null) look.apply(page);
                for (int i = 0; i < page.shelves.size(); i++) {
                    final InnerTube.Shelf sh = page.shelves.get(i);
                    String t = sh.title == null ? "" : sh.title.toLowerCase();
                    if (sh.style == InnerTube.STYLE_ABOUT) continue;
                    if (t.equals("top songs") || t.equals("songs")) {
                        List<Song> list = new ArrayList<Song>();
                        for (int k = 0; sh.cards != null && k < sh.cards.size(); k++) {
                            InnerTube.Card c = sh.cards.get(k);
                            if (c.videoId == null) continue;
                            Song x = songOf(c);
                            if (x.artist == null || x.artist.length() == 0) x.artist = artistName;
                            list.add(x);
                        }
                        fill.songs(list);       // does nothing when the page already has its songs
                        continue;
                    }
                    if (t.equals("albums") && !fill.needsAlbums()) continue;
                    if (sh.style == InnerTube.STYLE_LIST || sh.style == InnerTube.STYLE_MOODS || sh.cards == null || sh.cards.isEmpty()) {
                        renderShelf(shelves, sh);
                        continue;
                    }
                    final List<InnerTube.Card> cards = sh.cards;
                    List<Tile> tiles = new ArrayList<Tile>();
                    for (int k = 0; k < cards.size(); k++) {
                        final InnerTube.Card c = cards.get(k);
                        final int idx = k;
                        Tile tl = new Tile();
                        tl.title = c.title; tl.sub = c.sub; tl.thumb = c.thumb;
                        tl.wide = c.kind == InnerTube.VIDEO;
                        tl.open = new Runnable() { @Override public void run() { openCard(c, cards, idx); } };
                        tiles.add(tl);
                    }
                    artistShelf(shelves, sh.title == null ? "" : sh.title, tiles, users, pal, washRef, slot);
                }
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
            }
            @Override public void onError(Exception ex) { Skeletons.remove(shelves, wait); if (look != null) look.fail(); }
        });
    }

    private Song songOf(InnerTube.Card c) {
        if (c.song != null) return c.song;
        Song s = new Song();
        s.remote = true;
        s.videoId = c.videoId;
        s.webUrl = "https://www.youtube.com/watch?v=" + c.videoId;
        s.id = Song.idFor(c.videoId);
        s.title = c.title;
        s.album = "YouTube Music";
        s.thumbUrl = c.thumb;
        s.artist = artistFromSub(c.sub);
        return s;
    }

    /** The artist in a card's subtitle ("Song \u2022 Artist \u2022 3.1M plays"), or "" when it names none. */
    private static String artistFromSub(String sub) {
        if (sub == null) return "";
        String[] parts = sub.split(" \u2022 ");
        for (int i = 0; i < parts.length; i++) {
            String q = parts[i].trim();
            String l = q.toLowerCase();
            if (q.length() == 0 || l.equals("song") || l.equals("video") || l.equals("single") || l.equals("ep") || l.equals("album")
                    || l.equals("playlist") || l.matches("\\d{4}") || l.endsWith("views") || l.endsWith("plays") || l.endsWith("subscribers")
                    || l.endsWith("songs") || l.endsWith("tracks")) continue;
            return q;
        }
        return "";
    }

    /** What the person opens on Home teaches their taste: the artist, the style, the song. */
    private void learnFrom(InnerTube.Card c) {
        try {
            if (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO) {
                Taste.noteSong(act, songOf(c), null);
            } else if (c.kind == InnerTube.ARTIST) {
                YtMusic.Entity e = c.entity;
                if (e == null) {
                    e = new YtMusic.Entity();
                    e.kind = YtMusic.Entity.ARTIST; e.name = c.title; e.thumb = c.thumb; e.sub = "Artist";
                    if (c.browseId != null) e.url = "https://www.youtube.com/channel/" + c.browseId;
                }
                Taste.noteArtist(act, e, null);
            } else if (c.kind == InnerTube.ALBUM || c.kind == InnerTube.PLAYLIST) {
                Song s = new Song();
                s.artist = artistFromSub(c.sub);
                Taste.noteSong(act, s, null);
            } else if (c.kind == InnerTube.MOOD) {
                Taste.noteQuery(act, c.title);
            }
        } catch (Exception ignored) { }
    }

    private void openCard(InnerTube.Card c, List<InnerTube.Card> siblings, int index) {
        learnFrom(c);
        if (c.entity != null) {
            if (c.entity.kind == YtMusic.Entity.ARTIST) openArtist(c.entity); else openAlbum(c.entity);
            return;
        }
        if (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO) {
            List<Song> q = new ArrayList<Song>();
            int at = 0;
            for (int i = 0; i < siblings.size(); i++) {
                InnerTube.Card o = siblings.get(i);
                if (o.kind != InnerTube.SONG && o.kind != InnerTube.VIDEO) continue;
                if (o == c) at = q.size();
                q.add(songOf(o));
            }
            hub.setShuffle(false);
            hub.playList(q, at);
        } else if (c.kind == InnerTube.ARTIST) {
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ARTIST; e.name = c.title; e.thumb = c.thumb; e.sub = "Artist";
            e.url = "https://www.youtube.com/channel/" + c.browseId;
            openArtist(e);
        } else if (c.kind == InnerTube.PLAYLIST) {
            String id = c.playlistId != null ? c.playlistId : (c.browseId.startsWith("VL") ? c.browseId.substring(2) : c.browseId);
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ALBUM; e.name = c.title; e.thumb = c.thumb; e.sub = "Playlist \u2022 " + (c.sub == null ? "" : c.sub);
            e.url = "https://music.youtube.com/playlist?list=" + id;
            openAlbum(e);
        } else if (c.kind == InnerTube.ALBUM) {
            final YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ALBUM; e.name = c.title; e.thumb = c.thumb; e.sub = "Album \u2022 " + (c.sub == null ? "" : c.sub);
            InnerTube.albumPlaylistAsync(c.browseId, new YtMusic.Cb<String>() {
                @Override public void onResult(String url) { e.url = url; openAlbum(e); }
                @Override public void onError(Exception ex) { Notice.show(act, "Couldn't open this album."); }
            });
        } else if (c.kind == InnerTube.PODCAST && c.browseId != null) {
            openPodcast(c);
        } else if (c.kind == InnerTube.MOOD || c.kind == InnerTube.PODCAST) {
            openFeed(c.title, c.browseId, c.params, false);
        }
    }

    /** A chosen Home category's shelves, two a frame as Home's own feed comes in; stops once [gen][0] is not [my] any more. */
    public void renderShelvesInto(final LinearLayout col, final List<InnerTube.Shelf> shelves, final int[] gen, final int my) {
        final int[] at = {0};
        feedHandler.post(new Runnable() {
            @Override public void run() {
                if (gen[0] != my) return;
                int end = Math.min(shelves.size(), at[0] + 2);
                for (; at[0] < end; at[0]++) renderShelf(col, shelves.get(at[0]));
                if (at[0] < shelves.size()) feedHandler.postDelayed(this, 32);
            }
        });
    }

    private void renderShelf(LinearLayout col, final InnerTube.Shelf sh) { renderShelf(col, sh, false); }

    private void renderShelf(LinearLayout col, final InnerTube.Shelf sh, boolean forceBig) {
        if (sh.title != null) shelfHeader(col, sh.title, sh.strap);
        if (sh.style == InnerTube.STYLE_ABOUT) {
            TextView t = text(sh.body, 14, 0xCCFFFFFF, false);
            t.setMaxLines(6); t.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.setMargins(dp(20), 0, dp(20), 0);
            col.addView(t, lp);
            return;
        }
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final List<InnerTube.Card> cards = sh.cards;
        if (sh.style == InnerTube.STYLE_LIST) {
            int colW = Math.min(Math.round(act.getResources().getDisplayMetrics().widthPixels * 0.88f), dp(400));
            for (int start = 0; start < cards.size(); start += 4) {
                LinearLayout group = new LinearLayout(act);
                group.setOrientation(LinearLayout.VERTICAL);
                group.setBackground(new ChipGlassDrawable(act, 20));
                group.setPadding(dp(12), dp(4), dp(4), dp(4));
                for (int i = start; i < Math.min(cards.size(), start + 4); i++) {
                    final InnerTube.Card c = cards.get(i);
                    final int idx = i;
                    if (i > start) {
                        View line = new View(act);
                        line.setBackgroundColor(0x1FFFFFFF);
                        LinearLayout.LayoutParams lnp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(.5f)));
                        lnp.leftMargin = dp(60);
                        lnp.rightMargin = dp(8);
                        group.addView(line, lnp);
                    }
                    group.addView(listRow(c, new View.OnClickListener() {
                        @Override public void onClick(View v) { openCard(c, cards, idx); }
                    }));
                }
                LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(colW, -2);
                gp.rightMargin = dp(12);
                row.addView(group, gp);
            }
        } else if (sh.style == InnerTube.STYLE_MOODS) {
            for (int i = 0; i < cards.size(); i++) {
                final InnerTube.Card c = cards.get(i);
                final int idx = i;
                TextView tile = text(c.title, 15, Color.WHITE, true);
                tile.setGravity(Gravity.BOTTOM | Gravity.LEFT);
                tile.setPadding(dp(14), dp(10), dp(10), dp(12));
                GradientDrawable bgd = new GradientDrawable();
                bgd.setCornerRadius(dp(14));
                int base = c.color == 0 ? 0xFF3A3A3A : c.color;
                bgd.setColor(ColorUtil.mix(base, 0xFF000000, 0.35f));
                tile.setBackground(bgd);
                tile.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openCard(c, cards, idx); } });
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(150), dp(92));
                tp.rightMargin = dp(10);
                row.addView(tile, tp);
            }
        } else if (InnerTube.isVideoShelf(sh)) {
            int sw = act.getResources().getDisplayMetrics().widthPixels;
            int cw = Math.min(Math.round(sw * 0.70f), dp(320));
            int ch = Math.round(cw * 9f / 16f);
            for (int i = 0; i < cards.size(); i++) {
                final InnerTube.Card c = cards.get(i);
                final int idx = i;
                LinearLayout cell = new LinearLayout(act);
                cell.setOrientation(LinearLayout.VERTICAL);
                FrameLayout frame = new FrameLayout(act);
                ImageView art = new ImageView(act);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setBackgroundColor(0x22FFFFFF);
                round(art, dp(12));
                img(c.thumb, ArtLoader.S_TILE, art, null);
                frame.addView(art, new FrameLayout.LayoutParams(-1, -1));
                if (c.duration != null && c.duration.length() > 0) {
                    TextView badge = text(c.duration, 12, Color.WHITE, false);
                    badge.setPadding(dp(6), dp(2), dp(6), dp(2));
                    GradientDrawable bb = new GradientDrawable();
                    bb.setColor(0xB8000000);
                    bb.setCornerRadius(dp(6));
                    badge.setBackground(bb);
                    FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
                    bp.setMargins(0, 0, dp(8), dp(8));
                    frame.addView(badge, bp);
                }
                cell.addView(frame, new LinearLayout.LayoutParams(cw, ch));
                TextView t = text(c.title, 16, Color.WHITE, true);
                t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(cw, -2);
                tp.topMargin = dp(10);
                cell.addView(t, tp);
                TextView sb = text(c.sub == null ? "" : c.sub, 14, 0x99FFFFFF, false);
                sb.setSingleLine(true); sb.setEllipsize(TextUtils.TruncateAt.END);
                cell.addView(sb, new LinearLayout.LayoutParams(cw, -2));
                cell.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openCard(c, cards, idx); } });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.rightMargin = dp(14);
                row.addView(cell, cp);
            }
        } else if (forceBig || (sh.title != null && sh.title.toLowerCase().contains("picks"))) {
            int sw = act.getResources().getDisplayMetrics().widthPixels;
            int cw = Math.min(Math.round(sw * 0.70f), dp(320));
            int ch = Math.round(cw / 0.92f);
            for (int i = 0; i < cards.size(); i++) {
                final InnerTube.Card c = cards.get(i);
                final int idx = i;
                FrameLayout frame = new FrameLayout(act);
                frame.setBackgroundColor(0x22FFFFFF);
                round(frame, dp(18));
                ImageView art = new ImageView(act);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img(c.thumb, ArtLoader.S_TILE, art, null);
                frame.addView(art, new FrameLayout.LayoutParams(-1, -1));
                LinearLayout cap = new LinearLayout(act);
                cap.setOrientation(LinearLayout.VERTICAL);
                cap.setPadding(dp(16), dp(34), dp(16), dp(14));
                cap.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xC7000000}));
                TextView t = text(c.title, 22, Color.WHITE, true);
                t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
                cap.addView(t);
                if (c.sub != null && c.sub.length() > 0) {
                    TextView sb = text(c.sub, 14, 0xB8FFFFFF, false);
                    sb.setMaxLines(2); sb.setEllipsize(TextUtils.TruncateAt.END);
                    cap.addView(sb);
                }
                frame.addView(cap, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
                frame.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openCard(c, cards, idx); } });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(cw, ch);
                cp.rightMargin = dp(14);
                row.addView(frame, cp);
            }
        } else {
            boolean big = forceBig || (sh.title != null && sh.title.toLowerCase().contains("picks"));
            for (int i = 0; i < cards.size(); i++) {
                final InnerTube.Card c = cards.get(i);
                final int idx = i;
                boolean video = c.kind == InnerTube.VIDEO;
                int w = big ? 220 : (video ? 240 : 150);
                int h = big ? 220 : (video ? 135 : 150);
                LinearLayout cell = new LinearLayout(act);
                cell.setOrientation(LinearLayout.VERTICAL);
                ImageView art = new ImageView(act);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setBackgroundColor(0x22FFFFFF);
                if (c.kind == InnerTube.ARTIST) round(art, dp(w / 2f)); else round(art, dp(10));
                img(c.thumb, ArtLoader.S_TILE, art, null);
                cell.addView(art, new LinearLayout.LayoutParams(dp(w), dp(h)));
                TextView t = text(c.title, 13, Color.WHITE, false);
                t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
                if (c.kind == InnerTube.ARTIST) t.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(w), -2);
                tp.topMargin = dp(8);
                cell.addView(t, tp);
                TextView sb = text(c.sub == null ? "" : c.sub, 12, 0x99FFFFFF, false);
                sb.setSingleLine(true); sb.setEllipsize(TextUtils.TruncateAt.END);
                if (c.kind == InnerTube.ARTIST) sb.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.addView(sb, new LinearLayout.LayoutParams(dp(w), -2));
                cell.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { openCard(c, cards, idx); } });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.rightMargin = dp(12);
                row.addView(cell, cp);
            }
        }
        hs.addView(row);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.bottomMargin = dp(26);
        col.addView(hs, hp);
    }

    /** A shelf heading as the original's SectionHeader: 16dp gutters, 10dp above and below, subtitle under the title. */
    private void shelfHeader(LinearLayout col, String title, String subtitle) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 22, Color.WHITE, true);
        t.setTypeface(Fonts.of(act, 700));
        t.setLetterSpacing(-0.4f / 22f);
        t.setMaxLines(2); t.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (subtitle != null && subtitle.trim().length() > 0) {
            TextView st = text(subtitle, 16, 0x99FFFFFF, false);
            st.setSingleLine(true); st.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(st, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(24), dp(16), dp(10));
        col.addView(box, lp);
    }

    private View listRow(final InnerTube.Card c, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0x22FFFFFF);
        round(art, dp(10));
        img(c.thumb, ArtLoader.S_ROW, art, null);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(48), dp(48));
        ap.rightMargin = dp(12);
        row.addView(art, ap);
        ArtLoader.shape(art, c.thumb);
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(c.title, 16, Color.WHITE, true);
        t.setSingleLine(true); t.setEllipsize(TextUtils.TruncateAt.END);
        TextView a = text(c.sub == null ? "" : c.sub, 13, 0x99FFFFFF, false);
        a.setSingleLine(true); a.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(t); tx.addView(a);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        if (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO) {
            ImageView more = new ImageView(act);
            more.setImageResource(R.drawable.ic_more_vert);
            more.setColorFilter(0x99FFFFFF);
            more.setPadding(dp(12), dp(12), dp(12), dp(12));
            more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.songMore(songOf(c), v); } });
            row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        row.setOnClickListener(click);
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(62)));
        return row;
    }

    /** "For You": the home feed. */
    public void openHome() { openFeed("For You", "FEmusic_home", null, true); }

    public interface FeedCb {
        void onChips(List<InnerTube.Card> chips);
        void onFailed();
        View recentSection();
    }

    /**
     * Top Picks for You is Spotify's own picks for the person's library when it is connected, in place of the
     * ones YouTube Music chose for the account.
     */
    private void putLibraryPicksFirst(List<InnerTube.Shelf> shelves) {
        if (!SpotifyRecs.on(act)) return;
        List<Song> picks = SpotifyRecs.dialCached();
        if (picks.isEmpty()) return;
        InnerTube.Shelf top = new InnerTube.Shelf();
        top.title = "Top Picks for You";
        for (int i = 0; i < picks.size() && top.cards.size() < 8; i++) {
            Song g = picks.get(i);
            InnerTube.Card c = new InnerTube.Card();
            c.kind = InnerTube.SONG;
            c.title = g.title;
            c.sub = g.artist;
            c.thumb = g.thumbUrl;
            c.videoId = g.videoId;
            c.song = g;
            top.cards.add(c);
        }
        if (top.cards.isEmpty()) return;
        if (!shelves.isEmpty() && shelves.get(0) != null && shelves.get(0).style != InnerTube.STYLE_ABOUT) shelves.set(0, top);
        else shelves.add(0, top);
    }

    private final android.os.Handler feedHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int feedGen;

    // ---- Home's feed appears at once: the shelves, the three discovery shelves and the community one
    private final java.util.ArrayList<View> held = new java.util.ArrayList<View>();
    private View revealSkeleton;
    private int revealWaits;

    private void startReveal(final LinearLayout col, View skeleton, final View keep, final int my) {
        revealSkeleton = skeleton;
        revealWaits = 5;
        held.clear();
        col.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override public void onChildViewAdded(View parent, View child) {
                if (child == revealSkeleton || child == keep || child.getVisibility() != View.VISIBLE) return;
                child.setVisibility(View.GONE);
                held.add(child);
            }
            @Override public void onChildViewRemoved(View parent, View child) { held.remove(child); }
        });
        // a slow or silent connection does not keep the whole page waiting
        feedHandler.postDelayed(new Runnable() {
            @Override public void run() { if (my == feedGen) endReveal(col); }
        }, 4000);
    }

    private void arrived(LinearLayout col, int my) {
        if (my == feedGen && revealSkeleton != null && --revealWaits <= 0) endReveal(col);
    }

    /** As [arrived], after the answer that is being handled has filled its place. */
    private void arrivedSoon(final LinearLayout col, final int my) {
        feedHandler.post(new Runnable() {
            @Override public void run() { arrived(col, my); }
        });
    }

    void endReveal(LinearLayout col) {
        col.setOnHierarchyChangeListener(null);
        if (revealSkeleton != null) col.removeView(revealSkeleton);
        revealSkeleton = null;
        for (int i = 0; i < held.size(); i++) held.get(i).setVisibility(View.VISIBLE);
        held.clear();
    }

    /** Loads Home's feed. Its first real shelf becomes the tall Top Picks row,
     * followed by local Recents and then the ordinary YouTube Music shelves. */
    public void loadFeedInto(final LinearLayout col, final FeedCb cb) {
        final int my = ++feedGen;
        endReveal(col);
        col.removeAllViews();
        final View recent = cb == null ? null : cb.recentSection();
        if (recent != null) {
            if (recent.getParent() instanceof ViewGroup) ((ViewGroup) recent.getParent()).removeView(recent);
            col.addView(recent);
        }
        final View p = Skeletons.show(col, Skeletons.feed(act));
        InnerTube.browseAsync("FEmusic_home", null, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(final InnerTube.Page page) {
                if (my != feedGen) return;
                // Shelves are built out of sight behind the skeleton and shown in one go.
                startReveal(col, p, recent, my);
                // Suggestions, videos and music all come in the order the person's own taste asks for.
                Recommender.personalize(act, page.shelves, true);
                Recommender.rankChips(act, page.chips);
                putLibraryPicksFirst(page.shelves);
                YtStore.cacheFeed(act, page);
                if (cb != null) cb.onChips(page.chips);
                final String hint = Recommender.feedHint(act, page.shelves);

                if (page.shelves.isEmpty()) {
                    endReveal(col);
                    if (cb != null) cb.recentSection();
                    addDiscovery(col, my, hint);
                    feedMessage(col, "Nothing to show here right now.", cb, my);
                    return;
                }

                int firstShelf = 0;
                InnerTube.Shelf first = page.shelves.get(0);
                if (first != null && first.style != InnerTube.STYLE_ABOUT && !first.cards.isEmpty()) {
                    View picks = topPicksShelf(first.cards, page.shelves);
                    if (picks != null) {
                        col.addView(picks);
                        firstShelf = 1;
                    }
                }
                if (cb != null) cb.recentSection();   // already in place above; refresh its rows
                // The three discovery shelves hold their places here and fill in as each answer arrives.
                addDiscovery(col, my, hint);
                addCommunity(col, my, page.shelves);
                final boolean moodFollowsRecents = recent != null && recent.getVisibility() == View.VISIBLE;
                final boolean[] moodsAdded = {false};
                if (moodFollowsRecents) {
                    col.addView(homeMoodShelf());
                    moodsAdded[0] = true;
                }

                final int startAt = firstShelf;
                final int[] at = {startAt};
                final int[] rendered = {0};
                final boolean[] supplementsStarted = {false};
                final Runnable step = new Runnable() {
                    @Override public void run() {
                        if (my != feedGen) return;
                        int end = Math.min(page.shelves.size(), at[0] + 2);
                        for (; at[0] < end; at[0]++) {
                            if (!isCommunity(page.shelves.get(at[0]))) renderShelf(col, page.shelves.get(at[0]));
                            rendered[0]++;
                            if (rendered[0] == 2 && !moodsAdded[0]) {
                                col.addView(homeMoodShelf());
                                moodsAdded[0] = true;
                            }
                        }
                        if (at[0] >= page.shelves.size() && !moodsAdded[0]) {
                            col.addView(homeMoodShelf());
                            moodsAdded[0] = true;
                        }
                        if (at[0] < page.shelves.size()) feedHandler.postDelayed(this, 32);
                        else if (!supplementsStarted[0]) { supplementsStarted[0] = true; loadSupplements(col, page.shelves, my); arrived(col, my); }
                    }
                };
                step.run();
            }
            @Override public void onError(Exception ex) {
                if (my != feedGen) return;
                col.removeView(p);
                if (cb != null) cb.onFailed();
                if (cb != null) cb.recentSection();
                addDiscovery(col, my, "");
                feedMessage(col, "Couldn't load For You.\nTap to try again.", cb, my);
            }
        });
    }

    /**
     * Artists you should know, More of what you love and Especially for you, on Home under Recents. They
     * follow the person's taste (Taste), which Home itself keeps learning from what they open and play.
     * Each shelf has its own place in the column and fills it when its answer arrives, so they keep their
     * order whichever is ready first; one that comes back empty adds nothing, and one that arrives after
     * Home was reloaded is dropped. [hint] stands in for the taste while the person has none yet.
     */
    private void addDiscovery(final LinearLayout col, final int my, final String hint) {
        final LinearLayout artistsSlot = discoverySlot(col);
        final LinearLayout lovedSlot = discoverySlot(col);
        final LinearLayout forYouSlot = discoverySlot(col);

        Recommender.artistsAsync(act, hint, null, new YtMusic.Cb<List<YtMusic.Entity>>() {
            @Override public void onResult(List<YtMusic.Entity> l) {
                arrivedSoon(col, my); if (my != feedGen || artistsSlot.getParent() != col || l.isEmpty()) return;
                renderShelf(artistsSlot, Recommender.artistsShelf(l));
            }
            @Override public void onError(Exception e) { arrived(col, my); android.util.Log.w("DialRec", "artists shelf failed", e); }
        });
        Recommender.lovedAsync(act, hint, null, new YtMusic.Cb<List<Song>>() {
            @Override public void onResult(List<Song> l) {
                arrivedSoon(col, my); if (my != feedGen || lovedSlot.getParent() != col || l.isEmpty()) return;
                renderShelf(lovedSlot, Recommender.lovedShelf(l));
            }
            @Override public void onError(Exception e) { arrived(col, my); android.util.Log.w("DialRec", "loved shelf failed", e); }
        });
        Recommender.forYouAsync(act, hint, null, new YtMusic.Cb<List<YtMusic.Entity>>() {
            @Override public void onResult(List<YtMusic.Entity> l) {
                arrivedSoon(col, my); if (my != feedGen || forYouSlot.getParent() != col || l.isEmpty()) return;
                renderShelf(forYouSlot, Recommender.forYouShelf(l));
            }
            @Override public void onError(Exception e) { arrived(col, my); android.util.Log.w("DialRec", "forYou shelf failed", e); }
        });
    }

    private static boolean isCommunity(InnerTube.Shelf s) {
        return s != null && s.title != null && CommunityShelf.TITLE.equalsIgnoreCase(s.title.trim());
    }

    /** "From the community", in the original's preview cards: taken from the feed, or read further down it. */
    private void addCommunity(final LinearLayout col, final int my, List<InnerTube.Shelf> loaded) {
        final LinearLayout slot = discoverySlot(col);
        final CommunityShelf.Host h = new CommunityShelf.Host() {
            @Override public void open(InnerTube.Card c) { openCard(c, java.util.Collections.singletonList(c), 0); }
            @Override public void songMenu(Song s, View anchor) { host.songMore(s, anchor); }
        };
        for (InnerTube.Shelf s : loaded) {
            if (isCommunity(s) && CommunityShelf.build(act, slot, s, h)) { arrived(col, my); return; }
        }
        InnerTube.async(new java.util.concurrent.Callable<InnerTube.Shelf>() {
            @Override public InnerTube.Shelf call() throws Exception { return InnerTube.communityShelf(); }
        }, new YtMusic.Cb<InnerTube.Shelf>() {
            @Override public void onResult(InnerTube.Shelf s) {
                arrivedSoon(col, my); if (my == feedGen && slot.getParent() == col && s != null) CommunityShelf.build(act, slot, s, h);
            }
            @Override public void onError(Exception e) { arrived(col, my); android.util.Log.w("DialRec", "community shelf failed", e); }
        });
    }

    /** An empty place in Home's column that a discovery shelf fills in when it is ready. */
    private LinearLayout discoverySlot(LinearLayout col) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.VERTICAL);
        col.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }

    /** New releases and explore shelves under Home's feed, without repeats, as the original adds them. */
    private void loadSupplements(final LinearLayout col, final List<InnerTube.Shelf> core, final int my) {
        final List<InnerTube.Shelf> shown = new ArrayList<InnerTube.Shelf>(core);
        final java.util.HashSet<String> titles = new java.util.HashSet<String>();
        for (int i = 0; i < core.size(); i++) if (core.get(i).title != null) titles.add(core.get(i).title.toLowerCase(java.util.Locale.ROOT));
        for (int k = 0; k < InnerTube.HOME_SUPPLEMENTS.length; k++) {
            InnerTube.supplementAsync(InnerTube.HOME_SUPPLEMENTS[k], new YtMusic.Cb<List<InnerTube.Shelf>>() {
                @Override public void onResult(List<InnerTube.Shelf> shelves) {
                    if (my != feedGen) return;
                    List<InnerTube.Shelf> fresh = InnerTube.withoutRepeatsOf(shelves, shown);
                    Recommender.personalize(act, fresh, false);
                    for (int i = 0; i < fresh.size(); i++) {
                        InnerTube.Shelf s = fresh.get(i);
                        if (isCommunity(s)) continue;            // it has its own place above
                        if (s.title != null && !titles.add(s.title.toLowerCase(java.util.Locale.ROOT))) continue;
                        shown.add(s);
                        renderShelf(col, s);
                    }
                }
                @Override public void onError(Exception e) { }
            });
        }
    }

    private int podcastGen;

    private static boolean usableShelf(InnerTube.Shelf s) {
        return s != null && s.style != InnerTube.STYLE_ABOUT && s.style != InnerTube.STYLE_MOODS && s.cards != null && !s.cards.isEmpty();
    }

    /** The Podcasts tab: the Podcasts chip of Home (shows picked for you, episodes by category), then the landing page. */
    /** Puts the person's own section back on top each time the Podcasts page is refilled. */
    public Runnable podcastsTop;

    public void loadPodcastsInto(final LinearLayout col, final Runnable onDone) {
        final int my = ++podcastGen;
        col.removeAllViews();
        if (podcastsTop != null) podcastsTop.run();
        final View p = Skeletons.show(col, Skeletons.feed(act));
        InnerTube.browseAsync("FEmusic_home", InnerTube.PODCASTS_CHIP_PARAMS, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) { podcastLanding(col, p, my, onDone, page.shelves); }
            @Override public void onError(Exception ex) { podcastLanding(col, p, my, onDone, new ArrayList<InnerTube.Shelf>()); }
        });
    }

    private void podcastLanding(final LinearLayout col, final View p, final int my, final Runnable onDone, final List<InnerTube.Shelf> picked) {
        if (my != podcastGen) return;
        InnerTube.browseAsync("FEmusic_non_music_audio", null, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                if (my != podcastGen) return;
                col.removeView(p);
                List<InnerTube.Shelf> first = new ArrayList<InnerTube.Shelf>();
                for (int i = 0; i < picked.size(); i++) if (usableShelf(picked.get(i))) first.add(picked.get(i));
                List<InnerTube.Shelf> landing = new ArrayList<InnerTube.Shelf>();
                for (int i = 0; i < page.shelves.size(); i++) if (usableShelf(page.shelves.get(i))) landing.add(page.shelves.get(i));
                List<InnerTube.Shelf> all = new ArrayList<InnerTube.Shelf>(first);
                all.addAll(InnerTube.withoutRepeatsOf(landing, first));
                showPodcastShelves(col, all, my, onDone);
            }
            @Override public void onError(Exception ex) {
                if (my != podcastGen) return;
                col.removeView(p);
                List<InnerTube.Shelf> first = new ArrayList<InnerTube.Shelf>();
                for (int i = 0; i < picked.size(); i++) if (usableShelf(picked.get(i))) first.add(picked.get(i));
                if (first.isEmpty()) {
                    podcastMessage(col, "Couldn't load Podcasts.\nTap to try again.", onDone);
                    if (onDone != null) onDone.run();
                } else showPodcastShelves(col, first, my, onDone);
            }
        });
    }

    private void showPodcastShelves(final LinearLayout col, final List<InnerTube.Shelf> all, final int my, final Runnable onDone) {
        if (all.isEmpty()) { podcastMessage(col, "No podcasts to show right now.\nTap to try again.", onDone); return; }

        // The page as the original lays it out: the shows as a dial, a row of shows for you under it, then the
        // episodes shelf by shelf.
        final List<InnerTube.Card> shows = new ArrayList<InnerTube.Card>();
        final java.util.HashSet<String> seenShows = new java.util.HashSet<String>();
        for (int i = 0; i < all.size(); i++) {
            List<InnerTube.Card> cs = all.get(i).cards;
            for (int k = 0; k < cs.size(); k++) {
                InnerTube.Card c = cs.get(k);
                if (c.kind == InnerTube.PODCAST && c.browseId != null && seenShows.add(c.browseId)) shows.add(c);
            }
        }
        int dialN = shows.size() >= 9 ? 9 : shows.size() >= 6 ? 6 : shows.size() >= 3 ? 3 : 0;
        if (dialN > 0) podcastDial(col, new ArrayList<InnerTube.Card>(shows.subList(0, dialN)));
        if (shows.size() - dialN >= 2) {
            podcastShowsRow(col, "Shows for You", new ArrayList<InnerTube.Card>(shows.subList(dialN, Math.min(shows.size(), dialN + 12))));
        }

        final java.util.HashSet<String> titles = new java.util.HashSet<String>();
        final int[] at = {0};
        final Runnable step = new Runnable() {
            @Override
            public void run() {
                if (my != podcastGen) return;
                int end = Math.min(all.size(), at[0] + 2);
                for (; at[0] < end; at[0]++) {
                    InnerTube.Shelf s = all.get(at[0]);
                    if (onlyShows(s)) continue;
                    if (s.title != null && !titles.add(s.title.toLowerCase(java.util.Locale.ROOT))) continue;
                    if (isEpisodeShelf(s)) episodeShelf(col, s);
                    else renderShelf(col, s, titles.size() == 1 && s.style == InnerTube.STYLE_CAROUSEL && !InnerTube.isVideoShelf(s));
                }
                if (at[0] < all.size()) feedHandler.postDelayed(this, 32);
            }
        };
        step.run();
    }

    /** A shelf of nothing but shows: those are on the dial and in the shows row already. */
    private static boolean onlyShows(InnerTube.Shelf s) {
        if (s.cards.isEmpty()) return false;
        for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).kind != InnerTube.PODCAST) return false;
        return true;
    }

    private static boolean isEpisodeShelf(InnerTube.Shelf s) {
        int n = 0;
        for (int i = 0; i < s.cards.size(); i++) if (s.cards.get(i).episode) n++;
        return n > 0 && n >= s.cards.size() / 2;
    }

    // ------------------------------------------------------------ the Podcasts page, as the original draws it

    /** One show: its cover with a hairline edge, and its name under it. */
    private View showTile(final InnerTube.Card c, int sizePx, float radiusDp) {
        LinearLayout tile = new LinearLayout(act);
        tile.setOrientation(LinearLayout.VERTICAL);
        FrameLayout art = new FrameLayout(act);
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(0xFF1A1A1A);
        bgd.setCornerRadius(dp(radiusDp));
        art.setBackground(bgd);
        round(art, dp(radiusDp));
        ImageView cover = new ImageView(act);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.addView(cover, new FrameLayout.LayoutParams(-1, -1));
        img(c.thumb, ArtLoader.S_TILE, cover, null);
        View edge = new View(act);
        GradientDrawable eb = new GradientDrawable();
        eb.setColor(Color.TRANSPARENT);
        eb.setStroke(Math.max(1, dp(0.5f)), 0x2EFFFFFF);
        eb.setCornerRadius(dp(radiusDp));
        edge.setBackground(eb);
        art.addView(edge, new FrameLayout.LayoutParams(-1, -1));
        tile.addView(art, new LinearLayout.LayoutParams(sizePx, sizePx));
        TextView name = text(c.title == null ? "" : c.title, 12, 0xE6FFFFFF, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(dp(2), dp(7), dp(2), 0);
        tile.addView(name, new LinearLayout.LayoutParams(sizePx, -2));
        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                if (c.kind == InnerTube.PODCAST && c.browseId != null) openPodcast(c);
                else openFeed(c.title, c.browseId, c.params, false);
            }
        });
        return tile;
    }

    /** The shows as a three-wide dial at the top of the page. */
    private void podcastDial(LinearLayout col, List<InnerTube.Card> shows) {
        int pad = dp(16), gap = dp(12), cols = 3;
        int screenW = act.getResources().getDisplayMetrics().widthPixels;
        int tile = (screenW - pad * 2 - gap * (cols - 1)) / cols;
        LinearLayout grid = new LinearLayout(act);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(pad, dp(6), pad, dp(8));
        for (int r = 0; r * cols < shows.size(); r++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int k = 0; k < cols && r * cols + k < shows.size(); k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(tile, -2);
                if (k < cols - 1) lp.rightMargin = gap;
                row.addView(showTile(shows.get(r * cols + k), tile, 18f), lp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.bottomMargin = dp(12);
            grid.addView(row, rp);
        }
        col.addView(grid, new LinearLayout.LayoutParams(-1, -2));
    }

    /** The row of larger show cards under the dial. */
    private void podcastShowsRow(LinearLayout col, String heading, List<InnerTube.Card> shows) {
        homeSectionHeader(col, heading);
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int size = dp(156);
        for (int i = 0; i < shows.size(); i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, -2);
            lp.rightMargin = dp(12);
            row.addView(showTile(shows.get(i), size, 14f), lp);
        }
        hs.addView(row, new ViewGroup.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.bottomMargin = dp(8);
        col.addView(hs, hp);
    }

    /** A shelf of episodes as rows: a 16:9 still, the title, the show and length, the episode playing highlighted. */
    private void episodeShelf(LinearLayout col, InnerTube.Shelf sh) {
        if (sh.title != null) shelfHeader(col, sh.title, sh.strap);
        List<InnerTube.Card> eps = new ArrayList<InnerTube.Card>();
        for (int i = 0; i < sh.cards.size(); i++) if (sh.cards.get(i).episode) eps.add(sh.cards.get(i));
        for (int i = 0; i < eps.size() && i < 6; i++) col.addView(episodeRow(eps.get(i), eps, i), new LinearLayout.LayoutParams(-1, -2));
    }

    private View episodeRow(final InnerTube.Card c, final List<InnerTube.Card> all, final int idx) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(16), dp(10), dp(6), dp(10));
        Song now = hub.current();
        boolean current = now != null && c.videoId != null && c.videoId.equals(now.videoId);
        if (current) {
            GradientDrawable hl = new GradientDrawable();
            hl.setColor(0x24FFFFFF);
            hl.setCornerRadius(dp(14));
            row.setBackground(hl);
        }

        FrameLayout still = new FrameLayout(act);
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(0xFF1A1A1A);
        sb.setCornerRadius(dp(8));
        still.setBackground(sb);
        round(still, dp(8));
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        still.addView(art, new FrameLayout.LayoutParams(-1, -1));
        img(c.thumb, ArtLoader.S_ROW * 2, art, null);
        if (c.duration != null) {
            TextView len = text(c.duration, 11, Color.WHITE, true);
            GradientDrawable lb = new GradientDrawable();
            lb.setColor(0x99000000);
            lb.setCornerRadius(dp(5));
            len.setBackground(lb);
            len.setPadding(dp(5), dp(2), dp(5), dp(2));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
            lp.setMargins(0, 0, dp(5), dp(5));
            still.addView(len, lp);
        }
        row.addView(still, new LinearLayout.LayoutParams(dp(112), dp(63)));

        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(c.title == null ? "" : c.title, 16, current ? 0xFFFFFFFF : 0xFFFFFFFF, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(title);
        if (c.sub != null && c.sub.length() > 0) {
            TextView meta = text(c.sub, 13, 0x99FFFFFF, false);
            meta.setMaxLines(2);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            meta.setPadding(0, dp(4), 0, 0);
            tx.addView(meta);
        }
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(14);
        row.addView(tx, tp);

        ImageView more = new ImageView(act);
        more.setImageResource(R.drawable.ic_more_vert);
        more.setColorFilter(0x99FFFFFF);
        more.setPadding(dp(10), dp(10), dp(10), dp(10));
        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.songMore(songOf(c), v); }
        });
        row.addView(more, new LinearLayout.LayoutParams(dp(40), dp(40)));

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                List<Song> q = new ArrayList<Song>();
                int at = 0;
                for (int i = 0; i < all.size(); i++) {
                    if (all.get(i) == c) at = q.size();
                    q.add(songOf(all.get(i)));
                }
                hub.setShuffle(false);
                hub.playList(q, at);
                host.onWatch();
            }
        });
        return row;
    }

    private void podcastMessage(final LinearLayout col, String msg, final Runnable retry) {
        TextView t = text(msg, 15, 0x99FFFFFF, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(32), dp(40), dp(32), dp(40));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadPodcastsInto(col, retry); }
        });
        col.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView homeSectionHeader(LinearLayout parent, String title) {
        TextView t = text(title, 22, Color.WHITE, true);
        // headlineMedium: W700, 22sp, -0.4sp tracking
        t.setTypeface(Fonts.of(act, 700));
        t.setLetterSpacing(-0.4f / 22f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(20), dp(10), dp(20), dp(10));
        parent.addView(t, lp);
        return t;
    }

    /** Tall 3:4 artwork cards, with their captions on the artwork as in the original Home. */
    private View topPicksShelf(final List<InnerTube.Card> source, List<InnerTube.Shelf> others) {
        if (source == null || source.isEmpty()) return null;
        final ArrayList<InnerTube.Card> picks = new ArrayList<InnerTube.Card>();
        for (int i = 0; i < source.size() && i < 8; i++) picks.add(source.get(i));
        if (picks.isEmpty()) return null;

        LinearLayout section = new LinearLayout(act);
        section.setOrientation(LinearLayout.VERTICAL);
        homeSectionHeader(section, "Top Picks for You");

        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(20), 0, dp(20), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        int screenDp = Math.round(act.getResources().getDisplayMetrics().widthPixels / d);
        final int cardW = Math.min(280, Math.max(176, Math.round(screenDp * 0.60f)));
        final int cardH = Math.round(cardW / 0.75f);
        final PickMotion motion = new PickMotion(section, hs);
        for (int i = 0; i < picks.size(); i++) {
            final InnerTube.Card c = picks.get(i);
            final int index = i;
            FrameLayout card = new FrameLayout(act);
            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(0xFF171717);
            cardBg.setCornerRadius(dp(12));
            card.setBackground(cardBg);
            round(card, dp(12));

            // the original's release card: the cover whole, a square at the top, its lower edge running on out of focus
            final ImageView foot = new ImageView(act);
            foot.setScaleType(ImageView.ScaleType.FIT_XY);
            card.addView(foot, new FrameLayout.LayoutParams(-1, dp(cardH) * 42 / 100, Gravity.BOTTOM));
            PickFade art = new PickFade(act);
            final ImageView cover = new ImageView(act);
            cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.addView(cover, new FrameLayout.LayoutParams(-1, -1));
            card.addView(art, new FrameLayout.LayoutParams(-1, dp(cardW), Gravity.TOP));
            img(c.thumb, ArtLoader.S_BIG, cover, new Runnable() {
                @Override public void run() { softFoot(cover, foot); }
            });
            motion.add(card, art, c);

            View shade = new View(act);
            GradientDrawable fade = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x14000000, 0x99000000});
            shade.setBackground(fade);
            card.addView(shade, new FrameLayout.LayoutParams(-1, -1));

            ImageView mark = new ImageView(act);
            mark.setImageResource(R.drawable.ic_dial_mark);
            mark.setColorFilter(Color.WHITE);
            FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(16), dp(20), Gravity.RIGHT | Gravity.TOP);
            mp.setMargins(0, dp(12), dp(12), 0);
            card.addView(mark, mp);

            LinearLayout caption = new LinearLayout(act);
            caption.setOrientation(LinearLayout.VERTICAL);
            caption.setPadding(dp(14), 0, dp(14), dp(16));
            TextView eyebrow = text("MADE FOR YOU", 11, 0xD9FFFFFF, false);
            eyebrow.setLetterSpacing(0.045f);
            TextView title = text(c.title == null ? "Recommended" : c.title, 17, Color.WHITE, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            caption.addView(eyebrow, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
            tl.topMargin = dp(3);
            caption.addView(title, tl);
            if (c.sub != null && c.sub.trim().length() > 0) {
                TextView subtitle = text(c.sub, 12, 0xD0FFFFFF, false);
                subtitle.setMaxLines(1);
                subtitle.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
                sl.topMargin = dp(2);
                caption.addView(subtitle, sl);
            }
            FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.LEFT);
            card.addView(caption, cp);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openCard(c, picks, index); }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(cardW), dp(cardH));
            lp.rightMargin = dp(14);
            row.addView(card, lp);
        }
        addStations(row, picks, others, cardW, cardH);
        hs.addView(row);
        section.addOnAttachStateChangeListener(motion);
        section.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = dp(26);
        section.setLayoutParams(sp);
        return section;
    }

    // ------------------------------------------------------------ Top Picks: stations and moving covers

    /** A tiny copy of the cover's lower part, stretched: soft without a blur pass on every frame. */
    private static void softFoot(ImageView cover, ImageView foot) {
        if (!(cover.getTag() instanceof Bitmap)) return;
        try {
            Bitmap b = (Bitmap) cover.getTag();
            int from = b.getHeight() * 58 / 100;
            Bitmap low = Bitmap.createBitmap(b, 0, from, b.getWidth(), b.getHeight() - from);
            foot.setImageBitmap(Bitmap.createScaledBitmap(low, 10, 6, true));
        } catch (Throwable ignored) { }
    }

    /** "Your Station" leads the row and "Discovery Station" sits third, with the original's drawn artwork. */
    private void addStations(LinearLayout row, List<InnerTube.Card> picks, List<InnerTube.Shelf> others, int cardW, int cardH) {
        final List<Song> mine = new ArrayList<Song>();
        final java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (InnerTube.Card c : picks) {
            if (c.entity == null && (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO)) {
                mine.add(songOf(c));
                seen.add(c.videoId);
            }
        }
        final List<Song> fresh = new ArrayList<Song>();
        for (int i = 1; others != null && i < others.size() && fresh.size() < 40; i++) {
            InnerTube.Shelf shelf = others.get(i);
            if (shelf == null) continue;
            for (InnerTube.Card c : shelf.cards) {
                if (c.entity == null && c.kind == InnerTube.SONG && c.videoId != null && seen.add(c.videoId)) fresh.add(songOf(c));
            }
        }
        if (mine.size() >= 2) row.addView(stationCard(false, "Your Station", mine, cardW), 0, stationSize(cardW, cardH));
        if (fresh.size() >= 5) row.addView(stationCard(true, "Discovery Station", fresh, cardW),
                Math.min(2, row.getChildCount()), stationSize(cardW, cardH));
    }

    private LinearLayout.LayoutParams stationSize(int cardW, int cardH) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(cardW), dp(cardH));
        lp.rightMargin = dp(14);
        return lp;
    }

    private View stationCard(boolean discovery, String name, final List<Song> songs, int cardW) {
        FrameLayout card = new FrameLayout(act);
        round(card, dp(12));
        card.addView(new PickArt(act, discovery, !AppSettings.reduceMotion(act)), new FrameLayout.LayoutParams(-1, -1));
        ImageView mark = new ImageView(act);
        mark.setImageResource(R.drawable.ic_dial_mark);
        mark.setColorFilter(Color.WHITE);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(16), dp(20), Gravity.RIGHT | Gravity.TOP);
        mp.setMargins(0, dp(12), dp(12), 0);
        card.addView(mark, mp);
        LinearLayout caption = new LinearLayout(act);
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.setPadding(dp(16), 0, dp(16), dp(16));
        caption.addView(text("Made for You", 13, discovery ? 0xFFCDBDFF : 0xFFFFD2DA, false));
        caption.addView(text(name, 17, Color.WHITE, true));
        card.addView(caption, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        card.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                List<Song> q = new ArrayList<Song>(songs);
                java.util.Collections.shuffle(q);
                hub.setShuffle(false);
                hub.playList(q, 0);
            }
        });
        return card;
    }

    /** The cover's square: its last stretch fades out, so still or moving it runs into the soft foot under it. */
    private static final class PickFade extends FrameLayout {
        private final Paint mask = new Paint();

        PickFade(android.content.Context c) {
            super(c);
            mask.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN));
            setLayerType(View.LAYER_TYPE_HARDWARE, null);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            mask.setShader(new android.graphics.LinearGradient(0, h * 0.78f, 0, h, 0xFF000000, 0x00000000,
                    android.graphics.Shader.TileMode.CLAMP));
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            canvas.drawRect(0, getHeight() * 0.78f, getWidth(), getHeight(), mask);
        }
    }

    /**
     * The original's two "Made for You" stations (TopPicksShelf.kt): arrows folding in and out, and a fan of
     * shards sweeping round an arrow. One loop is 9 seconds; it holds while scrolled or out of sight.
     */
    private static final class PickArt extends View {
        private static final float PERIOD_NANOS = 9000f * 1000000f;
        private static final float[] REST = {1.00f, 0.66f, 0.43f, 0.21f};
        private static final int[] DEEP = {0xFFFE5E83, 0xFFFE5065, 0xFFFB594C, 0xFFFB6729};
        private static final int[] LIGHT = {0xFFFA6196, 0xFFFC657C, 0xFFFC776D, 0xFFF98A48};
        private static final float[] EDGES = {0f, 0.24f, 0.44f, 0.62f, 0.78f, 0.91f, 1.02f};
        private static final int[] TOP = {0xFF3A2496, 0xFF2F4FB0, 0xFF3B30A0, 0xFF2E7FB8, 0xFF27988A, 0xFF3C8DA8};
        private static final int[] BOTTOM = {0xFF3A2496, 0xFF333EA4, 0xFF2F62B6, 0xFF288B99, 0xFF3477BA, 0xFF42A296};

        private final boolean discovery, moving;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Path path = new Path();
        private android.graphics.Shader back, arrow;
        private final android.graphics.Shader[] a = new android.graphics.Shader[6], b = new android.graphics.Shader[6];
        private float phase;
        private long last;
        private final int[] at = new int[2];
        private int lastX, lastY;
        private final Runnable next = new Runnable() { @Override public void run() { invalidate(); } };

        PickArt(android.content.Context c, boolean discovery, boolean moving) {
            super(c);
            this.discovery = discovery;
            this.moving = moving;
        }

        private static android.graphics.Shader line(float x0, float y0, float x1, float y1, int from, int to) {
            return new android.graphics.LinearGradient(x0, y0, x1, y1, from, to, android.graphics.Shader.TileMode.CLAMP);
        }

        private static int lighter(int c) {
            return Color.rgb(Color.red(c) + (255 - Color.red(c)) / 10, Color.green(c) + (255 - Color.green(c)) / 10,
                    Color.blue(c) + (255 - Color.blue(c)) / 10);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            if (w <= 0 || h <= 0) return;
            if (!discovery) {
                back = new android.graphics.LinearGradient(0, 0, w, 0, new int[]{0xFFF7334F, 0xFFFA6094, 0xFFF02A4A, 0xFFEE213D},
                        new float[]{0f, 0.38f, 0.75f, 1f}, android.graphics.Shader.TileMode.CLAMP);
                for (int i = 0; i < 4; i++) a[i] = line(0, 0, w * REST[i], 0, DEEP[i], LIGHT[i]);
                return;
            }
            back = line(0, 0, w, h, 0xFF2A869F, 0xFF3477BA);
            for (int i = 0; i < 6; i++) {
                float mid = w * (EDGES[i] + EDGES[i + 1]) / 2f;
                a[i] = line(w, h / 2f, mid, 0, lighter(TOP[i]), TOP[i]);
                b[i] = line(w, h / 2f, mid, h, lighter(BOTTOM[i]), BOTTOM[i]);
            }
            arrow = new android.graphics.LinearGradient(0, 0, w, 0, new int[]{0xFF502798, 0xFF421C88, 0xFF4A2292},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP);
        }

        private float wave(float offset) { return (float) Math.sin(2 * Math.PI * (phase + offset)); }

        private void triangle(Canvas c, float x0, float y0, float x1, float y1, float x2, float y2, android.graphics.Shader s) {
            path.reset();
            path.moveTo(x0, y0);
            path.lineTo(x1, y1);
            path.lineTo(x2, y2);
            path.close();
            paint.setShader(s);
            c.drawPath(path, paint);
        }

        private void fan(Canvas c, float w, float h, float edgeY, android.graphics.Shader[] shards, float offset) {
            float previous = EDGES[0];
            for (int i = 1; i <= 6; i++) {
                float edge = i == 6 ? EDGES[i] : EDGES[i] + 0.06f * wave(offset + i * 0.11f);
                triangle(c, w, h / 2f, w * previous, edgeY, w * edge, edgeY, shards[i - 1]);
                previous = edge;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (back == null) return;
            paint.setShader(back);
            canvas.drawRect(0, 0, w, h, paint);
            if (!discovery) {
                for (int i = 0; i < 4; i++) {
                    float tip = i == 0 ? REST[i] : REST[i] + 0.07f * wave(i * 0.19f);
                    triangle(canvas, 0, 0, w * tip, h / 2f, 0, h, a[i]);
                }
            } else {
                fan(canvas, w, h, 0f, a, 0f);
                fan(canvas, w, h, h, b, 0.5f);
                triangle(canvas, 0, 0, w, h / 2f, 0, h, arrow);
                float inner = 0.08f + 0.04f * wave(0.25f);
                paint.setShader(null);
                paint.setColor(0x593C1981);
                path.reset();
                path.moveTo(0, h * inner);
                path.lineTo(w * (0.9f - inner), h / 2f);
                path.lineTo(0, h * (1f - inner));
                path.close();
                canvas.drawPath(path, paint);
                paint.setColor(0xFF000000);
            }
            tick();
        }

        /** Asks for the next frame only while it can be seen; a moving row or page holds the loop where it is. */
        private void tick() {
            removeCallbacks(next);
            if (!moving || !isShown()) { last = 0; return; }
            getLocationOnScreen(at);
            boolean still = at[0] == lastX && at[1] == lastY;
            lastX = at[0];
            lastY = at[1];
            long now = System.nanoTime();
            boolean seen = at[0] + getWidth() > 0 && at[0] < getResources().getDisplayMetrics().widthPixels
                    && at[1] + getHeight() > 0 && at[1] < getResources().getDisplayMetrics().heightPixels;
            if (seen && still && hasWindowFocus() && last != 0) phase = (phase + Math.min(100000000L, now - last) / PERIOD_NANOS) % 1f;
            last = now;
            postDelayed(next, seen && hasWindowFocus() ? 33 : 500);
        }

        @Override public void onWindowFocusChanged(boolean has) {
            super.onWindowFocusChanged(has);
            if (has) invalidate();
        }
    }

    private static final class PickSlot {
        View card;
        FrameLayout art;
        InnerTube.Card c;
        String key, url, alt;
        boolean asked;
    }

    /**
     * The moving covers, as the original's row does them: one card plays at a time (the one most fully in view),
     * handed on only once the row is at rest; the still stays under it until the first frame has faded in.
     */
    private final class PickMotion implements Runnable, View.OnAttachStateChangeListener {
        private final View section;
        private final HorizontalScrollView hs;
        private final List<PickSlot> slots = new ArrayList<PickSlot>();
        private PickSlot owner, candidate;
        private ArtistMotionView video;
        private int lastX;
        private final android.graphics.Rect seen = new android.graphics.Rect();

        PickMotion(View section, HorizontalScrollView hs) {
            this.section = section;
            this.hs = hs;
        }

        void add(View card, FrameLayout art, InnerTube.Card c) {
            PickSlot s = new PickSlot();
            s.card = card;
            s.art = art;
            s.c = c;
            s.key = "pick:" + (c.videoId != null ? c.videoId : c.browseId != null ? c.browseId : c.title);
            slots.add(s);
        }

        @Override public void onViewAttachedToWindow(View v) {
            section.removeCallbacks(this);
            section.postDelayed(this, 600);
        }

        @Override public void onViewDetachedFromWindow(View v) {
            section.removeCallbacks(this);
            drop();
        }

        private void drop() {
            if (video != null && owner != null) owner.art.removeView(video);     // detaching releases the player
            video = null;
            owner = null;
        }

        private boolean allowed() {
            return AppSettings.flag(act, AppSettings.ARTIST_MOTION, true) && !AppSettings.reduceMotion(act)
                    && (!meteredNet() || AppSettings.flag(act, AppSettings.ARTIST_MOTION_CELL, true));
        }

        @Override public void run() {
            section.postDelayed(this, 400);
            if (!allowed()) { drop(); return; }
            View player = act.findViewById(R.id.player_layer);
            boolean looking = section.isShown() && section.hasWindowFocus() && layers.isEmpty()
                    && (player == null || player.getVisibility() != View.VISIBLE);
            if (!looking) {
                if (video != null) video.setOnScreen(false);
                return;
            }
            PickSlot best = null;
            float most = 0.7f;
            for (PickSlot s : slots) {
                float share = 0f;
                if (s.card.getWidth() > 0 && s.card.getGlobalVisibleRect(seen))
                    share = seen.width() * (float) seen.height() / (s.card.getWidth() * (float) s.card.getHeight());
                if (share > 0.3f && !s.asked) ask(s);
                if (s.url != null && share > most + 0.01f) { most = share; best = s; }
            }
            boolean resting = hs.getScrollX() == lastX;
            lastX = hs.getScrollX();
            if (video != null) video.setOnScreen(resting);
            if (resting && best == candidate && best != owner) {
                drop();
                if (best != null) {
                    owner = best;
                    video = new ArtistMotionView(act);
                    best.art.addView(video, new FrameLayout.LayoutParams(-1, -1));
                    video.start(best.url, best.alt);
                }
            }
            candidate = best;
        }

        private void found(PickSlot s, String url, String alt) {
            if (url == null) return;
            s.url = url;
            s.alt = alt;
            ArtistMotion.remember(act.getCacheDir(), s.key, url);
        }

        private void ask(final PickSlot s) {
            s.asked = true;
            s.url = ArtistMotion.recall(act.getCacheDir(), s.key);
            if (s.url != null) return;
            final InnerTube.Card c = s.c;
            final ArtistMotion.Cb clip = new ArtistMotion.Cb() {
                @Override public void onMotion(String hls) { found(s, hls, null); }
            };
            int kind = c.entity != null ? (c.entity.kind == YtMusic.Entity.ARTIST ? InnerTube.ARTIST : InnerTube.ALBUM) : c.kind;
            if (kind == InnerTube.ARTIST) {
                final YtMusic.Entity e = c.entity != null ? c.entity : new YtMusic.Entity();
                if (c.entity == null) {
                    e.kind = YtMusic.Entity.ARTIST; e.name = c.title; e.thumb = c.thumb;
                    e.url = "https://www.youtube.com/channel/" + c.browseId;
                }
                YtMusic.artistAsync(e, new YtMusic.Cb<YtMusic.ArtistData>() {
                    @Override public void onResult(YtMusic.ArtistData a) {
                        ArtistMotion.find(e.name, ArtistPhotos.titlesOf(a.songs, a.albums), clip);
                    }
                    @Override public void onError(Exception ex) { }
                });
                return;
            }
            final String artist, album, title;
            if (kind == InnerTube.ALBUM) {
                title = c.entity != null ? c.entity.name : c.title;
                album = title;
                artist = artistFromSub(c.entity != null ? c.entity.sub : c.sub);
            } else if (kind == InnerTube.SONG || kind == InnerTube.VIDEO) {
                Song song = songOf(c);
                title = song.title;
                album = song.album != null && song.album.length() > 0 && !"YouTube Music".equals(song.album) ? song.album : title;
                artist = song.artist;
            } else return;
            if (artist == null || artist.length() == 0 || album == null) return;
            // the release's own moving sleeve first; a release without one shows its artist's clip
            AlbumMotion.find(album, artist, new AlbumMotion.Early() {
                @Override public void onVideo(String video, String alt) { found(s, video, alt); }
            }, new AlbumMotion.Cb() {
                @Override public void onInfo(AlbumMotion.Info info) {
                    if (info != null && info.video != null) { found(s, info.video, info.alt); return; }
                    String first = artist.split("\\s*(,|&| x | feat\\.? )\\s*")[0];
                    ArtistMotion.find(first, java.util.Arrays.asList(title, album), clip);
                }
            });
        }
    }

    /** The square, sideways-scrolling mood row from the original Home page. */
    private View homeMoodShelf() {
        LinearLayout section = new LinearLayout(act);
        section.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(act);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Find Your Mood", 22, Color.WHITE, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView all = text("Show all", 14, 0xBFFFFFFF, false);
        all.setPadding(dp(10), dp(6), 0, dp(6));
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { host.onShowAllMoods(); }
        });
        header.addView(all, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.setMargins(dp(20), dp(10), dp(20), dp(10));
        section.addView(header, hp);

        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(20), 0, dp(20), 0);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        int screenDp = Math.round(act.getResources().getDisplayMetrics().widthPixels / d);
        final int tile = Math.min(220, Math.max(128, Math.round((screenDp - 20) / 2.25f)));
        for (int i = 0; i < MoodPage.MOODS.length; i++) {
            final String label = MoodPage.MOODS[i][0];
            final String query = MoodPage.MOODS[i][1];
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.addView(MoodPage.art(act, label, dp(12)), new LinearLayout.LayoutParams(dp(tile), dp(tile)));
            TextView name = text(label, 15, Color.WHITE, true);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(tile), -2);
            np.topMargin = dp(10);
            cell.addView(name, np);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { host.onMoodClick(label, query); }
            });
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(14);
            row.addView(cell, cp);
        }
        hs.addView(row);
        section.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = dp(26);
        section.setLayoutParams(sp);
        return section;
    }


    private void feedMessage(final LinearLayout col, String msg, final FeedCb cb, int gen) {
        TextView t = text(msg, 15, 0x99FFFFFF, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(32), dp(40), dp(32), dp(40));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadFeedInto(col, cb); }
        });
        col.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    // ------------------------------------------------------------ a podcast show's own page
    /** A ready-made control for the top right of the next layer (newLayer takes it once). */
    private View topRight;
    private static final String[] POD_FILTERS = {"All", "Unplayed", "In progress", "Played"};
    private static final String[] POD_SORTS = {"Date added", "Default order", "Alphabetical (A to Z)", "Alphabetical (Z to A)"};

    private boolean podStarted(String id) {
        return id != null && (Prefs.getRaw(act, "pod_s_" + id, null) != null || podPercent(id) > 0);
    }
    /** Played to the end: from 97% on the rest is credits, as the original counts it. */
    private boolean podDone(String id) {
        if (id == null) return false;
        if (Prefs.getRaw(act, "pod_d_" + id, null) != null) return true;
        if (podPercent(id) >= 97) {
            Prefs.putRaw(act, "pod_d_" + id, "1");
            return true;
        }
        return false;
    }
    /**
     * How much of an episode was played, 0 to 100, from what this app counted: the one that is playing is read live
     * and written down whenever the whole percent grows, so a second listen does not take the bar back to its start.
     */
    private int podPercent(String id) {
        if (id == null) return 0;
        int stored = 0;
        try { stored = Integer.parseInt(Prefs.getRaw(act, "pod_p_" + id, "0")); } catch (Exception ignored) { }
        Song now = hub.current();
        if (now != null && id.equals(now.videoId) && hub.duration() > 0 && hub.position() > 0) {
            int live = (int) Math.min(100L, (long) hub.position() * 100L / hub.duration());
            if (live >= 97) live = 100;
            if (live > stored) {
                stored = live;
                Prefs.putRaw(act, "pod_p_" + id, String.valueOf(live));
            }
        }
        if (stored < 100 && Prefs.getRaw(act, "pod_d_" + id, null) != null) stored = 100;
        return Math.max(0, Math.min(100, stored));
    }
    private Song podSong(InnerTube.Card c, String showName) {
        Song s = songOf(c);
        s.episode = true;
        if (showName != null && showName.length() > 0) { s.artist = showName; s.album = showName; }
        c.song = s;
        return s;
    }
    private static int darken(int c, float k) {
        return Color.argb(255, Math.round(Color.red(c) * k), Math.round(Color.green(c) * k), Math.round(Color.blue(c) * k));
    }
    /** One capsule of the top bar holding three icons (follow, sort, more). */
    private View glassPill3(int[] icons, View.OnClickListener[] clicks, ImageView[] outIcons, View firstSlot) {
        FrameLayout f = new GlassHolder(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(dp(22), 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < icons.length; i++) {
            if (i == 0 && firstSlot != null) {
                firstSlot.setOnClickListener(clicks[0]);
                row.addView(firstSlot, new LinearLayout.LayoutParams(0, -1, 1f));
                continue;
            }
            ImageView iv = new ImageView(act);
            iv.setImageResource(icons[i]);
            iv.setPadding(dp(11), dp(11), dp(11), dp(11));
            iv.setOnClickListener(clicks[i]);
            outIcons[i] = iv;
            row.addView(iv, new LinearLayout.LayoutParams(0, -1, 1f));
        }
        f.addView(row, new FrameLayout.LayoutParams(-1, -1));
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(150), dp(44)));
        return f;
    }
    /** A capsule of glass holding a label; its TextView is child 1 so the label can change. */
    private FrameLayout glassLabel(String label, int wPx, int hPx, View.OnClickListener click) {
        FrameLayout f = new GlassHolder(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(hPx / d / 2f, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        TextView t = tv(label, 16, Color.WHITE, 600, -0.0125f);
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        f.addView(t, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        f.setOnClickListener(click);
        f.setLayoutParams(new LinearLayout.LayoutParams(wPx, hPx));
        return f;
    }
    /**
     * The order a release's tracks are shown in, as indexes into the release: 0 default, 1 A to Z, 2 Z to A,
     * 3 date added oldest first, 4 newest first. A catalogue track carries no added date, so its place in the
     * running order stands in for one (a playlist is appended to, so reversed it puts the latest addition on top).
     */
    private static List<Integer> sortOrder(final List<Song> tracks, int mode) {
        List<Integer> idx = new ArrayList<Integer>();
        for (int i = 0; i < tracks.size(); i++) idx.add(Integer.valueOf(i));
        if (mode == 1 || mode == 2) {
            final boolean down = mode == 2;
            java.util.Collections.sort(idx, new java.util.Comparator<Integer>() {
                @Override public int compare(Integer x, Integer y) {
                    String a = tracks.get(x.intValue()).title, b = tracks.get(y.intValue()).title;
                    int r = (a == null ? "" : a).compareToIgnoreCase(b == null ? "" : b);
                    return down ? -r : r;
                }
            });
        } else if (mode == 4) {
            java.util.Collections.reverse(idx);
        }
        return idx;
    }

    /**
     * The sort menu of an album or playlist page: 236dp, 48dp rows, a tick on the one in force. "Date added" is
     * one row with an arrow for the direction; tapping it flips the direction and the menu stays up.
     */
    private void songSortMenu(View anchor, final int[] mode, final Runnable changed) {
        GlassMenu.showPanel(act, anchor, 236, new GlassMenu.PanelContent() {
            @Override public void build(final android.content.Context c, LinearLayout box, final GlassMenu.PanelHost host) {
                box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                box.setPadding(0, dp(6), 0, dp(6));
                // Date added: the arrow points up for newest first, down for oldest first
                final ImageView[] ticks = new ImageView[3];
                LinearLayout dateRow = new LinearLayout(c);
                dateRow.setOrientation(LinearLayout.HORIZONTAL);
                dateRow.setGravity(Gravity.CENTER_VERTICAL);
                dateRow.setPadding(dp(20), 0, dp(18), 0);
                boolean dateOn = mode[0] == 3 || mode[0] == 4;
                dateRow.addView(tv("Date added", 16, Color.WHITE, dateOn ? 600 : 400, 0f), new LinearLayout.LayoutParams(0, -2, 1f));
                final ImageView arrow = new ImageView(c);
                arrow.setImageResource(R.drawable.ic_chevron_right);
                arrow.setRotation(mode[0] == 3 ? 90f : 270f);
                arrow.setAlpha(dateOn ? 1f : 0f);
                dateRow.addView(arrow, new LinearLayout.LayoutParams(dp(18), dp(18)));
                final TextView dateLabel = (TextView) dateRow.getChildAt(0);
                dateRow.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Haptics.play(v, Haptics.Haptic.SELECT);
                        mode[0] = mode[0] == 4 ? 3 : 4;
                        dateLabel.setTypeface(weight(600));
                        arrow.setAlpha(1f);
                        for (int k = 0; k < ticks.length; k++) if (ticks[k] != null) ticks[k].setVisibility(View.INVISIBLE);
                        arrow.animate().rotation(mode[0] == 3 ? 90f : 270f).setDuration(200).start();
                        changed.run();
                    }
                });
                box.addView(dateRow, new LinearLayout.LayoutParams(-1, dp(48)));
                final String[] names = {"Default order", "Alphabetical (A to Z)", "Alphabetical (Z to A)"};
                for (int i = 0; i < names.length; i++) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(20), 0, dp(18), 0);
                    boolean sel = mode[0] == idx;
                    row.addView(tv(names[i], 16, Color.WHITE, sel ? 600 : 400, 0f), new LinearLayout.LayoutParams(0, -2, 1f));
                    ImageView ck = new ImageView(c);
                    ck.setImageResource(R.drawable.ic_check);
                    ck.setVisibility(sel ? View.VISIBLE : View.INVISIBLE);
                    ticks[i] = ck;
                    row.addView(ck, new LinearLayout.LayoutParams(dp(18), dp(18)));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            Haptics.play(v, Haptics.Haptic.SELECT);
                            host.close();
                            mode[0] = idx;
                            changed.run();
                        }
                    });
                    box.addView(row, new LinearLayout.LayoutParams(-1, dp(48)));
                }
            }
        });
    }

    /** A short list of choices with a tick on the one in force (the page's Filter and Sort menus). */
    private void podChoice(View anchor, final String[] items, final int selected, final GlassMenu.Pick pick) {
        GlassMenu.showPanel(act, anchor, 236, new GlassMenu.PanelContent() {
            @Override public void build(final android.content.Context c, LinearLayout box, final GlassMenu.PanelHost host) {
                box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                box.setPadding(0, dp(6), 0, dp(6));
                for (int i = 0; i < items.length; i++) {
                    final int idx = i;
                    LinearLayout row = new LinearLayout(c);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(20), 0, dp(18), 0);
                    row.addView(tv(items[i], 16, Color.WHITE, i == selected ? 600 : 400, 0f), new LinearLayout.LayoutParams(0, -2, 1f));
                    ImageView ck = new ImageView(c);
                    ck.setImageResource(R.drawable.ic_check);
                    ck.setVisibility(i == selected ? View.VISIBLE : View.INVISIBLE);
                    row.addView(ck, new LinearLayout.LayoutParams(dp(18), dp(18)));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SELECT); host.close(); pick.onPick(idx); }
                    });
                    box.addView(row, new LinearLayout.LayoutParams(-1, dp(48)));
                }
            }
        });
    }
    /**
     * The episodes the filter, the search and the sort leave, in the order they are shown. Sort modes are the
     * album page's: 0 default (YouTube's order, newest first), 1 A to Z, 2 Z to A, 3 date added oldest first,
     * 4 date added newest first.
     */
    private List<InnerTube.Card> podVisible(List<InnerTube.Card> all, int filter, int sort, String query) {
        List<InnerTube.Card> out = new ArrayList<InnerTube.Card>();
        for (int i = 0; i < all.size(); i++) {
            InnerTube.Card c = all.get(i);
            boolean started = podStarted(c.videoId), done = podDone(c.videoId);
            if (filter == 1 && started) continue;
            if (filter == 2 && !(started && !done)) continue;
            if (filter == 3 && !done) continue;
            if (query != null && query.length() > 0) {
                String hay = ((c.title == null ? "" : c.title) + " " + (c.desc == null ? "" : c.desc)).toLowerCase();
                if (!hay.contains(query)) continue;
            }
            out.add(c);
        }
        if (sort == 3) java.util.Collections.reverse(out);
        else if (sort == 1 || sort == 2) {
            final boolean down = sort == 2;
            java.util.Collections.sort(out, new java.util.Comparator<InnerTube.Card>() {
                @Override public int compare(InnerTube.Card a, InnerTube.Card b) {
                    int r = (a.title == null ? "" : a.title).compareToIgnoreCase(b.title == null ? "" : b.title);
                    return down ? -r : r;
                }
            });
        }
        return out;
    }

    // ---- an episode's own date and length, worded as the original's row says them

    private static final String[] POD_MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    private static final java.util.regex.Pattern POD_AGO = java.util.regex.Pattern.compile(
            "^(\\d+)\\s*(minutes?|mins?|m|hours?|hrs?|h|days?|d|weeks?|wks?|w)\\s+ago$", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern POD_DATED = java.util.regex.Pattern.compile(
            "^([A-Za-z]{3})[a-z]*\\.? (\\d{1,2})(?:,? (\\d{4}))?$");
    private static final java.util.regex.Pattern POD_LEN = java.util.regex.Pattern.compile(
            "^(?:(\\d+)\\s*h(?:ours?|rs?)?)?\\s*(?:(\\d+)\\s*m(?:in(?:ute)?s?)?)?\\s*(?:(\\d+)\\s*s(?:ec(?:ond)?s?)?)?$",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    private static String podDateLabel(String released) {
        String text = released == null ? "" : released.trim();
        if (text.length() == 0) return null;
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.regex.Matcher ago = POD_AGO.matcher(text);
        if (ago.matches()) {
            int n;
            try { n = Integer.parseInt(ago.group(1)); } catch (Exception e) { return text; }
            java.util.Calendar day = (java.util.Calendar) now.clone();
            char u = Character.toLowerCase(ago.group(2).charAt(0));
            if (u == 'm') day.add(java.util.Calendar.MINUTE, -n);
            else if (u == 'h') day.add(java.util.Calendar.HOUR_OF_DAY, -n);
            else if (u == 'd') day.add(java.util.Calendar.DAY_OF_YEAR, -n);
            else day.add(java.util.Calendar.WEEK_OF_YEAR, -n);
            return podDay(POD_MONTHS[day.get(java.util.Calendar.MONTH)], day.get(java.util.Calendar.DAY_OF_MONTH), day.get(java.util.Calendar.YEAR), now);
        }
        java.util.regex.Matcher dated = POD_DATED.matcher(text);
        if (dated.matches()) {
            String month = null;
            for (int i = 0; i < POD_MONTHS.length; i++) if (POD_MONTHS[i].equalsIgnoreCase(dated.group(1))) month = POD_MONTHS[i];
            if (month == null) return text;
            int day;
            try { day = Integer.parseInt(dated.group(2)); } catch (Exception e) { return text; }
            int year = now.get(java.util.Calendar.YEAR);
            if (dated.group(3) != null) { try { year = Integer.parseInt(dated.group(3)); } catch (Exception ignored) { } }
            return podDay(month, day, year, now);
        }
        return text;
    }
    private static String podDay(String month, int day, int year, java.util.Calendar now) {
        return year == now.get(java.util.Calendar.YEAR) ? month + " " + day : month + " " + day + " " + year;
    }
    /** "13 min 38 sec" as 13:38, "1 h 5 min" as 1:05:00; null when the text is not a length. */
    private static String podLength(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (t.length() == 0) return null;
        if (t.matches("^\\d+:\\d{2}(:\\d{2})?$")) return t;
        java.util.regex.Matcher m = POD_LEN.matcher(t);
        if (!m.matches() || (m.group(1) == null && m.group(2) == null && m.group(3) == null)) return null;
        int h = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        int mi = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        int sec = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
        return h > 0 ? String.format(java.util.Locale.US, "%d:%02d:%02d", h, mi, sec)
                : String.format(java.util.Locale.US, "%d:%02d", mi, sec);
    }
    /** When it came out, how long it is, and how many times it was played, in the row's one line. */
    private String podMeta(InnerTube.Card c) {
        String date = null, views = null, len = podLength(c.duration);
        String[] parts = c.sub == null ? new String[0] : c.sub.split("\\s*[\\u2022\\u00B7]\\s*");
        for (int i = 0; i < parts.length; i++) {
            String t = parts[i].trim();
            if (t.length() == 0) continue;
            String low = t.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("view") || low.contains("play") || low.contains("listen")) {
                if (views == null) views = t.replaceAll("(?i)\\s*(views?|plays?|listens?)\\s*$", "").trim();
            } else if (POD_AGO.matcher(t).matches() || POD_DATED.matcher(t).matches()) {
                if (date == null) date = podDateLabel(t);
            } else if (podLength(t) != null) {
                if (len == null) len = podLength(t);
            } else if (date == null) {
                date = t;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (date != null) sb.append(date);
        if (len != null) { if (sb.length() > 0) sb.append(" \u2022 "); sb.append(len); }
        if (views != null && views.length() > 0) { if (sb.length() > 0) sb.append(" \u2022 "); sb.append(views); }
        return sb.toString();
    }

    /** What one episode row keeps so the page can re-colour it and move its bar while something plays. */
    private final class PodRec {
        String id;
        View item, fill, bars;
        TextView title, more;
    }

    /**
     * One episode, as the original's EpisodeRow: a 112dp 16:9 still, the title, "date \u2022 length \u2022 plays", two lines of
     * its notes with "Read more" on the right, and a 2dp bar along the foot as long as the part that was played.
     * No \u22EE: a hold opens the menu. The one that is playing is tinted with the page's accent.
     */
    private View podRow(final InnerTube.Card c, final List<InnerTube.Card> queue, final int idx, final String showName,
                        final ArtistParts.Palette pal, final List<PodRec> recs) {
        final LinearLayout item = new LinearLayout(act);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        final PodRec rec = new PodRec();
        rec.id = c.videoId;
        rec.item = item;
        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(12), dp(16), 0);
        FrameLayout still = new FrameLayout(act);
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(pal.elevated);
        sb.setCornerRadius(dp(8));
        still.setBackground(sb);
        round(still, dp(8));
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        still.addView(art, new FrameLayout.LayoutParams(-1, -1));
        img(c.thumb, ArtLoader.S_ROW * 2, art, null);
        GradientDrawable hair = new GradientDrawable();
        hair.setColor(Color.TRANSPARENT);
        hair.setCornerRadius(dp(8));
        hair.setStroke(Math.max(1, dp(1)), 0x26FFFFFF);
        View ring = new View(act);
        ring.setBackground(hair);
        still.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        View bars = new WaveBars(act);
        bars.setVisibility(View.GONE);
        still.addView(bars, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        rec.bars = bars;
        top.addView(still, new LinearLayout.LayoutParams(dp(112), dp(63)));
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        final TextView title = tv(c.title == null ? "" : c.title, 16, Color.WHITE, 600, 0f);
        title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(title);
        rec.title = title;
        String metaText = podMeta(c);
        if (metaText.length() > 0) {
            TextView meta = tv(metaText, 13, 0x99FFFFFF, 400, 0f);
            meta.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            meta.setSingleLine(true);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            meta.setPadding(0, dp(4), 0, 0);
            tx.addView(meta);
        }
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(14);
        top.addView(tx, tp);
        item.addView(top, new LinearLayout.LayoutParams(-1, -2));
        item.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { podPlay(queue, idx, showName); }
        });
        item.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                GlassMenu.holdNext = true;
                try { host.songMore(podSong(c, showName), v); } finally { GlassMenu.holdNext = false; }
                return true;
            }
        });
        if (c.desc != null && c.desc.trim().length() > 0) {
            final String full = c.desc.trim();
            String flat = full.replaceAll("\\s+", " ");
            if (flat.length() > 320) flat = flat.substring(0, 320);
            final String closed = flat;
            final boolean longer = full.length() > closed.length();
            final TextView desc = tv(closed, 15, 0xB3FFFFFF, 400, 0f);
            desc.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            desc.setPadding(dp(16), dp(8), dp(16), 0);
            item.addView(desc, new LinearLayout.LayoutParams(-1, -2));
            final TextView rm = tv("Read more", 14, pal.accent | 0xFF000000, 600, 0f);
            rm.setPadding(dp(8), dp(5), dp(8), dp(5));
            rm.setVisibility(View.GONE);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-2, -2);
            rp.gravity = Gravity.END;
            rp.rightMargin = dp(10);
            rp.topMargin = dp(2);
            item.addView(rm, rp);
            rec.more = rm;
            final boolean[] open = {false};
            rm.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    if (item.getParent() instanceof ViewGroup) android.transition.TransitionManager.beginDelayedTransition((ViewGroup) item.getParent());
                    open[0] = !open[0];
                    desc.setText(open[0] ? full : closed);
                    desc.setMaxLines(open[0] ? Integer.MAX_VALUE : 2);
                    desc.setEllipsize(open[0] ? null : TextUtils.TruncateAt.END);
                    rm.setText(open[0] ? "Less" : "Read more");
                }
            });
            desc.post(new Runnable() {
                @Override public void run() {
                    android.text.Layout l = desc.getLayout();
                    boolean clipped = l != null && l.getLineCount() > 0 && l.getEllipsisCount(l.getLineCount() - 1) > 0;
                    if (clipped || longer) rm.setVisibility(View.VISIBLE);
                }
            });
        }
        // how much of it was played, traced along the foot of the row
        FrameLayout track = new FrameLayout(act);
        View fill = new View(act);
        fill.setBackgroundColor(pal.accent | 0xFF000000);
        fill.setVisibility(View.GONE);
        track.addView(fill, new FrameLayout.LayoutParams(0, -1));
        rec.fill = fill;
        LinearLayout.LayoutParams trp = new LinearLayout.LayoutParams(-1, dp(2));
        trp.topMargin = dp(10);
        item.addView(track, trp);
        recs.add(rec);
        podRefresh(rec, pal);
        return item;
    }
    /** The playing episode's tint, bars and title, the page's colour on the "Read more", and the bar's length. */
    private void podRefresh(PodRec r, ArtistParts.Palette pal) {
        Song now = hub.current();
        boolean cur = now != null && r.id != null && r.id.equals(now.videoId);
        int accent = pal.accent | 0xFF000000;
        r.title.setTextColor(cur ? accent : Color.WHITE);
        r.item.setBackgroundColor(cur ? ((pal.accent & 0x00FFFFFF) | 0x24000000) : Color.TRANSPARENT);
        r.bars.setVisibility(cur && hub.isPlaying() ? View.VISIBLE : View.GONE);
        if (r.more != null) r.more.setTextColor(accent);
        int pct = podPercent(r.id);
        r.fill.setBackgroundColor(accent);
        ViewGroup.LayoutParams lp = r.fill.getLayoutParams();
        int w = act.getResources().getDisplayMetrics().widthPixels * pct / 100;
        r.fill.setVisibility(pct > 0 ? View.VISIBLE : View.GONE);
        if (lp != null && lp.width != w) {
            lp.width = w;
            r.fill.setLayoutParams(lp);
        }
    }
    /** Keeps the bars and the playing tint moving while the page is up. */
    private void podPoll(final View col, final List<PodRec> recs, final ArtistParts.Palette pal) {
        col.postDelayed(new Runnable() {
            @Override public void run() {
                if (!alive(col)) return;
                for (int i = 0; i < recs.size(); i++) podRefresh(recs.get(i), pal);
                col.postDelayed(this, 1000);
            }
        }, 1000);
    }
    private void podPlay(List<InnerTube.Card> queue, int idx, String showName) {
        if (queue.isEmpty()) return;
        List<Song> q = new ArrayList<Song>();
        for (int i = 0; i < queue.size(); i++) q.add(podSong(queue.get(i), showName));
        InnerTube.Card c = queue.get(Math.max(0, Math.min(queue.size() - 1, idx)));
        if (c.videoId != null) Prefs.putRaw(act, "pod_s_" + c.videoId, "1");
        hub.setShuffle(false);
        hub.playList(q, Math.max(0, Math.min(q.size() - 1, idx)));
        host.onWatch();
    }
    /**
     * A podcast's own page, laid out as the original lays out a release: the cover as a tall hero fading into the
     * page's own colour, the name, who makes it and "PODCAST" resting on its foot, then one row of controls (the
     * episode filter, Play, the library "+"), "About the podcast", and the episodes. Sort and More sit in the top
     * bar's capsule; the name docks into the bar as the page scrolls.
     */
    public void openPodcast(final InnerTube.Card show) {
        final String key = show.browseId == null ? String.valueOf(show.title) : show.browseId;
        final GradientDrawable[] bg = new GradientDrawable[1];
        final List<InnerTube.Card> eps = new ArrayList<InnerTube.Card>();
        final int[] filter = {0};
        final int[] sortMode = {0};
        final String sortKey = "dsort_pod_" + key;
        try { sortMode[0] = Integer.parseInt(Prefs.getRaw(act, sortKey, "0")); } catch (Exception ignored) { }
        final String[] query = {""};
        final String[] showName = {show.title == null ? "" : show.title};
        final Runnable[] rebuild = new Runnable[1];
        final List<InnerTube.Card>[] shownNow = new List[1];
        final boolean[] followed = {"1".equals(Prefs.getRaw(act, "pod_f_" + key, "0"))};
        final Follow follow = new Follow() {
            @Override public boolean on() { return followed[0]; }
            @Override public boolean toggle() {
                followed[0] = !followed[0];
                Prefs.putRaw(act, "pod_f_" + key, followed[0] ? "1" : "0");
                return followed[0];
            }
            @Override public String said(boolean now) { return now ? "Added to library" : "Removed from library"; }
        };
        final LinearLayout[] searchHolder = new LinearLayout[1];
        final Runnable[] toggleSearch = new Runnable[1];
        // top bar: sort and more, the original's two-icon capsule; the "+" sits right of Play
        View.OnClickListener sortClick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                songSortMenu(v, sortMode, new Runnable() {
                    @Override public void run() {
                        Prefs.putRaw(act, sortKey, String.valueOf(sortMode[0]));
                        if (rebuild[0] != null) rebuild[0].run();
                    }
                });
            }
        };
        View.OnClickListener moreClick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                String[] labels = {"Search episodes", "AI Mix (beta)", "Play next", "Add to queue", "Download all", "Add to speed dial"};
                int[] icons = {R.drawable.ic_search, R.drawable.ic_ai_mix, R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_download, R.drawable.ic_pin};
                GlassMenu.show(act, v, labels, icons, new GlassMenu.Pick() {
                    @Override public void onPick(int i) {
                        if (i == 0) { if (toggleSearch[0] != null) toggleSearch[0].run(); return; }
                        if (eps.isEmpty()) { Notice.show(act, "Episodes are still loading"); return; }
                        if (i == 1) {
                            List<InnerTube.Card> mix = new ArrayList<InnerTube.Card>(eps);
                            java.util.Collections.shuffle(mix);
                            podPlay(mix, 0, showName[0]);
                        } else if (i == 2 || i == 3) {
                            List<InnerTube.Card> list = shownNow[0] == null ? eps : shownNow[0];
                            if (i == 2) { for (int k = list.size() - 1; k >= 0; k--) hub.addNext(podSong(list.get(k), showName[0])); }
                            else { for (int k = 0; k < list.size(); k++) hub.addLast(podSong(list.get(k), showName[0])); }
                            Notice.show(act, i == 2 ? "Will play next" : "Added to queue");
                        } else if (i == 4) {
                            List<Song> all = new ArrayList<Song>();
                            for (int k = 0; k < eps.size(); k++) all.add(podSong(eps.get(k), showName[0]));
                            int n = Downloads.enqueueAll(act, all);
                            Notice.show(act, n > 0 ? "Downloading " + n + (n == 1 ? " episode" : " episodes") : "Already downloaded");
                        } else {
                            Item it = YtStore.cardItem(show);
                            if (it == null) { Notice.show(act, "Couldn't add this podcast"); return; }
                            YtStore.keep(it);
                            YtStore.flush(act);
                            String type = Item.typeName(it.type);
                            if (Prefs.isPinned(act, type, it.key)) { Prefs.unpin(act, type, it.key); Notice.show(act, "Removed from speed dial"); }
                            else { Prefs.pin(act, type, it.key); Notice.show(act, "Added to speed dial"); }
                        }
                    }
                });
            }
        };
        topRight = glassPill(R.drawable.ic_sort, sortClick, R.drawable.ic_more_horiz, moreClick);
        final LinearLayout col = newLayer(null, bg);
        col.setBackgroundColor(Color.TRANSPARENT);
        col.setClipChildren(false);
        final ArtistParts.Palette pal = new ArtistParts.Palette();
        final List<PaletteUser> users = new ArrayList<PaletteUser>();
        final List<PodRec> recs = new ArrayList<PodRec>();
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
        final int sw = act.getResources().getDisplayMetrics().widthPixels;
        final int heroH = Math.round(sw / 0.92f);             // SLEEVE_RATIO
        // hero: the cover, a soft foot, the fade into the page, and the name block resting on it
        final FrameLayout head = new FrameLayout(act);
        head.setClipChildren(false);
        final ImageView pic = new ImageView(act);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.setBackgroundColor(pal.elevated);
        head.addView(pic, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.SoftFoot soft = new ArtistParts.SoftFoot(act);
        head.addView(soft, new FrameLayout.LayoutParams(-1, heroH));
        final ArtistParts.FootFade fade = new ArtistParts.FootFade(act, true);
        head.addView(fade, new FrameLayout.LayoutParams(-1, heroH));
        final LinearLayout info = new LinearLayout(act);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        info.setPadding(0, 0, 0, dp(14));
        final TextView title = tv(showName[0], 22, Color.WHITE, 700, -0.018f);
        title.setGravity(Gravity.CENTER);
        title.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(dp(24), 0, dp(24), 0);
        info.addView(title, new LinearLayout.LayoutParams(-1, -2));
        final TextView credit = tv(show.sub == null ? "" : show.sub, 16, pal.accent, 600, -0.0125f);
        credit.setGravity(Gravity.CENTER);
        credit.setSingleLine(true);
        credit.setEllipsize(TextUtils.TruncateAt.END);
        credit.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams crp = new LinearLayout.LayoutParams(-1, -2);
        crp.topMargin = dp(2);
        info.addView(credit, crp);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { credit.setTextColor(p2.accent); } });
        final TextView meta = tv("PODCAST", 11, 0xCCFFFFFF, 600, 0.064f);
        meta.setGravity(Gravity.CENTER);
        meta.setSingleLine(true);
        meta.setPadding(dp(24), 0, dp(24), 0);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.topMargin = dp(5);
        info.addView(meta, mp);
        final LinearLayout controlsHolder = new LinearLayout(act);
        controlsHolder.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(-1, -2);
        chp.topMargin = dp(14);
        info.addView(controlsHolder, chp);
        head.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        col.addView(head, new LinearLayout.LayoutParams(-1, heroH + dp(44)));      // HEADER_DROP
        // the page takes the cover's colour, all the way down, as the original's page does
        final Runnable repaint = new Runnable() {
            @Override public void run() {
                Bitmap b = pic.getTag() instanceof Bitmap ? (Bitmap) pic.getTag() : null;
                if (b == null) return;
                ArtistParts.Palette np = ArtistParts.paletteOf(b);
                pal.wash = np.wash; pal.elevated = np.elevated; pal.accent = np.accent;
                bg[0].setColors(new int[]{pal.wash, pal.wash, pal.wash});
                fade.setWash(pal.wash);
                soft.setBitmap(b);
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                for (int i = 0; i < recs.size(); i++) podRefresh(recs.get(i), pal);
            }
        };
        img(show.thumb, ArtLoader.S_BIG, pic, repaint);

        // the title docks in the top bar as the controls come up under it
        final View layer = (View) col.getParent().getParent();
        final ScrollView scroller = (ScrollView) col.getParent();
        heroZoom(scroller, col, heroH, pic, soft, fade);
        final TextView dockTitle = tv(showName[0], 22, Color.WHITE, 700, -0.018f);
        dockTitle.setSingleLine(true);
        dockTitle.setEllipsize(TextUtils.TruncateAt.END);
        dockTitle.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        dockTitle.setAlpha(0f);
        final int dockLeft = dp(14 + 44 + 12);
        final int slotW = Math.max(dp(60), sw - dockLeft - dp(14 + 116 + 12));
        ((FrameLayout) layer).addView(dockTitle, new FrameLayout.LayoutParams(slotW, -2));
        dockTitle.setPivotX(0f);
        dockTitle.setPivotY(0f);
        final Runnable dockUpdate = new Runnable() {
            @Override public void run() {
                if (controlsHolder.getChildCount() == 0) return;
                int sy = scroller.getScrollY();
                float pinTop = insetTop + dp(8 + 44 + 6);
                float rowTop = topIn(controlsHolder, col) - sy;
                float range = dp(110);
                float prog = Math.max(0f, Math.min(1f, (pinTop - rowTop + range) / range));
                android.text.Layout lay = title.getLayout();
                float lineLeft = leftIn(title, col) + title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0));
                float natY = topIn(title, col) - sy;
                float barTop = insetTop + dp(8) + dp(22) - dockTitle.getHeight() / 2f;
                float handOver = Math.max(0f, Math.min(1f, prog / 0.25f));
                title.setPivotX(title.getPaddingLeft() + (lay == null ? 0 : lay.getLineLeft(0)));
                title.setPivotY(0f);
                title.setTranslationX((dockLeft - lineLeft) * prog);
                title.setTranslationY((barTop - natY) * prog);
                title.setAlpha(1f - handOver);
                float det = 1f - Math.max(0f, Math.min(1f, prog / 0.6f));
                credit.setAlpha(det);
                meta.setAlpha(det);
                dockTitle.setTranslationX(lineLeft + (dockLeft - lineLeft) * prog);
                dockTitle.setTranslationY(natY + (barTop - natY) * prog);
                dockTitle.setAlpha(prog <= 0f ? 0f : handOver);
            }
        };
        scroller.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy);
                dockUpdate.run();
            }
        });
        col.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or2, int ob) { dockUpdate.run(); }
        });

        // controls, as ReleaseActionsRow lays them: Play in the middle at 42% of the row, the filter pill against its
        // left (a circle, wider for a longer word), the save circle against its right
        final int circle = dp(50), gap = dp(12);
        final int rowW = sw - dp(48);
        boolean tablet = act.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        int pw = Math.round(rowW * (tablet ? 0.42f * 0.6f : 0.42f));
        final int playW = Math.max(0, Math.min(pw, rowW - 2 * (circle + gap)));
        final int playLeft = (rowW - playW) / 2;
        FrameLayout row = new FrameLayout(act);
        row.setPadding(dp(24), 0, dp(24), 0);
        final FrameLayout[] chip = new FrameLayout[1];
        final Runnable[] fitChip = new Runnable[1];
        chip[0] = glassLabel(POD_FILTERS[0], circle, circle, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                podChoice(v, POD_FILTERS, filter[0], new GlassMenu.Pick() {
                    @Override public void onPick(int i) { filter[0] = i; if (rebuild[0] != null) rebuild[0].run(); }
                });
            }
        });
        fitChip[0] = new Runnable() {
            @Override public void run() {
                TextView t = (TextView) chip[0].getChildAt(1);
                t.setText(POD_FILTERS[filter[0]]);
                int room = Math.max(circle, playLeft - gap);
                t.setTextSize(16);
                float need = t.getPaint().measureText(POD_FILTERS[filter[0]]) + dp(28);
                if (need > room) { t.setTextSize(14); need = t.getPaint().measureText(POD_FILTERS[filter[0]]) + dp(24); }
                int w = Math.max(circle, Math.min(room, Math.round(need)));
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, circle);
                lp.leftMargin = playLeft - gap - w;
                chip[0].setLayoutParams(lp);
            }
        };
        fitChip[0].run();
        row.addView(chip[0]);
        final LinearLayout play = new LinearLayout(act);
        play.setOrientation(LinearLayout.HORIZONTAL);
        play.setGravity(Gravity.CENTER);
        ImageView pi = new ImageView(act);
        pi.setImageResource(R.drawable.ic_play);
        pi.setColorFilter(Color.WHITE);
        play.addView(pi, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView pt = tv("Play", 16, Color.WHITE, 600, -0.0125f);
        LinearLayout.LayoutParams ptp = new LinearLayout.LayoutParams(-2, -2);
        ptp.leftMargin = dp(8);
        play.addView(pt, ptp);
        final GradientDrawable fill = new GradientDrawable();
        fill.setCornerRadius(dp(25));
        fill.setColor((pal.accent & 0x00FFFFFF) | 0xB3000000);
        play.setBackground(fill);
        users.add(new PaletteUser() { @Override public void use(ArtistParts.Palette p2) { fill.setColor((p2.accent & 0x00FFFFFF) | 0xB3000000); } });
        play.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.RESUME);
                List<InnerTube.Card> list = shownNow[0] == null ? eps : shownNow[0];
                if (list.isEmpty()) return;
                // resume the first episode that was started and not finished, else the first one shown
                int at = 0;
                for (int i = 0; i < list.size(); i++) {
                    String id = list.get(i).videoId;
                    if (podStarted(id) && !podDone(id)) { at = i; break; }
                }
                podPlay(list, at, showName[0]);
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(playW, circle);
        lp.leftMargin = playLeft;
        row.addView(play, lp);
        View plus = glassBox(R.drawable.ic_plus, circle, circle, 22, null);
        final ImageView plusIcon = (ImageView) ((FrameLayout) plus).getChildAt(1);
        plusIcon.setColorFilter(Color.WHITE);
        if (follow.on()) plusIcon.setImageResource(R.drawable.ic_check);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.SELECT);
                final boolean now = follow.toggle();
                if (now) plusIcon.setColorFilter(GREEN_PLUS);
                plusIcon.animate().cancel();
                plusIcon.animate().scaleX(0.55f).scaleY(0.55f).setDuration(120).withEndAction(new Runnable() {
                    @Override public void run() {
                        plusIcon.setImageResource(now ? R.drawable.ic_check : R.drawable.ic_plus);
                        plusIcon.setColorFilter(Color.WHITE);
                        plusIcon.animate().scaleX(1f).scaleY(1f).setDuration(240)
                                .setInterpolator(new android.view.animation.OvershootInterpolator(2.4f)).start();
                    }
                }).start();
                Notice.show(act, follow.said(now));
            }
        });
        FrameLayout.LayoutParams xp = new FrameLayout.LayoutParams(circle, circle);
        xp.leftMargin = playLeft + playW + gap;
        row.addView(plus, xp);
        controlsHolder.addView(row, new LinearLayout.LayoutParams(-1, -2));

        // the episode search, folded away until "Search episodes" in the menu opens it
        final LinearLayout searchBox = new LinearLayout(act);
        searchHolder[0] = searchBox;
        final android.widget.EditText field = new android.widget.EditText(act);
        searchBox.setVisibility(View.GONE);
        searchBox.setPadding(dp(24), dp(4), dp(24), dp(8));
        field.setHint("Search episodes");
        field.setHintTextColor(0x88FFFFFF);
        field.setTextColor(Color.WHITE);
        field.setTextSize(16);
        field.setTypeface(Fonts.of(act, 400));
        field.setSingleLine(true);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        field.setPadding(dp(18), 0, dp(18), 0);
        GradientDrawable fb = new GradientDrawable();
        fb.setCornerRadius(dp(25));
        fb.setColor(0x24FFFFFF);
        fb.setStroke(dp(1), 0x1FFFFFFF);
        field.setBackground(fb);
        field.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s2, int a, int b, int c2) { }
            @Override public void onTextChanged(CharSequence s2, int a, int b, int c2) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                query[0] = e.toString().trim().toLowerCase();
                if (rebuild[0] != null) rebuild[0].run();
            }
        });
        searchBox.addView(field, new LinearLayout.LayoutParams(-1, dp(46)));
        toggleSearch[0] = new Runnable() {
            @Override public void run() {
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (searchBox.getVisibility() == View.VISIBLE) {
                    field.setText("");
                    searchBox.setVisibility(View.GONE);
                    if (imm != null) imm.hideSoftInputFromWindow(field.getWindowToken(), 0);
                } else {
                    searchBox.setVisibility(View.VISIBLE);
                    field.requestFocus();
                    if (imm != null) imm.showSoftInput(field, 0);
                }
            }
        };
        col.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));
        // "About the podcast": always in the column (hidden until the show has a blurb), so the rows never jump
        final LinearLayout aboutBox = new LinearLayout(act);
        aboutBox.setOrientation(LinearLayout.VERTICAL);
        aboutBox.setVisibility(View.GONE);
        col.addView(aboutBox, new LinearLayout.LayoutParams(-1, -2));
        final View skeleton = Skeletons.show(col, Skeletons.feed(act));
        final LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        col.addView(list, new LinearLayout.LayoutParams(-1, -2));
        final boolean[] firstBuild = {true};
        rebuild[0] = new Runnable() {
            @Override public void run() {
                list.removeAllViews();
                recs.clear();
                fitChip[0].run();
                List<InnerTube.Card> shown = podVisible(eps, filter[0], sortMode[0], query[0]);
                shownNow[0] = shown;
                if (shown.isEmpty()) {
                    String msg = eps.isEmpty() ? "No episodes to show right now."
                            : (query[0].length() == 0 && filter[0] != 0 ? "No episodes in this filter." : "No episodes match.");
                    TextView t = text(msg, 15, 0x99FFFFFF, false);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(dp(32), dp(40), dp(32), dp(40));
                    list.addView(t, new LinearLayout.LayoutParams(-1, -2));
                    return;
                }
                for (int i = 0; i < shown.size(); i++) {
                    View r = podRow(shown.get(i), shown, i, showName[0], pal, recs);
                    list.addView(r, new LinearLayout.LayoutParams(-1, -2));
                    if (firstBuild[0] && i < 6) enter(r, i);
                }
                firstBuild[0] = false;
            }
        };
        podPoll(col, recs, pal);
        InnerTube.podcastAsync(show.browseId, new YtMusic.Cb<InnerTube.Show>() {
            @Override public void onResult(InnerTube.Show s2) {
                if (!alive(col)) return;
                col.removeView(skeleton);
                if (s2.title != null && s2.title.length() > 0) {
                    showName[0] = s2.title;
                    title.setText(ColorUtil.clean(s2.title));
                    dockTitle.setText(ColorUtil.clean(s2.title));
                }
                if (s2.author != null) credit.setText(ColorUtil.clean(s2.author));
                if (s2.thumb != null && s2.thumb.trim().length() > 0) img(s2.thumb, ArtLoader.S_BIG, pic, repaint);
                if (s2.description != null && s2.description.trim().length() > 0) {
                    aboutSection(aboutBox, s2.description, users, pal, "About the podcast", 22, 0);
                    aboutBox.setVisibility(View.VISIBLE);
                    enter(aboutBox, 0);
                }
                for (int i = 0; i < users.size(); i++) users.get(i).use(pal);
                eps.clear();
                eps.addAll(s2.episodes);
                rebuild[0].run();
            }
            @Override public void onError(Exception ex) {
                if (!alive(col)) return;
                col.removeView(skeleton);
                TextView t = text("Couldn't load this podcast.\nCheck your connection and try again.", 15, 0x99FFFFFF, false);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(32), dp(40), dp(32), 0);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { back(); openPodcast(show); }
                });
                list.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }
    /** A press that shrinks the card a touch and springs back, as iOS cards do. */
    static void pressable(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View t, android.view.MotionEvent e) {
                int a = e.getActionMasked();
                if (a == android.view.MotionEvent.ACTION_DOWN) t.animate().scaleX(.96f).scaleY(.96f).setDuration(120).start();
                else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL)
                    t.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
                return false;
            }
        });
    }

    /** A mood or genre page: black, a large title that folds into the bar on scroll, every shelf as cover cards. */
    public void openCategory(final String title, String browseId, String params) {
        final GradientDrawable[] bg = new GradientDrawable[1];
        final LinearLayout col = newLayer(null, bg);
        bg[0].setColors(new int[]{Color.BLACK, Color.BLACK, Color.BLACK});
        final ScrollView sv = (ScrollView) col.getParent();
        final FrameLayout f = (FrameLayout) sv.getParent();

        final View shade = new View(act);
        shade.setBackgroundColor(0xF2000000);
        shade.setAlpha(0f);
        f.addView(shade, 1, new FrameLayout.LayoutParams(-1, insetTop + dp(60)));
        final TextView small = text(title, 17, Color.WHITE, true);
        small.setGravity(Gravity.CENTER);
        small.setSingleLine(true);
        small.setEllipsize(TextUtils.TruncateAt.END);
        small.setAlpha(0f);
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP);
        sp.setMargins(dp(70), insetTop + dp(8), dp(70), 0);
        f.addView(small, sp);
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                float a = Math.max(0f, Math.min(1f, (y - dp(40)) / (float) dp(40)));
                shade.setAlpha(a);
                small.setAlpha(a);
                if (scrollWatch != null) scrollWatch.onScrollChange(v, x, y, ox, oy);
            }
        });

        TextView head = text(title, 34, Color.WHITE, true);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.setMargins(dp(16), insetTop + dp(64), dp(16), 0);
        col.addView(head, hp);
        final View wait = Skeletons.show(col, Skeletons.feed(act));
        InnerTube.browseAsync(browseId, params, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                if (!alive(col)) return;
                col.removeView(wait);
                for (int i = 0; i < page.shelves.size(); i++) coverShelf(col, page.shelves.get(i));
            }
            @Override public void onError(Exception ex) {
                col.removeView(wait);
                TextView t = text("Couldn't load this page.\nCheck your connection and try again.", 15, 0x99FFFFFF, false);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(32), dp(40), dp(32), 0);
                col.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }

    private void coverShelf(LinearLayout col, final InnerTube.Shelf sh) {
        if (sh.cards.isEmpty()) return;
        if (sh.title != null) shelfHeader(col, sh.title, sh.strap);
        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout row = new LinearLayout(act);
        final List<InnerTube.Card> cards = sh.cards;
        int size = dp(152);
        for (int i = 0; i < cards.size(); i++) {
            final InnerTube.Card c = cards.get(i);
            final int idx = i;
            LinearLayout cell = new LinearLayout(act);
            cell.setOrientation(LinearLayout.VERTICAL);
            FrameLayout frame = new FrameLayout(act);
            frame.setBackgroundColor(0x22FFFFFF);
            round(frame, dp(16));
            ImageView art = new ImageView(act);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img(c.thumb, ArtLoader.S_DIAL, art, null);
            frame.addView(art, new FrameLayout.LayoutParams(-1, -1));
            View rim = new View(act);
            GradientDrawable edge = new GradientDrawable();
            edge.setCornerRadius(dp(16));
            edge.setStroke(Math.max(1, dp(1)), 0x22FFFFFF);
            rim.setBackground(edge);
            frame.addView(rim, new FrameLayout.LayoutParams(-1, -1));
            cell.addView(frame, new LinearLayout.LayoutParams(size, size));
            TextView t = text(c.title, 15, Color.WHITE, true);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(size, -2);
            tp.topMargin = dp(10);
            cell.addView(t, tp);
            TextView sub = text(c.sub == null ? "" : c.sub, 13, 0x99FFFFFF, false);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            cell.addView(sub, new LinearLayout.LayoutParams(size, -2));
            cell.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openCard(c, cards, idx); }
            });
            pressable(cell);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
            cp.rightMargin = dp(14);
            row.addView(cell, cp);
        }
        hs.addView(row);
        col.addView(hs, new LinearLayout.LayoutParams(-1, -2));
    }

    public void openFeed(final String title, String browseId, String params, boolean home) {
        final GradientDrawable[] bg = new GradientDrawable[1];
        final LinearLayout col = newLayer(null, bg, home ? R.drawable.ic_down : R.drawable.ic_back, true);
        TextView head = text(title, 34, Color.WHITE, true);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
        hp.setMargins(dp(20), insetTop + dp(70), dp(20), dp(6));
        col.addView(head, hp);
        final View p = Skeletons.show(col, Skeletons.feed(act));
        InnerTube.browseAsync(browseId, params, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                if (!alive(col)) return;
                col.removeView(p);
                if (!page.chips.isEmpty()) {
                    HorizontalScrollView hs = new IosHScrollView(act);
                    hs.setHorizontalScrollBarEnabled(false);
                    hs.setPadding(dp(16), dp(8), dp(16), dp(4));
                    hs.setClipToPadding(false);
                    LinearLayout chips = new LinearLayout(act);
                    for (int i = 0; i < page.chips.size(); i++) {
                        final InnerTube.Card c = page.chips.get(i);
                        TextView chip = text(c.title, 14, Color.WHITE, false);
                        chip.setPadding(dp(16), dp(9), dp(16), dp(9));
                        GradientDrawable cb = new GradientDrawable();
                        cb.setCornerRadius(dp(18));
                        cb.setColor(0x1FFFFFFF);
                        cb.setStroke(dp(1), 0x33FFFFFF);
                        chip.setBackground(cb);
                        chip.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) { openFeed(c.title, c.browseId, c.params, false); }
                        });
                        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                        cp.rightMargin = dp(8);
                        chips.addView(chip, cp);
                    }
                    hs.addView(chips);
                    col.addView(hs, new LinearLayout.LayoutParams(-1, -2));
                }
                if (page.shelves.isEmpty()) {
                    TextView t = text("Nothing to show here right now.", 15, 0x99FFFFFF, false);
                    t.setGravity(Gravity.CENTER);
                    t.setPadding(dp(32), dp(40), dp(32), 0);
                    col.addView(t, new LinearLayout.LayoutParams(-1, -2));
                }
                for (int i = 0; i < page.shelves.size(); i++) renderShelf(col, page.shelves.get(i));
            }
            @Override public void onError(Exception ex) {
                col.removeView(p);
                TextView t = text("Couldn't load this page.\nCheck your connection and try again.", 15, 0x99FFFFFF, false);
                t.setGravity(Gravity.CENTER);
                t.setPadding(dp(32), dp(40), dp(32), 0);
                col.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }

    private void shareText(String text) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        act.startActivity(Intent.createChooser(send, "Share"));
    }
}
