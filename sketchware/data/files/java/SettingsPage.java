package com.my.dial;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.Spanned;
import android.text.SpannableStringBuilder;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Settings, as the original lays it out: a large title over a search field, the account, a list of categories, and
 * each category on a page of its own. Typing in the search field turns the page into one list of every matching setting
 * from every category. Built in code and laid over the app like DownloadsPage; opened from the profile button.
 *
 * Every row acts on something real: a download rule, the dial, an animation, the display's refresh rate, the country
 * content is asked for. Rows hide and show with the settings they depend on.
 */
public class SettingsPage {

    /** What the page asks the rest of the app to do. */
    public interface Host {
        void openDownloads();
        void account();                       // sign in, or the question about signing out
        String accountLine();                 // "name", "Signed in" or "Not signed in"
        void dialChanged();                   // a dial setting changed: rebuild Home
        void appearanceChanged();             // ambient background or accent changed
        void accountViewChanged();            // "Hide user info" changed
        void localChanged();                  // the local music filter changed
        void autoplay(boolean on);
        void startTabChanged();
        void scrolled(int dy, boolean atTop); // the bottom bar folds and unfolds with this page too
        int songColor();                      // the colour the Dial mark wears
    }

    private static final String[] IDS = {"downloads", "playback", "appearance", "layout", "performance", "local", "storage", "data", "language", "advanced", "misc"};
    private static final String[] TITLES = {"Downloads", "Playback", "Appearance", "Layout", "Performance", "Local music", "Storage",
            "Your data", "Language & location", "Advanced & Experimental", "Miscellaneous"};
    private static final int[] ICONS = {R.drawable.ic_download, R.drawable.ic_playlist_play, R.drawable.ic_set_palette, R.drawable.ic_grid_view,
            R.drawable.ic_performance, R.drawable.ic_music_note, R.drawable.ic_set_storage, R.drawable.ic_set_data, R.drawable.ic_globe, R.drawable.ic_set_tool, R.drawable.ic_more};

    private static final long[] LIMITS_MB = {0, 500, 1024, 2048, 5120, 10240};
    private static final String[] LIMIT_LABELS = {"No limit", "500 MB", "1 GB", "2 GB", "5 GB", "10 GB"};
    private static final String[] START_LABELS = {"Home", "Playlists", "Podcasts", "Library"};
    private static final String REPO_URL = "https://github.com/" + UpdateManager.REPO;
    private static final String TIKTOK_URL = "https://www.tiktok.com/@dail10231";
    private static final String TELEGRAM_URL = "https://t.me/dail1023";

    private final Activity act;
    private final ViewGroup parent;
    private final View sceneRoot;
    private final int insertIndex;
    private final float d;
    private final Host host;
    private final SettingsUi ui;

    private FrameLayout layer;
    private IosScrollView scroll;
    private LinearLayout content;
    private View bar;
    private TextView barTitle, bigTitle, emptyView;
    private View colophon;
    private FrameLayout searchBox;
    private EditText searchEdit;
    /** One real page: its own background, scroll, header and groups. The stack's last one is on screen. */
    private static final class Page {
        String id;                          // null = the main page
        FrameLayout frame;
        IosScrollView scroll;
        LinearLayout content;
        View bar;
        TextView barTitle, bigTitle;
        final List<SettingsUi.Group> groups = new ArrayList<SettingsUi.Group>();
    }
    private final List<Page> stack = new ArrayList<Page>();
    private List<SettingsUi.Group> groups = new ArrayList<SettingsUi.Group>();
    private final List<SettingsUi.Group> categories = new ArrayList<SettingsUi.Group>();
    private final List<SettingsUi.Group> results = new ArrayList<SettingsUi.Group>();
    private FrameLayout leaving;            // a closed Settings still sliding away
    private TextView mark;
    private HomeDial.SquareLogo markLogo;
    private int markColor = 0xFFFFFFFF;
    private final List<SettingsUi.Row> countryRows = new ArrayList<SettingsUi.Row>();
    private SettingsUi.Row accountRow, storageRow, countryRow, limitRow, startRow, folderRow, lastBackupRow, syncRow;
    private String section;                // null = the main page
    private String query = "";
    private boolean open, moving;
    private int insetTop, insetBottom, bottomSpace;
    private int accent = 0xFF0A84FF;

    public SettingsPage(Activity a, ViewGroup parent, View sceneRoot, int insertIndex, Host host) {
        this.act = a;
        this.parent = parent;
        this.sceneRoot = sceneRoot;
        this.insertIndex = insertIndex;
        this.host = host;
        this.d = a.getResources().getDisplayMetrics().density;
        this.ui = new SettingsUi(a);
        this.motion = new OverlayMotion(a, OverlayMotion.PAGE);
    }

    public boolean isOpen() { return open; }

    // ------------------------------------------------------------------ back swipe (the original's SettingsPredictiveBack)

    /** Settings fades in over 360 ms and out over 440 ms, over the tab it was opened from. */
    private final OverlayMotion motion;
    private boolean swipingSection;
    private float shown = 1f;               // how far in the top page is while it moves (1 = in)
    private android.animation.ValueAnimator pageAnim;

    /** Settings itself: the swipe fades and softens it, the tab it came from coming back under it. */
    private final OverlayMotion.BackSwipe rootSwipe = new OverlayMotion.BackSwipe() {
        @Override public void swipeMove(float p) { if (layer != null) motion.swipe(layer, p); }
        @Override public void swipeCommit() { close(true); }
        @Override public void swipeCancel() { if (layer != null) motion.cancel(layer); }
    };

    /** A category: the swipe slides it off to the right and Settings' main page comes in from the left, full width. */
    private final OverlayMotion.BackSwipe sectionSwipe = new OverlayMotion.BackSwipe() {
        @Override public void swipeMove(float p) { sectionMove(p); }
        @Override public void swipeCommit() { sectionCommit(); }
        @Override public void swipeCancel() { sectionCancel(); }
    };

    /** The swipe that Back would be: out of Settings, or out of a category (not out of a search). */
    public OverlayMotion.BackSwipe backSwipe() {
        if (!open || layer == null) return null;
        if (section == null && searchEdit != null && searchEdit.getText().length() > 0) return null;
        return section == null ? rootSwipe : sectionSwipe;
    }

    // ------------------------------------------------------------------ the pages

    private void use(Page p) {
        section = p.id;
        scroll = p.scroll;
        content = p.content;
        bar = p.bar;
        barTitle = p.barTitle;
        bigTitle = p.bigTitle;
        groups = p.groups;
    }

