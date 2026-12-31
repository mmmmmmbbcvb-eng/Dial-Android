package com.my.dial;

import android.animation.AnimatorSet;
import android.animation.ArgbEvaluator;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.HapticFeedbackConstants;
import android.view.ViewConfiguration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.MetricAffectingSpan;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class DialActivity extends Activity implements PlayerHub.Listener, PlayerUi.Host {
    @Override public void onFullVideo() { openVideo(); }
    @Override public boolean fullVideoOpen() { return videoLayer != null && videoLayer.isOpen(); }


    private static final int T_HOME = 0;
    private static final int T_PLAYLISTS = 1;
    /** Playlists opened from the Library (off the bar): its header then has a back button to the Library. */
    private boolean plFromLibrary;
    private View plBack;
    private static final int T_PODCASTS = 2;
    private static final int T_LIB = 3;
    private static final int T_SEARCH = 4;
    private static final int T_EXPLORE = 5;
    private static final int REQ = 71;
    private static final int DEFAULT_COLOR = 0xFF5560D8;

    private static final int A_PLAY = 1;
    private static final int A_SHUFFLE = 2;
    private static final int A_NEXT = 3;
    private static final int A_QUEUE = 4;
    private static final int A_FAV = 5;
    private static final int A_PIN = 6;
    private static final int A_MOVE = 7;
    private static final int A_SHARE = 8;
    private static final int A_RADIO = 9;
    private static final int A_OPEN = 10;
    private static final int A_OPEN_ALBUM = 11;
    private static final int A_OPEN_ARTIST = 12;
    private static final int A_INFO = 13;
    private static final int A_RENAME = 14;
    private static final int A_DELETE = 15;
    private static final int A_ADD_PL = 16;
    private static final int A_REMOVE_PL = 17;
    private static final int A_BACKDROP = 18;
    private static final int A_DOWNLOAD = 19;
    private static final int A_DOWNLOAD_ALL = 20;
    private static final int A_WATCH = 21;
    private static final int A_CLIP = 99;
    private boolean menuFromPlayer;
    private static final int A_DISLIKE = 22;
    private static final int A_SLEEP = 100;
    private static final int A_REVIEWS = 192;
    private static final int A_SOURCE = 101, A_LIBRARY = 102, A_UNCACHE = 103, A_MIX = 104, A_FX = 105, A_OFFSET = 106;
    private static final int A_EDIT_TAGS = 23;
    private static final int A_FIXES = 24;
    private static final int A_HIDE = 25;
    private static final int A_HIDE_ARTIST = 26;

    private final MusicRepo repo = MusicRepo.I;
    private final Random random = new Random();
    private PlayerHub hub;
    private PlayerUi playerUi;

    private View root, bottomBar, mini;
    private final View[] pages = new View[6];
    private int tab = T_HOME;
    private int prevTab = T_HOME;
    private int insetTop, insetBottom;

    private AmbientBackdropView backdrop;
    private ValueAnimator colorAnim;
    private int curColor = DEFAULT_COLOR;
    private int accent = ColorUtil.light(DEFAULT_COLOR);
    /** The song's accent and second ambient colour as read off its artwork (SongColors); 0 while nothing is read. */
    private int curAccent = 0, curSecond = 0;
    /** The colours the ambient background is showing right now (they ease toward a new song's). */
    private int shownP = DEFAULT_COLOR, shownS = AmbientBackdropView.companion(DEFAULT_COLOR);

    // nav bubble
    private View navBubble, navTabs;
    private AnimatorSet bubbleAnim;
    private GlassPill navPill;
    private boolean bubblePlaced;

    // explore
    private ExplorePage explore;

    // home
    private LinearLayout homeChips;
    private View homeHeader;
    private ImageView logoHome;
    private HomeDial.SquareLogo squareLogo;
    private boolean dialLoading = true;
    private boolean pullArmed, pulling, logoBusy;
    private float pullDownY, pullDownX, pullAmount;
    private TextView wordmark, btnDone, homeHint;
    private RecyclerView grid;
    private ScrollView homeScroll;
    private LinearLayout homeFeed;
    // HomeCategory.kt: Home filtered to one of YouTube Music's category chips, in place.
    private InnerTube.Card chipSel;
    private final int[] chipGen = {0};
    private List<Item> chipPicks;
    private boolean chipLoading;
    private final List<TextView> chipViews = new ArrayList<TextView>();
    private final List<InnerTube.Card> chipCards = new ArrayList<InnerTube.Card>();
    private LinearLayout homeRecentSection;
    private EvamuHomeCard evamuCard;

    /** A song picked from an Evamu page. */
    void playEvamu(List<Song> songs, int index) { hub.setShuffle(false); hub.playList(songs, index); }
    private String homeRecentSignature = "";
    private boolean feedLoaded;
    private LinearLayout podcastsFeed;
    private ScrollView podcastsScroll;
    private boolean podcastsLoaded;
    private SpeedDialAdapter homeAdapter, albumAdapter, artistAdapter, mixAdapter;
    private HomeDial homeDial;
    private String homeTitleText = "";
    private String dialPageTitle = "";           // the dial page's own heading (empty on the speed dial)
    private boolean homeScrolledDown = false;    // scrolled past the dial into the lists: the heading reads "For You"
    private ItemTouchHelper touch;

    // library
    private View libHeader, fabShuffle, libBack, libHomeScroll, libSubView, libCountRow;
    private TextView libTitle, libCount;
    private LibraryHome libHome;
    private LibTabPill libTabPill;
    private AlphaIndexView libIndex;
    private boolean libSub;      // Songs / Artists / Albums are open, rather than the Library's home
    private RecyclerView libList;
    private RowAdapter libAdapter;
    private int libMode;
    private Item drill;
    private int drillOrigin = T_LIB;

    // video player
    private VideoPlayerLayer videoLayer;

    // account
    private YtLoginLayer login;
    private List<InnerTube.Card> ytPlaylists = new ArrayList<InnerTube.Card>();
    private final java.util.Map<String, List<Song>> ytSongs = new java.util.HashMap<String, List<Song>>();
    private int accountGen;
    private SpotifyPage spotifyPage;
    private SpotifyLoginLayer spLogin;
    private SpotifyApi.Job spJob;
    private long spStatusAt;
    private final java.util.Map<String, List<Song>> spSongs = new java.util.HashMap<String, List<Song>>();

    // playlists
    private PlaylistsPage playlistsPage;
    private DownloadsPage downloadsPage;
    private RssPage rssPage;
    /** Pages already open under Preview when it was opened from the player: they are not "on screen". */
    private int previewBaseDepth;
    private StatsPage statsPage;
    private PreviewPage previewPage;
    private PreviewCard previewCard;
    private SettingsPage settingsPage;
    private String dlSig = "";
    private final Downloads.Listener dlListener = new Downloads.Listener() {
        @Override public void onDownloadsChanged() {
            String now = DownloadStore.signature();
            if (now.equals(dlSig)) return;
            dlSig = now;
            // A song finished or was deleted: the Downloads card and the "saved" marker on rows are stale.
            refreshPlaylists();
            if (libAdapter != null) libAdapter.notifyDataSetChanged();
            if (searchAdapter != null) searchAdapter.notifyDataSetChanged();
        }
    };
    private String plSig = "";
    private View menuAnchor;

    // search
    private View searchHeader;
    private SearchPage searchPage;
    private DetailPage detail;
    private RowAdapter searchAdapter;

    private final RowAdapter.Host rowHost = new RowAdapter.Host() {
        @Override
        public void onRow(Item item, int position) {
            rowClicked(item);
        }

        @Override
        public void onMore(Item item, View anchor, int position) {
            rowMenu(item, anchor);
        }
    };

    // ------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        CrashNote.install(this);
        setupWindow();
        setContentView(R.drawable.activity_dial);
        holdSplash();
        Notice.attach(this);
        AppSettings.load(this);
        PageCache.init(this);
        YtStore.init(this);
        YtAuth.init(this);
        hub = PlayerHub.get(this);
        // a song a person replaced by hand plays its replacement wherever the original turns up again
        hub.addListener(new PlayerHub.Listener() {
            private String checked;
            @Override public void onPlayerChanged() {
                Song c = hub.current();
                if (c == null || !c.remote || c.videoId == null || c.videoId.equals(checked)) return;
                checked = c.videoId;
                Song pick = SongPicks.of(DialActivity.this, c.videoId);
                if (pick != null && !pick.videoId.equals(c.videoId)) hub.replaceCurrent(pick);
            }
        });

        root = findViewById(R.id.dial_root);
        bottomBar = findViewById(R.id.bottom_bar);
        mini = findViewById(R.id.mini);
        pages[T_HOME] = findViewById(R.id.page_home);
        pages[T_PLAYLISTS] = findViewById(R.id.page_playlists);
        pages[T_PODCASTS] = findViewById(R.id.page_podcasts);
        pages[T_LIB] = findViewById(R.id.page_library);
        pages[T_SEARCH] = findViewById(R.id.page_search);
        pages[T_EXPLORE] = findViewById(R.id.page_explore);
        backdrop = (AmbientBackdropView) findViewById(R.id.backdrop);
        backdrop.setColors(shownP, shownS);

        setupHome();
        setupLibrary();
        setupPlaylists();
        setupSearch();
        setupDownloads();
        setupPreview();
        setupSettings();
        setupExplore();
        setupNav();
        setupGlassSurfaces();
        setupTopBlur();
        GlassDebug.attachHud(this);
        applyFont();
        applyAppearance();
        // "Start screen": a fresh launch opens on the page chosen in Settings
        final int startTab = AppSettings.number(this, AppSettings.START, 0);
        if (state == null && startTab > 0) {
            root.post(new Runnable() {
                @Override public void run() { showTab(startTab == 1 ? T_PLAYLISTS : startTab == 2 ? T_PODCASTS : T_LIB); }
            });
        }

        insetTop = statusBarHeight();
        applyInsets();
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                insetTop = in.getSystemWindowInsetTop();
                insetBottom = in.getSystemWindowInsetBottom();
                applyInsets();
                return in;
            }
        });
        root.requestApplyInsets();
        // look for a new version right as the home page opens; the update card shows over it
        root.postDelayed(new Runnable() {
            @Override public void run() { if (!isFinishing()) UpdateManager.check(DialActivity.this, accent, false); }
        }, 700L);

        playerUi = new PlayerUi(this, this);
        playerUi.setInsets(insetTop, insetBottom);
        playerUi.paint(curColor);
        playerUi.setAccent(accent);

        hub.addListener(this);
        applyAccent();
        updateNav();
        rebuildHome();
        homeScroll.postDelayed(new Runnable() {
            @Override public void run() { if (dialLoading) { dialLoading = false; rebuildHome(); } }
        }, 7000);
        applyAccount();
        if (YtAuth.signedIn()) {
            fetchAccount();
            loadAccountLibrary();
        }
        loadHomeFeed();
        ensureAccess();
        BackupManager.onAppStart(this);
        SyncManager.maybeAuto(this);
        QuickActions.publish(this);
        final String quick = state == null ? QuickActions.requested(this) : null;
        if (QuickActions.SEARCH.equals(quick) || QuickActions.DOWNLOADS.equals(quick)) {
            root.post(new Runnable() {
                @Override public void run() {
                    if (QuickActions.SEARCH.equals(quick)) showTab(T_SEARCH);
                    else downloadsPage.open();
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (detail != null) detail.onCustomCoverResult(requestCode, resultCode, data);
        TagEditorSheet.onActivityResult(requestCode, resultCode, data);
        if (settingsPage != null) settingsPage.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (evamuCard != null) evamuCard.refresh();
        if (previewPage != null) previewPage.onHostStart();
        if (repo.songs.isEmpty() && has(audioPerm())) loadLibrary();
        Downloads.pump();
        if (videoLayer != null) videoLayer.onHostResume();
        CanvasEngine.setHostPaused(false);
        if (root != null) {
            root.removeCallbacks(backSync);
            root.post(backSync);
        }
    }

    @Override
    protected void onStop() {
        hub.save();
        PlayLog.checkpoint(this);
        SyncManager.maybeAuto(this);
        if (previewPage != null) previewPage.onHostStop();
        super.onStop();
    }

    @Override
    protected void onPause() {
        if (videoLayer != null) videoLayer.onHostPause();
        CanvasEngine.setHostPaused(true);
        if (root != null) root.removeCallbacks(backSync);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (videoLayer != null) videoLayer.close();
        hub.removeListener(this);
        Downloads.removeListener(dlListener);
        if (previewPage != null) previewPage.release();
        if (playerUi != null) playerUi.release();
        super.onDestroy();
    }

    private void setupWindow() {
        Window w = getWindow();
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void applyFont() {
        try {
            // SF Pro Display everywhere, now and for anything added to the screen later
            Fonts.cover(root);
            Fonts.cover(findViewById(android.R.id.content));
            wordmark.setText(HomeTitle.format(this, homeTitleText, accent));
            wordmark.setTypeface(HomeTitle.metropolis(this));
        } catch (Throwable ignored) { }
    }

    private static class TypefaceMetricSpan extends MetricAffectingSpan {
        private final Typeface typeface;
        TypefaceMetricSpan(Typeface t) { typeface = t; }
        @Override public void updateMeasureState(android.text.TextPaint p) { p.setTypeface(typeface); }
        @Override public void updateDrawState(android.text.TextPaint p) { p.setTypeface(typeface); }
    }

    /** Every page's top bar is frosted glass, and the page content scrolls up underneath it. */
    private LiveGlassScene liveScene;   // Android 12+: the page's glass samples the screen itself

    private void setupTopBlur() {
        bindTopBlur(R.id.home_header, R.id.home_scroll, R.id.home_scroll);
        bindTopBlur(R.id.playlists_header, R.id.playlists_grid, R.id.playlists_grid);
        bindTopBlur(R.id.podcasts_header, R.id.podcasts_scroll, R.id.podcasts_scroll);
        bindTopBlur(R.id.lib_header, R.id.lib_body, R.id.lib_home_scroll, R.id.lib_sub);
        bindTopBlur(R.id.search_bar, R.id.search_body, R.id.search_content);
        if (liveScene == null) return;
        int[] bars = {R.id.home_header, R.id.playlists_header, R.id.podcasts_header, R.id.lib_header, R.id.search_bar};
        for (int id : bars) {
            View bar = findViewById(id);
            if (bar instanceof TopBlurBar) ((TopBlurBar) bar).setLiveScene(liveScene);
        }
        int[] panes = {R.id.fab_shuffle, R.id.pl_fab, R.id.btn_done_glass, R.id.lib_pill_glass, R.id.pl_pill_glass,
                R.id.lib_account_glass, R.id.lib_back_glass, R.id.pl_back_glass, R.id.home_foryou_glass};
        for (int id : panes) liveGlass(id, liveScene);
        if (libTabPill != null) libTabPill.setLiveScene(liveScene);
    }

    private void bindTopBlur(int barId, int slotId, int... padIds) {
        View bar = findViewById(barId);
        View slot = findViewById(slotId);
        if (!(bar instanceof TopBlurBar) || slot == null) return;
        View[] pads = new View[padIds.length];
        for (int i = 0; i < padIds.length; i++) pads[i] = findViewById(padIds[i]);
        ((TopBlurBar) bar).setBackdropRoot(root);
        TopBlurBar.bind((TopBlurBar) bar, slot, pads);
    }

    private void setupGlassSurfaces() {
        View shuffleFab = findViewById(R.id.fab_shuffle);
        if (shuffleFab instanceof ViewGroup) addGlass((ViewGroup) shuffleFab, 28f);
        addGlass((ViewGroup) findViewById(R.id.nav), 40f);
        setupNavPill();
        addGlass((ViewGroup) findViewById(R.id.btn_search), 40f);
        barBlur(R.id.nav);
        barBlur(R.id.btn_search);
        LiquidGlassSurface miniGlass = (LiquidGlassSurface) ((ViewGroup) mini).getChildAt(0);
        miniGlass.setGlass(24f, 10f);
        GradientDrawable miniArtBg = new GradientDrawable();
        miniArtBg.setColor(0xFF141414);
        miniArtBg.setCornerRadius(dp(20));
        View miniCover = findViewById(R.id.mini_art);
        miniCover.setBackground(miniArtBg);
        miniCover.setClipToOutline(true);
        miniGlass.setBackdropRoot(root);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            liveScene = new LiveGlassScene(root);
            miniGlass.setLiveScene(liveScene);
            liveGlass(R.id.nav, liveScene);
            liveGlass(R.id.btn_search, liveScene);
        }
        configureGlass(R.id.btn_done_glass, 20f);
        configureGlass(R.id.lib_pill_glass, 22f);
        configureGlass(R.id.pl_pill_glass, 22f);
        View plFab = findViewById(R.id.pl_fab);
        if (plFab instanceof ViewGroup) addGlass((ViewGroup) plFab, 28f);
        findViewById(R.id.pl_profile).setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { ListenTogetherPage.open(DialActivity.this); return true; }
        });
        findViewById(R.id.pl_profile).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); profileClicked(v); }
        });
        findViewById(R.id.pl_spotify).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); spotifyPage.open(); }
        });
        findViewById(R.id.pl_layout).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); if (playlistsPage != null) playlistsPage.toggleDense(); }
        });
        plFab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                List<Song> all = new ArrayList<Song>(repo.songs);
                if (all.isEmpty()) all = songsFor(favsItem());
                if (all.isEmpty()) { Notice.show(DialActivity.this, "No songs to shuffle yet"); return; }
                shufflePlay(all);
            }
        });
        configureGlass(R.id.lib_account_glass, 24f);
        configureGlass(R.id.lib_back_glass, 22f);
        configureGlass(R.id.pl_back_glass, 22f);
        plBack = findViewById(R.id.pl_back);
        plBack.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                plFromLibrary = false;
                tabSlide = -1;
                showTab(T_LIB);
            }
        });
        // The Songs / Artists / Albums switch, up in the top bar beside the back button.
        libTabPill = new LibTabPill(this, root, accent, new LibTabPill.OnSelect() {
            @Override public void onSelect(int index) { libMode = index; showLibrary(); }
        });
        ((FrameLayout) findViewById(R.id.lib_tabs_slot)).addView(libTabPill, new FrameLayout.LayoutParams(-1, -1));
        libTabPill.select(libMode, false);
        configureGlass(R.id.home_foryou_glass, 22f);
        // One profile menu: the photo opens it on the page's own tab (what the "..." button used to open).
        findViewById(R.id.home_profile).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); profileMenu(v, ProfileMenu.HOME); }
        });
        View.OnClickListener account = new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); profileMenu(v, ProfileMenu.LIBRARY); }
        };
        findViewById(R.id.lib_profile).setOnClickListener(account);
        findViewById(R.id.lib_account_wrap).setOnClickListener(account);
        // The search page's account button does what Home's does.
        findViewById(R.id.search_profile_wrap).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); profileClicked(v); }
        });
        configureClearGlass(R.id.player_fav_glass, 22f);
        View playerScene = findViewById(R.id.player_layer);
        configureClearGlass(R.id.lyr_tr_glass, 22f, playerScene);
        configureClearGlass(R.id.lyr_gl_glass, 22f, playerScene);
        configureClearGlass(R.id.player_pill_glass, 24f, playerScene);
        if (playerUi != null && playerUi.starGlass() != null) {
            playerUi.starGlass().setPlayerClearGlass(22f);
            playerUi.starGlass().setBackdropRoot(root);
        }
        mini.setBackgroundColor(Color.TRANSPARENT);
    }

    /** The pane addGlass put at the back of [id] samples the live page. */
    private void liveGlass(int id, LiveGlassScene scene) {
        View box = findViewById(id);
        if (!(box instanceof ViewGroup) && !(box instanceof LiquidGlassSurface)) return;
        View first = box instanceof LiquidGlassSurface ? box : ((ViewGroup) box).getChildAt(0);
        if (first instanceof LiquidGlassSurface) ((LiquidGlassSurface) first).setLiveScene(scene);
    }

    /** True while the full player covers the app (a toast then comes from the top). */
    boolean playerOpen() { return playerUi != null && playerUi.isOpen(); }

    /** The bar's glass blurs by the original's 10dp, so what it reflects stays as sharp. */
    private void barBlur(int id) {
        ((LiquidGlassSurface) ((ViewGroup) findViewById(id)).getChildAt(0)).setClearBlur(10f);
    }

    private void configureGlass(int id, float radius) {
        View v = findViewById(id);
        if (v instanceof LiquidGlassSurface) {
            LiquidGlassSurface glass = (LiquidGlassSurface) v;
            glass.setGlass(radius, 10f);
            glass.setBackdropRoot(root);
        }
    }

    private void configureClearGlass(int id, float radius, View scene) {
        configureClearGlass(id, radius);
        View v = findViewById(id);
        if (v instanceof LiquidGlassSurface) ((LiquidGlassSurface) v).setBackdropRoot(scene);
    }

    private void configureClearGlass(int id, float radius) {
        View v = findViewById(id);
        if (v instanceof LiquidGlassSurface) {
            LiquidGlassSurface glass = (LiquidGlassSurface) v;
            glass.setPlayerClearGlass(radius);
            glass.setBackdropRoot(root);
        }
    }

    private void addGlass(ViewGroup parent, float radius) {
        LiquidGlassSurface glass = new LiquidGlassSurface(this);
        glass.setGlass(radius, 10f);
        glass.setBackdropRoot(root);
        parent.setBackgroundColor(Color.TRANSPARENT);
        parent.addView(glass, 0, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ------------------------------------------------------------ insets

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    private void header(View v, int baseDp) {
        v.setPadding(v.getPaddingLeft(), insetTop, v.getPaddingRight(), 0);
        v.getLayoutParams().height = dp(baseDp) + insetTop;
        v.requestLayout();
    }

    private void padBottom(View v, int bottom) {
        v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottom);
    }

    private void applyInsets() {
        header(homeHeader, 56);
        header(findViewById(R.id.playlists_header), 56);
        header(findViewById(R.id.podcasts_header), 56);
        header(libHeader, 56);
        header(searchHeader, 64);
        updateContentBottomPadding();
        bottomBar.setPadding(dp(16), 0, dp(16), dp(10) + insetBottom);
        updateFab();
        if (playerUi != null) playerUi.setInsets(insetTop, insetBottom);
    }

    /** Keep the last scroll row just clear of the floating player and navigation.
     * The old fixed 190dp left a large dead area even when the mini player was hidden. */
    private int contentBottomSpace() {
        boolean miniVisible = mini != null && mini.getVisibility() == View.VISIBLE;
        return dp(miniVisible ? 157 : 93) + insetBottom;
    }

    private void updateContentBottomPadding() {
        int bottom = contentBottomSpace();
        if (homeScroll != null) padBottom(homeScroll, bottom);
        if (libList != null) padBottom(libList, bottom);
        if (libHomeScroll != null) padBottom(libHomeScroll, bottom);
        if (libIndex != null) {
            FrameLayout.LayoutParams ip = (FrameLayout.LayoutParams) libIndex.getLayoutParams();
            ip.bottomMargin = bottom - dp(24);
            libIndex.setLayoutParams(ip);
        }
        if (podcastsScroll != null) padBottom(podcastsScroll, bottom);
        if (searchPage != null) searchPage.setBottomPadding(bottom);
        if (playlistsPage != null) playlistsPage.setBottomPadding(bottom);
        if (explore != null) explore.setInsets(insetTop, insetBottom);
        if (detail != null) detail.setInsets(insetTop, insetBottom);
        if (downloadsPage != null) downloadsPage.setInsets(insetTop, insetBottom);
        if (rssPage != null) rssPage.setInsets(insetTop, insetBottom, bottom);
        if (spotifyPage != null) spotifyPage.setInsets(insetTop, insetBottom);
        if (statsPage != null) statsPage.setInsets(insetTop, insetBottom);
        if (previewPage != null) previewPage.setInsets(insetTop, insetBottom);
        if (settingsPage != null) { settingsPage.setInsets(insetTop, insetBottom); settingsPage.setBottomSpace(bottom); }
        if (homeDial != null && root != null) {
            int rootH = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
            homeDial.layoutFor(rootH, dp(56) + insetTop, bottom);
        }
    }

    private void updateFab() {
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) fabShuffle.getLayoutParams();
        lp.bottomMargin = dp(mini.getVisibility() == View.VISIBLE ? 159 : 95) + insetBottom;
        fabShuffle.setLayoutParams(lp);
        View plFab = findViewById(R.id.pl_fab);
        if (plFab != null) {
            ViewGroup.MarginLayoutParams pp = (ViewGroup.MarginLayoutParams) plFab.getLayoutParams();
            pp.bottomMargin = lp.bottomMargin;
            plFab.setLayoutParams(pp);
        }
    }

    // ------------------------------------------------------------ nav & pages

    private void setupNav() {
        navBubble = findViewById(R.id.nav_bubble);
        navTabs = findViewById(R.id.nav_tabs);
        navTabs.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r - l != or - ol && !(navPill != null && navPill.isDragging())) moveBubble(false);
            }
        });
        findViewById(R.id.tab_home).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { expandBar(); closeOverlays(); if (tab != T_HOME) Haptics.play(v, Haptics.Haptic.SELECT); showTab(T_HOME); } });
        findViewById(R.id.tab_playlists).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { expandBar(); closeOverlays(); plFromLibrary = false; syncPlBack(); if (tab != T_PLAYLISTS) Haptics.play(v, Haptics.Haptic.SELECT); showTab(T_PLAYLISTS); } });
        findViewById(R.id.tab_podcasts).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { expandBar(); closeOverlays(); if (tab != T_PODCASTS) Haptics.play(v, Haptics.Haptic.SELECT); showTab(T_PODCASTS); } });
        findViewById(R.id.tab_library).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            expandBar();
            if (closeOverlays() && tab == T_LIB) { Haptics.play(v, Haptics.Haptic.TAP); return; }
            if (tab == T_LIB && drill != null) { Haptics.play(v, Haptics.Haptic.TAP); libSlide(false, new Runnable() { @Override public void run() { drill = null; showLibrary(); } }); }
            else if (tab == T_LIB && libSub) { Haptics.play(v, Haptics.Haptic.TAP); libSlide(false, new Runnable() { @Override public void run() { libSub = false; showLibrary(); } }); }
            else if (tab == T_LIB) { Haptics.play(v, Haptics.Haptic.TAP); libHome.refresh(true); libHomeScroll.scrollTo(0, 0); }
            else { if (tab != T_LIB) Haptics.play(v, Haptics.Haptic.SELECT); showTab(T_LIB); }
        }});
        findViewById(R.id.btn_search).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { expandBar(); closeOverlays(); if (tab != T_SEARCH) Haptics.play(v, Haptics.Haptic.SELECT); showTab(T_SEARCH); } });
    }

    /** A tab that is not chosen, as the original draws it on the glass: white at 65%. */
    private static final int NAV_IDLE = 0xA6FFFFFF;

    private boolean overlayOpen() {
        return (settingsPage != null && settingsPage.isOpen()) || (statsPage != null && statsPage.isOpen())
                || (downloadsPage != null && downloadsPage.isOpen()) || (spotifyPage != null && spotifyPage.isOpen())
                || (rssPage != null && rssPage.isOpen());
    }

    /** A tap on the bar leaves whatever page lies over the tabs, so the tab asked for is seen. */
    private boolean closeOverlays() {
        if (!overlayOpen()) return false;
        if (settingsPage != null && settingsPage.isOpen()) settingsPage.dismiss();
        if (statsPage != null && statsPage.isOpen()) statsPage.back();
        if (downloadsPage != null && downloadsPage.isOpen()) downloadsPage.back();
        if (spotifyPage != null && spotifyPage.isOpen()) spotifyPage.back();
        if (rssPage != null) rssPage.back();
        return true;
    }

    private void updateNav() {
        styleTab(R.id.tab_home, R.id.tab_home_icon, R.id.tab_home_label, tab == T_HOME || tab == T_EXPLORE);
        styleTab(R.id.tab_playlists, R.id.tab_playlists_icon, R.id.tab_playlists_label, tab == T_PLAYLISTS);
        styleTab(R.id.tab_podcasts, R.id.tab_podcasts_icon, R.id.tab_podcasts_label, tab == T_PODCASTS);
        styleTab(R.id.tab_library, R.id.tab_library_icon, R.id.tab_library_label, tab == T_LIB);
        moveBubble(true);
        tintNavIcon(R.id.btn_search_icon, tab == T_SEARCH ? markColor() : NAV_IDLE);
    }

    private void styleTab(int tabId, int iconId, int labelId, boolean selected) {
        int c = selected ? markColor() : NAV_IDLE;   // the song's colour, white while there is none
        tintNavIcon(iconId, c);
        ((TextView) findViewById(labelId)).setTextColor(c);
    }

    /** SRC_IN, so the idle colour stays see-through: the default filter would paint it over the white icon. */
    private void tintNavIcon(int id, int color) {
        ((ImageView) findViewById(id)).setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
    }

    /** The glass pill (see GlassPill) travels to the selected tab: lifted, on springs, refracting the icons. */
    private void moveBubble(boolean animate) {
        // Explore is a page of Home's: the pill stays on Home
        int idx = tab == T_HOME || tab == T_EXPLORE ? 0 : tab == T_PLAYLISTS ? 1 : tab == T_PODCASTS ? 2 : tab == T_LIB ? 3 : -1;
        if (navPill != null) navPill.select(idx, animate);
    }

    private void setupNavPill() {
        FrameLayout nav = (FrameLayout) findViewById(R.id.nav);
        LiquidGlassSurface navGlass = (LiquidGlassSurface) nav.getChildAt(0);
        navBubble.setVisibility(View.GONE);
        navPill = GlassPill.attach(nav, navGlass, (ViewGroup) navTabs,
                new View[]{findViewById(R.id.tab_home), findViewById(R.id.tab_playlists),
                        findViewById(R.id.tab_podcasts), findViewById(R.id.tab_library)},
                root, getColor(R.color.dial_glass_sel), new GlassPill.OnSelect() {
                    @Override public void onSelect(int index) {
                        closeOverlays();
                        if (index == 1) plFromLibrary = false;
                        showTab(index == 0 ? T_HOME : index == 1 ? T_PLAYLISTS : index == 2 ? T_PODCASTS : T_LIB);
                    }
                });
        moveBubble(false);
    }

    /** The large page titles follow the font setting: Metropolis, or the Pixel / Dial header face. */
    private void applyPageTitleFaces() {
        Fonts.apply(libTitle, Fonts.pageTitle(this));
        TextView pt = (TextView) findViewById(R.id.podcasts_title);
        if (pt != null) Fonts.apply(pt, Fonts.pageTitle(this));
    }

    private void syncPlBack() {
        if (plBack != null) plBack.setVisibility(tab == T_PLAYLISTS && plFromLibrary ? View.VISIBLE : View.GONE);
    }

    /** Set just before showTab by a move between Library's own pages: +1 pushes sideways, -1 pops. */
    private int tabSlide;
    /** Set while a back swipe's own move is being finished: the tabs change places with no animation. */
    private boolean tabInstant;

    /** The tab Settings says the app starts on, and Back returns to (the original's startTab). */
    private int startTabId() {
        int n = AppSettings.number(this, AppSettings.START, 0);
        return n == 1 ? T_PLAYLISTS : n == 2 ? T_PODCASTS : n == 3 ? T_LIB : T_HOME;
    }

    /**
     * Switches the Library to another of its own pages (its home, a list, a list's songs), sideways, as the
     * original's Library pages pan. The page it leaves is held as a picture while the new one is laid out.
     */
    private void libSlide(final boolean forward, Runnable change) {
        final View page = pages[T_LIB];
        if (BackMotion.reduced() || tab != T_LIB || page == null || page.getWidth() <= 0) { change.run(); return; }
        final android.widget.ImageView snap = BackMotion.snapshotOver(page);
        change.run();
        if (snap == null) return;
        final float w = page.getWidth();
        BackMotion.run(0f, 1f, BackMotion.SLIDE_MS, new BackMotion.Step() {
            @Override public void at(float f) { BackMotion.slide(snap, page, w, BackMotion.ease(f), forward); }
        }, new Runnable() {
            @Override public void run() {
                BackMotion.drop(snap);
                page.setTranslationX(0f);
            }
        });
    }

    /** Whether Back now leaves one of Library's own pages (or Playlists opened from it) rather than a tab. */
    private boolean libStepBack() {
        if (tab == T_PLAYLISTS && plFromLibrary) return true;
        if (tab != T_LIB) return false;
        if (drill != null) return drillOrigin == T_LIB && drill.type != Item.SPOTIFY;
        return libSub;
    }

    private void showTab(int t) {
        if (previewPage != null) previewPage.dismiss();
        if (detail != null) detail.closeAll();
        if (barCollapsed) setBarCollapsed(false);
        if (t == tab) {
            if (t == T_HOME && homeDial != null) {
                homeDial.toFirstPage();
                homeScroll.smoothScrollTo(0, 0);
            }
            return;
        }
        hideKeyboard();
        if (t == T_SEARCH) prevTab = tab;
        final int from = tab;
        tab = t;
        final View out = pages[from];
        View in = pages[t];
        final int slideDir = tabSlide;
        tabSlide = 0;
        // The page coming in must be on screen: the one leaving ends GONE, so a page that was left earlier is GONE
        // here, and without this every tab after the first change showed an empty (black) page.
        if (in.getVisibility() != View.VISIBLE) {
            in.setAlpha(0f);
            in.setVisibility(View.VISIBLE);
        }
        if (tabInstant) {
            // A back swipe already drew the move: the tabs only change places.
            BackMotion.reset(in);
            out.setVisibility(View.GONE);
            BackMotion.reset(out);
        } else if (slideDir != 0 && !BackMotion.reduced() && pages[0] != null && ((View) in.getParent()).getWidth() > 0) {
            // Library's own pages pan: the page it came from goes off to the left as the next comes in from the
            // right, side by side, 340 ms on FastOutSlowIn (and back the other way).
            in.setAlpha(1f);
            in.setScaleX(1f);
            in.setScaleY(1f);
            in.setTranslationY(0f);
            out.setAlpha(1f);
            final float w = ((View) in.getParent()).getWidth();
            final boolean fwd = slideDir > 0;
            final View vin = in;
            BackMotion.run(0f, 1f, BackMotion.SLIDE_MS, new BackMotion.Step() {
                @Override public void at(float f) { BackMotion.slide(out, vin, w, BackMotion.ease(f), fwd); }
            }, new Runnable() {
                @Override public void run() {
                    BackMotion.reset(vin);
                    if (tab != from) out.setVisibility(View.GONE);
                    BackMotion.reset(out);
                    if (tab == from) out.setVisibility(View.VISIBLE);
                }
            });
        } else {
            // The original's tab swap, for every tab: the old page fades out in 90 ms, then the new one fades in
            // over 220 ms while growing from 0.96 (TAB_FADE_OUT_MS, TAB_FADE_IN_MS, TAB_FADE_IN_SCALE).
            in.setTranslationY(0f);
            in.setScaleX(0.96f);
            in.setScaleY(0.96f);
            in.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(90).setDuration(220)
                    .setInterpolator(new android.view.animation.PathInterpolator(0f, 0f, 0.2f, 1f)).start();
            out.animate().alpha(0f).setStartDelay(0).setDuration(90)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.4f, 0f, 1f, 1f))
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            if (tab != from) out.setVisibility(View.GONE);
                        }
                    }).start();
        }
        if (t == T_EXPLORE) explore.onShown();
        if (t == T_HOME || t == T_PLAYLISTS) rebuildHomeIfChanged();
        if (t == T_HOME && evamuCard != null) evamuCard.refresh();
        if (t == T_PLAYLISTS) refreshPlaylists();
        if (t != T_PLAYLISTS) plFromLibrary = false;
        syncPlBack();
        if (t == T_HOME && !feedLoaded) loadHomeFeed();
        if (t == T_PODCASTS && !podcastsLoaded) loadPodcasts();
        if (t == T_SEARCH && searchPage != null) searchPage.onShown();
        updateNav();
    }

    // ------------------------------------------------------------ predictive back

    /** Set when the player opens a page (an artist, an album): Back from that page brings the player up again. */
    private boolean playerReturn;
    private int playerReturnDepth;

    private Object backCallback;
    private boolean backRegistered;
    /** What the swipe in progress moves: 0 nothing, 1 the player, 2 the top page, 3 the top page (a swipe that raises the player). */
    private int swipe;

    private final Runnable backSync = new Runnable() {
        @Override public void run() {
            syncBack();
            try { guardBar(); } catch (Throwable ignored) { }
            if (root != null) root.postDelayed(this, 250);
        }
    };

    private void rememberPlayerReturn() {
        if (playerUi != null && playerUi.isOpen() && detail != null) {
            playerReturn = true;
            playerReturnDepth = detail.depth();
        }
    }

    private boolean cameFromPlayer() {
        return playerReturn && playerUi != null && !playerUi.isOpen() && detail != null
                && detail.depth() == playerReturnDepth + 1;
    }

    /** Whether Back now closes the player or a page, the two the swipe is drawn on (anything above them just goes). */
    private boolean animatedBackNow() {
        if (playerUi == null || detail == null) return false;
        if (BackMotion.reduced()) return false;     // "Reduce animation": no swipe is drawn, Back just goes
        if (videoLayer != null && videoLayer.isOpen()) return false;
        if (login != null && login.isOpen()) return false;
        if (spLogin != null && spLogin.isOpen()) return false;
        if (keyboardVisible()) return false;
        if (playerUi.isOpen()) return !playerUi.subOpen();
        if (previewPage != null && previewPage.isShowing()) return false;
        if (overlayBackLayer() != null) return true;
        if (settingsPage != null && settingsPage.isOpen()) return false;
        if (statsPage != null && statsPage.isOpen()) return false;
        if (downloadsPage != null && downloadsPage.isOpen()) return false;
        if (spotifyPage != null && spotifyPage.isOpen()) return false;
        if (rssPage != null && rssPage.isOpen()) return false;
        return detail.isOpen() || libSwipeable();
    }

    /** The page Settings / Stats / Downloads / Spotify draws its back swipe on, while Back is what closes that page. */
    private OverlayMotion.BackSwipe overlayBackLayer() {
        if (settingsPage != null && settingsPage.isOpen()) return settingsPage.backSwipe();
        if (statsPage != null && statsPage.isOpen()) return statsPage.backSwipe();
        if (downloadsPage != null && downloadsPage.isOpen()) return downloadsPage.backSwipe();
        if (spotifyPage != null && spotifyPage.isOpen()) return spotifyPage.backSwipe();
        return null;
    }

    /** The overlay page a swipe of kind 4 is moving (Settings, Stats, Downloads, Spotify): each draws its own motion. */
    private OverlayMotion.BackSwipe swipeView;

    /**
     * Takes the back swipe over (API 33+, and its progress from 34) only while the player or a page is what Back
     * closes; otherwise the system's own back animation is left alone. Reflection, so it builds on any android.jar.
     */
    private void syncBack() {
        if (playerUi != null && playerUi.isOpen()) playerReturn = false;
        // Always taken over on 33+: the manifest opts in to the back callback, and then the system no longer calls
        // onBackPressed itself, so with no callback registered (a tab, a library list, the dial's edit mode) Back left
        // the app. Every Back now arrives here and goes through onBackPressed; the swipe is only drawn where animatedBackNow says.
        boolean want = Build.VERSION.SDK_INT >= 33;
        if (want == backRegistered) return;
        try {
            Class<?> dispatcherType = Class.forName("android.window.OnBackInvokedDispatcher");
            Class<?> callbackType = Class.forName("android.window.OnBackInvokedCallback");
            Object dispatcher = Activity.class.getMethod("getOnBackInvokedDispatcher").invoke(this);
            if (want) {
                if (backCallback == null) {
                    Class<?> type = Build.VERSION.SDK_INT >= 34
                            ? Class.forName("android.window.OnBackAnimationCallback") : callbackType;
                    backCallback = java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                            new java.lang.reflect.InvocationHandler() {
                                @Override public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] args) {
                                    String n = m.getName();
                                    if (n.equals("onBackStarted")) swipeStart();
                                    else if (n.equals("onBackProgressed")) swipeMove(progressOf(args[0]));
                                    else if (n.equals("onBackInvoked")) swipeCommit();
                                    else if (n.equals("onBackCancelled")) swipeCancel();
                                    else if (n.equals("hashCode")) return System.identityHashCode(proxy);
                                    else if (n.equals("equals")) return proxy == args[0];
                                    else if (n.equals("toString")) return "DialBackCallback";
                                    return null;
                                }
                            });
                }
                dispatcherType.getMethod("registerOnBackInvokedCallback", int.class, callbackType)
                        .invoke(dispatcher, 0, backCallback);
            } else if (backCallback != null) {
                dispatcherType.getMethod("unregisterOnBackInvokedCallback", callbackType).invoke(dispatcher, backCallback);
            }
            backRegistered = want;
        } catch (Throwable t) {
            backRegistered = want;      // no swipe progress here: Back still works through onBackPressed
        }
    }

    private static float progressOf(Object event) {
        try {
            return (Float) event.getClass().getMethod("getProgress").invoke(event);
        } catch (Throwable t) {
            return 0f;
        }
    }

    private void swipeStart() {
        if (!animatedBackNow()) { swipe = 0; return; }
        if (playerUi.isOpen()) swipe = 1;
        else if ((swipeView = overlayBackLayer()) != null) swipe = 4;
        else if (!detail.isOpen()) swipe = libSwipeBegin() ? 5 : 0;
        else if (cameFromPlayer()) swipe = playerUi.revealStart() ? 3 : 2;
        else swipe = 2;
    }

    private void swipeMove(float p) {
        if (swipe == 1) playerUi.backProgress(p);
        else if (swipe == 2) detail.backProgress(p);
        else if (swipe == 3) playerUi.revealProgress(p);
        else if (swipe == 4) { if (swipeView != null) swipeView.swipeMove(p); }
        else if (swipe == 5) libSwipeMove(p);
    }

    private void swipeCommit() {
        int s = swipe;
        swipe = 0;
        if (s == 1) playerUi.onBack();          // the player carries on down from where the finger left it
        else if (s == 4) {                      // Settings and the other pages: carry on from where the finger left them
            OverlayMotion.BackSwipe t = swipeView;
            swipeView = null;
            if (t != null) t.swipeCommit(); else onBackPressed();
        }
        else if (s == 2) detail.backCommit();
        else if (s == 5) libSwipeCommit();
        else if (s == 3) {
            playerReturn = false;
            detail.backCommit();
            playerUi.revealCommit();
        } else onBackPressed();
    }

    private void swipeCancel() {
        int s = swipe;
        swipe = 0;
        if (s == 1) playerUi.backCancel();
        else if (s == 4) { if (swipeView != null) swipeView.swipeCancel(); swipeView = null; }
        else if (s == 2) detail.backCancel();
        else if (s == 5) libSwipeCancel();
        else if (s == 3) playerUi.revealCancel();
    }

    // ------------------------------------------------------------ a back swipe out of one of Library's own pages

    private android.widget.ImageView libSnap;
    private boolean libSwipePl;
    private Item libSwipeDrill;
    private boolean libSwipeSub;
    private int libSwipePos, libSwipeOff;
    private float libSwipeP;

    private boolean libSwipeable() {
        return !BackMotion.reduced() && libStepBack() && !homeAdapter.isEditing();
    }

    private float pagesWidth() {
        View p = (View) pages[T_LIB].getParent();
        return p == null ? getResources().getDisplayMetrics().widthPixels : p.getWidth();
    }

    /**
     * The swipe slides the page off to the right with the page under it coming in from the left, following the
     * finger (the original's seekable page transition). The page under is laid out at once and the page leaving is
     * held as a picture; giving the swipe up puts everything back as it was.
     */
    private boolean libSwipeBegin() {
        if (!libStepBack()) return false;
        libSwipeP = 0f;
        if (tab == T_PLAYLISTS) {
            libSwipePl = true;
            View arriving = pages[T_LIB];
            arriving.animate().cancel();
            pages[T_PLAYLISTS].animate().cancel();
            arriving.setVisibility(View.VISIBLE);
            arriving.setAlpha(1f);
            arriving.setScaleX(1f);
            arriving.setScaleY(1f);
            arriving.setTranslationX(-pagesWidth());
            return true;
        }
        libSwipePl = false;
        libSwipeDrill = drill;
        libSwipeSub = libSub;
        libSwipePos = 0;
        libSwipeOff = 0;
        if (libList != null && libList.getLayoutManager() instanceof LinearLayoutManager) {
            LinearLayoutManager llm = (LinearLayoutManager) libList.getLayoutManager();
            libSwipePos = Math.max(0, llm.findFirstVisibleItemPosition());
            View first = llm.findViewByPosition(libSwipePos);
            libSwipeOff = first == null ? 0 : first.getTop() - libList.getPaddingTop();
        }
        libSnap = BackMotion.snapshotOver(pages[T_LIB]);
        if (drill != null) drill = null; else libSub = false;
        showLibrary();
        return true;
    }

    private void libSwipePlace(float f) {
        float w = pagesWidth();
        float e = BackMotion.ease(f);
        if (libSwipePl) BackMotion.slide(pages[T_PLAYLISTS], pages[T_LIB], w, e, false);
        else if (libSnap != null) BackMotion.slide(libSnap, pages[T_LIB], w, e, false);
    }

    private void libSwipeMove(float p) {
        libSwipeP = Math.max(0f, Math.min(1f, p));
        libSwipePlace(libSwipeP);
    }

    private void libSwipeCommit() {
        final float f0 = libSwipeP;
        BackMotion.run(f0, 1f, Math.round((1f - f0) * BackMotion.SLIDE_MS), new BackMotion.Step() {
            @Override public void at(float f) { libSwipePlace(f); }
        }, new Runnable() {
            @Override public void run() { libSwipeEnd(true); }
        });
    }

    private void libSwipeCancel() {
        BackMotion.back(libSwipeP, new BackMotion.Step() {
            @Override public void at(float f) { libSwipePlace(f); }
        }, new Runnable() {
            @Override public void run() { libSwipeEnd(false); }
        });
    }

    private void libSwipeEnd(boolean committed) {
        if (libSwipePl) {
            BackMotion.reset(pages[T_PLAYLISTS]);
            BackMotion.reset(pages[T_LIB]);
            if (committed) {
                plFromLibrary = false;
                tabInstant = true;
                try { showTab(T_LIB); } finally { tabInstant = false; }
            } else {
                pages[T_LIB].setVisibility(View.GONE);
            }
            return;
        }
        BackMotion.drop(libSnap);
        libSnap = null;
        BackMotion.reset(pages[T_LIB]);
        if (!committed) {
            drill = libSwipeDrill;
            libSub = libSwipeSub;
            showLibrary();
            if (libList != null && libList.getLayoutManager() instanceof LinearLayoutManager) {
                ((LinearLayoutManager) libList.getLayoutManager()).scrollToPositionWithOffset(libSwipePos, libSwipeOff);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (videoLayer != null && videoLayer.isOpen()) {
            videoLayer.close();
            return;
        }
        if (login != null && login.isOpen()) {
            login.close();
            return;
        }
        if (spLogin != null && spLogin.isOpen()) {
            spLogin.close();
            return;
        }
        if (playerUi.onBack()) return;       // the open player goes first: Back must never stop at a keyboard check
        if (previewPage != null && previewPage.back()) return;
        if (keyboardVisible()) {
            hideKeyboard();
            return;
        }
        if (settingsPage != null && settingsPage.back()) return;
        if (statsPage != null && statsPage.back()) return;
        if (downloadsPage != null && downloadsPage.back()) return;
        if (spotifyPage != null && spotifyPage.back()) return;
        if (rssPage != null && rssPage.back()) return;
        if (detail != null && detail.isOpen()) {
            // A page the player opened: closing it brings the player back up from the mini player.
            boolean toPlayer = cameFromPlayer();
            if (detail.back()) {
                if (toPlayer) {
                    playerReturn = false;
                    playerUi.reopen();
                }
                return;
            }
        }
        if (homeAdapter.isEditing()) {
            setEditing(false);
            return;
        }
        if (tab == T_PLAYLISTS && plFromLibrary) {
            plFromLibrary = false;
            tabSlide = -1;
            showTab(T_LIB);
            return;
        }
        if (tab == T_LIB && (drill != null || libSub)) {
            libSlide(false, new Runnable() {
                @Override public void run() {
                    if (drill != null) leaveDrill();
                    else { libSub = false; showLibrary(); }
                }
            });
            return;
        }
        if (tab == T_EXPLORE) {
            tabSlide = -1;
            showTab(T_HOME);
            return;
        }
        // One back step out of any tab but the one the app starts on lands on that one; only it hands Back to the system.
        int start = startTabId();
        if (tab != start) {
            showTab(start);
            return;
        }
        super.onBackPressed();
    }

    // ------------------------------------------------------------ home

    private void setupHome() {
        homeHeader = findViewById(R.id.home_header);
        logoHome = (ImageView) findViewById(R.id.logo_home);
        wordmark = (TextView) findViewById(R.id.wordmark);
        btnDone = (TextView) findViewById(R.id.btn_done);
        homeHint = (TextView) findViewById(R.id.home_hint);
        homeChips = (LinearLayout) findViewById(R.id.home_chips);
        homeScroll = (ScrollView) findViewById(R.id.home_scroll);
        podcastsFeed = (LinearLayout) findViewById(R.id.podcasts_feed);
        podcastsScroll = (ScrollView) findViewById(R.id.podcasts_scroll);
        TextView podcastsTitle = (TextView) findViewById(R.id.podcasts_title);
        if (podcastsTitle != null) { Fonts.apply(podcastsTitle, Fonts.pageTitle(this)); }
        homeScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        {   // chipRowEdgeFade: each end feathers only where there are chips past it, over 28dp
            View cs = findViewById(R.id.home_chips_scroll);
            // no feathered ends: the fade was drawn through an offscreen layer that darkened the glass chips at the
            // screen edges and doubled their rims; the row now simply scrolls off the edge of the screen
            if (cs != null) { cs.setHorizontalFadingEdgeEnabled(false); cs.setFadingEdgeLength(0); }
        }
        if (homeScroll instanceof IosScrollView) {
            IosScrollView ios = (IosScrollView) homeScroll;
            // The top belongs to the pull to refresh; the bottom bounces and the dial page turns like the original's.
            ios.setBlockTopBounce(true);
            ios.setPageSnap(new IosScrollView.PageSnap() {
                @Override public int nextScroll() {
                    View host = findViewById(R.id.dial_host);
                    if (host == null || host.getVisibility() != View.VISIBLE || host.getHeight() <= 0) return 0;
                    if (homeAdapter != null && homeAdapter.isEditing()) return 0;
                    return Math.max(0, host.getBottom() - dp(4));
                }
            });
        }
        {
            // The mark as squares that light as the page is pulled and spin while it refreshes.
            ViewGroup lp = (ViewGroup) logoHome.getParent();
            int at = lp.indexOfChild(logoHome);
            ViewGroup.LayoutParams old = logoHome.getLayoutParams();
            squareLogo = new HomeDial.SquareLogo(this);
            squareLogo.setPadding(0, dp(8), 0, dp(8));
            lp.removeView(logoHome);
            lp.addView(squareLogo, at, new LinearLayout.LayoutParams(old.width, old.height));
            // the season's hat and snow reach past the logo's own box
            lp.setClipChildren(false);
            lp.setClipToPadding(false);
            Season.watch(squareLogo);
        }
        homeFeed = (LinearLayout) findViewById(R.id.home_feed);
        {
            ViewGroup host = (ViewGroup) homeFeed.getParent();
            evamuCard = new EvamuHomeCard(this);
            host.addView(evamuCard.view(), host.indexOfChild(homeFeed),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            evamuCard.refresh();
        }
        {
            ViewGroup column = (ViewGroup) homeFeed.getParent();
            View dials = findViewById(R.id.dial_host);
            column.addView(AppleNew.entry(this, new Runnable() {
                @Override public void run() { openExplore(); }
            }), column.indexOfChild(dials) + 1, new LinearLayout.LayoutParams(-1, -2));
        }
        View signIn = findViewById(R.id.home_signin);
        signIn.setBackground(new ChipGlassDrawable(this, 20));
        android.graphics.drawable.GradientDrawable pbg = new android.graphics.drawable.GradientDrawable();
        pbg.setColor(0xFFFFFFFF);
        pbg.setCornerRadius(dp(20));
        findViewById(R.id.home_signin_btn).setBackground(pbg);
        View.OnClickListener signInClick = new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); openLogin(); }
        };
        signIn.setOnClickListener(signInClick);
        findViewById(R.id.home_signin_btn).setOnClickListener(signInClick);
        homeRecentSection = new LinearLayout(this);
        homeRecentSection.setOrientation(LinearLayout.VERTICAL);
        homeRecentSection.setVisibility(View.GONE);
        rebuildHomeRecent();
        homeAdapter = new SpeedDialAdapter(this, new SpeedDialAdapter.Host() {
            @Override
            public void onTile(SpeedDialAdapter.Cell cell, View tile) {
                tileClicked(cell, tile);
            }

            @Override
            public void onTileMenu(SpeedDialAdapter.Cell cell, View tile) {
                tileMenu(cell, tile);
            }

            @Override
            public void onRemove(SpeedDialAdapter.Cell cell) {
                Prefs.unpin(DialActivity.this, Item.typeName(cell.item.type), cell.item.key);
                rebuildHome();
            }

            @Override
            public void onStartDrag(RecyclerView.ViewHolder vh) {
                touch.startDrag(vh);
            }
        });
        homeAdapter.enableIntro();
        LuckyDiceView.accentStyle = "1".equals(Prefs.getRaw(this, HomeDialPanel.K_DIE, "0"));
        homeAdapter.setOptions(dialFlag(HomeDialPanel.K_LABELS), dialFlag(HomeDialPanel.K_PIN));
        DialTileEdgeView.style = dialStyle();
        SpeedDialAdapter.Host pageHost = new SpeedDialAdapter.Host() {
            @Override public void onTile(SpeedDialAdapter.Cell cell, View tile) { tileClicked(cell, tile); }
            @Override public void onTileMenu(SpeedDialAdapter.Cell cell, View tile) { tileMenu(cell, tile); }
            @Override public void onRemove(SpeedDialAdapter.Cell cell) { }
            @Override public void onStartDrag(RecyclerView.ViewHolder vh) { }
        };
        albumAdapter = new SpeedDialAdapter(this, pageHost);
        artistAdapter = new SpeedDialAdapter(this, pageHost);
        mixAdapter = new SpeedDialAdapter(this, pageHost);
        mixAdapter.setOptions(true, false);
        mixAdapter.setMixTags(true);
        homeDial = new HomeDial(this, new SpeedDialAdapter[]{homeAdapter, albumAdapter, artistAdapter, mixAdapter}, new HomeDial.Listener() {
            @Override public void onPage(int pageId, String title) {
                dialPageTitle = title == null ? "" : title;
                setHomeTitle(homeScrolledDown ? "For You" : dialPageTitle);
            }
        });
        ((ViewGroup) findViewById(R.id.dial_host)).addView(homeDial.view(),
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        homeDial.setRows(dialRows());
        if (!dialFlag(HomeDialPanel.K_DIALS)) { View dh = findViewById(R.id.dial_host); if (dh != null) dh.setVisibility(View.GONE); }
        albumAdapter.setOptions(dialFlag(HomeDialPanel.K_LABELS), false);
        artistAdapter.setOptions(dialFlag(HomeDialPanel.K_LABELS), false);
        grid = homeDial.grid(HomeDial.PAGE_DIAL);

        touch = new ItemTouchHelper(new ItemTouchHelper.Callback() {
            @Override
            public int getMovementFlags(RecyclerView rv, RecyclerView.ViewHolder vh) {
                SpeedDialAdapter.Cell c = homeAdapter.cellAt(vh.getAdapterPosition());
                boolean can = homeAdapter.isEditing() && c != null && c.kind == SpeedDialAdapter.PIN;
                if (!can) return 0;
                return makeMovementFlags(ItemTouchHelper.UP | ItemTouchHelper.DOWN
                        | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0);
            }

            @Override
            public boolean onMove(RecyclerView rv, RecyclerView.ViewHolder vh, RecyclerView.ViewHolder target) {
                int from = vh.getAdapterPosition();
                int to = target.getAdapterPosition();
                SpeedDialAdapter.Cell t = homeAdapter.cellAt(to);
                if (from < 0 || t == null || t.kind != SpeedDialAdapter.PIN) return false;
                homeAdapter.move(from, to);
                return true;
            }

            @Override
            public void onSwiped(RecyclerView.ViewHolder vh, int direction) {
            }

            @Override
            public boolean isLongPressDragEnabled() {
                return false;
            }

            @Override
            public boolean isItemViewSwipeEnabled() {
                return false;
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder vh, int actionState) {
                super.onSelectedChanged(vh, actionState);
                if (vh != null && actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    homeAdapter.lift(vh);
                    vh.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
            }

            @Override
            public void clearView(RecyclerView rv, RecyclerView.ViewHolder vh) {
                super.clearView(rv, vh);
                homeAdapter.drop(vh);
                savePinOrder();
            }
        });
        touch.attachToRecyclerView(grid);

        btnDone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                setEditing(false);
            }
        });
        homeHint.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshHome();
            }
        });
    }

    private int dialRows() {
        return "3".equals(Prefs.getRaw(this, "dial_rows", "4")) ? 3 : 4;
    }

    private int dialSize() {
        return dialRows() * 3;
    }

    private boolean dialFlag(String key) {
        return !"0".equals(Prefs.getRaw(this, key, "1"));
    }

    private int dialStyle() {
        String v = Prefs.getRaw(this, "dial_style", "2");
        return "0".equals(v) ? DialTileEdgeView.STYLE_NONE : "1".equals(v) ? DialTileEdgeView.STYLE_EDGE : DialTileEdgeView.STYLE_GLASS;
    }

    /**
     * With Spotify connected: reads the library's taste when it is new or old, then the picks made from it. Home's
     * shelves and Top Picks follow that taste, so the feed is loaded again when it (or the first picks) arrive.
     */
    private void spotifySync() {
        if (!SpotifyRecs.on(this)) return;
        SpotifyTaste.refresh(this, false, new Runnable() {
            @Override public void run() {
                SpotifyRecs.invalidate();
                if (!dialSettled) rebuildHome();
            }
        });
        SpotifyRecs.ensureDial(this, new Runnable() {
            @Override public void run() {
                boolean asked = awaitPicks;
                awaitPicks = false;
                if (asked || !dialSettled) rebuildHome();
            }
        });
    }

    private void rebuildHome() {
        if (chipSel != null) { rebuildChipDial(); return; }
        List<SpeedDialAdapter.Cell> cells = new ArrayList<SpeedDialAdapter.Cell>();
        List<String[]> pins = Prefs.pins(this);
        int shown = 0;
        java.util.HashSet<Long> used = new java.util.HashSet<Long>();
        for (int i = 0; i < pins.size() && shown < dialSize() - 2; i++) {
            Item it = repo.find(Item.typeOf(pins.get(i)[0]), pins.get(i)[1]);
            if (it != null) {
                cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.PIN, it));
                if (it.type == Item.SONG && it.art != null) used.add(Long.valueOf(it.art.id));
                shown++;
            }
        }
        // Fill the rest of the dial from YouTube Music, not from the device: what you played lately,
        // what you searched for and opened, and the Home feed. Songs, artists and albums take turns.
        {
            java.util.HashSet<String> skip = new java.util.HashSet<String>();
            for (int i = 0; i < cells.size(); i++) {
                Item p = cells.get(i).item;
                if (p != null) skip.add(p.type + ":" + p.key);
            }
            spotifySync();
            List<Item> pool = YtStore.dialPool(this, dialSize() - 2 - cells.size(), skip, HomeDialPanel.source(this));
            for (int i = 0; i < pool.size() && cells.size() < dialSize() - 2; i++) {
                cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.AUTO, pool.get(i)));
            }
        }
        boolean loadingNow = dialLoading && shown == 0 && cells.isEmpty();
        if (loadingNow) {
            // Nothing known yet: grey shimmering tiles hold the grid until the feed lands.
            for (int i = 0; i < dialSize(); i++) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.LOADING, null));
        } else {
            while (cells.size() < dialSize() - 2) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.EMPTY, null));
            if (dialFlag(HomeDialPanel.K_LUCKY)) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.DICE, null));
            else cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.EMPTY, null));
            cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.HISTORY, null));
        }
        int filled = 0;
        for (int i = 0; i < cells.size(); i++) {
            if (cells.get(i).kind == SpeedDialAdapter.PIN || cells.get(i).kind == SpeedDialAdapter.AUTO) filled++;
        }
        dialSettled = filled >= dialSize() - 2;
        homeAdapter.setCells(cells);
        rebuildExtraDials();
        boolean anyAuto = false;
        for (int i = 0; i < cells.size(); i++) if (cells.get(i).kind == SpeedDialAdapter.AUTO) anyAuto = true;
        if (!anyAuto && shown == 0 && !loadingNow) {
            homeHint.setText("Play or search something on YouTube Music and your dial fills itself. Tap to refresh.");
            homeHint.setVisibility(View.VISIBLE);
        } else {
            homeHint.setVisibility(View.GONE);
        }
        YtStore.flush(this);
        if (shown == 0 && homeAdapter.isEditing()) setEditing(false);
        updateLibraryRows();
        rebuildHomeRecent();
    }

    /** The Albums and Artists pages of the dial: the 12 with the most songs. */
    private void rebuildExtraDials() {
        List<Item> albums = YtStore.albumItems(this, dialSize());
        List<Item> artists = YtStore.artistItems(this, dialSize());
        List<Item> mixes = MixesDeal.deal(this, dialSize());
        // Both accounts' mixes are read in the background; the page is dealt again when something new came.
        MixesDeal.refresh(this, new Runnable() {
            @Override public void run() { rebuildExtraDials(); }
        });
        albumAdapter.setCells(cellsOf(albums));
        artistAdapter.setCells(cellsOf(artists));
        mixAdapter.setCells(cellsOf(mixes));
        homeDial.setPages(dialFlag(HomeDialPanel.K_MIXES) && !mixes.isEmpty(), !albums.isEmpty(),
                dialFlag(HomeDialPanel.K_ARTISTS) && !artists.isEmpty());
    }

    private List<SpeedDialAdapter.Cell> cellsOf(List<Item> sorted) {
        List<SpeedDialAdapter.Cell> out = new ArrayList<SpeedDialAdapter.Cell>();
        for (int i = 0; i < sorted.size() && out.size() < dialSize(); i++) {
            out.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.AUTO, sorted.get(i)));
        }
        while (out.size() < dialSize()) out.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.EMPTY, null));
        return out;
    }

    /** The page's heading beside the mark fades out and settles back in with the new words. */
    private void setHomeTitle(String title) {
        if (title == null) title = "";
        if (title.equals(homeTitleText)) return;
        homeTitleText = title;
        wordmark.animate().cancel();
        wordmark.animate().alpha(0f).setDuration(110).withEndAction(new Runnable() {
            @Override public void run() {
                wordmark.setText(HomeTitle.format(DialActivity.this, homeTitleText, accent));
                wordmark.setScaleX(0.96f);
                wordmark.setScaleY(0.96f);
                wordmark.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
        }).start();
    }

    /** Deals the dial again: the tiles sweep in on the diagonals, and the feed reloads. */
    private void refreshHome() {
        startLogoSpin();
        homeAdapter.requestSweep();
        dialSettled = false;   // asked for by the person: the new feed may deal the dial again
        if (chipSel != null) { loadChip(chipSel); return; }   // HomeCategory.reload
        rebuildHome();
        loadHomeFeed();
    }

    private String dialSig = "";
    private boolean awaitPicks;    // a choice in the menu: the Spotify picks it asks for go in when they land
    private boolean dialSettled;   // every tile is filled: data arriving late does not reshuffle them

    private String homeSig() {
        return Prefs.recents(this).toString() + "|" + Prefs.favs(this).size() + "|" + YtStore.feedVersion
                + "|" + Prefs.getRaw(this, "recent_items", "").hashCode() + "|" + Prefs.getRaw(this, "yt_opened", "").hashCode();
    }

    private void rebuildHomeIfChanged() {
        if (homeAdapter == null || homeAdapter.isEditing()) return;
        String sig = homeSig();
        if (sig.equals(dialSig)) return;
        dialSig = sig;
        rebuildHome();
    }

    private void updateLibraryRows() {
        refreshPlaylists();
    }

    /** Podcasts is asked for when the tab is first opened, not at launch. */
    private void loadPodcasts() {
        podcastsLoaded = true;
        detail.podcastsTop = new Runnable() {
            @Override public void run() { if (rssPage != null) rssPage.attach(podcastsFeed); }
        };
        detail.loadPodcastsInto(podcastsFeed, new Runnable() {
            @Override public void run() { podcastsLoaded = false; }
        });
    }

    /** New data came in from sync: the screen follows it. */
    private void syncApplied(boolean autoplay) {
        if (isFinishing() || isDestroyed()) return;
        if (playerUi != null) playerUi.setAutoplay(autoplay);
        AppSettings.load(this);
        applyDialOptions();
        applyAppearance();
        if (rssPage != null) rssPage.refresh();
        refreshPlaylists();
    }

    private void loadHomeFeed() {
        feedLoaded = true;
        detail.loadFeedInto(homeFeed, new DetailPage.FeedCb() {
            @Override public void onChips(List<InnerTube.Card> chips) {
                if (dialLoading) { dialLoading = false; dialSig = ""; }
                if (dialSettled) dialSig = homeSig(); else rebuildHomeIfChanged();
                // A chip is only rebuilt for the whole of Home; a chosen category keeps its row.
                if (chipSel != null) return;
                homeChips.removeAllViews();
                chipViews.clear();
                chipCards.clear();
                for (int i = 0; i < chips.size(); i++) {
                    final InnerTube.Card c = chips.get(i);
                    TextView chip = homeCategoryChip(c.title);
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            Haptics.play(v, Haptics.Haptic.TAP);
                            if (c.params == null || c.params.length() == 0) detail.openFeed(c.title, c.browseId, c.params, false);
                            else toggleChip(c);
                        }
                    });
                    homeChips.addView(chip);
                    chipViews.add(chip);
                    chipCards.add(c);
                }
            }
            @Override public void onFailed() {
                feedLoaded = false;
                if (dialLoading) { dialLoading = false; rebuildHome(); }
                if (homeChips.getChildCount() > 0) return;
                for (int i = 0; i < ExplorePage.MOODS.length; i++) {
                    final String[] mood = ExplorePage.MOODS[i];
                    TextView chip = homeCategoryChip(mood[0]);
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showTab(T_EXPLORE);
                            explore.openMood(mood[0], mood[1]);
                        }
                    });
                    homeChips.addView(chip);
                }
            }
            @Override public View recentSection() {
                rebuildHomeRecent();
                return homeRecentSection;
            }
        });
    }

    /** HomeCategory.toggle: the chip chosen, or, when it is the one chosen, back to the whole of Home. */
    private void toggleChip(InnerTube.Card c) {
        if (chipSel != null && c.params.equals(chipSel.params)) clearChip();
        else selectChip(c);
    }

    private void selectChip(InnerTube.Card c) {
        chipSel = c;
        chipPicks = null;
        chipLoading = true;
        applyChipSelection(true);
        loadChip(c);
    }

    /** HomeCategory.clear: the whole of Home's dial comes back in the same sweep. */
    private void clearChip() {
        if (chipSel == null) return;
        chipSel = null;
        chipPicks = null;
        chipLoading = false;
        chipGen[0]++;
        applyChipSelection(true);
        homeAdapter.requestSweep();
        rebuildHome();
        loadHomeFeed();
    }

    /** HomeCategory.load: the chip's feed; its dial is one pick from each shelf in turn, the shelves go under it. */
    private void loadChip(final InnerTube.Card c) {
        final int my = ++chipGen[0];
        chipLoading = true;
        detail.endReveal(homeFeed);
        homeFeed.removeAllViews();
        final View skeleton = Skeletons.show(homeFeed, Skeletons.feed(this));
        rebuildHome();
        InnerTube.browseAsync(c.browseId != null && c.browseId.length() > 0 ? c.browseId : "FEmusic_home", c.params, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                if (chipGen[0] != my || chipSel == null) return;
                homeFeed.removeView(skeleton);
                java.util.HashSet<String> seen = new java.util.HashSet<String>();
                List<InnerTube.Shelf> shelves = new ArrayList<InnerTube.Shelf>();
                for (int i = 0; i < page.shelves.size(); i++) {
                    InnerTube.Shelf sh = page.shelves.get(i);
                    if (sh.title == null || seen.add(sh.title.toLowerCase(java.util.Locale.ROOT))) shelves.add(sh);
                }
                // HomeCategory.dialPicks: one from each shelf in turn, in the feed's order.
                int longest = 0;
                for (int i = 0; i < shelves.size(); i++) longest = Math.max(longest, shelves.get(i).cards.size());
                List<Item> picks = new ArrayList<Item>();
                for (int round = 0; round < longest && picks.size() < dialSize(); round++) {
                    for (int i = 0; i < shelves.size() && picks.size() < dialSize(); i++) {
                        InnerTube.Shelf sh = shelves.get(i);
                        if (sh.style == InnerTube.STYLE_ABOUT || round >= sh.cards.size()) continue;
                        Item it = YtStore.cardItem(sh.cards.get(round));
                        if (it != null) picks.add(it);
                    }
                }
                chipPicks = picks;
                chipLoading = false;
                homeAdapter.requestSweep();
                rebuildHome();
                if (shelves.isEmpty()) {
                    TextView t = new TextView(DialActivity.this);
                    t.setText("Nothing to show here right now.");
                    t.setTextColor(0x99FFFFFF);
                    t.setTextSize(15);
                    t.setGravity(android.view.Gravity.CENTER);
                    t.setPadding(dp(32), dp(40), dp(32), 0);
                    homeFeed.addView(t, new LinearLayout.LayoutParams(-1, -2));
                } else {
                    detail.renderShelvesInto(homeFeed, shelves, chipGen, my);
                }
            }
            @Override public void onError(Exception ex) {
                if (chipGen[0] != my || chipSel == null) return;
                homeFeed.removeView(skeleton);
                chipLoading = false;
                chipPicks = new ArrayList<Item>();
                rebuildHome();
                TextView t = new TextView(DialActivity.this);
                t.setText("Couldn't load this page.\nCheck your connection and try again.");
                t.setTextColor(0x99FFFFFF);
                t.setTextSize(15);
                t.setGravity(android.view.Gravity.CENTER);
                t.setPadding(dp(32), dp(40), dp(32), 0);
                homeFeed.addView(t, new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }

    /** The dial while a category is chosen (HomeCategory.arrange): the feed's picks only, no pins, no die, no history tile. */
    private void rebuildChipDial() {
        List<SpeedDialAdapter.Cell> cells = new ArrayList<SpeedDialAdapter.Cell>();
        if (chipLoading || chipPicks == null) {
            for (int i = 0; i < dialSize(); i++) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.LOADING, null));
        } else {
            for (int i = 0; i < chipPicks.size() && cells.size() < dialSize(); i++) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.AUTO, chipPicks.get(i)));
            while (cells.size() < dialSize()) cells.add(SpeedDialAdapter.Cell.of(SpeedDialAdapter.EMPTY, null));
        }
        homeAdapter.setCells(cells);
        homeHint.setVisibility(View.GONE);
    }

    /** CategoryChip: the chosen chip's fill goes to the accent over CHIP_FILL_MS (240ms), its ink to black or white by the accent's luminance. */
    private void applyChipSelection(boolean animate) {
        final int ink = android.graphics.Color.luminance(accent) > .5f ? 0xFF000000 : 0xFFFFFFFF;
        for (int i = 0; i < chipViews.size(); i++) {
            final TextView v = chipViews.get(i);
            final boolean on = chipSel != null && chipSel.params != null && chipSel.params.equals(chipCards.get(i).params);
            final ChipGlassDrawable bg = v.getBackground() instanceof ChipGlassDrawable ? (ChipGlassDrawable) v.getBackground() : null;
            if (bg == null) continue;
            final float to = on ? .86f : 0f;
            final int inkTo = on ? ink : 0xFFFFFFFF;
            final float from = bg.accentStrength();
            final int inkFrom = v.getCurrentTextColor();
            if (!animate || from == to) { bg.setAccent(accent, to); v.setTextColor(inkTo); continue; }
            ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
            a.setDuration(240);
            a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator an) {
                    float t = (Float) an.getAnimatedValue();
                    bg.setAccent(accent, from + (to - from) * t);
                    v.setTextColor((Integer) new android.animation.ArgbEvaluator().evaluate(t, inkFrom, inkTo));
                }
            });
            a.start();
            // Chosen, the chip dips and springs back; let go, it only loses its fill.
            if (on) {
                v.setScaleX(.88f); v.setScaleY(.88f);
                v.animate().cancel();
                v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(new OvershootInterpolator(2.2f)).start();
            }
        }
    }

    /**
     * Home's category chips as the original draws them (HomeCategory.kt CategoryChip): 12dp liquid-glass pills,
     * 15sp W600 text, 14dp x 8dp padding; pressed, a chip dips to 0.88 and springs back (CHIP_PRESS_SCALE).
     */
    private TextView homeCategoryChip(String label) {
        final TextView chip = new TextView(this);
        chip.setTypeface(Fonts.of(this, 600));
        chip.setText(label);
        chip.setTextSize(15);
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setTextColor(0xFFFFFFFF);
        chip.setSingleLine(true);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        chip.setBackground(new ChipGlassDrawable(this, 19));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        chip.setLayoutParams(lp);
        chip.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.animate().cancel();
                    v.animate().scaleX(.96f).scaleY(.96f).setDuration(120).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.animate().cancel();
                    v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(new android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f)).start();
                }
                return false;
            }
        });
        return chip;
    }

    /** Builds the compact, four-tracks-per-column Recents shelf used under Top Picks. */
    private void rebuildHomeRecent() {
        refreshPreviewCard();
        if (homeRecentSection == null) return;
        List<Song> recent = new ArrayList<Song>();
        List<Long> ids = Prefs.recents(this);
        StringBuilder signature = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            Song song = repo.byId(ids.get(i).longValue());
            if (song == null) continue;
            recent.add(song);
            signature.append(song.id).append(',');
            if (recent.size() >= 16) break;
        }
        String sig = signature.toString();
        if (sig.equals(homeRecentSignature)) return;
        homeRecentSignature = sig;
        homeRecentSection.removeAllViews();
        if (recent.isEmpty()) {
            homeRecentSection.setVisibility(View.GONE);
            return;
        }
        homeRecentSection.setVisibility(View.VISIBLE);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView heading = new TextView(this);
        heading.setText("Recents");
        heading.setTextSize(22);
        heading.setTextColor(Color.WHITE);
        heading.setTypeface(Fonts.of(this, 700));
        heading.setLetterSpacing(-0.4f / 22f);
        header.addView(heading, new LinearLayout.LayoutParams(-2, -2));
        ImageView chevron = new ImageView(this);
        chevron.setImageResource(R.drawable.ic_chevron_right);
        chevron.setColorFilter(0x99FFFFFF);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(dp(20), dp(20));
        chp.leftMargin = dp(4);
        header.addView(chevron, chp);
        header.setContentDescription("Show all recents");
        header.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); openDrill(historyItem()); }
        });
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-2, -2);
        hp.setMargins(dp(16), dp(24), dp(16), dp(10));
        homeRecentSection.addView(header, hp);

        final List<Song> queue = new ArrayList<Song>(recent);
        android.widget.HorizontalScrollView hs = new IosHScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setClipToPadding(false);
        hs.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout pages = new LinearLayout(this);
        pages.setOrientation(LinearLayout.HORIZONTAL);
        int pageWidth = Math.max(dp(260), getResources().getDisplayMetrics().widthPixels - dp(48));
        for (int start = 0; start < queue.size(); start += 4) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setBackground(new ChipGlassDrawable(this, 20));
            column.setPadding(dp(12), dp(4), dp(4), dp(4));
            int end = Math.min(queue.size(), start + 4);
            for (int i = start; i < end; i++) {
                final Song song = queue.get(i);
                final int index = i;
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                ImageView art = new ImageView(this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                GradientDrawable artBg = new GradientDrawable();
                artBg.setColor(0x22111111);
                artBg.setCornerRadius(dp(10));
                art.setBackground(artBg);
                art.setClipToOutline(true);
                LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(50), dp(50));
                ap.rightMargin = dp(12);
                row.addView(art, ap);
                ArtLoader.load(this, song, ArtLoader.S_ROW, new ArtLoader.Callback() {
                    @Override public void onArt(android.graphics.Bitmap bitmap) {
                        if (bitmap != null) art.setImageBitmap(bitmap);
                    }
                });

                LinearLayout copy = new LinearLayout(this);
                copy.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(this);
                name.setText(song.title == null ? "Unknown title" : song.title);
                name.setTextSize(16);
                name.setTypeface(Fonts.of(this, 600));
                name.setTextColor(Color.WHITE);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                TextView artist = new TextView(this);
                artist.setText(song.artist == null ? "Unknown artist" : song.artist);
                artist.setTextSize(13.5f);
                artist.setTextColor(0xA6FFFFFF);
                artist.setSingleLine(true);
                artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
                copy.addView(name, new LinearLayout.LayoutParams(-1, -2));
                copy.addView(artist, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
                row.addView(copy, cp);

                ImageView more = new ImageView(this);
                more.setImageResource(R.drawable.ic_more_vert);
                more.setColorFilter(0x99FFFFFF);
                more.setPadding(dp(12), dp(12), dp(8), dp(12));
                row.addView(more, new LinearLayout.LayoutParams(dp(40), dp(48)));
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { rowMenu(Item.of(song), v); }
                });
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        hub.setShuffle(false);
                        hub.playList(new ArrayList<Song>(queue), index);
                    }
                });
                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
                        Haptics.play(v, Haptics.Haptic.BUMP);
                        rowMenu(Item.of(song), v);
                        return true;
                    }
                });
                row.setOnTouchListener(new View.OnTouchListener() {
                    @Override public boolean onTouch(View v, MotionEvent e) {
                        int a = e.getActionMasked();
                        if (a == MotionEvent.ACTION_DOWN) {
                            v.animate().scaleX(.97f).scaleY(.97f).setDuration(120).start();
                        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(320)
                                    .setInterpolator(new android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f)).start();
                        }
                        return false;
                    }
                });
                if (i > start) {
                    View line = new View(this);
                    line.setBackgroundColor(0x1FFFFFFF);
                    LinearLayout.LayoutParams lnp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1) / 2));
                    lnp.leftMargin = dp(62);
                    lnp.rightMargin = dp(8);
                    column.addView(line, lnp);
                }
                column.addView(row, new LinearLayout.LayoutParams(-1, dp(64)));
            }
            LinearLayout.LayoutParams colp = new LinearLayout.LayoutParams(pageWidth, -2);
            colp.rightMargin = dp(12);
            pages.addView(column, colp);
        }
        hs.addView(pages);
        homeRecentSection.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(-1, -2);
        bottom.bottomMargin = 0;
        homeRecentSection.setLayoutParams(bottom);
    }

    private void savePinOrder() {
        List<String[]> old = Prefs.pins(this);
        List<String[]> out = new ArrayList<String[]>();
        List<SpeedDialAdapter.Cell> cells = homeAdapter.cells();
        for (int i = 0; i < cells.size(); i++) {
            SpeedDialAdapter.Cell c = cells.get(i);
            if (c.kind == SpeedDialAdapter.PIN) {
                out.add(new String[]{Item.typeName(c.item.type), c.item.key});
            }
        }
        for (int i = 0; i < old.size(); i++) {
            boolean found = false;
            for (int j = 0; j < out.size(); j++) {
                if (out.get(j)[0].equals(old.get(i)[0]) && out.get(j)[1].equals(old.get(i)[1])) found = true;
            }
            if (!found) out.add(old.get(i));
        }
        Prefs.savePins(this, out);
    }

    // ------------------------------------------------------------ bottom bar collapse (scroll down: nav -> circle, mini slides into the row)

    private boolean barCollapsed;
    private float barC;
    private ValueAnimator barAnim;
    private int[] tabFullW;
    private int navFullW;

    private View[] navTabViews() {
        return new View[]{findViewById(R.id.tab_home), findViewById(R.id.tab_playlists), findViewById(R.id.tab_podcasts), findViewById(R.id.tab_library)};
    }

    private int selTabIndex() {
        return tab == T_PLAYLISTS ? 1 : tab == T_PODCASTS ? 2 : tab == T_LIB ? 3 : 0;
    }

    private void setBarCollapsed(boolean on) {
        if (on == barCollapsed) return;
        if (on && (playerUi != null && playerUi.isOpen())) return;
        barCollapsed = on;
        final View nav = findViewById(R.id.nav);
        final View[] tabs = navTabViews();
        if (on) {
            if (barC == 0f || tabFullW == null) {
                tabFullW = new int[4];
                for (int i = 0; i < tabs.length; i++) tabFullW[i] = Math.max(1, tabs[i].getWidth());
                navFullW = nav.getWidth();
            }
            for (int i = 0; i < tabs.length; i++) {
                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tabs[i].getLayoutParams();
                lp.weight = 0; lp.width = tabFullW[i];
                tabs[i].setLayoutParams(lp);
            }
            LinearLayout.LayoutParams nl = (LinearLayout.LayoutParams) nav.getLayoutParams();
            nl.weight = 0; nl.width = navFullW;
            nav.setLayoutParams(nl);
            setNavGap(1f);
        }
        if (barAnim != null) barAnim.cancel();
        barAnim = ValueAnimator.ofFloat(barC, on ? 1f : 0f);
        barAnim.setDuration(420);
        barAnim.setInterpolator(new android.view.animation.PathInterpolator(.32f, .72f, 0f, 1f));
        barAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) { applyBarCollapse((Float) a.getAnimatedValue()); }
        });
        if (!on) {
            barAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator an) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator an) {
                    if (cancelled || barCollapsed) return;
                    View[] tv = navTabViews();
                    for (int i = 0; i < tv.length; i++) {
                        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tv[i].getLayoutParams();
                        lp.weight = 1; lp.width = 0;
                        tv[i].setLayoutParams(lp);
                        tv[i].setAlpha(1f);
                    }
                    LinearLayout.LayoutParams nl = (LinearLayout.LayoutParams) findViewById(R.id.nav).getLayoutParams();
                    nl.weight = 1; nl.width = 0;
                    findViewById(R.id.nav).setLayoutParams(nl);
                    setNavGap(0f);
                }
            });
        }
        barAnim.start();
    }

    /**
     * Expanded -> inline, as Dial's FloatingTabBar: the row becomes 45dp tall (a 25dp glyph in 10dp of padding),
     * the pill shrinks to just the selected tab (icon only), Search becomes a 45dp circle and the player pill
     * (also 45dp tall) slides into the gap between them, 8dp from each.
     */
    private void setNavGap(float weight) {
        View gap = findViewById(R.id.nav_gap);
        LinearLayout.LayoutParams gp = (LinearLayout.LayoutParams) gap.getLayoutParams();
        gp.weight = weight;
        gap.setLayoutParams(gp);
    }

    private void applyBarCollapse(float c) {
        barC = c;
        if (navPill != null) navPill.setCollapse(c);
        if (tabFullW == null) return;
        View nav = findViewById(R.id.nav);
        View[] tabs = navTabViews();
        int[] labels = {R.id.tab_home_label, R.id.tab_playlists_label, R.id.tab_podcasts_label, R.id.tab_library_label};
        int[] icons = {R.id.tab_home_icon, R.id.tab_playlists_icon, R.id.tab_podcasts_icon, R.id.tab_library_icon};
        int sel = selTabIndex();
        int pad = Math.round(dp(6) * (1f - c));
        nav.findViewById(R.id.nav_tabs).setPadding(pad, pad, pad, pad);
        int sum = pad * 2;
        for (int i = 0; i < tabs.length; i++) {
            int w = i == sel ? Math.round(tabFullW[i] + (dp(45) - tabFullW[i]) * c) : Math.round(tabFullW[i] * (1f - c));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) tabs[i].getLayoutParams();
            lp.weight = 0; lp.width = w;
            tabs[i].setLayoutParams(lp);
            tabs[i].setAlpha(i == sel ? 1f : Math.max(0f, 1f - c * 1.6f));
            findViewById(labels[i]).setAlpha(Math.max(0f, 1f - c * 2f));
            // the label's room stays in the tab after it fades, which left the icon riding high: slide it to the middle
            View lbl = findViewById(labels[i]);
            float labelRoom = (lbl.getHeight() > 0 ? lbl.getHeight() : dp(14)) + dp(2);
            findViewById(icons[i]).setTranslationY(labelRoom / 2f * c);
            sum += w;
        }
        int navH = Math.round(dp(70) + (dp(45) - dp(70)) * c);
        LinearLayout.LayoutParams nl = (LinearLayout.LayoutParams) nav.getLayoutParams();
        nl.weight = 0; nl.width = sum; nl.height = navH;
        nav.setLayoutParams(nl);
        View search = findViewById(R.id.btn_search);
        ViewGroup.LayoutParams sp = search.getLayoutParams();
        sp.width = navH; sp.height = navH;
        search.setLayoutParams(sp);
        if (mini.getVisibility() == View.VISIBLE) {
            ViewGroup.MarginLayoutParams ml = (ViewGroup.MarginLayoutParams) mini.getLayoutParams();
            int miniH = Math.round(dp(56) + (dp(45) - dp(56)) * c);
            ml.height = miniH;
            ml.leftMargin = Math.round((sum + dp(8)) * c);
            ml.rightMargin = Math.round((dp(45) + dp(8)) * c);
            mini.setLayoutParams(ml);
            // centre of the pill onto the centre of the row
            mini.setTranslationY((dp(8) + miniH / 2f + navH / 2f) * c);
            View cover = findViewById(R.id.mini_art);
            ViewGroup.LayoutParams cl = cover.getLayoutParams();
            cl.width = cl.height = Math.round(dp(40) - dp(7) * c);
            cover.setLayoutParams(cl);
            View line = (View) cover.getParent();
            line.setPadding(Math.round(dp(8) - dp(2) * c), line.getPaddingTop(), line.getPaddingRight(), line.getPaddingBottom());
        }
    }

    /** The folded bar (selected icon + player pill + search) always unfolds again on a tap or when the context changes. */
    private void expandBar() { if (barCollapsed) setBarCollapsed(false); }

    private int barCtx = -1;
    /** Page, opened page, player or overlay changed: a bar folded by the old page's scrolling unfolds. */
    private void guardBar() {
        // The player opening or closing is not a change of context: the bar stays as the page left it (folded or not),
        // so the player comes up from, and goes back down into, the same mini player, as the original's does.
        int key = (detail != null ? detail.depth() : 0) * 1000 + tab * 10
                + (overlayBackLayer() != null ? 100000 : 0);
        if (key != barCtx) { barCtx = key; expandBar(); }
    }

    private void watchScroll(int dy, boolean atTop) {
        if (navPill != null && navPill.isDragging()) return;      // the bar keeps its shape while the pill is held
        if (atTop || dy < -4) setBarCollapsed(false);
        else if (dy > 6) setBarCollapsed(true);
    }

    private void hookBarScroll() {
        RecyclerView.OnScrollListener l = new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) { watchScroll(dy, !rv.canScrollVertically(-1)); }
        };
        if (libList != null) libList.addOnScrollListener(l);
        View.OnScrollChangeListener sl = new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) { watchScroll(y - oy, y <= 2); }
        };
        homeScroll.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override public void onScrollChange(View v, int x, int y, int ox, int oy) {
                watchScroll(y - oy, y <= 2);
                // Once the page has gone down to the lists, the heading beside the mark says "For You".
                boolean down = homeScrolledDown ? y > dp(24) : y > dp(48);
                if (down != homeScrolledDown) {
                    homeScrolledDown = down;
                    setHomeTitle(down ? "For You" : dialPageTitle);
                }
            }
        });
        if (libHomeScroll != null) libHomeScroll.setOnScrollChangeListener(sl);
        if (podcastsScroll != null) podcastsScroll.setOnScrollChangeListener(sl);
        RecyclerView plGrid = (RecyclerView) findViewById(R.id.playlists_grid);
        if (plGrid != null) plGrid.addOnScrollListener(l);
        View ss = findViewById(R.id.search_scroll);
        if (ss != null) ss.setOnScrollChangeListener(sl);
        View es = findViewById(R.id.page_explore);
        if (es != null) es.setOnScrollChangeListener(sl);
        detail.setScrollWatch(sl);
    }

    private void homeMenu(View anchor) {
        HomeDialPanel.show(this, anchor, accent, new Runnable() {
            @Override public void run() { applyDialOptions(); }
        });
    }

    /** The dial's menu choices, applied as they are made. */
    /**
     * Android 12+: the system splash (the squares logo building itself, drawable/splash_logo) is let go only
     * once its 1040 ms animation has played, so the first frame of Home is held back until then.
     */
    private void holdSplash() {
        if (Build.VERSION.SDK_INT < 31) return;
        final View content = findViewById(android.R.id.content);
        final long start = android.os.SystemClock.uptimeMillis();
        final long hold = 1040L;
        content.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (android.os.SystemClock.uptimeMillis() - start < hold) return false;
                content.getViewTreeObserver().removeOnPreDrawListener(this);
                return true;
            }
        });
        // a held frame draws nothing by itself: ask for the next one when the hold is over
        content.postDelayed(new Runnable() {
            @Override public void run() { content.invalidate(); }
        }, hold + 20L);
    }

    void applyDialOptions() {
        awaitPicks = true;
        LuckyDiceView.accentStyle = "1".equals(Prefs.getRaw(this, HomeDialPanel.K_DIE, "0"));
        boolean labels = dialFlag(HomeDialPanel.K_LABELS);
        homeAdapter.setOptions(labels, dialFlag(HomeDialPanel.K_PIN));
        albumAdapter.setOptions(labels, false);
        artistAdapter.setOptions(labels, false);
        DialTileEdgeView.style = dialStyle();
        homeDial.setRows(dialRows());
        showDial(dialFlag(HomeDialPanel.K_DIALS));
        updateContentBottomPadding();
        rebuildHome();
        homeAdapter.notifyDataSetChanged();
        albumAdapter.notifyDataSetChanged();
        artistAdapter.notifyDataSetChanged();
        mixAdapter.notifyDataSetChanged();
    }

    /** "Speed dials" off takes the whole dial off Home; on brings it back. Only the fade is animated. */
    private void showDial(boolean on) {
        final View host = findViewById(R.id.dial_host);
        if (host == null) return;
        host.animate().cancel();
        if (on) {
            if (host.getVisibility() != View.VISIBLE) {
                host.setAlpha(0f);
                host.setVisibility(View.VISIBLE);
            }
            host.animate().alpha(1f).setDuration(220).start();
        } else if (host.getVisibility() == View.VISIBLE) {
            host.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
                @Override public void run() { host.setVisibility(View.GONE); }
            }).start();
        }
    }

    // ------------------------------------------------------------ pull to refresh

    private final Runnable endLogoSpin = new Runnable() {
        @Override public void run() {
            logoBusy = false;
            if (squareLogo != null) squareLogo.endRefresh();
        }
    };

    /** The mark's light runs round the edge while Home refreshes. */
    private void startLogoSpin() {
        if (squareLogo == null || logoBusy) return;
        logoBusy = true;
        squareLogo.startRefresh();
        homeScroll.removeCallbacks(endLogoSpin);
        homeScroll.postDelayed(endLogoSpin, 1500);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        try { watchPull(ev); } catch (Throwable ignored) { }
        if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
            // What was let go of, so the page it opens grows out of it (see DetailPage.originFromTap).
            try { DetailPage.noteTap(DetailPage.tapTarget(getWindow().getDecorView(), (int) ev.getRawX(), (int) ev.getRawY())); } catch (Throwable ignored) { }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void watchPull(MotionEvent ev) {
        if (homeScroll == null || squareLogo == null || homeAdapter == null) return;
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            pulling = false;
            Rect r = new Rect();
            boolean in = homeScroll.getGlobalVisibleRect(r) && r.contains((int) ev.getRawX(), (int) ev.getRawY());
            pullArmed = in && tab == T_HOME && homeScroll.getScrollY() <= 0 && !logoBusy && !homeAdapter.isEditing()
                    && (detail == null || !detail.isOpen()) && (playerUi == null || !playerUi.isOpen()) && !overlayOpen();
            pullDownY = ev.getRawY();
            pullDownX = ev.getRawX();
        } else if (a == MotionEvent.ACTION_MOVE && pullArmed) {
            float dy = ev.getRawY() - pullDownY;
            float dx = Math.abs(ev.getRawX() - pullDownX);
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (!pulling) {
                if (dy > slop && dy > dx * 1.5f && homeScroll.getScrollY() <= 0) {
                    pulling = true;
                    pullDownY = ev.getRawY() - slop;
                    dy = slop;
                } else if (dy < -slop || dx > slop * 2) {
                    pullArmed = false;
                }
            }
            if (pulling) {
                float max = dp(120);
                pullAmount = Math.min(max, Math.max(0f, (ev.getRawY() - pullDownY) * 0.5f));
                homeScroll.getChildAt(0).setTranslationY(pullAmount);
                squareLogo.setPull(pullAmount / dp(80));
            }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            boolean was = pulling;
            pullArmed = false;
            pulling = false;
            if (was) releasePull(a == MotionEvent.ACTION_UP && pullAmount >= dp(80));
        }
    }

    private void releasePull(boolean refresh) {
        final View content = homeScroll.getChildAt(0);
        content.animate().cancel();
        content.animate().translationY(0f).setDuration(320).setInterpolator(new DecelerateInterpolator(1.4f)).start();
        pullAmount = 0f;
        if (refresh) {
            refreshHome();
        } else {
            squareLogo.setPull(0f);
        }
    }

    /** A tapped album, artist or mix: its page grows out of this tile, and closes back into it. */
    private void launchFrom(View tile) {
        try {
            if (tile == null || tile.getWidth() <= 0 || tile.getHeight() <= 0) return;
            android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(tile.getWidth(), tile.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            tile.draw(new android.graphics.Canvas(bmp));
            int[] a = new int[2], b = new int[2];
            tile.getLocationInWindow(a);
            root.getLocationInWindow(b);
            DetailPage.Origin o = new DetailPage.Origin();
            o.tile = tile;
            o.snap = bmp;
            o.r = new Rect(a[0] - b[0], a[1] - b[1], a[0] - b[0] + tile.getWidth(), a[1] - b[1] + tile.getHeight());
            o.at = System.currentTimeMillis();
            DetailPage.pending = o;
        } catch (Throwable ignored) { }
    }

    private void setEditing(boolean on) {
        homeAdapter.setEditing(on);
        homeDial.setEditing(on);
        if (on) {
            btnDone.animate().cancel();
            btnDone.setAlpha(0f);
            findViewById(R.id.btn_done_glass_wrap).setVisibility(View.VISIBLE);
            btnDone.setVisibility(View.VISIBLE);
            btnDone.animate().alpha(1f).setDuration(180).start();
        } else {
            btnDone.animate().cancel();
            btnDone.animate().alpha(0f).setDuration(140).withEndAction(new Runnable() {
                @Override
                public void run() {
                    if (!homeAdapter.isEditing()) {
                        btnDone.setVisibility(View.GONE);
                        findViewById(R.id.btn_done_glass_wrap).setVisibility(View.GONE);
                    }
                }
            }).start();
        }
    }

    private void tileClicked(SpeedDialAdapter.Cell c, View tile) {
        if (c.kind == SpeedDialAdapter.HISTORY) {
            openDrill(historyItem());
        } else if (c.kind == SpeedDialAdapter.DICE) {
            rollDice(tile);
        } else if (c.item.type == Item.SONG) {
            List<Song> list = new ArrayList<Song>();
            int idx = 0;
            List<SpeedDialAdapter.Cell> cells = homeAdapter.cells();
            for (int i = 0; i < cells.size(); i++) {
                SpeedDialAdapter.Cell o = cells.get(i);
                if ((o.kind == SpeedDialAdapter.PIN || o.kind == SpeedDialAdapter.AUTO) && o.item.type == Item.SONG && o.item.art != null) {
                    if (o == c) idx = list.size();
                    list.add(o.item.art);
                }
            }
            hub.playList(list, idx);
        } else if (c.item.type == Item.SPOTIFY) {
            launchFrom(tile);
            openSpotifyList(SpotifyPage.pinnedPlaylist(c.item));
        } else if (c.item.entity != null || c.item.card != null) {
            launchFrom(tile);
            openRemote(c.item);
        } else {
            openDrill(c.item);
        }
    }

    /** An artist, album or playlist from YouTube Music: its own page, with Play and Shuffle on it. */
    private void openRemote(Item it) {
        if (it.card != null) {
            detail.openCardAlone(it.card);
            return;
        }
        final YtMusic.Entity e = it.entity;
        if (e == null) return;
        if (e.url == null || e.url.length() == 0) {
            // An artist known only by name, from a song you played.
            YtMusic.findArtistAsync(e.name, new YtMusic.Cb<YtMusic.Entity>() {
                @Override public void onResult(YtMusic.Entity found) { detail.openArtist(found); }
                @Override public void onError(Exception ex) {
                    Notice.show(DialActivity.this, "Couldn't find this artist.");
                }
            });
            return;
        }
        if (e.kind == YtMusic.Entity.ALBUM) detail.openAlbum(e);
        else detail.openArtist(e);
    }

    private void tileMenu(final SpeedDialAdapter.Cell c, View tile) {
        if (c.item == null) return;
        itemMenu(c.item, tile, true, c.kind == SpeedDialAdapter.PIN);
    }

    private void rollDice(View tile) {
        LuckyDiceView die = (LuckyDiceView) tile.findViewById(R.id.tile_dice);
        if (die != null) {
            if (die.isRolling()) return;
            die.roll();
        }
        List<Song> pool = new ArrayList<Song>();
        List<Long> ids = Prefs.favs(this);
        ids.addAll(Prefs.recents(this));
        for (int i = 0; i < ids.size(); i++) {
            Song s = repo.byId(ids.get(i).longValue());
            if (s != null && !pool.contains(s)) pool.add(s);
        }
        if (pool.size() < 5) {
            List<Item> more = YtStore.dialPool(this, 40, null);
            for (int i = 0; i < more.size(); i++) {
                Item m = more.get(i);
                if (m.type == Item.SONG && m.art != null && !pool.contains(m.art)) pool.add(m.art);
            }
        }
        if (pool.isEmpty()) {
            if (die != null) die.land();
            return;
        }
        Collections.shuffle(pool, random);
        List<Song> radio = new ArrayList<Song>(pool.subList(0, Math.min(30, pool.size())));
        hub.setShuffle(false);
        hub.playList(radio, 0);
        // The song is sounding: the lights slow to a stop and the die lands on a face.
        if (die != null) die.land();
    }

    // ------------------------------------------------------------ playlists

    private static String songsText(int n) {
        return n == 1 ? "1 song" : n + " songs";
    }

    private void setupSettings() {
        settingsPage = new SettingsPage(this, (ViewGroup) root, root, 2, new SettingsPage.Host() {
            @Override public void openDownloads() { settingsPage.dismiss(); downloadsPage.open(); }
            @Override public void account() {
                settingsPage.dismiss();
                if (YtAuth.signedIn()) signOutAsk(); else openLogin();
            }
            @Override public String accountLine() {
                if (!YtAuth.signedIn()) return "Not signed in";
                if (AppSettings.hideUser(DialActivity.this)) return "Signed in";
                String n = YtAuth.name();
                String h = YtAuth.handle();
                return n != null ? (h != null ? n + " \u00b7 " + h : n) : "Signed in";
            }
            @Override public void dialChanged() { applyDialOptions(); }
            @Override public void appearanceChanged() { applyAppearance(); applyPageTitleFaces(); }
            @Override public void accountViewChanged() { applyAccount(); }
            @Override public void localChanged() { loadLibrary(); }
            @Override public void autoplay(boolean on) { if (playerUi != null) playerUi.setAutoplay(on); }
            @Override public void startTabChanged() { }
            @Override public void scrolled(int dy, boolean atTop) { watchScroll(dy, atTop); }
            @Override public int songColor() { return markColor(); }
        });
        settingsPage.setAccent(accent);
        settingsPage.setInsets(insetTop, insetBottom);
        settingsPage.setBottomSpace(contentBottomSpace());
    }

    /** Ambient background, its stillness and whether accents follow the artwork, as chosen in Settings. */
    void applyAppearance() {
        if (backdrop != null) {
            boolean on = AppSettings.flag(this, AppSettings.AMBIENT, true);
            backdrop.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            backdrop.setMotionEnabled(on && !AppSettings.flag(this, AppSettings.STATIC, false));
        }
        accent = accentFor();
        applyAccent();
        // The ambient colours follow the same switch: the song's, or the app's own.
        if (colorAnim != null) colorAnim.cancel();
        shownP = blobPrimary();
        shownS = blobSecond();
        if (backdrop != null) backdrop.setColors(shownP, shownS);
        if (playerUi != null) playerUi.paint(curColor);
    }

    private boolean followsArt() { return AppSettings.flag(this, AppSettings.ACCENT_ART, true); }

    /** What the app wears: the song's accent as the original lifts it (accentOf), else the app's own colour. */
    private int accentFor() {
        if (!followsArt()) return ColorUtil.light(DEFAULT_COLOR);
        return curAccent != 0 ? curAccent : ColorUtil.light(curColor);
    }

    /** The ambient background's main blob: the song's accent, or the app's colour when accents don't follow the artwork. */
    private int blobPrimary() { return followsArt() && curAccent != 0 ? curAccent : DEFAULT_COLOR; }

    /** Its second blob: the artwork's most colourful common colour, else the primary turned a little and darkened. */
    private int blobSecond() {
        if (followsArt() && curAccent != 0 && curSecond != 0) return curSecond;
        return AmbientBackdropView.companion(blobPrimary());
    }

    private void setupDownloads() {
        Downloads.init(this);
        downloadsPage = new DownloadsPage(this, (ViewGroup) root, root, 2);
        downloadsPage.setAccent(accent);
        downloadsPage.setInsets(insetTop, insetBottom);
        rssPage = new RssPage(this, (ViewGroup) root, 2);
        rssPage.setInsets(insetTop, insetBottom, contentBottomSpace());
        SyncManager.setListener(new SyncManager.Applied() {
            @Override public void onApplied(boolean autoplay) { syncApplied(autoplay); }
        });
        SpotifyApi.init(this);
        HideStore.init(this);
        LyricSearch.init(this);
        AiMusicFilter.init(this);
        spotifyPage = new SpotifyPage(this, (ViewGroup) root, 2, new SpotifyPage.Host() {
            @Override public void onOpenPlaylist(SpotifyApi.Playlist p) { openSpotifyList(p); }
            @Override public void onSignIn() { openSpotifyLogin(); }
            @Override public void onToken() { spotifyTokenSheet(); }
            @Override public void onImport() { importSpotify(); }
            @Override public void onSignOut() { spotifySignOutAsk(); }
            @Override public boolean inSpeedDial(SpotifyApi.Playlist p) { return Prefs.isPinned(DialActivity.this, "spotify", p.id); }
            @Override public void toggleSpeedDial(SpotifyApi.Playlist p) {
                if (Prefs.isPinned(DialActivity.this, "spotify", p.id)) {
                    Prefs.unpin(DialActivity.this, "spotify", p.id);
                    Notice.show(DialActivity.this, "Removed from speed dial");
                } else {
                    SpotifyPage.notePin(p.id, p.name, p.image, true);
                    Prefs.pin(DialActivity.this, "spotify", p.id);
                    Notice.show(DialActivity.this, "Added to speed dial");
                }
                rebuildHome();
            }
        });
        spotifyPage.setAccent(accent);
        spotifyPage.setInsets(insetTop, insetBottom);
        statsPage = new StatsPage(this, (ViewGroup) root, root, 2, new StatsPage.Host() {
            @Override public void play(List<Song> list, int index) {
                hub.setShuffle(false);
                hub.playList(list, index);
            }
        });
        statsPage.setAccent(accent);
        statsPage.setInsets(insetTop, insetBottom);
        dlSig = DownloadStore.signature();
        Downloads.addListener(dlListener);
    }

    /** Preview has no tab of its own: its card on Home is the way in. */
    private void setupPreview() {
        previewPage = new PreviewPage(this, (ViewGroup) root, repo, hub, new PreviewPage.Host() {
            @Override public void openArtist(final String name) {
                YtMusic.findArtistAsync(name, new YtMusic.Cb<YtMusic.Entity>() {
                    @Override public void onResult(YtMusic.Entity e) {
                        if (previewPage.isOpen()) detail.openArtist(e);
                    }
                    @Override public void onError(Exception ex) { Notice.show(DialActivity.this, "Couldn't find this artist."); }
                });
            }
            @Override public void addToPlaylist(Song s, View anchor) { menuAnchor = anchor; DialActivity.this.addToPlaylist(s); }
            @Override public void share(Song s) { shareItem(Item.of(s)); }
            @Override public void menu(Song s, View anchor) { rowMenu(Item.of(s), anchor); }
            @Override public void favChanged() { onFavChanged(); }
            @Override public void playFull(List<Song> list, int index) {
                hub.setShuffle(false);
                hub.playList(list, index);
                playerUi.open();
            }
            @Override public boolean pageOpen() {
                return (detail != null && detail.isOpen() && detail.depth() > previewBaseDepth)
                        || (playerUi != null && playerUi.isOpen());
            }
        });
        previewPage.setInsets(insetTop, insetBottom);

        previewCard = new PreviewCard(this);
        previewCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                detail.closeAll();
                previewPage.open();
            }
        });
        // In Home's column, just above the feed.
        ViewGroup column = (ViewGroup) homeFeed.getParent();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(160));
        lp.setMargins(dp(16), dp(10), dp(16), dp(6));
        column.addView(previewCard, column.indexOfChild(homeFeed), lp);
        refreshPreviewCard();
    }

    private void refreshPreviewCard() {
        if (previewCard == null) return;
        List<Long> ids = Prefs.recents(this);
        Song last = null;
        for (int i = 0; i < ids.size() && last == null; i++) last = repo.byId(ids.get(i).longValue());
        previewCard.setSong(last);
    }

    private void setupPlaylists() {
        RecyclerView g = (RecyclerView) findViewById(R.id.playlists_grid);
        playlistsPage = new PlaylistsPage(this, g, new PlaylistsPage.Host() {
            @Override public void onNew() { newPlaylist(null); }
            @Override public void onImport() { importSpotify(); }
            @Override public void onOpen(PlaylistsPage.Card c, View tile) { openPlaylistCard(c); }
            @Override public void onMenu(PlaylistsPage.Card c, View tile) { playlistMenu(c, tile); }
        });
        playlistsPage.setAccent(accent);
        refreshPlaylists();
    }

    /** Rebuilds the Playlists grid when anything behind it changed: New playlist, Favorites, History, then yours. */
    private void refreshPlaylists() {
        if (playlistsPage == null) return;
        String sig = LocalPlaylists.signature(this) + "|" + Prefs.favs(this) + "|" + Prefs.recents(this) + "|" + repo.songs.size()
                + "|" + DownloadStore.signature() + "|" + DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED).size()
                + "|" + YtAuth.signedIn() + ytPlaylists.size();
        if (sig.equals(plSig)) return;
        plSig = sig;
        List<PlaylistsPage.Card> cards = new ArrayList<PlaylistsPage.Card>();

        PlaylistsPage.Card add = new PlaylistsPage.Card();
        add.kind = PlaylistsPage.NEW;
        add.title = "New playlist";
        add.sub = "Saved on this device";
        cards.add(add);

        List<Song> favs = songsFor(favsItem());
        PlaylistsPage.Card f = new PlaylistsPage.Card();
        f.kind = PlaylistsPage.FAVS;
        f.id = "favs";
        f.title = "Favorites";
        f.sub = songsText(favs.size());
        f.covers = PlaylistsPage.distinctCovers(favs, 1);
        cards.add(f);

        List<Song> hist = songsFor(historyItem());
        PlaylistsPage.Card h = new PlaylistsPage.Card();
        h.kind = PlaylistsPage.HISTORY;
        h.id = "history";
        h.title = "History";
        h.sub = songsText(hist.size());
        h.covers = PlaylistsPage.distinctCovers(hist, 1);
        cards.add(h);

        PlaylistsPage.Card dl = new PlaylistsPage.Card();
        dl.kind = PlaylistsPage.DOWNLOADS;
        dl.id = "downloads";
        dl.title = "Downloads";
        int dn = DownloadStore.doneCount();
        int dActive = DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED).size();
        dl.sub = dn == 0 && dActive == 0 ? "Listen offline"
                : songsText(dn) + (dn > 0 ? "  \u00B7  " + DownloadStore.size(DownloadStore.usedBytes()) : "")
                + (dActive > 0 ? "  \u00B7  " + dActive + " downloading" : "");
        cards.add(dl);

        if (YtAuth.signedIn()) {
            PlaylistsPage.Card liked = new PlaylistsPage.Card();
            liked.kind = PlaylistsPage.LIKED;
            liked.id = "VLLM";
            liked.title = "Liked songs";
            liked.sub = "YouTube Music";
            cards.add(liked);
            for (int i = 0; i < ytPlaylists.size(); i++) {
                InnerTube.Card yc = ytPlaylists.get(i);
                PlaylistsPage.Card c = new PlaylistsPage.Card();
                c.kind = PlaylistsPage.YTLIST;
                c.id = yc.browseId;
                c.title = yc.title;
                c.sub = yc.sub == null || yc.sub.length() == 0 ? "YouTube Music" : yc.sub;
                if (yc.thumb != null) {
                    Song cover = new Song();
                    cover.remote = true;
                    cover.videoId = "plcover:" + yc.browseId;
                    cover.id = Song.idFor(cover.videoId);
                    cover.thumbUrl = yc.thumb;
                    c.covers.add(cover);
                }
                cards.add(c);
            }
        }

        List<LocalPlaylists.Playlist> mine = LocalPlaylists.all(this, repo);
        for (int i = 0; i < mine.size(); i++) {
            LocalPlaylists.Playlist p = mine.get(i);
            PlaylistsPage.Card c = new PlaylistsPage.Card();
            c.kind = PlaylistsPage.LOCAL;
            c.id = p.id;
            c.title = p.name;
            c.sub = songsText(p.songs.size());
            // Newest additions first, like the original's collage.
            List<Song> newest = new ArrayList<Song>(p.songs);
            Collections.reverse(newest);
            c.covers = PlaylistsPage.distinctCovers(newest, 4);
            cards.add(c);
        }
        playlistsPage.setCards(cards);
        if (drill != null && drill.type == Item.PLAYLIST && tab == T_LIB) showLibrary();
    }

    private Item playlistItem(String id, String name) {
        Item f = new Item();
        f.type = Item.PLAYLIST;
        f.key = id;
        f.title = name;
        f.sub = "";
        return f;
    }

    private Item itemOfCard(PlaylistsPage.Card c) {
        if (c.kind == PlaylistsPage.FAVS) return favsItem();
        if (c.kind == PlaylistsPage.HISTORY) return historyItem();
        if (c.kind == PlaylistsPage.LIKED || c.kind == PlaylistsPage.YTLIST) return ytLibItem(c.id, c.title);
        return playlistItem(c.id, c.title);
    }

    private void openPlaylistCard(PlaylistsPage.Card c) {
        if (c.kind == PlaylistsPage.DOWNLOADS) {
            downloadsPage.open();
            return;
        }
        if (c.kind == PlaylistsPage.LIKED || c.kind == PlaylistsPage.YTLIST) {
            openYtList(ytLibItem(c.id, c.title));
            return;
        }
        openDrill(itemOfCard(c));
    }

    private void downloadsCardMenu(View anchor) {
        String[] labels = {"Play", "Shuffle", "Open downloads", "Delete all downloads"};
        int[] icons = {R.drawable.ic_play, R.drawable.ic_shuffle, R.drawable.ic_download, R.drawable.ic_trash};
        GlassMenu.show(this, anchor, tileOf(anchor), labels, icons, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                List<Song> songs = DownloadStore.doneSongs();
                if (i == 0 || i == 1) {
                    if (songs.isEmpty()) { Notice.show(DialActivity.this, "No downloaded songs yet"); return; }
                    if (i == 0) { hub.setShuffle(false); hub.playList(songs, 0); } else shufflePlay(songs);
                } else if (i == 2) {
                    downloadsPage.open();
                } else if (!songs.isEmpty()) {
                    DialOriginalDialog.confirm(DialActivity.this, "Delete all downloads?",
                            songsText(songs.size()) + " (" + DownloadStore.size(DownloadStore.usedBytes()) + ") will be removed from this device.",
                            "Delete all", new Runnable() {
                                @Override public void run() {
                                    Downloads.deleteAll();
                                    Notice.show(DialActivity.this, "Downloads deleted");
                                }
                            });
                }
            }
        });
    }

    private void playlistMenu(final PlaylistsPage.Card c, View anchor) {
        if (c.kind == PlaylistsPage.DOWNLOADS) {
            downloadsCardMenu(anchor);
            return;
        }
        final List<Integer> acts = new ArrayList<Integer>();
        List<String> labels = new ArrayList<String>();
        List<Integer> icons = new ArrayList<Integer>();
        List<String> descs = new ArrayList<String>();
        List<Boolean> gaps = new ArrayList<Boolean>();
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.title = c.title;
        sp.sub = c.sub;
        sp.art = c.covers.isEmpty() ? null : c.covers.get(0);
        sp.held = tileOf(anchor);          // the card itself, as drawn: the original's picture, not the first song's
        addRow(A_PLAY, "Play", R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
        addRow(A_SHUFFLE, "Shuffle", R.drawable.ic_shuffle, null, false, acts, labels, icons, descs, gaps);
        addRow(A_NEXT, "Play next", R.drawable.ic_play_next, null, false, acts, labels, icons, descs, gaps);
        addRow(A_QUEUE, "Add to queue", R.drawable.ic_add_queue, null, false, acts, labels, icons, descs, gaps);
        addRow(A_DOWNLOAD_ALL, "Download all", R.drawable.ic_download, null, false, acts, labels, icons, descs, gaps);
        boolean backdropOn = !"0".equals(Prefs.getRaw(this, "playlist_backdrop_" + c.id, "1"));
        addRow(A_BACKDROP, "Animated backdrop  " + (backdropOn ? "On" : "Off"), R.drawable.ic_radio, null, true, acts, labels, icons, descs, gaps);
        if (c.kind == PlaylistsPage.LOCAL) {
            addRow(A_RENAME, "Rename", R.drawable.ic_edit, null, true, acts, labels, icons, descs, gaps);
            addRow(A_DELETE, "Delete playlist", R.drawable.ic_trash, null, false, acts, labels, icons, descs, gaps);
        }
        sp.labels = labels.toArray(new String[labels.size()]);
        sp.icons = toInts(icons);
        sp.descs = descs.toArray(new String[descs.size()]);
        sp.gapBefore = new boolean[gaps.size()];
        for (int i = 0; i < sp.gapBefore.length; i++) sp.gapBefore[i] = gaps.get(i).booleanValue();
        GlassMenu.show(this, anchor, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) { playlistAction(acts.get(i).intValue(), c); }
        });
    }

    private void playlistAction(int action, final PlaylistsPage.Card c) {
        Item it = itemOfCard(c);
        if (action == A_RENAME) renamePlaylist(c);
        else if (action == A_DELETE) deletePlaylist(c);
        else if (action == A_BACKDROP) {
            String key = "playlist_backdrop_" + c.id;
            boolean enabled = "0".equals(Prefs.getRaw(this, key, "1"));
            Prefs.putRaw(this, key, enabled ? "1" : "0");
            if (backdrop != null) backdrop.setMotionEnabled(enabled);
            Notice.show(this, enabled ? "Animated backdrop on" : "Animated backdrop off");
        } else doAction(action, it);
    }

    /** The "New playlist" sheet. With a song, the playlist is made and the song goes straight in. */
    private void newPlaylist(final Song first) {
        Runnable imp = first != null ? null : new Runnable() {
            @Override public void run() { importSpotify(); }
        };
        NewPlaylistSheet.show(this, accent, "New playlist", "Saved on this device", "", "Create playlist",
                "Playlist name", false, imp,
                new NewPlaylistSheet.Done() {
                    @Override public void onName(String name) {
                        LocalPlaylists.Playlist p = LocalPlaylists.create(DialActivity.this, name);
                        if (p != null && first != null) {
                            List<Song> one = new ArrayList<Song>();
                            one.add(first);
                            LocalPlaylists.add(DialActivity.this, p.id, one);
                            Notice.show(DialActivity.this, "Song added to playlist");
                        }
                        refreshPlaylists();
                    }
                });
    }

    private void renamePlaylist(final PlaylistsPage.Card c) {
        NewPlaylistSheet.show(this, accent, "Rename playlist", "Saved on this device", c.title, "Save",
                new NewPlaylistSheet.Done() {
                    @Override public void onName(String name) {
                        LocalPlaylists.rename(DialActivity.this, c.id, name);
                        if (drill != null && drill.type == Item.PLAYLIST && c.id.equals(drill.key)) drill.title = name.trim();
                        refreshPlaylists();
                        if (localPl != null && c.id.equals(localPl.key) && detail != null) detail.refreshLocal();
                    }
                });
    }

    private void deletePlaylist(final PlaylistsPage.Card c) {
        DialOriginalDialog.confirm(this, "Delete playlist?", "“" + c.title + "” will be removed from this device.",
                "Delete", new Runnable() {
                    @Override public void run() {
                        boolean open = localPl != null && c.id.equals(localPl.key);
                        LocalPlaylists.delete(DialActivity.this, c.id);
                        refreshPlaylists();
                        if (open && detail != null) detail.back();
                        Notice.show(DialActivity.this, "Playlist deleted");
                    }
                });
    }

    /** "Add to playlist" on a song: pick one of yours, or make a new one. */
    private void addToPlaylist(final Song song) {
        final List<LocalPlaylists.Playlist> mine = LocalPlaylists.all(this, repo);
        if (mine.isEmpty()) {
            newPlaylist(song);
            return;
        }
        String[] labels = new String[mine.size() + 1];
        int[] icons = new int[mine.size() + 1];
        labels[0] = "New playlist";
        icons[0] = R.drawable.ic_plus;
        for (int i = 0; i < mine.size(); i++) {
            labels[i + 1] = mine.get(i).name;
            icons[i + 1] = R.drawable.ic_playlist_add;
        }
        View anchor = menuAnchor != null && menuAnchor.isShown() ? menuAnchor : root;
        GlassMenu.show(this, anchor, labels, icons, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                if (i == 0) { newPlaylist(song); return; }
                LocalPlaylists.Playlist p = mine.get(i - 1);
                List<Song> one = new ArrayList<Song>();
                one.add(song);
                int n = LocalPlaylists.add(DialActivity.this, p.id, one);
                Notice.show(DialActivity.this, n > 0 ? "Song added to playlist" : "Already in this playlist");
                refreshPlaylists();
            }
        });
    }

    // ------------------------------------------------------------ library

    private Item favsItem() {
        Item f = new Item();
        f.type = Item.FAVS;
        f.key = "favs";
        f.title = "Favorites";
        f.sub = "";
        return f;
    }

    private Item historyItem() {
        Item f = new Item();
        f.type = Item.HISTORY;
        f.key = "history";
        f.title = "History";
        f.sub = "";
        return f;
    }

    /** The songs of a list, narrowed to what plays without a connection when "Offline only" is on. */
    private List<Song> songsFor(Item it) {
        return offlineOnly(songsForRaw(it));
    }

    /** True when the song plays with no connection: a file on the phone, or a saved download. */
    private boolean availableOffline(Song s) {
        if (s == null) return false;
        if (!s.remote) return s.uri == null || !"https".equals(s.uri.getScheme());
        if (s.videoId == null) return false;
        DownloadStore.Entry de = DownloadStore.get(s.videoId);
        return de != null && de.state == DownloadStore.DONE;
    }

    private List<Song> offlineOnly(List<Song> in) {
        if (in == null || !AppSettings.flag(this, "offline_only", false)) return in;
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < in.size(); i++) if (availableOffline(in.get(i))) out.add(in.get(i));
        return out;
    }

    private List<Song> songsForRaw(Item it) {
        if (it.type == Item.SMART) return SmartLists.songs(this, it.key);
        if (it.type == Item.SPOTIFY) {
            List<Song> l = spSongs.get(it.key);
            return l == null ? new ArrayList<Song>() : l;
        }
        if (it.type == Item.YTLIB) {
            List<Song> l = ytSongs.get(it.key);
            return l == null ? new ArrayList<Song>() : l;
        }
        if (it.type == Item.PLAYLIST) {
            LocalPlaylists.Playlist pl = LocalPlaylists.get(this, it.key, repo);
            return pl == null ? new ArrayList<Song>() : pl.songs;
        }
        if (it.type == Item.HISTORY) {
            List<Song> out = new ArrayList<Song>();
            List<Long> ids = Prefs.recents(this);
            for (int i = 0; i < ids.size(); i++) {
                Song s = repo.byId(ids.get(i).longValue());
                if (s != null && !out.contains(s)) out.add(s);
            }
            return out;
        }
        if (it.type == Item.FAVS) {
            List<Song> out = new ArrayList<Song>();
            List<Long> ids = Prefs.favs(this);
            for (int i = 0; i < ids.size(); i++) {
                Song s = repo.byId(ids.get(i).longValue());
                if (s != null) out.add(s);
            }
            return out;
        }
        return repo.songsOf(it);
    }

    private void setupLibrary() {
        libHeader = findViewById(R.id.lib_header);
        fabShuffle = findViewById(R.id.fab_shuffle);
        libBack = findViewById(R.id.lib_back);
        libTitle = (TextView) findViewById(R.id.lib_title);
        Fonts.apply(libTitle, Fonts.pageTitle(this));
        libCount = (TextView) findViewById(R.id.lib_count);
        libCountRow = findViewById(R.id.lib_count_row);
        libHomeScroll = findViewById(R.id.lib_home_scroll);
        libSubView = findViewById(R.id.lib_sub);
        libList = (RecyclerView) findViewById(R.id.lib_list);
        if (libHomeScroll instanceof IosScrollView) ((IosScrollView) libHomeScroll).setOverScrollMode(View.OVER_SCROLL_NEVER);

        libList.setLayoutManager(new LinearLayoutManager(this));
        libAdapter = new RowAdapter(this, false, rowHost);
        libList.setAdapter(libAdapter);

        libHome = new LibraryHome(this, (LinearLayout) findViewById(R.id.lib_home_feed), libHost);

        // The A-Z strip down the edge of the lists.
        libIndex = new AlphaIndexView(this);
        FrameLayout.LayoutParams ip = new FrameLayout.LayoutParams(dp(18), -1, android.view.Gravity.END);
        ip.topMargin = dp(40);
        ip.bottomMargin = dp(60);
        ip.rightMargin = dp(2);
        ((FrameLayout) findViewById(R.id.lib_body)).addView(libIndex, ip);
        libIndex.setVisibility(View.GONE);
        libIndex.setOnLetter(new AlphaIndexView.OnLetter() {
            @Override public void onLetter(char letter) { jumpToLetter(letter); }
        });

        libBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                libSlide(false, new Runnable() {
                    @Override public void run() {
                        if (drill != null) leaveDrill();
                        else { libSub = false; showLibrary(); }
                    }
                });
            }
        });
        fabShuffle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                shufflePlay(songsIn(libAdapter));
            }
        });
        showLibrary();
    }

    private final LibraryHome.Host libHost = new LibraryHome.Host() {
        @Override public int accent() { return accent; }
        @Override public Song current() { return hub.current(); }
        @Override public void open(Item it, View from) {
            if (it.entity != null || it.card != null) { launchFrom(from); openRemote(it); }
            else openDrill(it);
        }
        @Override public void play(List<Song> songs, int index) { hub.setShuffle(false); hub.playList(songs, index); }
        @Override public void songMenu(Song s, View anchor) { heldNext = true; rowMenu(Item.of(s), anchor); heldNext = false; }
        @Override public void itemMenu(Item it, View anchor) { heldNext = true; rowMenu(it, anchor); heldNext = false; }
        @Override public Item playlistItem(String id, String name) { return DialActivity.this.playlistItem(id, name); }
        @Override public void openPlaylists() { plFromLibrary = true; tabSlide = 1; showTab(T_PLAYLISTS); syncPlBack(); }
        @Override public void openArtists() { libSlide(true, new Runnable() { @Override public void run() { libMode = 1; libSub = true; showLibrary(); } }); }
        @Override public void openAlbums() { libSlide(true, new Runnable() { @Override public void run() { libMode = 2; libSub = true; showLibrary(); } }); }
        @Override public void openSongs() { libSlide(true, new Runnable() { @Override public void run() { libMode = 0; libSub = true; showLibrary(); } }); }
        @Override public void openSpotify() { spotifyPage.open(); }
    };

    /** The Library's "..." menu. */
    private void libraryMenu(View anchor) {
        final boolean off = AppSettings.flag(this, "offline_only", false);
        String[] labels = {"History", off ? "Show all songs" : "Offline only", "Refresh", "Time machine"};
        int[] icons = {R.drawable.ic_clock, R.drawable.ic_phone, R.drawable.ic_retry, R.drawable.ic_history};
        GlassMenu.show(this, anchor, labels, icons, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                if (i == 3) TimeMachine.show(DialActivity.this, hub);
                else if (i == 0) openDrill(historyItem());
                else if (i == 1) {
                    AppSettings.setFlag(DialActivity.this, "offline_only", !off);
                    Notice.show(DialActivity.this, !off ? "Showing songs saved on this phone" : "Showing all songs");
                    refreshLists();
                } else { libHome.refresh(true); libHomeScroll.scrollTo(0, 0); }
            }
        });
    }

    /** A list setting changed (Offline only, "Don't recommend"): the open pages and the Library home read their songs again. */
    private void refreshLists() {
        if (detail != null) detail.refreshLocal();
        libHome.refresh(true);
        if (drill != null || libSub) showLibrary();
    }

    private void afterHide() {
        libHome.refresh(true);
        if (detail != null) detail.refreshLocal();
    }

    /** The first row at or after [letter] in the list: '#' is everything that does not start with a letter. */
    private void jumpToLetter(char letter) {
        List<Item> items = libAdapter.items();
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            String t = items.get(i).title;
            char c = t == null || t.length() == 0 ? '#' : Character.toUpperCase(t.charAt(0));
            if (!(c >= 'A' && c <= 'Z')) c = '#';
            if (c >= letter) { at = i; break; }
        }
        if (at < 0) at = items.size() - 1;
        if (at >= 0 && libList.getLayoutManager() instanceof LinearLayoutManager) {
            ((LinearLayoutManager) libList.getLayoutManager()).scrollToPositionWithOffset(at, 0);
        }
    }

    private void showLibrary() {
        boolean top = drill == null;
        boolean home = top && !libSub;
        boolean sub = top && libSub;
        libBack.setVisibility(home ? View.GONE : View.VISIBLE);
        findViewById(R.id.lib_mark).setVisibility(home ? View.VISIBLE : View.GONE);
        libTitle.setVisibility(sub ? View.GONE : View.VISIBLE);
        libTitle.setText(home ? "Library" : (drill == null ? "" : drill.title));
        libTitle.setTextSize(home ? 32 : 24);
        findViewById(R.id.lib_tabs_slot).setVisibility(sub ? View.VISIBLE : View.GONE);
        findViewById(R.id.lib_pill_wrap).setVisibility(home ? View.VISIBLE : View.GONE);
        findViewById(R.id.lib_account_wrap).setVisibility(home ? View.GONE : View.VISIBLE);
        libHomeScroll.setVisibility(home ? View.VISIBLE : View.GONE);
        libSubView.setVisibility(home ? View.GONE : View.VISIBLE);
        if (libTabPill != null) { libTabPill.setAccent(accent); libTabPill.select(libMode, sub); }
        if (home) {
            libHome.refresh(false);
            fabShuffle.setVisibility(View.GONE);
            libIndex.setVisibility(View.GONE);
            return;
        }
        List<Item> items = new ArrayList<Item>();
        if (top) {
            if (libMode == 0) {
                for (int i = 0; i < repo.songs.size(); i++) items.add(Item.of(repo.songs.get(i)));
            } else if (libMode == 1) {
                items.addAll(repo.artists);
            } else {
                items.addAll(repo.albums);
            }
        } else {
            List<Song> l = songsFor(drill);
            for (int i = 0; i < l.size(); i++) items.add(Item.of(l.get(i)));
        }
        libAdapter.setItems(items);
        libList.scrollToPosition(0);
        boolean songsShown = !top || libMode == 0;
        fabShuffle.setVisibility(songsShown && !items.isEmpty() ? View.VISIBLE : View.GONE);
        libCountRow.setVisibility(sub ? View.VISIBLE : View.GONE);
        if (sub) {
            int n = items.size();
            libCount.setText(n + (libMode == 0 ? (n == 1 ? " song" : " songs") : libMode == 1 ? (n == 1 ? " artist" : " artists") : (n == 1 ? " album" : " albums")));
        }
        boolean index = sub && items.size() >= 20;
        libIndex.setVisibility(index ? View.VISIBLE : View.GONE);
        libList.setPadding(libList.getPaddingLeft(), libList.getPaddingTop(), index ? dp(14) : 0, libList.getPaddingBottom());
        Song cur = hub.current();
        libAdapter.setPlaying(cur == null ? -1 : cur.id, -1);
    }

    /** The playlist of yours that is open on the detail page (null when none is). */
    private Item localPl;

    private void openLocalPlaylistPage(final Item it) {
        localPl = it;
        final PlaylistsPage.Card card = new PlaylistsPage.Card();
        card.kind = PlaylistsPage.LOCAL;
        card.id = it.key;
        card.title = it.title;
        detail.openLocalPlaylist(it.key, it.title, new DetailPage.LocalSource() {
            @Override public List<Song> songs() {
                LocalPlaylists.Playlist pl = LocalPlaylists.get(DialActivity.this, card.id, repo);
                if (pl == null) return new ArrayList<Song>();
                return offlineOnly(pl.songs);
            }
            @Override public String name() {
                LocalPlaylists.Playlist pl = LocalPlaylists.get(DialActivity.this, card.id, repo);
                return pl == null ? card.title : pl.name;
            }
            @Override public void rename() {
                LocalPlaylists.Playlist pl = LocalPlaylists.get(DialActivity.this, card.id, repo);
                if (pl != null) card.title = pl.name;
                renamePlaylist(card);
            }
            @Override public void delete() {
                LocalPlaylists.Playlist pl = LocalPlaylists.get(DialActivity.this, card.id, repo);
                if (pl != null) card.title = pl.name;
                deletePlaylist(card);
            }
        }, new Runnable() {
            @Override public void run() { if (localPl == it) localPl = null; }
        });
    }

    /** The list that is open on a detail page (Favorites, History, Liked songs, a library list, a local album or artist). */
    private Item listPl;

    /**
     * Favorites, History, Liked songs, a YouTube Music library list, and a local album or artist open on the same
     * page the YouTube playlists get, as a layer over the tab they were opened from: Back (and the back swipe)
     * closes just that layer, so the Playlists tab, or the page it was opened from, is still there.
     */
    private void openListPage(final Item it) {
        final Item prev = listPl;
        listPl = it;
        final String key = it.type == Item.FAVS ? "favs" : it.type == Item.HISTORY ? "history"
                : it.type == Item.SMART ? "smart:" + it.key
                : it.type == Item.YTLIB ? it.key : it.type == Item.ALBUM ? "album:" + it.key : "artist:" + it.key;
        detail.openLocalPlaylist(key, it.title, new DetailPage.ListSource() {
            @Override public List<Song> songs() { return new ArrayList<Song>(songsFor(it)); }
            @Override public String name() { return it.title; }
            @Override public void rename() { }
            @Override public void delete() { }
            @Override public String credit() {
                if (it.type == Item.YTLIB) return "YouTube Music";
                if (it.sub != null && it.sub.length() > 0 && (it.type == Item.ALBUM || it.type == Item.ARTIST)) return it.sub;
                return "On this device";
            }
            @Override public String cover() { return null; }
            @Override public boolean inSpeedDial() { return false; }
            @Override public void toggleSpeedDial() { }
            @Override public boolean loading() { return it.type == Item.YTLIB && !ytSongs.containsKey(it.key); }
            @Override public String empty() {
                if (it.type == Item.FAVS) return "No favorites yet.\nTap the heart on any song.";
                if (it.type == Item.HISTORY) return "Nothing played yet.";
                if (it.type == Item.SMART) return SmartLists.empty(it.key);
                if (AppSettings.flag(DialActivity.this, "offline_only", false)) return "Nothing here is saved on this phone.\nTurn off Offline only in the Library menu to see all songs.";
                return "No songs here.";
            }
            @Override public String kind() { return it.type == Item.ALBUM ? "Album" : it.type == Item.ARTIST ? "Artist" : "Playlist"; }
        }, new Runnable() {
            @Override public void run() { if (listPl == it) listPl = prev; }
        });
    }

    private void openDrill(final Item it) {
        if (it != null && it.type == Item.PLAYLIST && detail != null) {
            openLocalPlaylistPage(it);
            return;
        }
        // Every list now has the big-cover page; a device album or artist opened from a page is a layer over it,
        // so Back returns to that page.
        if (it != null && detail != null && (it.type == Item.FAVS || it.type == Item.HISTORY || it.type == Item.YTLIB || it.type == Item.SMART
                || it.type == Item.ALBUM || it.type == Item.ARTIST)) {
            openListPage(it);
            return;
        }
        drillOrigin = tab;
        if (tab == T_LIB) {
            libSlide(true, new Runnable() { @Override public void run() { drill = it; showLibrary(); } });
        } else {
            drill = it;
            showLibrary();
        }
        showTab(T_LIB);
    }

    private void leaveDrill() {
        int origin = drillOrigin;
        boolean wasSpotify = drill != null && drill.type == Item.SPOTIFY;
        if (wasSpotify && spJob != null) { spJob.cancel(); spJob = null; }
        drill = null;
        showLibrary();
        if (origin != T_LIB) showTab(origin);
        // Back from a Spotify playlist lands on the Spotify list it was opened from.
        if (wasSpotify) spotifyPage.open();
    }

    private List<Song> songsIn(RowAdapter ad) {
        List<Song> out = new ArrayList<Song>();
        List<Item> items = ad.items();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).type == Item.SONG && items.get(i).art != null) out.add(items.get(i).art);
        }
        return out;
    }

    private void rowClicked(Item item) {
        if (item.type == Item.SONG) {
            RowAdapter ad = tab == T_SEARCH ? searchAdapter : libAdapter;
            List<Song> list = new ArrayList<Song>();
            int idx = 0;
            List<Item> items = ad.items();
            for (int i = 0; i < items.size(); i++) {
                Item o = items.get(i);
                if (o.type == Item.SONG && o.art != null) {
                    if (o == item) idx = list.size();
                    list.add(o.art);
                }
            }
            hideKeyboard();
            hub.playList(list, idx);
        } else {
            hideKeyboard();
            openDrill(item);
        }
    }

    /** Set while a held item's menu is being built: the item lifts and the menu hangs off it. */
    private boolean heldNext;

    /** The whole card a playlist's cover sits in (cover, title, line under it): that is what lifts. */
    private static View tileOf(View cover) {
        return cover.getParent() instanceof View ? (View) cover.getParent() : cover;
    }

    private void rowMenu(final Item it, View anchor) {
        itemMenu(it, anchor, false, false);
    }

    /**
     * Dial's menu for a song, artist, album or playlist: the picture beside the name on top, quick tiles
     * (favorite, share) for a song, then the rows, and "Go to" set apart under a hairline.
     */
    private void itemMenu(final Item it, View anchor, boolean dialTile, boolean pinnedTile) {
        menuAnchor = anchor;
        if (menuFromPlayer && it.type == Item.SONG && it.art != null && !it.art.episode) {
            playerMenu(it, anchor);
            return;
        }
        boolean pinned = Prefs.isPinned(this, Item.typeName(it.type), it.key);
        final List<Integer> acts = new ArrayList<Integer>();
        List<String> labels = new ArrayList<String>();
        List<Integer> icons = new ArrayList<Integer>();
        List<String> descs = new ArrayList<String>();
        List<Boolean> gaps = new ArrayList<Boolean>();
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.title = it.title;
        sp.art = it.art;
        sp.round = it.type == Item.ARTIST;
        if ((heldNext || GlassMenu.holdNext) && anchor != null && anchor.getWidth() > 0) { sp.held = anchor; }
        heldNext = false; GlassMenu.holdNext = false;
        if (it.type == Item.SONG) sp.sub = it.art == null ? "" : it.art.artist;
        else if (it.sub != null && it.sub.length() > 0) sp.sub = it.sub;
        else sp.sub = it.type == Item.ARTIST ? "Artist" : "Album";

        List<String> ql = new ArrayList<String>();
        List<Integer> qi = new ArrayList<Integer>();
        if (it.type == Item.SONG && it.art != null) {
            boolean fav = Prefs.isFav(this, it.art.id);
            boolean ep = it.art.episode;
            acts.add(A_FAV);
            ql.add(ep ? (fav ? "Liked" : "Like") : (fav ? "Unfavorite" : "Favorite"));
            qi.add(fav ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up);
            if (ep) {
                acts.add(A_DISLIKE);
                ql.add("Dislike");
                qi.add(R.drawable.ic_thumb_down);
            }
            acts.add(A_SHARE);
            ql.add("Share");
            qi.add(R.drawable.ic_share);
        }

        boolean artist = it.type == Item.ARTIST;
        if (it.type == Item.SONG && it.art != null && it.art.episode) {
            addRow(A_ADD_PL, "Add to playlist", R.drawable.ic_playlist_add, null, false, acts, labels, icons, descs, gaps);
            if (it.art.remote && it.art.videoId != null) {
                DownloadStore.Entry de = DownloadStore.get(it.art.videoId);
                String dlLabel = "Download";
                int dlIcon = R.drawable.ic_download;
                if (de != null && de.state == DownloadStore.DONE) { dlLabel = "Remove download"; dlIcon = R.drawable.ic_trash; }
                else if (de != null && (de.state == DownloadStore.ACTIVE || de.state == DownloadStore.QUEUED)) { dlLabel = "Cancel download"; dlIcon = R.drawable.ic_close; }
                else if (de != null) { dlLabel = "Resume download"; }
                addRow(A_DOWNLOAD, dlLabel, dlIcon, null, false, acts, labels, icons, descs, gaps);
            }
            addRow(A_NEXT, "Play next", R.drawable.ic_play_next, null, false, acts, labels, icons, descs, gaps);
            addRow(A_QUEUE, "Add to queue", R.drawable.ic_add_queue, null, false, acts, labels, icons, descs, gaps);
        } else if (it.type == Item.SONG) {
            if (menuFromPlayer) addRow(A_CLIP, playerUi.clipOn() ? "Convert to audio" : "Convert to video",
                    R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
            addRow(A_RADIO, "Start radio", R.drawable.ic_radio, null, false, acts, labels, icons, descs, gaps);
            addRow(A_NEXT, "Play next", R.drawable.ic_play_next, null, false, acts, labels, icons, descs, gaps);
            addRow(A_QUEUE, "Add to queue", R.drawable.ic_add_queue, null, false, acts, labels, icons, descs, gaps);
            addRow(A_ADD_PL, "Add to playlist", R.drawable.ic_playlist_add, null, false, acts, labels, icons, descs, gaps);
            if (it.art != null && it.art.remote && it.art.videoId != null) {
                addRow(A_WATCH, "Watch video", R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
            }
            if (it.art != null && it.art.remote && it.art.videoId != null) {
                DownloadStore.Entry de = DownloadStore.get(it.art.videoId);
                String dlLabel = "Download";
                int dlIcon = R.drawable.ic_download;
                if (de != null && de.state == DownloadStore.DONE) { dlLabel = "Remove download"; dlIcon = R.drawable.ic_trash; }
                else if (de != null && (de.state == DownloadStore.ACTIVE || de.state == DownloadStore.QUEUED)) { dlLabel = "Cancel download"; dlIcon = R.drawable.ic_close; }
                else if (de != null) { dlLabel = "Resume download"; }
                addRow(A_DOWNLOAD, dlLabel, dlIcon, null, false, acts, labels, icons, descs, gaps);
            }
            if (localPl != null && listPl == null && detail != null && detail.isOpen() && it.art != null) {
                addRow(A_REMOVE_PL, "Remove from playlist", R.drawable.ic_close, null, false, acts, labels, icons, descs, gaps);
            }
        } else if (artist) {
            addRow(A_OPEN, "Open artist", R.drawable.ic_chevron_right, null, false, acts, labels, icons, descs, gaps);
            addRow(A_SHUFFLE, "Shuffle", R.drawable.ic_shuffle, null, false, acts, labels, icons, descs, gaps);
            addRow(A_RADIO, "Start radio", R.drawable.ic_radio, null, false, acts, labels, icons, descs, gaps);
        } else {
            addRow(A_PLAY, "Play", R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
            addRow(A_SHUFFLE, "Shuffle", R.drawable.ic_shuffle, null, false, acts, labels, icons, descs, gaps);
            addRow(A_RADIO, "Start radio", R.drawable.ic_radio, null, false, acts, labels, icons, descs, gaps);
            addRow(A_NEXT, "Play next", R.drawable.ic_play_next, null, false, acts, labels, icons, descs, gaps);
            addRow(A_QUEUE, "Add to queue", R.drawable.ic_add_queue, null, false, acts, labels, icons, descs, gaps);
            if (it.entity != null || it.card != null || it.type == Item.PLAYLIST || it.type == Item.FAVS || it.type == Item.HISTORY) {
                addRow(A_DOWNLOAD_ALL, "Download all", R.drawable.ic_download, null, false, acts, labels, icons, descs, gaps);
            }
        }
        if (it.type == Item.ARTIST || it.type == Item.PLAYLIST || (it.type != Item.SONG && it.type != Item.FAVS && it.type != Item.HISTORY))
            addRow(A_SHARE, "Share", R.drawable.ic_share, null, false, acts, labels, icons, descs, gaps);
        if (dialTile && pinnedTile) addRow(A_MOVE, "Move", R.drawable.ic_move, null, false, acts, labels, icons, descs, gaps);
        addRow(A_PIN, pinned ? "Remove from speed dial" : "Add to speed dial", pinned ? R.drawable.ic_unpin : R.drawable.ic_pin,
                null, false, acts, labels, icons, descs, gaps);
        if (it.type == Item.SONG && it.art != null) {
            // Where the song leads, set apart as in Dial: the album and the artist named under each row.
            boolean first = true;
            if (!it.art.remote && it.art.albumId > 0 && it.art.album != null) {
                addRow(A_OPEN_ALBUM, "Open album", R.drawable.ic_library_lines, it.art.album, first, acts, labels, icons, descs, gaps);
                first = false;
            } else if (it.art.remote && it.art.videoId != null) {
                String al = it.art.album != null && it.art.album.length() > 0 && !"YouTube Music".equals(it.art.album) ? it.art.album : null;
                addRow(A_OPEN_ALBUM, "Open album", R.drawable.ic_library_lines, al, first, acts, labels, icons, descs, gaps);
                first = false;
            }
            if (it.art.artist != null && it.art.artist.length() > 0) {
                addRow(A_OPEN_ARTIST, "Open artist", R.drawable.ic_person, it.art.artist, first, acts, labels, icons, descs, gaps);
                first = false;
            }
            addRow(A_INFO, it.art.episode ? "Info" : "Song info", it.art.episode ? R.drawable.ic_info : R.drawable.ic_note, null, first, acts, labels, icons, descs, gaps);
            if (!it.art.remote && !it.art.episode) {
                addRow(A_EDIT_TAGS, "Edit tags", R.drawable.ic_edit, null, false, acts, labels, icons, descs, gaps);
            }
            if (it.art.remote && !it.art.episode && it.art.videoId != null) {
                addRow(A_FIXES, "Song fixes", R.drawable.ic_set_tool, null, false, acts, labels, icons, descs, gaps);
            }
        }
        if (it.type == Item.SONG && it.art != null && !it.art.episode) {
            addRow(A_HIDE, "Don't recommend", R.drawable.ic_fix_hide, null, true, acts, labels, icons, descs, gaps);
            if (it.art.artist != null && it.art.artist.length() > 0 && !"Unknown artist".equals(it.art.artist)) {
                addRow(A_HIDE_ARTIST, "Don't recommend artist", R.drawable.ic_fix_hide, it.art.artist, false, acts, labels, icons, descs, gaps);
            }
        } else if (artist && it.title != null && it.title.length() > 0 && !"Unknown artist".equals(it.title)) {
            addRow(A_HIDE_ARTIST, "Don't recommend", R.drawable.ic_fix_hide, null, true, acts, labels, icons, descs, gaps);
        }
        sp.quickLabels = ql.toArray(new String[ql.size()]);
        sp.quickIcons = toInts(qi);
        sp.labels = labels.toArray(new String[labels.size()]);
        sp.icons = toInts(icons);
        sp.descs = descs.toArray(new String[descs.size()]);
        sp.gapBefore = new boolean[gaps.size()];
        for (int i = 0; i < sp.gapBefore.length; i++) sp.gapBefore[i] = gaps.get(i).booleanValue();
        GlassMenu.show(this, anchor, sp, new GlassMenu.Pick() {
            @Override
            public void onPick(int i) {
                doAction(acts.get(i).intValue(), it);
            }
        });
    }

    private static final android.os.Handler SLEEP = new android.os.Handler(android.os.Looper.getMainLooper());
    private static Runnable sleepStop;

    /** The player's "..." menu, in the original's order: Like, Artist, Album, then the rows by group. */
    private void playerMenu(final Item it, final View anchor) {
        final Song s = it.art;
        final List<Integer> acts = new ArrayList<Integer>();
        List<String> labels = new ArrayList<String>();
        List<Integer> icons = new ArrayList<Integer>();
        List<String> descs = new ArrayList<String>();
        List<Boolean> gaps = new ArrayList<Boolean>();
        boolean fav = Prefs.isFav(this, s.id);
        final boolean online = s.remote && s.videoId != null;
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.rim = playerUi.menuRim();
        sp.quickLabels = new String[]{fav ? "Liked" : "Like", "Artist", "Album"};
        sp.quickIcons = new int[]{fav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline,
                R.drawable.ic_person, R.drawable.ic_album};
        acts.add(A_FAV);
        acts.add(A_OPEN_ARTIST);
        acts.add(A_OPEN_ALBUM);
        if (online) addRow(A_SOURCE, "Choose audio source", R.drawable.ic_swap_source, null, true, acts, labels, icons, descs, gaps);
        // a song on the phone has no Song fixes page, so its video switch stays here
        if (!online) addRow(A_CLIP, playerUi.clipOn() ? "Convert to audio" : "Convert to video", R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
        addRow(A_ADD_PL, "Add to playlist", R.drawable.ic_playlist_add, null, true, acts, labels, icons, descs, gaps);
        if (online) addRow(A_LIBRARY, "Add to library", R.drawable.ic_library_add, null, false, acts, labels, icons, descs, gaps);
        boolean first = true;
        if (online) {
            DownloadStore.Entry de = DownloadStore.get(s.videoId);
            String dl = de == null ? "Download" : de.state == DownloadStore.DONE ? "Remove download"
                    : de.state == DownloadStore.ACTIVE || de.state == DownloadStore.QUEUED ? "Cancel download" : "Resume download";
            addRow(A_DOWNLOAD, dl, R.drawable.ic_download, null, true, acts, labels, icons, descs, gaps);
            first = false;
        }
        if (online) addRow(A_UNCACHE, "Remove from cache", R.drawable.ic_delete_sweep, null, false, acts, labels, icons, descs, gaps);
        boolean pinned = Prefs.isPinned(this, Item.typeName(it.type), it.key);
        addRow(A_RADIO, "Start radio", R.drawable.ic_radio, null, first, acts, labels, icons, descs, gaps);
        addRow(A_MIX, "AI Mix (beta)", R.drawable.ic_ai_mix, null, false, acts, labels, icons, descs, gaps);
        addRow(A_NEXT, "Play next", R.drawable.ic_play_next, null, false, acts, labels, icons, descs, gaps);
        addRow(A_QUEUE, "Add to queue", R.drawable.ic_add_queue, null, false, acts, labels, icons, descs, gaps);
        addRow(A_PIN, pinned ? "Remove from speed dial" : "Add to speed dial", pinned ? R.drawable.ic_unpin : R.drawable.ic_pin, null, false, acts, labels, icons, descs, gaps);
        addRow(A_DISLIKE, "Dislike", R.drawable.ic_thumb_down, null, true, acts, labels, icons, descs, gaps);
        addRow(A_SHARE, "Share", R.drawable.ic_share, null, false, acts, labels, icons, descs, gaps);
        addRow(A_INFO, "Song Info", R.drawable.ic_info, null, false, acts, labels, icons, descs, gaps);
        addRow(A_SLEEP, sleepStop == null ? "Sleep timer" : "Sleep timer (on)", R.drawable.ic_sleep, null, false, acts, labels, icons, descs, gaps);
        addRow(A_REVIEWS, "Ratings & reviews", R.drawable.ic_heart_outline, null, false, acts, labels, icons, descs, gaps);
        addRow(A_FX, "Audio Effects", R.drawable.ic_graphic_eq, null, false, acts, labels, icons, descs, gaps);
        addRow(A_OFFSET, "Lyrics offset", R.drawable.ic_tune, null, false, acts, labels, icons, descs, gaps);
        if (online) addRow(A_FIXES, "Song fixes", R.drawable.ic_set_tool, null, false, acts, labels, icons, descs, gaps);
        sp.labels = labels.toArray(new String[labels.size()]);
        sp.icons = toInts(icons);
        sp.descs = descs.toArray(new String[descs.size()]);
        sp.gapBefore = new boolean[gaps.size()];
        for (int i = 0; i < sp.gapBefore.length; i++) sp.gapBefore[i] = gaps.get(i).booleanValue();
        GlassMenu.show(this, anchor, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                int a = acts.get(i).intValue();
                if (a == A_REVIEWS) ReviewsScreen.open(DialActivity.this, s);
                else if (a == A_SLEEP) sleepMenu(anchor);
                else if (a == A_SOURCE) sourceMenu(s, anchor);
                else if (a == A_LIBRARY) YtStore.keep(Item.of(s));
                else if (a == A_UNCACHE) forgetCached(s);
                else if (a == A_MIX) hub.toggleFade();
                else if (a == A_FX) audioEffects();
                else if (a == A_OFFSET) offsetMenu(s, anchor);
                else doAction(a, it);
            }
        });
    }

    private void sourceMenu(final Song s, final View anchor) {
        YtMusic.searchAsync(s.artist + " " + s.title, new YtMusic.SearchCb() {
            @Override public void onResult(final List<Song> list) {
                if (hub.current() == null || hub.current().id != s.id || list.isEmpty()) return;
                String[] names = new String[Math.min(6, list.size())];
                for (int i = 0; i < names.length; i++) names[i] = list.get(i).title + " - " + list.get(i).artist;
                GlassMenu.showChoice(DialActivity.this, anchor, names, -1, new GlassMenu.Pick() {
                    @Override public void onPick(int i) { hub.replaceCurrent(list.get(i)); }
                });
            }
            @Override public void onError(Exception e) { Notice.show(DialActivity.this, "Couldn't search for sources"); }
        });
    }

    /** Drops what is saved about this song's streams: the resolved link and the video match. */
    private void forgetCached(Song s) {
        YtMusic.forget("https://www.youtube.com/watch?v=" + s.videoId);
        YtMusic.forget("https://music.youtube.com/watch?v=" + s.videoId);
        getSharedPreferences("song_clips_v3", 0).edit().remove("" + s.id).apply();
    }

    private void audioEffects() {
        try {
            android.content.Intent in = new android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL);
            in.putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, getPackageName());
            startActivityForResult(in, 7021);
        } catch (Exception e) {
            Notice.show(this, "This phone has no audio effects panel");
        }
    }

    private void offsetMenu(final Song s, View anchor) {
        final int[] ms = {-1000, -500, -250, 0, 250, 500, 1000};
        int now = getSharedPreferences("lyric_offset", 0).getInt("" + s.id, 0), sel = 3;
        for (int i = 0; i < ms.length; i++) if (ms[i] == now) sel = i;
        GlassMenu.showChoice(this, anchor, new String[]{"-1.0 s", "-0.5 s", "-0.25 s", "0 s", "+0.25 s", "+0.5 s", "+1.0 s"}, sel, new GlassMenu.Pick() {
            @Override public void onPick(int i) { getSharedPreferences("lyric_offset", 0).edit().putInt("" + s.id, ms[i]).apply(); }
        });
    }

    private void sleepMenu(View anchor) {
        final int[] mins = {0, 15, 30, 45, 60};
        GlassMenu.showChoice(this, anchor, new String[]{"Off", "15 minutes", "30 minutes", "45 minutes", "1 hour"}, -1, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                if (sleepStop != null) SLEEP.removeCallbacks(sleepStop);
                sleepStop = null;
                if (mins[i] == 0) return;
                final PlayerHub h = hub;
                sleepStop = new Runnable() {
                    @Override public void run() {
                        sleepStop = null;
                        if (h.isPlaying()) h.toggle();
                    }
                };
                SLEEP.postDelayed(sleepStop, mins[i] * 60000L);
            }
        });
    }

    private static void addRow(int act, String label, int icon, String desc, boolean gap, List<Integer> acts,
                               List<String> labels, List<Integer> icons, List<String> descs, List<Boolean> gaps) {
        acts.add(Integer.valueOf(act));
        labels.add(label);
        icons.add(Integer.valueOf(icon));
        descs.add(desc);
        gaps.add(Boolean.valueOf(gap));
    }

    private static int[] toInts(List<Integer> l) {
        int[] out = new int[l.size()];
        for (int i = 0; i < out.length; i++) out[i] = l.get(i).intValue();
        return out;
    }

    private interface SongsCb { void onSongs(List<Song> list); }

    /** The songs behind an item: a device list at once, a YouTube artist, album or playlist after it loads. */
    private void loadSongs(final Item it, final SongsCb cb) {
        if (it.type == Item.YTLIB) {
            InnerTube.accountSongsAsync(it.key, new YtMusic.Cb<List<Song>>() {
                @Override public void onResult(List<Song> list) { ytSongs.put(it.key, list); cb.onSongs(list); }
                @Override public void onError(Exception e) { Notice.show(DialActivity.this, "Couldn't load this list"); }
            });
            return;
        }
        if (it.entity == null && it.card == null) {
            cb.onSongs(songsFor(it));
            return;
        }
        if (it.card != null) {
            final YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ALBUM;
            e.name = it.title;
            e.thumb = it.art == null ? null : it.art.thumbUrl;
            e.sub = it.sub;
            InnerTube.albumPlaylistAsync(it.card.browseId, new YtMusic.Cb<String>() {
                @Override public void onResult(String url) { e.url = url; loadEntity(e, cb); }
                @Override public void onError(Exception ex) { loadFailed(); }
            });
            return;
        }
        loadEntity(it.entity, cb);
    }

    private void loadEntity(YtMusic.Entity e, final SongsCb cb) {
        if (e.kind == YtMusic.Entity.ARTIST && (e.url == null || e.url.length() == 0)) {
            YtMusic.findArtistAsync(e.name, new YtMusic.Cb<YtMusic.Entity>() {
                @Override public void onResult(YtMusic.Entity found) { loadEntity(found, cb); }
                @Override public void onError(Exception ex) { loadFailed(); }
            });
        } else if (e.kind == YtMusic.Entity.ALBUM) {
            YtMusic.albumAsync(e, new YtMusic.Cb<YtMusic.AlbumData>() {
                @Override public void onResult(YtMusic.AlbumData d) { cb.onSongs(new ArrayList<Song>(d.tracks)); }
                @Override public void onError(Exception ex) { loadFailed(); }
            });
        } else {
            YtMusic.artistAsync(e, new YtMusic.Cb<YtMusic.ArtistData>() {
                @Override public void onResult(YtMusic.ArtistData d) { cb.onSongs(new ArrayList<Song>(d.songs)); }
                @Override public void onError(Exception ex) { loadFailed(); }
            });
        }
    }

    private void loadFailed() {
        Notice.show(this, "Couldn't load this.");
    }

    /** A radio: the song (or the first of an artist's or album's) and then more like it from YouTube Music. */
    private void startRadio(final Item it) {
        if (it.type == Item.SONG && it.art != null) {
            final Song seed = it.art;
            String q = ((seed.artist == null ? "" : seed.artist) + " " + seed.title).trim();
            YtMusic.searchAsync(q, new YtMusic.SearchCb() {
                @Override public void onResult(List<Song> list) {
                    List<Song> q2 = new ArrayList<Song>();
                    q2.add(seed);
                    for (int i = 0; i < list.size() && q2.size() < 30; i++) {
                        Song o = list.get(i);
                        if (o.videoId != null && seed.videoId != null && o.videoId.equals(seed.videoId)) continue;
                        q2.add(o);
                    }
                    hub.setShuffle(false);
                    hub.playList(q2, 0);
                }
                @Override public void onError(Exception ex) { loadFailed(); }
            });
            return;
        }
        loadSongs(it, new SongsCb() {
            @Override public void onSongs(List<Song> list) { shufflePlay(list); }
        });
    }

    private void shareItem(Item it) {
        final String text;
        if (it.type == Item.SONG) {
            if (it.art == null) return;
            Song s = it.art;
            String t = s.title + (s.artist == null || s.artist.length() == 0 ? "" : " \u2013 " + s.artist);
            if (s.remote && s.webUrl != null && s.webUrl.length() > 0) t += "\n" + s.webUrl;
            text = t;
        } else {
            // an album, artist or playlist: its own name, never one of its songs
            text = it.title + (it.sub == null || it.sub.length() == 0 ? "" : " \u2013 " + it.sub);
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, text);
        startActivity(Intent.createChooser(send, "Share"));
    }

    private void songInfo(Item it) {
        if (it.art == null) return;
        InfoDialog.show(this, it.art, curColor == 0 ? 0xFF0A84FF : (curAccent != 0 ? curAccent : ColorUtil.light(curColor)));
    }

    private static final int FIX_MISMATCH = 1, FIX_SYNC = 2, FIX_SEARCH = 3, FIX_TOGGLE = 4, FIX_UNDO = 5,
            FIX_SONG = 6, FIX_INK_ART = 7, FIX_INK_CANVAS = 8, FIX_CLIP = 9, FIX_OWN = 10;

    private static String inkName(int ink) {
        return ink == CanvasStore.INK_LIGHT ? "Light" : ink == CanvasStore.INK_DARK ? "Dark" : "Auto";
    }

    /**
     * The original's "Song fixes" page: the repairs for the playing track's Canvas and audio under a back arrow, then
     * "Controls brightness" (light or dark text over the album art and over the Canvas, each tap stepping Auto, Light,
     * Dark). Every row works on this song only and is kept for good.
     */
    private void songFixes(final Song song, final Item from) {
        final List<Integer> acts = new ArrayList<Integer>();
        List<String> labels = new ArrayList<String>();
        List<Integer> icons = new ArrayList<Integer>();
        List<String> descs = new ArrayList<String>();
        List<Boolean> gaps = new ArrayList<Boolean>();
        boolean off = CanvasStore.disabled(this, song);
        boolean showing = CanvasStore.activeId(this, song) != null;
        if (showing) {
            addRow(FIX_TOGGLE, "Disable canvas", R.drawable.ic_fix_hide, "Hide it for this song", false, acts, labels, icons, descs, gaps);
            addRow(FIX_MISMATCH, "Video doesn't match the song", R.drawable.ic_fix_videocam_off, "Stop using it as this song's Canvas", false, acts, labels, icons, descs, gaps);
            if (!CanvasStore.activeId(this, song).startsWith("file:"))
            addRow(FIX_SYNC, "Canvas is out of sync", R.drawable.ic_fix_sync, "Line it up with the song again", false, acts, labels, icons, descs, gaps);
        } else if (off) {
            addRow(FIX_TOGGLE, "Enable canvas", R.drawable.ic_play, null, false, acts, labels, icons, descs, gaps);
        }
        Song playing = hub.current();
        if (playerUi != null && playing != null && song.videoId.equals(playing.videoId)) {
            boolean on = playerUi.clipOn();
            addRow(FIX_CLIP, on ? "Hide music video" : "Show music video", R.drawable.ic_play,
                    on ? "Back to the cover" : "Loads only when you ask", false, acts, labels, icons, descs, gaps);
        }
        addRow(FIX_OWN, "Video from your phone", R.drawable.ic_fix_movie, "Loops behind the player", false, acts, labels, icons, descs, gaps);
        addRow(FIX_SEARCH, "Search for music video", R.drawable.ic_fix_video, null, false, acts, labels, icons, descs, gaps);
        addRow(FIX_SONG, "Incorrect song version", R.drawable.ic_fix_song, "The audio is the wrong song", false, acts, labels, icons, descs, gaps);
        if (CanvasStore.hasAny(this, song) || SongPicks.has(this, song.videoId)) {
            addRow(FIX_UNDO, "Undo fixes for this song", R.drawable.ic_history, null, false, acts, labels, icons, descs, gaps);
        }
        final int inkFirst = labels.size();
        addRow(FIX_INK_ART, "Over album art", R.drawable.ic_fix_image, null, true, acts, labels, icons, descs, gaps);
        addRow(FIX_INK_CANVAS, "Over Canvas", R.drawable.ic_fix_movie, null, false, acts, labels, icons, descs, gaps);

        final GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.title = "Song fixes";
        sp.sub = (song.title == null ? "" : song.title) + (song.artist == null || song.artist.length() == 0 ? "" : " \u00b7 " + song.artist);
        sp.back = true;
        final View backAnchor = menuAnchor != null && menuAnchor.isShown() ? menuAnchor : root;
        sp.onBack = new Runnable() {
            @Override public void run() {
                if (from == null) return;
                root.post(new Runnable() { @Override public void run() { itemMenu(from, backAnchor, false, false); } });
            }
        };
        sp.labels = labels.toArray(new String[labels.size()]);
        sp.icons = toInts(icons);
        sp.descs = descs.toArray(new String[descs.size()]);
        sp.gapBefore = new boolean[gaps.size()];
        for (int i = 0; i < sp.gapBefore.length; i++) sp.gapBefore[i] = gaps.get(i).booleanValue();
        sp.headings = new String[labels.size()];
        sp.headings[inkFirst] = "Controls brightness";
        sp.values = new String[labels.size()];
        sp.keepOpen = new boolean[labels.size()];
        sp.values[inkFirst] = inkName(CanvasStore.ink(this, song, false));
        sp.values[inkFirst + 1] = inkName(CanvasStore.ink(this, song, true));
        sp.keepOpen[inkFirst] = true;
        sp.keepOpen[inkFirst + 1] = true;
        sp.valueOf = new GlassMenu.ValueOf() {
            @Override public String value(int row) {
                return inkName(CanvasStore.ink(DialActivity.this, song, row != inkFirst));
            }
        };
        View anchor = backAnchor;
        GlassMenu.show(this, anchor, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                int a = acts.get(i).intValue();
                if (a == FIX_INK_ART || a == FIX_INK_CANVAS) {
                    CanvasStore.cycleInk(DialActivity.this, song, a == FIX_INK_CANVAS);
                    if (playerUi != null) playerUi.canvasChanged();
                    return;
                }
                if (a == FIX_CLIP) {
                    playerUi.toggleClip();
                    return;
                }
                if (a == FIX_OWN) {
                    CanvasPick.song = song;
                    CanvasPick.done = new Runnable() {
                        @Override public void run() {
                            // the song's official clip would cover the Canvas
                            if (playerUi != null && playerUi.clipOn()) playerUi.toggleClip();
                            if (playerUi != null) playerUi.canvasChanged();
                        }
                    };
                    startActivity(new Intent(DialActivity.this, CanvasPick.class));
                    return;
                }
                if (a == FIX_SEARCH) {
                    CanvasSheet.show(DialActivity.this, accent, song, new Runnable() {
                        @Override public void run() { if (playerUi != null) playerUi.canvasChanged(); }
                    });
                    return;
                }
                if (a == FIX_SONG) {
                    CanvasSheet.showSongs(DialActivity.this, accent, song, new CanvasSheet.SongPick() {
                        @Override public void onPick(Song picked) {
                            SongPicks.set(DialActivity.this, song.videoId, picked);
                            Song now = hub.current();
                            if (now != null && song.videoId.equals(now.videoId)) hub.replaceCurrent(picked);
                            Notice.show(DialActivity.this, "Playing your song");
                        }
                    }, null);
                    return;
                }
                if (a == FIX_SYNC) {
                    if (playerUi != null) {
                        playerUi.canvasResync(new Runnable() {
                            @Override public void run() { Notice.show(DialActivity.this, "Lining up the Canvas\u2026"); }
                        }, new CanvasPrep.Callback() {
                            @Override public void onDone(Long offsetMs) {
                                Notice.show(DialActivity.this, offsetMs != null ? "Canvas lined up" : "Couldn't line up the Canvas");
                            }
                        });
                    }
                    return;
                }
                if (a == FIX_MISMATCH) {
                    CanvasStore.clearChoice(DialActivity.this, song);
                } else if (a == FIX_TOGGLE) {
                    CanvasStore.setDisabled(DialActivity.this, song, !CanvasStore.disabled(DialActivity.this, song));
                } else if (a == FIX_UNDO) {
                    CanvasStore.undo(DialActivity.this, song);
                    SongPicks.clear(DialActivity.this, song.videoId);
                    Notice.show(DialActivity.this, "Fixes for this song undone");
                }
                if (playerUi != null) playerUi.canvasChanged();
            }
        });
    }

    private void doAction(int action, Item it) {
        if (action == A_HIDE && it.art != null) {
            HideStore.hideSong(this, it.art);
            Notice.show(this, "Won't be recommended");
            afterHide();
            return;
        }
        if (action == A_HIDE_ARTIST) {
            String who = it.type == Item.ARTIST ? it.title : (it.art == null ? null : it.art.artist);
            if (who != null) {
                HideStore.hideArtist(this, who);
                Notice.show(this, "Won't recommend " + who);
                afterHide();
            }
            return;
        }
        if (action == A_PLAY) {
            loadSongs(it, new SongsCb() {
                @Override public void onSongs(List<Song> list) { if (list.isEmpty()) return; hub.setShuffle(false); hub.playList(list, 0); }
            });
        } else if (action == A_SHUFFLE) {
            loadSongs(it, new SongsCb() {
                @Override public void onSongs(List<Song> list) { shufflePlay(list); }
            });
        } else if (action == A_CLIP) {
            playerUi.toggleClip();
        } else if (action == A_WATCH && it.art != null) {
            Song cur = hub.current();
            if (cur == null || cur.videoId == null || !cur.videoId.equals(it.art.videoId)) {
                List<Song> one = new ArrayList<Song>();
                one.add(it.art);
                hub.setShuffle(false);
                hub.playList(one, 0);
            }
            openVideo();
        } else if (action == A_NEXT || action == A_QUEUE) {
            final boolean next = action == A_NEXT;
            if (it.type == Item.SONG && it.art != null) {
                if (next) hub.addNext(it.art); else hub.addLast(it.art);
                Notice.show(this, next ? "Song will play next" : "Song added to queue");
            } else {
                loadSongs(it, new SongsCb() {
                    @Override public void onSongs(List<Song> list) {
                        if (next) { for (int k = list.size() - 1; k >= 0; k--) hub.addNext(list.get(k)); }
                        else { for (int k = 0; k < list.size(); k++) hub.addLast(list.get(k)); }
                        Notice.show(DialActivity.this, next ? "Will play next" : "Added to queue");
                    }
                });
            }
        } else if (action == A_RADIO) {
            startRadio(it);
        } else if (action == A_SHARE) {
            shareItem(it);
        } else if (action == A_INFO) {
            songInfo(it);
        } else if (action == A_FIXES && it.art != null) {
            songFixes(it.art, it);
        } else if (action == A_EDIT_TAGS && it.art != null && !it.art.remote) {
            TagEditorSheet.show(this, accent, it.art, new Runnable() {
                @Override public void run() { loadLibrary(); }
            });
        } else if (action == A_OPEN) {
            if (it.entity != null || it.card != null) openRemote(it); else openDrill(it);
        } else if (action == A_OPEN_ALBUM && it.art != null) {
            if (it.art.remote) openRemoteAlbumOf(it.art);
            else {
                Item al = repo.find(Item.ALBUM, String.valueOf(it.art.albumId));
                if (al != null) openDrill(al);
            }
        } else if (action == A_OPEN_ARTIST && it.art != null) {
            Item ar = it.art.remote ? null : repo.find(Item.ARTIST, it.art.artist);
            if (ar != null) openDrill(ar); else onOpenArtist(it.art.artist);
        } else if (action == A_DISLIKE && it.art != null) {
            if (it.art.videoId != null) Prefs.putRaw(this, "pod_dis_" + it.art.videoId, "1");
            Notice.show(this, "We'll suggest fewer episodes like this");
        } else if (action == A_FAV && it.art != null) {
            YtStore.keep(it);
            Prefs.toggleFav(this, it.art.id);
            onFavChanged();
        } else if (action == A_PIN) {
            YtStore.keep(it);
            YtStore.flush(this);
            String type = Item.typeName(it.type);
            if (Prefs.isPinned(this, type, it.key)) { Prefs.unpin(this, type, it.key); Notice.show(this, "Removed from speed dial"); }
            else { Prefs.pin(this, type, it.key); Notice.show(this, "Added to speed dial"); }
            rebuildHome();
        } else if (action == A_MOVE) {
            setEditing(true);
        } else if (action == A_DOWNLOAD && it.art != null) {
            toggleDownload(it.art);
        } else if (action == A_DOWNLOAD_ALL) {
            loadSongs(it, new SongsCb() {
                @Override public void onSongs(List<Song> list) {
                    int n = Downloads.enqueueAll(DialActivity.this, list);
                    Notice.show(DialActivity.this, n > 0 ? "Downloading " + songsText(n) : "Already downloaded");
                }
            });
        } else if (action == A_ADD_PL && it.art != null) {
            addToPlaylist(it.art);
        } else if (action == A_REMOVE_PL && it.art != null && localPl != null) {
            LocalPlaylists.removeSong(this, localPl.key, it.art.id);
            Notice.show(this, "Removed from playlist");
            refreshPlaylists();
            if (detail != null) detail.refreshLocal();
        }
    }

    /** The song menu's Download row: start, resume, cancel or (after a confirm) delete. */
    private void toggleDownload(final Song s) {
        DownloadStore.Entry e = DownloadStore.get(s.videoId);
        if (e == null) {
            Downloads.enqueue(this, s);
            Notice.show(this, Downloads.online(this) ? "Downloading \u201C" + s.title + "\u201D" : "Will download when you're back online");
        } else if (e.state == DownloadStore.DONE) {
            final String id = s.videoId;
            DialOriginalDialog.confirm(this, "Remove download?",
                    "\u201C" + s.title + "\u201D (" + DownloadStore.size(e.bytes) + ") will be removed from this device.",
                    "Remove", new Runnable() {
                        @Override public void run() {
                            Downloads.delete(id);
                            Notice.show(DialActivity.this, "Download removed");
                        }
                    });
        } else if (e.state == DownloadStore.PAUSED || e.state == DownloadStore.FAILED) {
            Downloads.resume(s.videoId);
            Notice.show(this, "Download resumed");
        } else {
            Downloads.cancel(s.videoId);
            Notice.show(this, "Download cancelled");
        }
    }

    private void shufflePlay(List<Song> list) {
        if (list.isEmpty()) return;
        List<Song> copy = new ArrayList<Song>(list);
        hub.setShuffle(true);
        hub.playList(copy, random.nextInt(copy.size()));
    }

    // ------------------------------------------------------------ explore

    /** Explore is reached from Home's card: it pushes in from the side, and back again. */
    private void openExplore() {
        tabSlide = 1;
        showTab(T_EXPLORE);
    }

    private void setupExplore() {
        explore = new ExplorePage(this, new ExplorePage.Host() {
            @Override
            public void openCategory(String title, String browseId, String params) {
                detail.openCategory(title, browseId, params);
            }
            @Override
            public void back() {
                onBackPressed();
            }
            @Override
            public void openApple(AppleNew.Card card) {
                openAppleCard(card);
            }
        });
    }

    /** An album opens as its YouTube Music release; a playlist on the playlist page, its songs found there. */
    private void openAppleCard(final AppleNew.Card card) {
        if (card.album) {
            Notice.show(this, "Opening " + card.title + "\u2026");
            YtMusic.findAlbumAsync(card.title, card.by, new YtMusic.Cb<YtMusic.Entity>() {
                @Override public void onResult(YtMusic.Entity found) { detail.openAlbum(found); }
                @Override public void onError(Exception e) { Notice.show(DialActivity.this, "Couldn't find this album."); }
            });
            return;
        }
        final List<Song> songs = new ArrayList<Song>();
        final boolean[] waiting = {true};
        detail.openLocalPlaylist("apple:" + card.id, card.title, new DetailPage.ListSource() {
            @Override public List<Song> songs() { return new ArrayList<Song>(songs); }
            @Override public String name() { return card.title; }
            @Override public void rename() { }
            @Override public void delete() { }
            @Override public String credit() { return card.by; }
            @Override public String cover() { return card.cover; }
            @Override public boolean inSpeedDial() { return false; }
            @Override public void toggleSpeedDial() { }
            @Override public boolean loading() { return waiting[0]; }
            @Override public String empty() { return "Couldn't load this playlist."; }
            @Override public String kind() { return "Playlist"; }
        }, null);
        new Thread(new Runnable() {
            @Override public void run() {
                List<Song> got = new ArrayList<Song>();
                try { got = AppleNew.songs(card.id); } catch (Throwable ignored) { }
                final List<Song> out = got;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        songs.addAll(out);
                        waiting[0] = false;
                        detail.refreshLocal();
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------ search

    private void setupSearch() {
        searchHeader = findViewById(R.id.search_header);
        searchAdapter = new RowAdapter(this, false, rowHost);
        detail = new DetailPage(this, (ViewGroup) root, root, 2, new DetailPage.Host() {
            @Override public void songMore(Song s, View anchor) { rowMenu(Item.of(s), anchor); }
            @Override public void onMoodClick(String label, String query) {
                MoodPage.songs(DialActivity.this, hub, label, query);
            }
            @Override public void onShowAllMoods() { MoodPage.all(DialActivity.this, hub); }
            @Override public void onWatch() { openVideo(); }
        });
        hookBarScroll();
        searchPage = new SearchPage(this, root, new SearchPage.Host() {
            @Override public void openArtist(YtMusic.Entity e) { detail.openArtist(e); }
            @Override public void openAlbum(YtMusic.Entity e) { detail.openAlbum(e); }
            @Override public void play(List<Song> list, int index) { hub.setShuffle(false); hub.playList(list, index); }
            @Override public void songMore(Song s, View anchor) { rowMenu(Item.of(s), anchor); }
            @Override public void libraryItem(Item it) { rowClicked(it); }
            @Override public void addToPlaylist(Song s) { DialActivity.this.addToPlaylist(s); }
            @Override public long playingId() { Song c = hub.current(); return c == null ? -1 : c.id; }
            @Override public boolean isPlaying() { return hub.isPlaying(); }
            @Override public int accent() { return accent; }
            @Override public List<Item> librarySearch(String q) { return repo.search(q); }
            @Override public void hideKeyboard() { DialActivity.this.hideKeyboard(); }
        });
    }

    private boolean keyboardVisible() {
        Rect r = new Rect();
        root.getWindowVisibleDisplayFrame(r);
        int screen = root.getRootView().getHeight();
        return screen > 0 && screen - r.bottom > screen * 0.15f;
    }

    private void hideKeyboard() {
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        View f = getCurrentFocus();
        if (im != null) im.hideSoftInputFromWindow((f != null ? f : root).getWindowToken(), 0);
    }

    // ------------------------------------------------------------ access

    private String audioPerm() {
        if (Build.VERSION.SDK_INT >= 33 && getApplicationInfo().targetSdkVersion >= 33) {
            return "android.permission.READ_MEDIA_AUDIO";
        }
        return "android.permission.READ_EXTERNAL_STORAGE";
    }

    private boolean has(String p) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureAccess() {
        List<String> need = new ArrayList<String>();
        if (!has(audioPerm())) need.add(audioPerm());
        if (Build.VERSION.SDK_INT >= 33 && getApplicationInfo().targetSdkVersion >= 33
                && !has("android.permission.POST_NOTIFICATIONS")) {
            need.add("android.permission.POST_NOTIFICATIONS");
        }
        if (need.isEmpty() || Build.VERSION.SDK_INT < 23) {
            loadLibrary();
        } else {
            requestPermissions(need.toArray(new String[need.size()]), REQ);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        loadLibrary();
    }

    private void loadLibrary() {
        repo.load(this, new MusicRepo.Done() {
            @Override
            public void onDone() {
                rebuildHome();
                showLibrary();
            }
        });
    }

    // ------------------------------------------------------------ colour & player callbacks

    @Override
    public void onPlayerChanged() {
        Song s = hub.current();
        long id = s == null ? -1 : s.id;
        libAdapter.setPlaying(id, -1);
        if (libHome != null) libHome.refreshCurrent();
        searchAdapter.setPlaying(id, -1);
        if (searchPage != null) searchPage.onPlayerChanged();
        explore.setPlaying(id);
        if (homeAdapter != null) homeAdapter.setNowPlaying(id, hub.isPlaying());
        rebuildHomeRecent();
    }

    @Override
    public void onExplore(String heading, List<Song> songs) {
        if (previewPage == null || previewPage.isOpen() || !playerUi.isOpen()) return;
        final int at = playerUi.pageScroll();
        previewBaseDepth = detail.isOpen() ? detail.depth() : 0;
        playerUi.close();
        previewPage.openList(heading, songs, new Runnable() {
            @Override public void run() {
                previewBaseDepth = 0;
                playerUi.reopen();
                playerUi.scrollPageTo(at);
            }
        });
    }

    @Override
    public void onOpenArtist(final String name) {
        if (name == null || name.length() == 0) return;
        rememberPlayerReturn();
        playerUi.close();
        YtMusic.findArtistAsync(name, new YtMusic.Cb<YtMusic.Entity>() {
            @Override public void onResult(YtMusic.Entity e) { detail.openArtist(e); }
            @Override public void onError(Exception ex) { Notice.show(DialActivity.this, "Couldn't find this artist."); }
        });
    }

    /** A YouTube song's album: found through the song's own queue page, then opened like any album. */
    private void openRemoteAlbumOf(final Song song) {
        rememberPlayerReturn();
        playerUi.close();
        InnerTube.albumOfAsync(song.videoId, new YtMusic.Cb<String[]>() {
            @Override public void onResult(final String[] found) {
                final YtMusic.Entity e = new YtMusic.Entity();
                e.kind = YtMusic.Entity.ALBUM;
                e.name = found[1];
                e.thumb = song.thumbUrl;
                e.sub = "Album \u2022 " + (song.artist == null ? "" : song.artist);
                InnerTube.albumPlaylistAsync(found[0], new YtMusic.Cb<String>() {
                    @Override public void onResult(String url) { e.url = url; detail.openAlbum(e); }
                    @Override public void onError(Exception ex) { Notice.show(DialActivity.this, "Couldn't open this album."); }
                });
            }
            @Override public void onError(Exception ex) { Notice.show(DialActivity.this, "Couldn't find this album."); }
        });
    }

    @Override
    public void onAddToPlaylist(Song song) { addToPlaylist(song); }

    @Override
    public void onSongMenu(Song song, View anchor) {
        if (song == null || anchor == null) return;
        // Item menu is the original Dial menu used elsewhere in the app.
        menuFromPlayer = true;
        itemMenu(Item.of(song), anchor, false, false);
        menuFromPlayer = false;
    }

    @Override
    public void onSongColor(int dominant, int songAccent, int songSecond) {
        int c = dominant == 0 ? DEFAULT_COLOR : dominant;
        if (c == curColor && songAccent == curAccent && songSecond == curSecond) return;
        final int fromDom = curColor, fromP = shownP, fromS = shownS;
        curColor = c;
        curAccent = songAccent;
        curSecond = songSecond;
        accent = accentFor();
        applyAccent();
        final int toP = blobPrimary(), toS = blobSecond();
        if (colorAnim != null) colorAnim.cancel();
        colorAnim = ValueAnimator.ofFloat(0f, 1f);
        colorAnim.setDuration(600);
        final ArgbEvaluator ev = new ArgbEvaluator();
        final int toDom = c;
        colorAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float f = ((Float) a.getAnimatedValue()).floatValue();
                shownP = ((Integer) ev.evaluate(f, fromP, toP)).intValue();
                shownS = ((Integer) ev.evaluate(f, fromS, toS)).intValue();
                backdrop.setColors(shownP, shownS);
                if (playerUi != null) playerUi.paint(((Integer) ev.evaluate(f, fromDom, toDom)).intValue());
            }
        });
        colorAnim.start();
    }

    /** The colour of the Dial mark: the song's, white when nothing gives one. */
    private int markColor() {
        return followsArt() && curColor == DEFAULT_COLOR && curAccent == 0 ? 0xFFFFFFFF : accent;
    }

    private void applyAccent() {
        logoHome.setColorFilter(accent);
        WaveBars.songColor = curAccent != 0 ? curAccent
                : curColor != DEFAULT_COLOR ? ColorUtil.light(curColor) : 0xFFFFFFFF;
        if (squareLogo != null) squareLogo.setColor(markColor());
        wordmark.setText(HomeTitle.format(this, homeTitleText, accent));
        DialTileEdgeView.setAccent(accent);
        libAdapter.setAccent(accent);
        searchAdapter.setAccent(accent);
        explore.setAccent(accent);
        if (playlistsPage != null) playlistsPage.setAccent(accent);
        if (downloadsPage != null) downloadsPage.setAccent(accent);
        if (spotifyPage != null) spotifyPage.setAccent(accent);
        if (statsPage != null) statsPage.setAccent(accent);
        if (settingsPage != null) { settingsPage.setAccent(accent); settingsPage.setMarkColor(markColor()); }
        if (playerUi != null) playerUi.setAccent(accent);
        updateNav();
    }

    @Override
    public void onFavChanged() {
        if (drill != null && drill.type == Item.FAVS) showLibrary();
        if (listPl != null && listPl.type == Item.FAVS && detail != null) detail.refreshLocal();
        updateLibraryRows();
    }

    @Override
    public void onMiniChanged() {
        updateContentBottomPadding();
        updateFab();
    }

    // ------------------------------------------------------------ video player

    /** The video player over everything: the picture of what is playing, in glass controls. */
    private void openVideo() {
        if (videoLayer == null) videoLayer = new VideoPlayerLayer(this, (FrameLayout) root, hub);
        videoLayer.setInsets(insetTop, insetBottom);
        videoLayer.open();
        if (playerUi != null) playerUi.fetchClip();
    }

    // ------------------------------------------------------------ account (YouTube Music sign-in)

    private Item ytLibItem(String id, String name) {
        Item f = new Item();
        f.type = Item.YTLIB;
        f.key = id;
        f.title = name;
        f.sub = "";
        return f;
    }

    private void openLogin() {
        if (login != null && login.isOpen()) return;
        login = new YtLoginLayer(this, (FrameLayout) root, insetTop, new YtLoginLayer.Done() {
            @Override public void onSignedIn() { afterSignIn(); }
        });
        login.open();
    }

    private void afterSignIn() {
        Notice.show(this, "Signed in");
        applyAccount();
        fetchAccount();
        loadAccountLibrary();
        refreshHome();
    }

    /** Banner, profile photo and library follow whether there is a session. */
    private void applyAccount() {
        boolean signed = YtAuth.signedIn();
        if (settingsPage != null) settingsPage.refreshAccount();
        View banner = findViewById(R.id.home_signin);
        if (banner != null) banner.setVisibility(signed ? View.GONE : View.VISIBLE);
        String url = signed && !AppSettings.hideUser(this) ? YtAuth.avatar() : null;
        // Home's dot (32dp) and the search page's avatar (the original's 28dp disc) wear the same photo or glyph.
        final ImageView[] dots = {(ImageView) findViewById(R.id.home_profile), (ImageView) findViewById(R.id.search_profile),
                (ImageView) findViewById(R.id.lib_profile), (ImageView) findViewById(R.id.lib_profile_sub),
                (ImageView) findViewById(R.id.pl_profile)};
        final int[] glyphPad = {dp(5), dp(5), dp(6), dp(5), dp(6)};
        final int[] glyph = {R.drawable.ic_person_grey, R.drawable.ic_person_grey, R.drawable.ic_person, R.drawable.ic_person_grey, R.drawable.ic_person};
        for (int i = 0; i < dots.length; i++) {
            if (dots[i] == null) continue;
            if (url == null) {
                dots[i].setImageResource(glyph[i]);
                dots[i].setPadding(glyphPad[i], glyphPad[i], glyphPad[i], glyphPad[i]);
                dots[i].setScaleType(ImageView.ScaleType.CENTER);
            }
        }
        if (url == null) { setProfileGlow(0); return; }
        Song pic = new Song();
        pic.remote = true;
        pic.videoId = "avatar:" + Integer.toHexString(url.hashCode());
        pic.id = Song.idFor(pic.videoId);
        pic.thumbUrl = url;
        ArtLoader.load(this, pic, ArtLoader.S_ROW, new ArtLoader.Callback() {
            @Override public void onArt(android.graphics.Bitmap b) {
                if (b == null || !YtAuth.signedIn() || AppSettings.hideUser(DialActivity.this)) return;
                for (int i = 0; i < dots.length; i++) {
                    ImageView profile = dots[i];
                    if (profile == null) continue;
                    profile.setPadding(0, 0, 0, 0);
                    profile.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    profile.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
                    profile.setClipToOutline(true);
                    profile.setImageBitmap(b);
                }
                setProfileGlow(0);   // no glow behind the account photo
            }
        });
    }

    /** The glass behind each account photo (Home's pill, Library's and Search's buttons) glows in the photo's colour. */
    private void setProfileGlow(int color) {
        int[] ids = {R.id.home_foryou_glass, R.id.lib_account_glass, R.id.search_profile_glass};
        for (int i = 0; i < ids.length; i++) {
            View v = findViewById(ids[i]);
            if (v instanceof LiquidGlassSurface) ((LiquidGlassSurface) v).setGlowColor(color);
        }
    }

    /** The photo's dominant colour, lifted so it reads as light on black; a grey photo keeps a soft white-grey glow. */
    private static int profileGlowColor(android.graphics.Bitmap b) {
        int c = ColorUtil.dominant(b);
        if (c == 0) return 0;
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        if (hsv[1] < 0.12f) return 0xFFC8C8D0;
        hsv[1] = Math.max(hsv[1], 0.55f);
        hsv[2] = Math.max(hsv[2], 0.85f);
        return Color.HSVToColor(hsv);
    }

    /** Name and picture of the account, from the avatar menu. A refused session is dropped. */
    private void fetchAccount() {
        final int my = ++accountGen;
        InnerTube.accountInfoAsync(new YtMusic.Cb<String[]>() {
            @Override public void onResult(String[] v) {
                if (my != accountGen || !YtAuth.signedIn()) return;
                YtAuth.saveProfile(v[0], v[1], v[2], v.length > 3 && "1".equals(v[3]));
                applyAccount();
            }
            @Override public void onError(Exception e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                if (m.equals("HTTP 401") || m.equals("HTTP 403") || m.equals("Not signed in")) {
                    Notice.show(DialActivity.this, "Your session ended. Sign in again.");
                    dropAccount();
                }
            }
        });
    }

    private void loadAccountLibrary() {
        InnerTube.libraryPlaylistsAsync(new YtMusic.Cb<List<InnerTube.Card>>() {
            @Override public void onResult(List<InnerTube.Card> list) {
                ytPlaylists = list;
                plSig = "";
                refreshPlaylists();
            }
            @Override public void onError(Exception e) { }
        });
    }

    /** Opens a liked-songs or library list: what was loaded before shows at once, the fresh list replaces it. */
    private void openYtList(final Item it) {
        openDrill(it);
        InnerTube.accountSongsAsync(it.key, new YtMusic.Cb<List<Song>>() {
            @Override public void onResult(List<Song> list) {
                ytSongs.put(it.key, list);
                if (drill != null && drill.type == Item.YTLIB && it.key.equals(drill.key)) showLibrary();
                if (listPl != null && listPl.type == Item.YTLIB && it.key.equals(listPl.key) && detail != null) detail.refreshLocal();
            }
            @Override public void onError(Exception e) {
                if (!ytSongs.containsKey(it.key)) {
                    Notice.show(DialActivity.this, "Couldn't load this list");
                    // The page stops saying "Loading" and says the list is empty.
                    ytSongs.put(it.key, new ArrayList<Song>());
                    if (listPl != null && listPl.type == Item.YTLIB && it.key.equals(listPl.key) && detail != null) detail.refreshLocal();
                }
            }
        });
    }

    private void profileClicked(View anchor) { profileMenu(anchor, ProfileMenu.OTHER); }

    /** The one profile menu (the original's): a card across the page, out of the photo that was tapped. */
    private void profileMenu(View anchor, int page) {
        ProfileMenu.show(this, anchor, accent, page, new ProfileMenu.Host() {
            @Override public void addAccount() { openLogin(); }
            @Override public void signOut() { signOutAsk(); }
            @Override public void openStats() { statsPage.open(); }
            @Override public void openConcerts() { detail.openConcerts(null); }
            @Override public void openSettings() { settingsPage.open(); }
            @Override public void dialsChanged() { applyDialOptions(); }
            @Override public void openHistory() { openDrill(historyItem()); }
            @Override public void refreshLibrary() { libHome.refresh(true); libHomeScroll.scrollTo(0, 0); }
        });
    }

    private void signOutAsk() {
        DialOriginalDialog.confirm(this, "Sign out?", "Your liked songs and playlists will stop showing here.",
                "Sign out", new Runnable() {
                    @Override public void run() { dropAccount(); Notice.show(DialActivity.this, "Signed out"); }
                });
    }

    private void dropAccount() {
        accountGen++;
        YtAuth.signOut();
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.CookieManager.getInstance().flush();
        } catch (Throwable ignored) { }
        ytPlaylists = new ArrayList<InnerTube.Card>();
        ytSongs.clear();
        if (drill != null && drill.type == Item.YTLIB) leaveDrill();
        if (listPl != null && listPl.type == Item.YTLIB && detail != null) detail.closeAll();
        applyAccount();
        plSig = "";
        refreshPlaylists();
        refreshHome();
    }

    // ------------------------------------------------------------ Spotify (library link and import)

    private void openSpotifyLogin() {
        if (spLogin != null && spLogin.isOpen()) return;
        spLogin = new SpotifyLoginLayer(this, (FrameLayout) root, insetTop, new SpotifyLoginLayer.Done() {
            @Override public void onSignedIn() {
                Notice.show(DialActivity.this, "Spotify connected");
                SpotifyRecs.invalidate();
                SpotifyTaste.clear(DialActivity.this);
                spotifyPage.refresh();
                rebuildHome();
            }
        });
        spLogin.open();
    }

    private void spotifyTokenSheet() {
        NewPlaylistSheet.show(this, accent, "Use sp_dc token", "Paste the sp_dc cookie from open.spotify.com", "",
                "Connect", "sp_dc value", true, new NewPlaylistSheet.Done() {
                    @Override public void onName(String value) {
                        String v = value.trim();
                        if (v.regionMatches(true, 0, "sp_dc=", 0, 6)) v = v.substring(6);
                        int semi = v.indexOf(';');
                        if (semi >= 0) v = v.substring(0, semi);
                        v = v.replace("\"", "").trim();
                        if (v.length() < 20) { Notice.show(DialActivity.this, "That doesn't look like an sp_dc token"); return; }
                        SpotifyAuth.save(DialActivity.this, v);
                        Notice.show(DialActivity.this, "Spotify connected");
                        SpotifyRecs.invalidate();
                        SpotifyTaste.clear(DialActivity.this);
                        spotifyPage.refresh();
                        rebuildHome();
                    }
                });
    }

    private void spotifySignOutAsk() {
        DialOriginalDialog.confirm(this, "Disconnect Spotify?", "Your Spotify playlists will stop showing here.",
                "Disconnect", new Runnable() {
                    @Override public void run() {
                        SpotifyAuth.signOut(DialActivity.this);
                        SpotifyRecs.invalidate();
                        SpotifyTaste.clear(DialActivity.this);
                        Taste.dropExternal(DialActivity.this);
                        spSongs.clear();
                        spotifyPage.refresh();
                        Notice.show(DialActivity.this, "Spotify disconnected");
                    }
                });
    }

    /**
     * A Spotify playlist on the same page a YouTube Music playlist gets (cover full-bleed, title and meta, Shuffle /
     * Search / Play, numbered rows): its songs at once, each swapped for its YouTube Music song as the match arrives.
     */
    private void openSpotifyList(final SpotifyApi.Playlist p) {
        if (spJob != null) spJob.cancel();
        final boolean fromList = spotifyPage != null && spotifyPage.isOpen();
        if (spotifyPage != null) spotifyPage.back();
        spSongs.remove(p.id);
        final long[] last = {0L};
        detail.openLocalPlaylist("spotify:" + p.id, p.name, new DetailPage.ReadOnlySource() {
            @Override public List<Song> songs() {
                List<Song> l = spSongs.get(p.id);
                return l == null ? new ArrayList<Song>() : new ArrayList<Song>(l);
            }
            @Override public String name() { return p.name; }
            @Override public void rename() { }
            @Override public void delete() { }
            @Override public String credit() { return "Spotify"; }
            @Override public String cover() { return p.image; }
            @Override public boolean inSpeedDial() { return Prefs.isPinned(DialActivity.this, "spotify", p.id); }
            @Override public void toggleSpeedDial() {
                if (Prefs.isPinned(DialActivity.this, "spotify", p.id)) {
                    Prefs.unpin(DialActivity.this, "spotify", p.id);
                    Notice.show(DialActivity.this, "Removed from speed dial");
                } else {
                    SpotifyPage.notePin(p.id, p.name, p.image, true);
                    Prefs.pin(DialActivity.this, "spotify", p.id);
                    Notice.show(DialActivity.this, "Added to speed dial");
                }
                rebuildHome();
            }
        }, new Runnable() {
            @Override public void run() {
                if (spJob != null) { spJob.cancel(); spJob = null; }
                // Back from a Spotify playlist lands on the Spotify list it was opened from.
                if (fromList && spotifyPage != null) spotifyPage.open();
            }
        });
        spJob = SpotifyApi.load(this, p.id, new SpotifyApi.Listener() {
            @Override public void onSongs(List<Song> snapshot, boolean done) {
                spSongs.put(p.id, snapshot);
                // The page is redrawn from the first batch, then every couple of seconds while the matches come in.
                long now = android.os.SystemClock.uptimeMillis();
                if (done || last[0] == 0L || now - last[0] > 2000L) {
                    last[0] = now;
                    detail.refreshLocal();
                }
                if (done) {
                    int missing = 0;
                    for (int i = 0; i < snapshot.size(); i++) if (SpotifyApi.isMissing(snapshot.get(i))) missing++;
                    if (missing > 0) Notice.show(DialActivity.this, missing + (missing == 1 ? " song has" : " songs have") + " no YouTube Music version");
                }
            }
            @Override public void onError(Exception e) {
                String m = e.getMessage() == null ? "" : e.getMessage();
                if (m.contains("expired")) {
                    SpotifyAuth.signOut(DialActivity.this);
                    Notice.show(DialActivity.this, "Your Spotify session ended. Sign in again.");
                } else if (!spSongs.containsKey(p.id)) {
                    Notice.show(DialActivity.this, "Couldn't load this playlist");
                }
            }
        });
    }

    /** The open Spotify list refreshed in place: the scroll position stays where the listener has it. */
    private void refreshSpotifyRows() {
        if (drill == null || drill.type != Item.SPOTIFY) return;
        List<Song> l = songsFor(drill);
        List<Item> items = new ArrayList<Item>();
        for (int i = 0; i < l.size(); i++) items.add(Item.of(l.get(i)));
        libAdapter.setItems(items);
        fabShuffle.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        Song cur = hub.current();
        libAdapter.setPlaying(cur == null ? -1 : cur.id, -1);
    }

    /** "Import Spotify": a public playlist link becomes a playlist of this device, its songs found on YouTube Music. */
    private void importSpotify() {
        SpotifyImportDialog.show(this, accent, new SpotifyImportDialog.Host() {
            @Override public void onImported(String title, List<Song> songs) {
                LocalPlaylists.Playlist pl = LocalPlaylists.create(DialActivity.this, title);
                if (pl == null) { Notice.show(DialActivity.this, "Couldn't create the playlist"); return; }
                LocalPlaylists.add(DialActivity.this, pl.id, songs);
                refreshPlaylists();
                Notice.show(DialActivity.this, "Imported '" + title + "'");
            }
        });
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