    private Page newPage(String id) {
        final Page p = new Page();
        p.id = id;
        p.frame = new FrameLayout(act);
        p.frame.setBackgroundColor(0xFF000000);
        p.frame.setClickable(true);
        p.scroll = new IosScrollView(act);
        p.scroll.setVerticalScrollBarEnabled(false);
        p.scroll.setClipToPadding(false);
        p.content = new LinearLayout(act);
        p.content.setOrientation(LinearLayout.VERTICAL);
        p.scroll.addView(p.content, new FrameLayout.LayoutParams(-1, -2));
        p.frame.addView(p.scroll, new FrameLayout.LayoutParams(-1, -1));
        use(p);
        bigTitle = p.bigTitle = ui.text(titleOf(id), 34f, Color.WHITE, 800);
        bigTitle.setPadding(dp(20), dp(8), dp(20), dp(14));
        content.addView(bigTitle, new LinearLayout.LayoutParams(-1, -2));
        if (id == null) buildMain();
        else if ("country".equals(id)) buildCountryPage();
        else buildSection(id);
        buildBar(p);
        bar = p.bar;
        barTitle = p.barTitle;
        p.frame.addView(p.bar, barParams());
        p.scroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                barFade(p, y);
                host.scrolled(y - oy, y <= 2);
            }
        });
        // a tap on the pinned header takes the page to the top in one motion, with no bounce at the end
        p.bar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { scrollToTop(); }
        });
        layer.addView(p.frame, new FrameLayout.LayoutParams(-1, -1));
        stack.add(p);
        applyInsets();
        refresh();
        return p;
    }

    private void stopPageAnim() {
        if (pageAnim != null) { pageAnim.cancel(); pageAnim = null; }
    }

    /** [e]: how far in the top page is. The page under drifts back a third and dims, as on iOS. */
    private void placePages(float e) {
        if (layer == null || stack.size() < 2) return;
        shown = e;
        float w = layer.getWidth() > 0 ? layer.getWidth() : act.getResources().getDisplayMetrics().widthPixels;
        stack.get(stack.size() - 1).frame.setTranslationX(w * (1f - e));
        View under = stack.get(stack.size() - 2).frame;
        under.setTranslationX(-w * 0.3f * e);
        under.setAlpha(1f - 0.5f * e);
    }

    private void layers(int type) {
        for (int i = Math.max(0, stack.size() - 2); i < stack.size(); i++) stack.get(i).frame.setLayerType(type, null);
    }

    private void animatePages(final float to, long ms, android.animation.TimeInterpolator curve, final Runnable end) {
        stopPageAnim();
        if (BackMotion.reduced()) { placePages(to); end.run(); return; }
        final android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(shown, to);
        pageAnim = va;
        va.setDuration(ms);
        va.setInterpolator(curve);
        va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { placePages((Float) a.getAnimatedValue()); }
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (cancelled) return;
                pageAnim = null;
                placePages(to);
                end.run();
            }
        });
        va.start();
    }

    private android.animation.TimeInterpolator tween() {
        return new android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f);
    }

    private android.animation.TimeInterpolator glide() {
        return new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    }

    /** A category slides in from the right over the page that opened it. */
    private void push(String id) {
        if (moving || layer == null) return;
        hideKeyboard();
        moving = true;
        GlassBackdropRegistry.frozen = true;
        final Page under = stack.get(stack.size() - 1);
        newPage(id);
        layers(View.LAYER_TYPE_HARDWARE);
        placePages(0f);
        host.scrolled(-100, true);
        // start once the new page is laid out, so the first frames are not dropped
        layer.post(new Runnable() {
            @Override public void run() {
                if (layer == null || !moving) return;
                animatePages(1f, BackMotion.SLIDE_MS, tween(), new Runnable() {
                    @Override public void run() { rest(under); }
                });
            }
        });
    }

    /** The top page is in place: the one under it is put away. */
    private void rest(Page under) {
        layers(View.LAYER_TYPE_NONE);
        under.frame.setVisibility(View.INVISIBLE);
        under.frame.setTranslationX(0f);
        under.frame.setAlpha(1f);
        moving = false;
        swipingSection = false;
        GlassBackdropRegistry.thaw();
    }

    /** Brings the page under on screen, ready for the top one to leave. */
    private void reveal() {
        moving = true;
        GlassBackdropRegistry.frozen = true;
        hideKeyboard();
        stack.get(stack.size() - 2).frame.setVisibility(View.VISIBLE);
        layers(View.LAYER_TYPE_HARDWARE);
        placePages(1f);
    }

    private void dropTop() {
        if (layer == null || stack.size() < 2) return;
        Page top = stack.remove(stack.size() - 1);
        layer.removeView(top.frame);
        Page p = stack.get(stack.size() - 1);
        p.frame.setLayerType(View.LAYER_TYPE_NONE, null);
        p.frame.setTranslationX(0f);
        p.frame.setAlpha(1f);
        use(p);
        moving = false;
        swipingSection = false;
        GlassBackdropRegistry.thaw();
        refresh();
        host.scrolled(-100, true);
    }

    private final Runnable dropper = new Runnable() {
        @Override public void run() { dropTop(); }
    };

    private void pop() {
        if (moving || stack.size() < 2) return;
        reveal();
        animatePages(0f, BackMotion.SLIDE_MS, tween(), dropper);
    }

    private void sectionMove(float p) {
        if (stack.size() < 2) return;
        if (!swipingSection) {
            if (moving) return;
            swipingSection = true;
            reveal();
        }
        placePages(1f - BackMotion.ease(Math.max(0f, Math.min(1f, p))));
    }

    private void sectionCommit() {
        if (!swipingSection) { back(); return; }
        swipingSection = false;
        animatePages(0f, Math.max(140, Math.round(BackMotion.SLIDE_MS * shown)), glide(), dropper);
    }

    private void sectionCancel() {
        if (!swipingSection) return;
        swipingSection = false;
        final Page under = stack.get(stack.size() - 2);
        animatePages(1f, Math.max(140, Math.round(BackMotion.SLIDE_MS * (1f - shown))), glide(), new Runnable() {
            @Override public void run() { rest(under); }
        });
    }

    /**
     * A finger drawn to the right anywhere on a page takes it away, following the finger. This works with the
     * three-button bar too, where the system has no back gesture.
     */
    private final class SwipeLayer extends FrameLayout {
        private float downX, downY, p;
        private boolean armed, dragging;
        private OverlayMotion.BackSwipe target;
        private android.view.VelocityTracker tracker;
        private final int slop;

        SwipeLayer(Context c) {
            super(c);
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
        }

        /** A switch, slider or selector keeps its own sideways drag. */
        private boolean onControl(View v, float x, float y) {
            if (v.getVisibility() != View.VISIBLE) return false;
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            if (x < at[0] || y < at[1] || x > at[0] + v.getWidth() || y > at[1] + v.getHeight()) return false;
            if (v instanceof IosSliderView || v instanceof IosSwitchView || v instanceof GlassSegmented) return true;
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = g.getChildCount() - 1; i >= 0; i--) if (onControl(g.getChildAt(i), x, y)) return true;
            }
            return false;
        }

        private void done() {
            armed = false;
            dragging = false;
            target = null;
            if (tracker != null) { tracker.recycle(); tracker = null; }
        }

        private void track(android.view.MotionEvent e) {
            if (tracker == null) return;
            android.view.MotionEvent raw = android.view.MotionEvent.obtain(e);
            raw.setLocation(e.getRawX(), e.getRawY());   // the page moves under the finger
            tracker.addMovement(raw);
            raw.recycle();
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    done();
                    downX = e.getRawX();
                    downY = e.getRawY();
                    armed = open && !moving && !onControl(this, downX, downY);
                    tracker = android.view.VelocityTracker.obtain();
                    track(e);
                    return false;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!armed) return false;
                    track(e);
                    float dx = e.getRawX() - downX, dy = Math.abs(e.getRawY() - downY);
                    if (dx > slop && dx > dy * 1.4f) {
                        dragging = true;
                        downX = e.getRawX();
                        p = 0f;
                        target = backSwipe();
                        hideKeyboard();
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    if (dy > slop || dx < -slop) armed = false;
                    return false;
                default:
                    done();
                    return false;
            }
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            int a = e.getActionMasked();
            if (!dragging) {
                if (a == android.view.MotionEvent.ACTION_MOVE && armed) onInterceptTouchEvent(e);
                super.onTouchEvent(e);
                return true;
            }
            track(e);
            if (a == android.view.MotionEvent.ACTION_MOVE) {
                p = Math.max(0f, Math.min(1f, (e.getRawX() - downX) / Math.max(1, getWidth())));
                if (target != null) target.swipeMove(BackMotion.invEase(p));
            } else if (a == android.view.MotionEvent.ACTION_UP || a == android.view.MotionEvent.ACTION_CANCEL) {
                float vx = 0f;
                if (tracker != null) { tracker.computeCurrentVelocity(1000); vx = tracker.getXVelocity(); }
                boolean go = a == android.view.MotionEvent.ACTION_UP && (p > 0.35f || vx > 600f * d) && vx > -300f * d;
                OverlayMotion.BackSwipe t = target;
                done();
                if (t == null) { if (go) back(); }
                else if (go) t.swipeCommit();
                else t.swipeCancel();
            }
            return true;
        }
    }

    public void setAccent(int c) { accent = c; ui.setAccent(c); }

    /** The Dial mark follows the playing song. */
    public void setMarkColor(int c) {
        markColor = c;
        if (mark != null) mark.setTextColor(c);
        if (markLogo != null) markLogo.setColor(c);
    }

    public void setInsets(int top, int bottom) {
        insetTop = top;
        insetBottom = bottom;
        applyInsets();
    }

    /** The account row follows signing in and out. */
    public void refreshAccount() {
        if (!open || accountRow == null) return;
        setSubtitle(accountRow, host.accountLine());
    }

    private int dp(float v) { return Math.round(v * d); }

    /** Room under the last row for the floating mini player and navigation (px); Settings scrolls on past them. */
    public void setBottomSpace(int px) {
        bottomSpace = px;
        applyInsets();
    }

    private void applyInsets() {
        for (int i = 0; i < stack.size(); i++) {
            Page p = stack.get(i);
            p.content.setPadding(0, insetTop + dp(58), 0, Math.max(insetBottom + dp(48), bottomSpace + dp(16)));
            if (p.bar != null && p.bar.getParent() != null) p.bar.setLayoutParams(barParams());
        }
    }

    private FrameLayout.LayoutParams barParams() { return new FrameLayout.LayoutParams(-1, insetTop + dp(56)); }

    // ------------------------------------------------------------------ open / close

    public void open() {
        if (open) return;
        if (leaving != null) { motion.reset(); parent.removeView(leaving); leaving = null; }
        open = true;
        GlassBackdropRegistry.thaw();
        moving = false;
        swipingSection = false;
        query = "";
        stack.clear();
        categories.clear();
        results.clear();
        countryRows.clear();
        markColor = host.songColor();

        layer = new SwipeLayer(act);
        layer.setClickable(true);
        // opaque behind the pages: the page under a moving one dims towards black, never towards the app
        layer.setBackgroundColor(0xFF000000);
        newPage(null);

        parent.addView(layer, Math.min(parent.getChildCount(), insertIndex), new FrameLayout.LayoutParams(-1, -1));
        final FrameLayout in = layer;
        in.setTranslationX(act.getResources().getDisplayMetrics().widthPixels);
        in.post(new Runnable() {
            @Override public void run() { if (layer == in) motion.in(in); }
        });
    }

    /** Back: one page up, or away. */
    public boolean back() {
        if (!open) return false;
        if (section == null && searchEdit != null && searchEdit.getText().length() > 0) {
            searchEdit.setText("");
            return true;
        }
        if (section != null) {
            pop();
            return true;
        }
        close(false);
        return true;
    }

    private void forget() {
        stopPageAnim();
        moving = false;
        swipingSection = false;
        GlassBackdropRegistry.thaw();
        stack.clear();
        layer = null; scroll = null; content = null; bar = null; searchEdit = null;
        mark = null; markLogo = null;
    }

    /** Away at once, with no animation, for when something else is about to open in its place. */
    public void dismiss() {
        if (!open) return;
        open = false;
        motion.reset();
        hideKeyboard();
        parent.removeView(layer);
        forget();
    }

    private void close(boolean swiped) {
        if (!open) return;
        hideKeyboard();
        open = false;
        final FrameLayout gone = layer;
        leaving = gone;
        forget();
        Runnable remove = new Runnable() {
            @Override public void run() {
                parent.removeView(gone);
                if (leaving == gone) leaving = null;
            }
        };
        if (swiped) motion.commit(gone, remove); else motion.out(gone, remove);
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null && layer != null) im.hideSoftInputFromWindow(layer.getWindowToken(), 0);
        if (searchEdit != null) searchEdit.clearFocus();
    }

    // ------------------------------------------------------------------ bar

    private void buildBar(Page page) {
        FrameLayout b = new FrameLayout(act);
        b.setBackgroundColor(0x00000000);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP | Gravity.START);
        bp.leftMargin = dp(14);
        bp.topMargin = insetTop + dp(6);
        b.addView(glassButton(R.drawable.ic_back, 44, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); back(); }
        }), bp);
        page.barTitle = ui.text(titleOf(page.id), 17f, Color.WHITE, 600);
        page.barTitle.setAlpha(0f);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tp.topMargin = insetTop + dp(17);
        b.addView(page.barTitle, tp);
        page.bar = b;
    }

    private android.animation.ValueAnimator topAnim;

    /** One decelerating glide to the top: it stops where the page starts and does not spring past it. */
    private void scrollToTop() {
        if (scroll == null) return;
        final int from = scroll.getScrollY();
        if (from <= 0) return;
        if (topAnim != null) topAnim.cancel();
        scroll.smoothScrollBy(0, 0);        // a glide the finger left going stops here
        final android.animation.ValueAnimator va = android.animation.ValueAnimator.ofInt(from, 0);
        topAnim = va;
        va.setDuration(Math.min(520, 260 + from / 10));
        va.setInterpolator(new android.view.animation.DecelerateInterpolator(2.2f));
        va.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                if (scroll != null) scroll.scrollTo(0, (Integer) a.getAnimatedValue());
            }
        });
        va.start();
    }

    private void barFade(Page p, int y) {
        if (p.bar == null) return;
        float t = Math.max(0f, Math.min(1f, (y - dp(34)) / (float) dp(30)));
        p.bar.setBackgroundColor(Color.argb(Math.round(235 * t), 0, 0, 0));
        p.barTitle.setAlpha(t);
    }

    private View glassButton(int icon, int sizeDp, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(sizeDp / 2f, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setPadding(dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f));
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        f.setOnClickListener(click);
        return f;
    }

    // ------------------------------------------------------------------ page structure

    private String titleOf(String sec) {
        if (sec == null) return "Settings";
        if ("country".equals(sec)) return "Country";
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(sec)) return TITLES[i];
        return "Settings";
    }

    private void buildMain() {
        searchBox = buildSearch();
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(44));
        sp.setMargins(dp(16), 0, dp(16), dp(4));
        content.addView(searchBox, sp);

        // the account and what is kept with it
        SettingsUi.Group top = ui.group(null, "Account", null);
        accountRow = ui.nav(R.drawable.ic_person, "YouTube Music", host.accountLine(), null, new Runnable() {
            @Override public void run() { host.account(); }
        }).keys("account", "sign in", "sign out", "youtube", "google");
        top.add(accountRow);
        top.add(category("data"));
        addGroup(top);

        categoryGroup("Audio", "playback", "downloads", "local");
        categoryGroup("Look & feel", "appearance", "layout", "performance");
        categoryGroup("Storage & region", "storage", "language");
        categoryGroup("More", "advanced", "misc");

        emptyView = ui.text("No settings match", 15f, SettingsUi.GREY, 400);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(0, dp(40), 0, dp(40));
        emptyView.setVisibility(View.GONE);
        content.addView(emptyView, new LinearLayout.LayoutParams(-1, -2));

        colophon = buildColophon();
        content.addView(colophon, new LinearLayout.LayoutParams(-1, -2));
    }

    private SettingsUi.Row category(final String id) {
        int i = 0;
        while (!IDS[i].equals(id)) i++;
        return ui.nav(ICONS[i], TITLES[i], null, null, new Runnable() {
            @Override public void run() { go(id); }
        });
    }

    private void categoryGroup(String header, String... ids) {
        SettingsUi.Group g = ui.group(null, header, null);
        for (int i = 0; i < ids.length; i++) g.add(category(ids[i]));
        categories.add(g);
        addGroup(g);
    }

    private void buildSection(String id) {
        if ("downloads".equals(id)) buildDownloads();
        else if ("playback".equals(id)) buildPlayback();
        else if ("appearance".equals(id)) buildAppearance();
        else if ("layout".equals(id)) buildLayout();
        else if ("performance".equals(id)) buildPerformance();
        else if ("local".equals(id)) buildLocal();
        else if ("storage".equals(id)) buildStorage();
        else if ("data".equals(id)) buildData();
        else if ("language".equals(id)) buildLanguage();
        else if ("advanced".equals(id)) buildAdvanced();
        else if ("misc".equals(id)) buildMisc();
    }

    /** The search's list of every setting: built when typing starts, taken down when the field empties. */
    private void showResults(boolean on) {
        if (on && results.isEmpty()) {
            int from = groups.size();
            for (int i = 0; i < IDS.length; i++) buildSection(IDS[i]);
            results.addAll(groups.subList(from, groups.size()));
        } else if (!on && !results.isEmpty()) {
            for (int i = 0; i < results.size(); i++) content.removeView(results.get(i).wrap);
            groups.removeAll(results);
            results.clear();
        }
    }

    private void addGroup(SettingsUi.Group g) {
        groups.add(g);
        // search results go above the "nothing found" line and the colophon
        int at = section == null && emptyView != null && emptyView.getParent() == content ? content.indexOfChild(emptyView) : -1;
        content.addView(g.wrap, at, new LinearLayout.LayoutParams(-1, -2));
    }

    private SettingsUi.Group sec(String id, String header, String footer) {
        SettingsUi.Group g = ui.group(id, header, footer);
        addGroup(g);
        return g;
    }

    // ------------------------------------------------------------------ search

    private FrameLayout buildSearch() {
        FrameLayout box = new FrameLayout(act);
        LiquidGlassSurface glass = new LiquidGlassSurface(act);
        glass.setGlass(22f, 10f);
        glass.setBackdropRoot(sceneRoot);
        box.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        ImageView mag = new ImageView(act);
        mag.setImageResource(R.drawable.ic_search_outline);
        mag.setColorFilter(SettingsUi.GREY);
        FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER_VERTICAL | Gravity.START);
        mp.leftMargin = dp(12);
        box.addView(mag, mp);
        searchEdit = new EditText(act);
        searchEdit.setBackground(null);
        searchEdit.setHint("Search");
        searchEdit.setHintTextColor(SettingsUi.GREY);
        searchEdit.setTextColor(Color.WHITE);
        searchEdit.setTextSize(16f);
        searchEdit.setSingleLine(true);
        searchEdit.setTypeface(Fonts.of(act, 400));
        searchEdit.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchEdit.setPadding(dp(42), 0, dp(40), 0);
        searchEdit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent e) { hideKeyboard(); return true; }
        });
        box.addView(searchEdit, new FrameLayout.LayoutParams(-1, -1));
        final ImageView clear = new ImageView(act);
        clear.setImageResource(R.drawable.ic_close);
        clear.setColorFilter(SettingsUi.GREY);
        clear.setPadding(dp(8), dp(8), dp(8), dp(8));
        clear.setVisibility(View.GONE);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER_VERTICAL | Gravity.END);
        cp.rightMargin = dp(4);
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchEdit.setText(""); }
        });
        box.addView(clear, cp);
        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                query = s.toString();
                clear.setVisibility(query.length() > 0 ? View.VISIBLE : View.GONE);
                refresh();
            }
        });
        return box;
    }

    // ------------------------------------------------------------------ show / hide

    /** Applies the page, the search and every row's own condition. */
    private void refresh() {
        if (content == null) return;
        boolean root = section == null;
        String q = root ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean searching = q.length() > 0;
        if (root) showResults(searching);
        boolean any = false;
        for (int i = 0; i < groups.size(); i++) {
            SettingsUi.Group g = groups.get(i);
            boolean cats = categories.contains(g);
            if (cats && searching) { g.wrap.setVisibility(View.GONE); continue; }
            boolean headerHit = searching && g.section != null && g.header != null && g.header.toLowerCase(Locale.ROOT).contains(q);
            boolean first = true;
            for (int k = 0; k < g.rows.size(); k++) {
                SettingsUi.Row r = g.rows.get(k);
                boolean ok = r.when == null || r.when.ok();
                if (ok && searching && !headerHit) ok = matches(r, q);
                r.box.setVisibility(ok ? View.VISIBLE : View.GONE);
                if (ok) {
                    r.divider.setVisibility(first || !r.divided ? View.GONE : View.VISIBLE);
                    first = false;
                }
            }
            g.wrap.setVisibility(first ? View.GONE : View.VISIBLE);
            if (!first) any = true;
        }
        if (root) {
            searchBox.setVisibility(View.VISIBLE);
            emptyView.setVisibility(searching && !any ? View.VISIBLE : View.GONE);
            colophon.setVisibility(searching ? View.GONE : View.VISIBLE);
        }
    }

    private boolean matches(SettingsUi.Row r, String q) {
        for (int i = 0; i < r.keys.length; i++) {
            if (r.keys[i] != null && r.keys[i].toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    private void go(String next) { push(next); }

    private void setSubtitle(SettingsUi.Row r, String text) {
        LinearLayout line = (LinearLayout) r.box.getChildAt(1);
        LinearLayout col = (LinearLayout) line.getChildAt(1);
        if (col.getChildCount() > 1) ((TextView) col.getChildAt(1)).setText(text);
    }

    // ------------------------------------------------------------------ sections

    private SettingsUi.Bool prefBool(final String key, final boolean def) {
        return new SettingsUi.Bool() {
            @Override public boolean get() { return AppSettings.flag(act, key, def); }
            @Override public void set(boolean on) { AppSettings.setFlag(act, key, on); }
        };
    }

    private SettingsUi.Cond dialsOn() {
        return new SettingsUi.Cond() { @Override public boolean ok() { return HomeDialPanel.flag(act, HomeDialPanel.K_DIALS); } };
    }

    private void buildDownloads() {
        SettingsUi.Group g = sec("downloads", "Downloads", "Songs are saved on this phone for listening without a connection.");
        g.add(ui.toggle(R.drawable.ic_download, "Download over Wi-Fi only", "Waits for Wi-Fi before saving a song", new SettingsUi.Bool() {
            @Override public boolean get() { return DownloadStore.wifiOnly(act); }
            @Override public void set(boolean on) { DownloadStore.setWifiOnly(act, on); }
        }, null).keys("cellular", "mobile data", "wifi"));
        g.add(ui.toggle(R.drawable.ic_frame_rate, "Data saver", "Saves the smallest listenable stream instead of the best one", new SettingsUi.Bool() {
            @Override public boolean get() { return DownloadStore.saver(act); }
            @Override public void set(boolean on) { DownloadStore.setSaver(act, on); }
        }, null).keys("quality", "size", "mobile data"));
        limitRow = ui.nav(R.drawable.ic_set_storage, "Storage limit", "The most space downloads may take", limitLabel(), new Runnable() {
            @Override public void run() { pickLimit(); }
        }).keys("space", "size", "gb", "mb");
        g.add(limitRow);
        g.add(ui.segment(R.drawable.ic_list_view, "Sort downloads by", new String[]{"Recent", "A\u2013Z", "Size"}, new SettingsUi.Num() {
            @Override public int get() { return DownloadStore.sort(act); }
            @Override public void set(int v) { DownloadStore.setSort(act, v); }
        }, null).keys("order", "title", "size", "recent"));
        g.add(ui.nav(R.drawable.ic_download, "Open Downloads", null, null, new Runnable() {
            @Override public void run() { host.openDownloads(); }
        }).keys("saved", "offline"));
    }

    private String limitLabel() {
        long mb = DownloadStore.limitMb(act);
        for (int i = 0; i < LIMITS_MB.length; i++) if (LIMITS_MB[i] == mb) return LIMIT_LABELS[i];
        return mb + " MB";
    }

    private void pickLimit() {
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.labels = LIMIT_LABELS;
        sp.icons = new int[LIMITS_MB.length];
        long cur = DownloadStore.limitMb(act);
        for (int i = 0; i < sp.icons.length; i++) sp.icons[i] = LIMITS_MB[i] == cur ? R.drawable.ic_check : R.drawable.ic_blank;
        GlassMenu.show(act, limitRow.box, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                DownloadStore.setLimitMb(act, LIMITS_MB[i]);
                if (limitRow.valueView != null) limitRow.valueView.setText(LIMIT_LABELS[i]);
            }
        });
    }

    private void buildPlayback() {
        SettingsUi.Group g = sec("playback", "Playback", null);
        g.add(ui.action(R.drawable.ic_note, "Dolby Atmos", Atmos.note(), false, new Runnable() {
            @Override public void run() { DialOriginalDialog.show(act, "Dolby Atmos", Atmos.note(), "Done", null); }
        }).keys("dolby", "atmos", "spatial", "surround", "audio"));
        g.add(ui.toggle(R.drawable.ic_note, "Play with other apps", "Music keeps going while games and videos make sound",
                new SettingsUi.Bool() {
                    @Override public boolean get() { return AudioMix.on(act); }
                    @Override public void set(boolean on) {
                        AppSettings.setFlag(act, AudioMix.KEY, on);
                        // restart playback in place so the change is heard now
                        PlayerHub hub = PlayerHub.get(act);
                        if (hub.isPlaying()) { hub.toggle(); hub.toggle(); }
                    }
                }, null).keys("mix", "focus", "games", "video", "together"));
        g.add(ui.action(R.drawable.ic_infinity, "Keep playing in the background",
                "Set Dial to unrestricted in the phone's battery settings", false, new Runnable() {
                    @Override public void run() {
                        try {
                            act.startActivity(new android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.parse("package:" + act.getPackageName())));
                        } catch (Exception none) { Notice.show(act, "Open the phone's settings for Dial"); }
                    }
                }).keys("battery", "background", "stops"));
        g.add(ui.toggle(R.drawable.ic_infinity, "Autoplay", "When the queue ends, keeps playing songs like the last one", new SettingsUi.Bool() {
            @Override public boolean get() { return act.getSharedPreferences("dial_player", Context.MODE_PRIVATE).getBoolean(AppSettings.AUTOPLAY, true); }
            @Override public void set(boolean on) { host.autoplay(on); }
        }, null).keys("radio", "queue", "similar", "endless"));
        g.add(ui.toggle(R.drawable.ic_spotify, "Spotify's picks", "With Spotify connected, Autoplay and the Spotify speed dial follow your Spotify taste",
                new SettingsUi.Bool() {
                    @Override public boolean get() { return !"0".equals(Prefs.getRaw(act, SpotifyRecs.K_ON, "1")); }
                    @Override public void set(boolean on) { SpotifyRecs.setOn(act, on); }
                }, null).keys("spotify", "taste", "recommendations", "algorithm", "radio"));
        g.add(ui.toggle(R.drawable.ic_pause, "Stop music on close from recents", "Swiping the app away ends playback instead of letting it go on",
                prefBool(AppSettings.STOP_CLOSE, false), null).keys("swipe", "background", "notification"));
    }

    /** One slider of "Adjust Glass Effect". */
    private SettingsUi.Row glassSlider(int icon, String title, String subtitle, final int which) {
        return ui.slider(icon, title, subtitle, 0, GlassStyle.fxMax(which), 10, new SettingsUi.Num() {
            @Override public int get() { return GlassStyle.fx(which); }
            @Override public void set(int v) { GlassStyle.setFx(act, which, v); }
        }, percent(), null).keys("glass", "effect", "adjust", "liquid");
    }

    private SettingsUi.IosSliderFormat percent() {
        return new SettingsUi.IosSliderFormat() {
            @Override public String label(int v) { return v + "%"; }
        };
    }

    private void buildGlass() {
        SettingsUi.Group g = sec("appearance", "Adjust Glass Effect", "Changes apply at once. 100% is the original look.");
        g.add(ui.custom(new GlassPreview(act), 132, "glass", "preview", "effect", "adjust").when(new SettingsUi.Cond() {
            @Override public boolean ok() { return GlassStyle.effective() != GlassStyle.SOLID; }
        }));
        g.add(ui.segment(R.drawable.ic_performance, "Glass style", new String[]{"Glass", "Frost", "Solid"}, new SettingsUi.Num() {
            @Override public int get() { return GlassStyle.chosen(); }
            @Override public void set(int v) { GlassStyle.setStyle(act, v); }
        }, new Runnable() {
            @Override public void run() { refresh(); }     // the sliders that fit the style
        }).keys("glass", "frost", "solid", "blur", "reduce dynamic blur", "liquid", "effect"));
        g.add(ui.segment(R.drawable.ic_performance, "Glass quality", new String[]{"Low", "Medium", "High"}, new SettingsUi.Num() {
            @Override public int get() { return GlassStyle.quality(); }
            @Override public void set(int v) { GlassStyle.setQuality(act, v); }
        }, null).keys("glass", "resolution", "performance", "blur", "effect"));

        SettingsUi.Cond samples = new SettingsUi.Cond() {
            @Override public boolean ok() { return GlassStyle.blurs(); }
        };
        SettingsUi.Cond liquid = new SettingsUi.Cond() {
            @Override public boolean ok() { return GlassStyle.effective() == GlassStyle.GLASS; }
        };
        final SettingsUi.Row[] rows = {
                glassSlider(R.drawable.ic_performance, "Blur", null, GlassStyle.BLUR).when(samples),
                glassSlider(R.drawable.ic_set_palette, "Color intensity", null, GlassStyle.SATURATION).when(liquid),
                glassSlider(R.drawable.ic_set_tool, "Tint", "How dense the glass is", GlassStyle.TINT).when(new SettingsUi.Cond() {
                    @Override public boolean ok() { return GlassStyle.effective() != GlassStyle.SOLID; }
                }),
                glassSlider(R.drawable.ic_sparkle, "Refraction", "How much the edges bend what is behind", GlassStyle.LENS).when(new SettingsUi.Cond() {
                    @Override public boolean ok() { return GlassStyle.effective() == GlassStyle.GLASS && Build.VERSION.SDK_INT >= 33; }
                })
        };
        for (int i = 0; i < rows.length; i++) g.add(rows[i]);
        g.add(ui.action(R.drawable.ic_set_tool, "Reset glass effect", "Back to the original look", false, new Runnable() {
            @Override public void run() {
                GlassStyle.resetFx(act);
                for (int i = 0; i < rows.length; i++) {
                    rows[i].slider.setValue(100);
                    rows[i].valueView.setText("100%");
                }
            }
        }).keys("glass", "effect", "default"));
    }

    private void buildAppearance() {
        buildGlass();
        SettingsUi.Group g = sec("appearance", "Appearance", null);
        g.add(ui.toggle(R.drawable.ic_sparkle, "Seasonal themes", "Holiday and season touches on Home",
                new SettingsUi.Bool() {
                    @Override public boolean get() { return AppSettings.flag(act, Season.KEY, true); }
                    @Override public void set(boolean on) { AppSettings.setFlag(act, Season.KEY, on); Season.changed(); }
                }, null).keys("winter", "snow", "christmas", "halloween", "nowruz", "ramadan", "holiday", "theme"));
        g.add(ui.toggle(R.drawable.ic_sparkle, "Reduce animation", "Moves land at once, with no lift or spring", new SettingsUi.Bool() {
            @Override public boolean get() { return AppSettings.reduceMotion(act); }
            @Override public void set(boolean on) { AppSettings.setReduce(act, on); }
        }, null).keys("motion", "accessibility", "springs"));
        g.add(ui.toggle(R.drawable.ic_sparkle, "Animated covers", "Artist and album pages play their Apple Music loop over the picture, where there is one",
                prefBool(AppSettings.ARTIST_MOTION, true), null).keys("artist", "album", "sleeve", "video", "motion", "cover", "apple music"));
        g.add(ui.toggle(R.drawable.ic_sparkle, "Animated covers over mobile data", "Off: the loop plays on Wi-Fi only, the photo stays on mobile data",
                prefBool(AppSettings.ARTIST_MOTION_CELL, true), null).keys("cellular", "mobile data", "wifi", "artist").when(new SettingsUi.Cond() {
            @Override public boolean ok() { return AppSettings.flag(act, AppSettings.ARTIST_MOTION, true); }
        }));
        g.add(ui.toggle(R.drawable.ic_phone, "Lock screen player", "Full-screen moving cover over the lock screen while music plays",
                new SettingsUi.Bool() {
                    @Override public boolean get() { return LockActivity.isOn(act); }
                    @Override public void set(boolean on) { LockActivity.setOn(act, on); }
                }, null).keys("lock", "cover", "motion", "apple music", "overlay"));
        g.add(ui.action(R.drawable.ic_share, "Copy cover log", "What the moving covers did on the pages you opened last, to paste where it can be read", false, new Runnable() {
            @Override public void run() {
                try {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("Dial cover log", MotionLog.dump()));
                    Notice.show(act, "Copied");
                } catch (Throwable t) {
                    Notice.show(act, "Could not copy");
                }
            }
        }).keys("log", "debug", "cover", "video", "motion"));
        g.add(ui.toggle(R.drawable.ic_set_palette, "Ambient background", "A soft colour field from the playing song behind the app",
                prefBool(AppSettings.AMBIENT, true), new Runnable() {
                    @Override public void run() { host.appearanceChanged(); refresh(); }
                }).keys("colour", "color", "backdrop", "glow"));
        g.add(ui.toggle(R.drawable.ic_person, "Artist ambient background", "Artist pages take their colour from the artist's Apple Music photo, apart from the song's colour. Off: a black page",
                prefBool(AppSettings.ARTIST_AMBIENT, true), null).keys("artist", "colour", "color", "backdrop", "apple", "glow", "ambient"));
        if (AppIcon.supported()) g.add(ui.iconPicker(R.drawable.ic_grid_view, "App icon"));
        // stored value: 0 SF Pro (default), 3 System, 1 Pixel, 2 Dial; shown in this order
        final int[] fontValue = {0, 3, 1, 2};
        g.add(ui.segment(R.drawable.ic_set_palette, "Font", new String[]{"SF Pro", "System", "Pixel", "Dial"}, new SettingsUi.Num() {
            @Override public int get() {
                int v = AppSettings.number(act, AppSettings.APP_FONT, 0);
                for (int i = 0; i < fontValue.length; i++) if (fontValue[i] == v) return i;
                return 0;
            }
            @Override public void set(int i) { AppSettings.setNumber(act, AppSettings.APP_FONT, fontValue[Math.max(0, Math.min(3, i))]); }
        }, new Runnable() {
            @Override public void run() { applyFont(); refresh(); }
        }).keys("typeface", "sf", "ios", "apple", "system", "roboto", "pixel", "dial", "dot matrix", "logo font"));
        g.add(ui.segment(R.drawable.ic_set_palette, "Pixel body font", new String[]{"Off", "Dot", "Silk", "Arial", "Basel"}, new SettingsUi.Num() {
            @Override public int get() { return Math.max(0, Math.min(4, AppSettings.number(act, AppSettings.BODY_FONT, 0))); }
            @Override public void set(int v) { AppSettings.setNumber(act, AppSettings.BODY_FONT, v); }
        }, new Runnable() {
            @Override public void run() { applyFont(); }
        }).keys("body", "text", "pixel", "dogica", "silkscreen", "arial", "pixelbasel", "typeface").when(new SettingsUi.Cond() {
            @Override public boolean ok() {
                int f = AppSettings.number(act, AppSettings.APP_FONT, 0);
                return f == 1 || f == 2;
            }
        }));
        g.add(ui.toggle(R.drawable.ic_monochrome, "Static colours", "Holds the colour field still instead of letting it drift",
                prefBool(AppSettings.STATIC, false), new Runnable() {
                    @Override public void run() { host.appearanceChanged(); }
                }).keys("motion", "battery").when(new SettingsUi.Cond() {
            @Override public boolean ok() { return AppSettings.flag(act, AppSettings.AMBIENT, true); }
        }));
        g.add(ui.toggle(R.drawable.ic_music_note, "Accent follows artwork", "Buttons and highlights take the colour of the playing song",
                prefBool(AppSettings.ACCENT_ART, true), new Runnable() {
                    @Override public void run() { host.appearanceChanged(); }
                }).keys("colour", "color", "theme"));
    }

    private void buildLayout() {
        SettingsUi.Group g = sec("layout", "Speed dial", "Applies to Home as soon as it is changed.");
        g.add(ui.toggle(R.drawable.ic_grid_view, "Speed dials", "Shows the dial of tiles on Home", new SettingsUi.Bool() {
            @Override public boolean get() { return HomeDialPanel.flag(act, HomeDialPanel.K_DIALS); }
            @Override public void set(boolean on) { AppSettings.setFlag(act, HomeDialPanel.K_DIALS, on); }
        }, dialRefresh()).keys("home", "dial", "tiles"));
        g.add(ui.segment(R.drawable.ic_list_view, "Speed dial picks", new String[]{"History", "YT Music", "Spotify"}, new SettingsUi.Num() {
            @Override public int get() { return HomeDialPanel.source(act); }
            @Override public void set(int v) { AppSettings.setNumber(act, HomeDialPanel.K_SOURCE, v); }
        }, dialRefresh()).keys("history", "youtube", "recommends", "source").when(dialsOn()));
        g.add(ui.segment(R.drawable.ic_grid_view, "Speed dial grid", new String[]{"3 \u00d7 3", "3 \u00d7 4"}, new SettingsUi.Num() {
            @Override public int get() { return "3".equals(Prefs.getRaw(act, HomeDialPanel.K_ROWS, "4")) ? 0 : 1; }
            @Override public void set(int v) { Prefs.putRaw(act, HomeDialPanel.K_ROWS, v == 0 ? "3" : "4"); }
        }, dialRefresh()).keys("rows", "tiles", "size").when(dialsOn()));
        g.add(dialToggle(R.drawable.ic_person, "Give artists their own dial", "Artists get a page of their own beside the dial", HomeDialPanel.K_ARTISTS, "artist"));
        g.add(dialToggle(R.drawable.ic_ai_mix, "Mixes Dial", "A page of mixes made from what you play", HomeDialPanel.K_MIXES, "mix"));
        g.add(dialToggle(R.drawable.ic_dice, "I'm Feeling Lucky", "A die that picks something for you", HomeDialPanel.K_LUCKY, "random", "shuffle", "dice"));
        g.add(dialToggle(R.drawable.ic_lyrics, "Show tile names", "Titles under the tiles", HomeDialPanel.K_LABELS, "labels", "titles"));
        g.add(dialToggle(R.drawable.ic_pin, "Pin icon on pinned tiles", "Marks the tiles you pinned", HomeDialPanel.K_PIN, "badge"));
        g.add(ui.segment(R.drawable.ic_monochrome, "Tile style", new String[]{"None", "Edge", "Glass"}, new SettingsUi.Num() {
            @Override public int get() { String v = Prefs.getRaw(act, HomeDialPanel.K_STYLE, "2"); return "0".equals(v) ? 0 : "1".equals(v) ? 1 : 2; }
            @Override public void set(int v) { Prefs.putRaw(act, HomeDialPanel.K_STYLE, String.valueOf(v)); }
        }, dialRefresh()).keys("edge", "glass", "border").when(dialsOn()));

        SettingsUi.Group h = sec("layout", "Home", null);
        startRow = ui.nav(R.drawable.ic_home, "Start screen", "The page the app opens on", startLabel(), new Runnable() {
            @Override public void run() { pickStart(); }
        }).keys("launch", "open", "tab", "default");
        h.add(startRow);
    }

    private SettingsUi.Row dialToggle(int icon, String title, String sub, final String key, String... keys) {
        return ui.toggle(icon, title, sub, new SettingsUi.Bool() {
            @Override public boolean get() { return HomeDialPanel.flag(act, key); }
            @Override public void set(boolean on) { AppSettings.setFlag(act, key, on); }
        }, dialRefresh()).keys(keys).when(dialsOn());
    }

    private Runnable dialRefresh() {
        return new Runnable() {
            @Override public void run() { host.dialChanged(); refresh(); }
        };
    }

    private String startLabel() { return START_LABELS[Math.max(0, Math.min(3, AppSettings.number(act, AppSettings.START, 0)))]; }

    private void pickStart() {
        int cur = AppSettings.number(act, AppSettings.START, 0);
        GlassMenu.showChoice(act, startRow.box, START_LABELS, cur, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                AppSettings.setNumber(act, AppSettings.START, i);
                if (startRow.valueView != null) startRow.valueView.setText(START_LABELS[i]);
                host.startTabChanged();
            }
        });
    }

    private void buildPerformance() {
        SettingsUi.Group g = sec("performance", "Performance", "A higher refresh rate is smoother and uses more battery. The display may not support every rate.");
        g.add(ui.segment(R.drawable.ic_frame_rate, "Refresh rate", new String[]{"Auto", "60 Hz", "90 Hz", "120 Hz"}, new SettingsUi.Num() {
            @Override public int get() {
                int hz = AppSettings.number(act, AppSettings.REFRESH, 0);
                return hz == 60 ? 1 : hz == 90 ? 2 : hz == 120 ? 3 : 0;
            }
            @Override public void set(int v) {
                AppSettings.setNumber(act, AppSettings.REFRESH, v == 1 ? 60 : v == 2 ? 90 : v == 3 ? 120 : 0);
                AppSettings.applyRefresh(act);
            }
        }, null).keys("fps", "hz", "smooth", "display"));
        g.add(ui.toggle(R.drawable.ic_phone, "Disable haptics", "No vibration when you touch things", new SettingsUi.Bool() {
            @Override public boolean get() { return !Haptics.isEnabled(act); }
            @Override public void set(boolean on) { Haptics.setEnabled(act, !on); }
        }, null).keys("vibration", "feedback", "buzz"));
    }

    private void buildLocal() {
        SettingsUi.Group g = sec("local", "Local music", "Music on this phone is read again when this changes.");
        g.add(ui.toggle(R.drawable.ic_music_note, "Filter non-music audio", "Hides clips under 30 seconds, voice notes and system sounds",
                prefBool("filter_short", true), new Runnable() {
                    @Override public void run() { host.localChanged(); }
                }).keys("short", "clips", "recordings", "ringtones"));
        g.add(ui.action(R.drawable.ic_queue, "Duplicate songs", "Finds the same song twice and keeps the best copy", false, new Runnable() {
            @Override public void run() {
                DupFinder.show(act, accent | 0xFF000000, new Runnable() {
                    @Override public void run() { host.localChanged(); }
                });
            }
        }).keys("duplicates", "same", "twice", "merge", "copies", "clean"));
        g.add(ui.toggle(R.drawable.ic_phone, "Offline only", "Lists show only songs saved on this phone",
                prefBool("offline_only", false), null).keys("offline", "downloaded", "no internet", "saved"));
    }

    private void buildStorage() {
        SettingsUi.Group g = sec("storage", "Storage", null);
        storageRow = ui.nav(R.drawable.ic_download, "Downloaded songs", "Space taken on this phone", DownloadStore.size(DownloadStore.usedBytes()), new Runnable() {
            @Override public void run() { host.openDownloads(); }
        }).keys("downloads", "space", "size");
        g.add(storageRow);
        g.add(ui.action(R.drawable.ic_trash, "Delete all downloads", "Removes every saved song from this phone", true, new Runnable() {
            @Override public void run() {
                DialOriginalDialog.confirm(act, "Delete all downloads?", "Every saved song is removed from this phone. They can be downloaded again.",
                        "Delete all", new Runnable() {
                            @Override public void run() {
                                Downloads.deleteAll();
                                if (storageRow.valueView != null) storageRow.valueView.setText(DownloadStore.size(DownloadStore.usedBytes()));
                            }
                        });
            }
        }).keys("clear", "remove", "free space"));
    }

    private void buildData() {
        SettingsUi.Group g = sec("data", "Your data", "Export and Import carry settings, pins, favourites and history. Import reads what you copied.");
        g.add(ui.action(R.drawable.ic_share, "Export data", "Shares everything above as text you can keep", false, new Runnable() {
            @Override public void run() { exportData(); }
        }).keys("backup", "save", "json"));
        g.add(ui.action(R.drawable.ic_download, "Import data", "Reads a copied export and applies it", false, new Runnable() {
            @Override public void run() { importAsk(); }
        }).keys("restore", "backup", "paste", "json"));
        g.add(ui.toggle(R.drawable.ic_set_data, "Weekly auto backup", "Saves a backup file once a week and keeps the last 5", new SettingsUi.Bool() {
            @Override public boolean get() { return BackupManager.enabled(act); }
            @Override public void set(boolean on) { BackupManager.setEnabled(act, on); }
        }, new Runnable() {
            @Override public void run() { if (BackupManager.enabled(act)) backupNow(); }
        }).keys("auto", "automatic", "weekly", "schedule", "backup", "drive"));
        folderRow = ui.nav(R.drawable.ic_set_storage, "Backup folder", "Pick a folder your sync app uploads (Drive, Syncthing) to keep copies off the phone",
                BackupManager.folderLabel(act), new Runnable() {
            @Override public void run() {
                try { act.startActivityForResult(BackupManager.folderIntent(), BackupManager.REQ_FOLDER); }
                catch (Throwable e) { Notice.show(act, "No file picker found"); }
            }
        }).keys("folder", "backup", "drive", "location");
        g.add(folderRow);
        lastBackupRow = ui.action(R.drawable.ic_download, "Back up now", BackupManager.lastLabel(act), false, new Runnable() {
            @Override public void run() { backupNow(); }
        }).keys("backup", "save");
        g.add(lastBackupRow);
        g.add(ui.action(R.drawable.ic_retry, "Restore from backup file", "Reads a Dial backup file and applies it", false, new Runnable() {
            @Override public void run() {
                try { act.startActivityForResult(BackupManager.restoreIntent(), BackupManager.REQ_RESTORE); }
                catch (Throwable e) { Notice.show(act, "No file picker found"); }
            }
        }).keys("restore", "backup", "import", "file"));
        SettingsUi.Group s = sec("data", "App sync", "Keeps settings, pins, favourites, playlists, RSS feeds and history the same on your phones. Sign-ins and downloads stay on each phone.");
        s.add(ui.nav(R.drawable.ic_globe, "WebDAV server", "A folder on Nextcloud or any WebDAV server",
                SyncManager.configured(act) ? "On" : "Off", new Runnable() {
            @Override public void run() { webdavAsk(); }
        }).keys("sync", "webdav", "nextcloud", "server", "cloud"));
        syncRow = ui.action(R.drawable.ic_retry, "Sync now", SyncManager.lastLabel(act), false, new Runnable() {
            @Override public void run() { syncNow(); }
        }).keys("sync", "webdav");
        s.add(syncRow);
        s.add(ui.toggle(R.drawable.ic_set_data, "Sync automatically", "When the app is opened or left", new SettingsUi.Bool() {
            @Override public boolean get() { return SyncManager.auto(act); }
            @Override public void set(boolean on) { SyncManager.setAuto(act, on); }
        }, null).keys("sync", "auto"));
        s.add(ui.action(R.drawable.ic_share, "Share with another phone", "Shows a code. Same Wi-Fi", false, new Runnable() {
            @Override public void run() { SyncUi.host(act); }
        }).keys("sync", "network", "wifi", "local", "transfer"));
        s.add(ui.action(R.drawable.ic_download, "Join another phone", "Type the code the other phone shows", false, new Runnable() {
            @Override public void run() { SyncUi.join(act); }
        }).keys("sync", "network", "wifi", "local", "transfer"));
        g.add(ui.action(R.drawable.ic_person, "Blend with a friend", "Swap taste codes and make a playlist you both like", false, new Runnable() {
            @Override public void run() { BlendSheet.show(act, accent); }
        }).keys("blend", "friend", "taste", "match", "share"));
        g.add(ui.action(R.drawable.ic_search_outline, "Clear search history", "Forgets what you searched for", false, new Runnable() {
            @Override public void run() { Prefs.clearRecentSearches(act); Notice.show(act, "Search history cleared"); }
        }).keys("recent"));
        g.add(ui.action(R.drawable.ic_retry, "Reset settings", "Puts every setting back to how it was at install", true, new Runnable() {
            @Override public void run() {
                DialOriginalDialog.confirm(act, "Reset settings?", "Settings go back to their defaults. Your songs, pins and history stay.", "Reset", new Runnable() {
                    @Override public void run() { resetAll(); }
                });
            }
        }).keys("default", "restore", "factory"));
    }

    private void buildLanguage() {
        SettingsUi.Group g = sec("language", "Language & location", "Recommendations and charts come from the country chosen here.");
        g.add(ui.nav(R.drawable.ic_translate, "App language", "Set in Android's per-app language", null, new Runnable() {
            @Override public void run() { openLanguage(); }
        }).keys("locale", "arabic", "english"));
        countryRow = ui.nav(R.drawable.ic_globe, "Country", null, countryLabel(), new Runnable() {
            @Override public void run() { go("country"); }
        }).keys("region", "location", "charts", "recommendations");
        g.add(countryRow);
    }

    private String countryLabel() {
        String c = AppSettings.country(act);
        return c.length() == 2 ? AppSettings.countryName(c) : "Automatic";
    }

    private void buildCountryPage() {
        countryRows.clear();
        final SettingsUi.Group g = ui.group("country", null, "Automatic uses the country of the phone.");
        final List<String> codes = new ArrayList<String>();
        codes.add("");
        for (int i = 0; i < AppSettings.COUNTRIES.length; i++) codes.add(AppSettings.COUNTRIES[i]);
        for (int i = 0; i < codes.size(); i++) {
            final String code = codes.get(i);
            final SettingsUi.Row r = ui.choice(code.length() == 0 ? "Automatic" : AppSettings.countryName(code),
                    code.equals(AppSettings.country(act)), new Runnable() {
                        @Override public void run() { pickCountry(code); }
                    });
            countryRows.add(r);
            g.add(r);
        }
        addGroup(g);
    }

    private void pickCountry(String code) {
        AppSettings.setCountry(act, code);
        String cur = AppSettings.country(act);
        List<String> all = new ArrayList<String>();
        all.add("");
        for (int i = 0; i < AppSettings.COUNTRIES.length; i++) all.add(AppSettings.COUNTRIES[i]);
        for (int i = 0; i < countryRows.size(); i++) SettingsUi.setChecked(countryRows.get(i), all.get(i).equals(cur));
        if (countryRow.valueView != null) countryRow.valueView.setText(countryLabel());
        host.appearanceChanged();
    }

    private void openLanguage() {
        try {
            Intent i = Build.VERSION.SDK_INT >= 33
                    ? new Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:" + act.getPackageName()))
                    : new Intent(android.provider.Settings.ACTION_LOCALE_SETTINGS);
            act.startActivity(i);
        } catch (Throwable e) {
            try { act.startActivity(new Intent(android.provider.Settings.ACTION_LOCALE_SETTINGS)); } catch (Throwable ignored) { }
        }
    }

    private void buildAdvanced() {
        SettingsUi.Group g = sec("advanced", "Advanced & Experimental", "Hide user info shows placeholders where your name and photo would be, for screenshots.");
        g.add(ui.toggle(R.drawable.ic_person, "Hide user info", "Hides your name and profile photo",
                prefBool(AppSettings.HIDE_USER, false), new Runnable() {
                    @Override public void run() { host.accountViewChanged(); refreshAccount(); }
                }).keys("privacy", "name", "photo", "screenshot"));
    }

    /** The font setting changed: the open pages take the new face at once, later pages are built with it. */
    private void applyFont() {
        Fonts.reload(act);
        Fonts.refresh(act.getWindow().getDecorView());
        host.appearanceChanged();
    }

    private SettingsUi.Row hiddenRow, idKeyRow;

    private void buildMisc() {
        SettingsUi.Group g = sec("misc", "Miscellaneous",
                "Lists: Soul Over AI (CC BY 4.0), aimusic-blocklist. Dial gets new lists one time each day.");
        hiddenRow = ui.nav(R.drawable.ic_fix_hide, "Don't recommend", "Songs and artists kept out of search, Home, mixes and AutoPlay",
                String.valueOf(HideStore.count(act)), new Runnable() {
                    @Override public void run() {
                        HideStore.show(act, accent | 0xFF000000, new Runnable() {
                            @Override public void run() {
                                if (hiddenRow.valueView != null) hiddenRow.valueView.setText(String.valueOf(HideStore.count(act)));
                            }
                        });
                    }
                }).keys("hide", "block", "never", "recommend", "mute");
        g.add(hiddenRow);
        idKeyRow = ui.nav(R.drawable.ic_mic, "Song recognition", "Needs a free AudD token; paste it here",
                SongId.hasKey(act) ? "On" : "Off", new Runnable() {
                    @Override public void run() {
                        NewPlaylistSheet.show(act, accent | 0xFF000000, "Song recognition", "AudD API token", SongId.key(act), "Save", "API token", true,
                                new NewPlaylistSheet.Done() {
                                    @Override public void onName(String name) {
                                        SongId.setKey(act, name);
                                        if (idKeyRow.valueView != null) idKeyRow.valueView.setText(SongId.hasKey(act) ? "On" : "Off");
                                    }
                                });
                    }
                }).keys("shazam", "identify", "recognise", "recognize", "audd", "listen", "microphone");
        g.add(idKeyRow);
        g.add(ui.toggle(R.drawable.ic_ai_mix, "Hide AI music",
                "Removes songs by known AI artists from search and Home. This filter is not 100% effective.",
                new SettingsUi.Bool() {
                    @Override public boolean get() { return AiMusicFilter.enabled(); }
                    @Override public void set(boolean on) {
                        AppSettings.setFlag(act, AiMusicFilter.KEY, on);
                        AiMusicFilter.apply(act, on);
                    }
                }, null).keys("ai", "artificial", "generated", "suno", "udio", "slop", "filter", "block", "hide"));
    }

    // ------------------------------------------------------------------ data

    private void exportData() {
        try {
            JSONObject root = new JSONObject();
            JSONObject main = new JSONObject();
            for (Map.Entry<String, ?> e : Prefs.all(act).entrySet()) {
                if (e.getValue() instanceof String) main.put(e.getKey(), e.getValue());
            }
            root.put("app", "dial");
            root.put("settings", main);
            root.put("autoplay", act.getSharedPreferences("dial_player", Context.MODE_PRIVATE).getBoolean(AppSettings.AUTOPLAY, true));
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, "Dial data");
            send.putExtra(Intent.EXTRA_TEXT, root.toString());
            act.startActivity(Intent.createChooser(send, "Export data"));
        } catch (Throwable e) {
            Notice.show(act, "Could not export");
        }
    }

    private void backupNow() {
        Notice.show(act, "Backing up\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                final String where = BackupManager.writeBackup(act);
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Notice.show(act, where == null ? "Backup failed" : "Backup saved to " + where);
                        if (open && lastBackupRow != null) setSubtitle(lastBackupRow, BackupManager.lastLabel(act));
                    }
                });
            }
        }).start();
    }

    /** The folder picker and the restore picker come back through DialActivity. */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == BackupManager.REQ_FOLDER) {
            if (BackupManager.takeFolder(act, data)) {
                if (folderRow != null && folderRow.valueView != null) folderRow.valueView.setText(BackupManager.folderLabel(act));
                Notice.show(act, "Backup folder set");
                if (BackupManager.enabled(act)) backupNow();
            } else {
                Notice.show(act, "Could not use that folder");
            }
        } else if (requestCode == BackupManager.REQ_RESTORE) {
            final Uri uri = data.getData();
            DialOriginalDialog.confirm(act, "Restore this backup?", "Replaces the matching settings, pins, playlists and tag edits, and adds the listening history it holds.", "Restore", new Runnable() {
                @Override public void run() { restoreFrom(uri); }
            });
        }
    }

    private void webdavAsk() {
        SyncUi.form(act, "WebDAV server", "The https address of an existing folder. Leave the address empty to turn sync off.",
                new String[][]{{"https://cloud.example.com/dav/Dial/", SyncManager.url(act), ""},
                        {"User name", SyncManager.user(act), ""},
                        {"Password or app password", SyncManager.password(act), "password"}}, "Save", new SyncUi.Form() {
            @Override public void done(String[] v) {
                SyncManager.configure(act, v[0].trim(), v[1], v[2]);
                if (v[0].trim().length() > 0) syncNow();
                else Notice.show(act, "WebDAV sync is off");
            }
        });
    }

    private void syncNow() {
        if (!SyncManager.configured(act)) { webdavAsk(); return; }
        Notice.show(act, "Syncing\u2026");
        new Thread(new Runnable() {
            @Override public void run() {
                final String error = SyncManager.syncNow(act);
                act.runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Notice.show(act, error == null ? "Synced" : error);
                        if (syncRow != null) setSubtitle(syncRow, SyncManager.lastLabel(act));
                    }
                });
            }
        }).start();
    }

    private void restoreFrom(Uri uri) {
        try {
            JSONObject root = BackupManager.apply(act, BackupManager.readText(act, uri));
            if (root.has("autoplay")) host.autoplay(root.getBoolean("autoplay"));
            AppSettings.load(act);
            host.dialChanged();
            host.appearanceChanged();
            host.localChanged();
            Notice.show(act, "Backup restored");
        } catch (Throwable e) {
            Notice.show(act, "That is not a Dial backup");
        }
    }

    private void importAsk() {
        DialOriginalDialog.confirm(act, "Import copied data?", "Reads the export you copied and replaces the matching settings, pins and history.", "Import", new Runnable() {
            @Override public void run() { importData(); }
        });
    }

    private void importData() {
        try {
            ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = cm == null ? null : cm.getPrimaryClip();
            CharSequence text = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(act);
            if (text == null) { Notice.show(act, "Nothing copied"); return; }
            JSONObject root = new JSONObject(text.toString());
            if (!"dial".equals(root.optString("app"))) { Notice.show(act, "That is not a Dial export"); return; }
            JSONObject main = root.optJSONObject("settings");
            Map<String, String> values = new HashMap<String, String>();
            if (main != null) {
                Iterator<String> it = main.keys();
                while (it.hasNext()) { String k = it.next(); values.put(k, main.getString(k)); }
            }
            Prefs.putAll(act, values);
            if (root.has("autoplay")) host.autoplay(root.getBoolean("autoplay"));
            AppSettings.load(act);
            host.dialChanged();
            host.appearanceChanged();
            host.localChanged();
            Notice.show(act, "Imported");
            close(false);
        } catch (Throwable e) {
            Notice.show(act, "Could not read that");
        }
    }

    private void resetAll() {
        AppSettings.resetAll(act);
        AppSettings.load(act);
        AppSettings.applyRefresh(act);
        host.autoplay(true);
        host.dialChanged();
        host.appearanceChanged();
        host.accountViewChanged();
        host.localChanged();
        Notice.show(act, "Settings reset");
        close(false);
    }

    // ------------------------------------------------------------------ colophon

    private View buildColophon() {
        mark = new TextView(act);
        mark.setText("DIAL");
        mark.setTextColor(markColor);
        mark.setTextSize(48f);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        try {
            Typeface tinyMark = Typeface.createFromAsset(act.getAssets(), "fonts/tiny5_lcd_regular.ttf");
            Fonts.keep(tinyMark);
            mark.setTypeface(tinyMark);
        } catch (Throwable e) {
            mark.setTypeface(Fonts.of(act, 800));
        }
        String version = "1.0";
        try {
            PackageInfo pi = act.getPackageManager().getPackageInfo(act.getPackageName(), 0);
            if (pi.versionName != null) version = pi.versionName;
        } catch (Throwable ignored) { }
        mark.setPadding(dp(14), 0, 0, 0);
        markLogo = new HomeDial.SquareLogo(act);
        markLogo.setColor(markColor);
        final HomeDial.SquareLogo logo = markLogo;
        final LinearLayout brand = new LinearLayout(act);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER);
        brand.setPadding(dp(24), dp(34), dp(24), dp(6));
        brand.addView(logo, new LinearLayout.LayoutParams(dp(33), dp(44)));
        brand.addView(mark, new LinearLayout.LayoutParams(-2, -2));
        final String ver = version;
        // v1.0 · GitHub · TikTok · Telegram, the links underlined like the original's
        final String[] names = {"GitHub", "TikTok", "Telegram"};
        final String[] urls = {REPO_URL, TIKTOK_URL, TELEGRAM_URL};
        SpannableStringBuilder sb = new SpannableStringBuilder("v" + ver);
        for (int i = 0; i < names.length; i++) {
            sb.append("  \u00b7  ");
            int from = sb.length();
            sb.append(names[i]);
            final String url = urls[i];
            sb.setSpan(new ClickableSpan() {
                @Override public void onClick(View v) {
                    try { act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Throwable ignored) { }
                }
                @Override public void updateDrawState(TextPaint ds) {
                    ds.setColor(Color.WHITE);
                    ds.setUnderlineText(true);
                    ds.setFakeBoldText(true);
                }
            }, from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        final TextView t = ui.text("", 14f, SettingsUi.GREY, 500);
        t.setText(sb);
        t.setMovementMethod(LinkMovementMethod.getInstance());
        t.setHighlightColor(Color.TRANSPARENT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(24), dp(8), dp(24), dp(16));

        // the update button: an outlined pill that says what it is doing
        final TextView pill = ui.text("Check for updates", 16.5f, Color.WHITE, 400);
        pill.setGravity(Gravity.CENTER);
        pill.setSingleLine(true);
        pill.setPadding(dp(30), dp(14), dp(30), dp(14));
        // black inside, with the glass and its lit rim of the Recents card
        GradientDrawable black = new GradientDrawable();
        black.setColor(0xFF000000);
        black.setCornerRadius(dp(40));
        android.graphics.drawable.LayerDrawable pbg = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{black, new ChipGlassDrawable(act, 40)});
        pill.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22FFFFFF), pbg, null));
        pill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (pill.getTag() != null) return;               // already checking
                pill.setTag("busy");
                pill.setText("Checking\u2026");
                final long started = android.os.SystemClock.uptimeMillis();
                logo.startRefresh();
                UpdateManager.check(act, accent, true, new UpdateManager.Result() {
                    @Override public void done(int state) {
                        pill.setTag(null);
                        // long enough for the mark to be seen going round once
                        logo.postDelayed(new Runnable() {
                            @Override public void run() { logo.endRefresh(); }
                        }, Math.max(0L, 1100L - (android.os.SystemClock.uptimeMillis() - started)));
                        if (state == UpdateManager.UP_TO_DATE) pill.setText("You have the latest version (" + ver + ")");
                        else if (state == UpdateManager.NEW_VERSION) pill.setText("Update available");
                        else pill.setText("Couldn\u2019t check \u00b7 Try again");
                    }
                });
            }
        });

        // what the app is, in a line or two
        final TextView about = ui.text("Dial is a music app with a liquid glass design, made to feel smooth and simple. "
                + "Follow us on TikTok and Telegram for news and new updates.", 13f, SettingsUi.GREY, 400);
        about.setGravity(Gravity.CENTER);
        about.setLineSpacing(0f, 1.15f);
        about.setPadding(dp(36), dp(26), dp(36), dp(40));

        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(brand, new LinearLayout.LayoutParams(-1, -2));
        box.addView(t, new LinearLayout.LayoutParams(-1, -2));
        box.addView(pill, new LinearLayout.LayoutParams(-2, -2));
        box.addView(about, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }
}
