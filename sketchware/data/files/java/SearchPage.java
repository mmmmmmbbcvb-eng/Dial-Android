package com.my.dial;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.SparseArray;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The search tab, laid out as the original's SearchScreen: the field, the source switcher (up only while the
 * field is empty), the filter pills, a top result card, the hits by kind under a title with a hairline between
 * rows, recent searches, the typeahead under the field, and more rows loaded as the list nears its end.
 */
public class SearchPage {
    public interface Host {
        void openArtist(YtMusic.Entity e);
        void openAlbum(YtMusic.Entity e);
        void play(List<Song> list, int index);
        void songMore(Song s, View anchor);
        void addToPlaylist(Song s);
        void libraryItem(Item it);
        List<Item> librarySearch(String q);
        void hideKeyboard();
        /** The id of the song the player is on, or -1. */
        long playingId();
        boolean isPlaying();
        /** The colour of the song that is playing: the current row and the Clear button wear it. */
        int accent();
    }

    private static final int YT = 0, SPOTIFY = 1, LIB = 2, ADDONS = 3;
    private static final String RECENTS = "recent_items";

    // The filters, in the original's order. They share their numbers with YtMusic's F_* kinds.
    private static final int ALL = 0, SONGS = YtMusic.F_SONGS, VIDEOS = YtMusic.F_VIDEOS, ALBUMS = YtMusic.F_ALBUMS,
            ARTISTS = YtMusic.F_ARTISTS, PLAYLISTS = YtMusic.F_PLAYLISTS, LYRICS = 6,
            WEB = YtMusic.F_WEB, CLOUD = YtMusic.F_CLOUD;
    private static final String[] FILTER_LABEL = {"All", "Songs", "Videos", "Albums", "Artists", "Playlists", "Lyrics", "YouTube", "SoundCloud"};
    private static final int[] YT_FILTERS = {ALL, SONGS, WEB, CLOUD, VIDEOS, ALBUMS, ARTISTS, PLAYLISTS, LYRICS};
    private static final int PREVIEW_ROWS = 5;
    // How many rows of each kind the All page shows.
    private static final int ALL_SONGS = 4, ALL_ARTISTS = 3, ALL_ROWS = 4, ALL_EXTRA = 5;

    // Row arrival: one row after another from the top down, each easing up into place as it fades in.
    private static final int SLOTS = 12;
    private static final long ARRIVE_STEP = 45, TYPING_STEP = 25;
    private static final int ARRIVE_MS = 420, TYPING_MS = 240;
    private static final float ARRIVE_RISE = 18f, TYPING_RISE = 10f;

    private static final int ON_PILL = 0xFFFFFFFF, ON_PILL_INK = 0xFF000000, PILL_FILL = 0x24FFFFFF;
    private static final int MUTED = 0x99FFFFFF, HAIRLINE = 0x24FFFFFF, CARD_BASE = 0xFF1F1F22, VARIANT = 0xFF8E8E93;

    private final Activity act;
    private final Host host;
    private final float d;
    private final EditText input;
    private final LinearLayout content;
    private final ScrollView scroll;
    private final View loading;
    private final TextView msg;
    private final View clearBtn, searchIcon;
    private final View tabsWrap;
    private final HorizontalScrollView filterScroll;
    private final LinearLayout filterRow;
    private final Handler handler = new Handler();
    private GlassSegmented seg;
    private int mode = YT;
    private int gen;

    private int filter = ALL;       // the YouTube filter in use
    private String lastQuery = "";  // the committed search the discovery shelves hang on
    private int libFilter = ALL;    // the Library's
    private boolean switcherUp = true, filtersUp = false;

    // What the results belong to, so a filter picked again is not asked for twice.
    private String cacheQuery = "";
    private final SparseArray<Object> cache = new SparseArray<Object>();
    private Filtered current;           // the filtered YouTube list on screen, if one is
    private boolean loadingMore;
    private View moreSkeleton;
    private int emptyPages;

    // Library results in hand, so a tab only narrows them.
    private List<Item> libFound = new ArrayList<Item>();
    private String libQuery = "";

    // Typeahead: completions of the half-typed query, then a few playable songs under them.
    private static final long SUGGEST_DEBOUNCE_MS = 180;   // short: the request is a few hundred bytes
    private static final long TYPEAHEAD_DEBOUNCE_MS = 350; // a real search is heavier
    private static final int SUGGEST_MAX = 3;
    private static final int TYPEAHEAD_MAX = 5;
    private final List<String> sugList = new ArrayList<String>();
    private final List<Song> typeSongs = new ArrayList<Song>();
    private boolean showingSuggest;   // the list under the field is the typeahead, not results or recents
    private boolean submitted;        // a search has been committed; late typeahead answers must not reopen the list
    private boolean suppress;         // text set by code (a tapped suggestion) must not trigger typeahead again
    private int sugGen;

    // The motion of a list that has just arrived.
    private boolean firstList = true;
    private int arrivals;
    private boolean typingPace;

    // The search whose explicit marks were asked for, so a filter picked again does not ask twice.
    private String explicitFor = "";

    private final Runnable suggestRun = new Runnable() {
        @Override public void run() { fetchSuggestions(); }
    };
    private final Runnable typeRun = new Runnable() {
        @Override public void run() { fetchTypeahead(); }
    };

    private final Runnable debounced = new Runnable() {
        @Override public void run() { runSearch(); }
    };

    /** The filtered YouTube search on screen: the rows so far and the way to the next page. */
    private static final class Filtered {
        YtMusic.Pager pager;
        final List<Object> rows = new ArrayList<Object>();   // Song or YtMusic.Entity
        final Set<String> keys = new HashSet<String>();
        int rendered;
        boolean done;
    }

    public SearchPage(Activity a, View sceneRoot, Host h) {
        act = a;
        host = h;
        d = a.getResources().getDisplayMetrics().density;
        input = (EditText) a.findViewById(R.id.search_input);
        content = (LinearLayout) a.findViewById(R.id.search_content);
        scroll = (ScrollView) a.findViewById(R.id.search_scroll);
        loading = a.findViewById(R.id.search_loading);
        msg = (TextView) a.findViewById(R.id.search_msg);
        clearBtn = a.findViewById(R.id.search_clear);
        searchIcon = a.findViewById(R.id.search_icon);
        tabsWrap = a.findViewById(R.id.search_tabs_glass_wrap);
        filterScroll = (HorizontalScrollView) a.findViewById(R.id.search_filters);
        filterRow = (LinearLayout) a.findViewById(R.id.search_filter_row);

        // The field and the account button are round glass: 44dp and 48dp, so half of each is the corner.
        int[] glassIds = {R.id.search_input_glass, R.id.search_profile_glass};
        float[] radii = {22f, 24f};
        for (int i = 0; i < glassIds.length; i++) {
            View v = a.findViewById(glassIds[i]);
            if (v instanceof LiquidGlassSurface) {
                ((LiquidGlassSurface) v).setGlass(radii[i], 10f);
                ((LiquidGlassSurface) v).setBackdropRoot(sceneRoot);
            }
        }
        // The source switcher is the original's segmented control: a 10dp track, one 8dp thumb that lifts and
        // travels, labels 12sp semibold that go dark on the thumb and grey off it.
        seg = new GlassSegmented(a, new String[]{"YouTube", "Spotify", "Library", "Addons"}, mode, sceneRoot,
                new GlassSegmented.OnSelect() { @Override public void onSelect(int i) { setMode(i); } });
        seg.setLabelStyle(12f, 600);
        seg.setHeightDp(40f);
        ((FrameLayout) tabsWrap).removeAllViews();
        ((FrameLayout) tabsWrap).addView(seg, new FrameLayout.LayoutParams(-1, -2));

        // The magnifier is the search button; the cross empties the field and leaves it ready for the next search.
        searchIcon.setClickable(true);
        searchIcon.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { submitNow(); }
        });
        ((ImageView) clearBtn).setColorFilter(VARIANT);
        ((ImageView) searchIcon).setColorFilter(VARIANT);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (input.getText().length() == 0) {
                    // an empty field shows the microphone: "what's this song?"
                    host.hideKeyboard();
                    SongId.show(act, host.accent() | 0xFF000000, new SongId.Found() {
                        @Override public void onFound(String query) {
                            input.setText(query);
                            input.setSelection(input.getText().length());
                            submitNow();
                        }
                    });
                    return;
                }
                input.setText("");
                input.requestFocus();
                InputMethodManager im = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(input, 0);
            }
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                String q = s.toString().trim();
                clearBtn.setVisibility(View.VISIBLE);
                ((ImageView) clearBtn).setImageResource(s.length() > 0 ? R.drawable.ic_close : R.drawable.ic_mic);
                setSwitcher(s.length() == 0);
                if (suppress) return;
                handler.removeCallbacks(debounced);
                handler.removeCallbacks(suggestRun);
                handler.removeCallbacks(typeRun);
                if (q.length() == 0) {
                    submitted = false;
                    runSearch();
                } else if (mode == YT) {
                    // Typing shows completions; a search runs when one is tapped or the keyboard's Search is pressed.
                    submitted = false;
                    sugGen++;
                    gen++;
                    setFilters(false);
                    if (!showingSuggest) {
                        sugList.clear();
                        typeSongs.clear();
                        content.removeAllViews();
                        msg.setVisibility(View.GONE);
                        loading.setVisibility(View.GONE);
                        showingSuggest = true;
                    }
                    handler.postDelayed(suggestRun, SUGGEST_DEBOUNCE_MS);
                    if (q.length() >= 2) handler.postDelayed(typeRun, TYPEAHEAD_DEBOUNCE_MS);
                } else {
                    handler.postDelayed(debounced, mode == LIB ? 120 : 550);
                }
            }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    submitNow();
                    return true;
                }
                return false;
            }
        });
        scroll.getViewTreeObserver().addOnScrollChangedListener(new ViewTreeObserver.OnScrollChangedListener() {
            @Override public void onScrollChanged() { maybeLoadMore(); }
        });
        runSearch();
    }

    public void onShown() { if (input.getText().toString().trim().length() == 0) showRecents(); }

    /** The player moved to another song or paused: the rows that are the current one change with it. */
    public void onPlayerChanged() { refreshCurrent(content); }

    private void submitNow() {
        handler.removeCallbacks(debounced);
        String q = input.getText().toString().trim();
        if (q.length() == 0) return;
        Taste.noteQuery(act, q);
        host.hideKeyboard();
        runSearch();
    }

    private void setMode(int m) {
        if (mode == m) return;
        mode = m;
        seg.select(m, true);
        input.setHint(m == LIB ? "Songs, Artists and Albums" : m == SPOTIFY ? "Search Spotify" : m == ADDONS ? "Search your addons" : "Artists, Songs, Lyrics and More");
        runSearch();
    }

    public void setBottomPadding(int bottom) {
        if (content != null) content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), bottom);
    }

    private int dp(float v) { return Math.round(v * d); }

    // ------------------------------------------------------------ the switcher and the filter pills

    /** The source switcher is up only while the field is empty: once something is typed the page is about the results. */
    private void setSwitcher(final boolean up) {
        if (up == switcherUp) return;
        switcherUp = up;
        // While it folds away the control must not stand over the list; at rest it may, for the lifted thumb.
        ((ViewGroup) tabsWrap).setClipChildren(up ? false : true);
        slide(tabsWrap, up, dp(44), new Runnable() {
            @Override public void run() { ((ViewGroup) tabsWrap).setClipChildren(false); }
        });
    }

    private void setFilters(boolean up) {
        if (up == filtersUp) return;
        filtersUp = up;
        slide(filterScroll, up, dp(44), null);
    }

    /** Fade and open (or fade and close) a bar of [heightPx], so the list under it is pushed down and let back up. */
    private void slide(final View v, final boolean up, final int heightPx, final Runnable after) {
        v.animate().cancel();
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (up) {
            lp.height = 0;
            v.setLayoutParams(lp);
            v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
            v.animate().alpha(1f).setDuration(220).start();
        } else {
            v.animate().alpha(0f).setDuration(160).start();
        }
        ValueAnimator va = up ? ValueAnimator.ofInt(0, heightPx) : ValueAnimator.ofInt(lp.height <= 0 ? heightPx : lp.height, 0);
        va.setDuration(up ? 260 : 200);
        va.setInterpolator(new DecelerateInterpolator(1.6f));
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                lp.height = (Integer) a.getAnimatedValue();
                v.setLayoutParams(lp);
            }
        });
        va.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (!up) v.setVisibility(View.GONE);
                lp.height = heightPx;
                v.setLayoutParams(lp);
                if (after != null) v.post(after);
            }
        });
        va.start();
    }

    /** One row of pills: squarish rounded rectangles, the picked one inverted. */
    private void buildPills(final int[] filters, int selected) {
        filterRow.removeAllViews();
        for (int i = 0; i < filters.length; i++) {
            final int f = filters[i];
            final TextView p = new TextView(act);
            p.setText(FILTER_LABEL[f]);
            p.setTextSize(14);
            p.setTypeface(Fonts.of(act, 500));
            p.setSingleLine(true);
            p.setGravity(Gravity.CENTER);
            p.setPadding(dp(12), dp(6), dp(12), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(12));
            bg.setColor(f == selected ? ON_PILL : PILL_FILL);
            p.setBackground(bg);
            p.setTextColor(f == selected ? ON_PILL_INK : Color.WHITE);
            p.setTag(Integer.valueOf(f));
            p.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int now = mode == LIB ? libFilter : filter;
                    if (f != now) Haptics.play(v, Haptics.Haptic.SELECT);
                    pickFilter(f);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            if (i > 0) lp.leftMargin = dp(8);
            filterRow.addView(p, lp);
        }
    }

    /** The pick fades from one pill to the other, not a hard swap. */
    private void paintPills(int selected) {
        for (int i = 0; i < filterRow.getChildCount(); i++) {
            final TextView p = (TextView) filterRow.getChildAt(i);
            boolean on = ((Integer) p.getTag()).intValue() == selected;
            final GradientDrawable bg = (GradientDrawable) p.getBackground();
            final int fromFill = p.getTag(R.id.search_filter_row) instanceof Integer ? ((Integer) p.getTag(R.id.search_filter_row)).intValue() : PILL_FILL;
            final int toFill = on ? ON_PILL : PILL_FILL;
            final int toInk = on ? ON_PILL_INK : Color.WHITE;
            final int fromInk = p.getCurrentTextColor();
            p.setTag(R.id.search_filter_row, Integer.valueOf(toFill));
            if (fromFill == toFill && fromInk == toInk) continue;
            ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(200);
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    float t = (Float) a.getAnimatedValue();
                    bg.setColor(ColorUtil.mix(fromFill, toFill, t));
                    p.setTextColor(ColorUtil.mix(fromInk, toInk, t));
                }
            });
            va.start();
        }
    }

    private void pickFilter(int f) {
        if (mode == LIB) {
            if (f == libFilter) return;
            libFilter = f;
            paintPills(f);
            scroll.scrollTo(0, 0);
            renderLibrary(libQuery);
        } else {
            if (f == filter) return;
            filter = f;
            paintPills(f);
            scroll.scrollTo(0, 0);
            runSearch();
        }
    }

    // ------------------------------------------------------------ searching

    private void runSearch() {
        final String q = input.getText().toString().trim();
        final int my = ++gen;
        lastQuery = q;
        sugGen++;
        handler.removeCallbacks(suggestRun);
        handler.removeCallbacks(typeRun);
        showingSuggest = false;
        current = null;
        loadingMore = false;
        moreSkeleton = null;
        msg.setVisibility(View.GONE);
        loading.setVisibility(View.GONE);
        if (mode == SPOTIFY || mode == ADDONS) {
            setFilters(false);
            begin(false);
            message(mode == SPOTIFY ? "Spotify isn't connected in this build." : "No add-ons installed.");
            return;
        }
        if (q.length() == 0) { submitted = false; showRecents(); return; }
        if (mode == LIB) { showLibrary(q); return; }
        submitted = true;
        if (mode == YT && !q.equals(explicitFor)) {
            explicitFor = q;
            InnerTube.explicitAsync(q, new Runnable() {
                @Override public void run() { refreshExplicit(content); }
            });
        }
        if (!q.equals(cacheQuery)) { cache.clear(); cacheQuery = q; }
        // The filters stay up for an empty or failed search too, or picking a filter that finds nothing
        // would take away the control needed to leave it.
        buildPills(YT_FILTERS, filter);
        setFilters(true);
        final int fil = filter;
        if (fil == LYRICS) { runLyrics(q, my); return; }
        Object hit = cache.get(fil);
        if (hit != null) { render(q, fil, hit); return; }
        begin(false);
        content.addView(Skeletons.songRows(act, 8, fil == ARTISTS), new LinearLayout.LayoutParams(-1, -2));
        if (fil == ALL) {
            YtMusic.searchAllAsync(q, new YtMusic.Cb<YtMusic.AllResult>() {
                @Override public void onResult(YtMusic.AllResult r) {
                    if (my != gen) return;
                    if (r.missing.isEmpty()) cache.put(ALL, r);   // a partial page is asked again next time
                    render(q, ALL, r);
                }
                @Override public void onError(Exception e) { if (my == gen) failed(e); }
            });
        } else {
            YtMusic.filteredAsync(q, fil, new YtMusic.Cb<Object[]>() {
                @Override public void onResult(Object[] v) {
                    if (my != gen) return;
                    Filtered f = new Filtered();
                    f.pager = (YtMusic.Pager) v[0];
                    f.done = !f.pager.hasMore();
                    addRows(f, (YtMusic.AllResult) v[1], fil);
                    cache.put(fil, f);
                    render(q, fil, f);
                }
                @Override public void onError(Exception e) { if (my == gen) failed(e); }
            });
        }
    }

    /** Search by words of the song: what the phone has kept, then what YouTube Music and LRCLIB confirm. */
    private void runLyrics(final String q, final int my) {
        begin(false);
        content.addView(Skeletons.songRows(act, 6, false), new LinearLayout.LayoutParams(-1, -2));
        LyricSearch.find(q, new LyricSearch.Cb() {
            @Override public void onResult(List<Song> verified, List<Song> possible) {
                if (my != gen || filter != LYRICS) return;
                begin(false);
                if (verified.isEmpty() && possible.isEmpty()) {
                    message("No song found with these words.\nType a longer line of the song.");
                    return;
                }
                final List<Song> queue = new ArrayList<Song>(verified);
                queue.addAll(possible);
                if (!verified.isEmpty()) sectionTitle("Has these words");
                for (int i = 0; i < verified.size(); i++) {
                    final int idx = i;
                    if (i > 0) divider();
                    addCell(songRow(verified.get(i), new View.OnClickListener() {
                        @Override public void onClick(View v) { host.hideKeyboard(); host.play(queue, idx); }
                    }));
                }
                if (!possible.isEmpty()) sectionTitle(verified.isEmpty() ? "Possible matches" : "Might also be");
                for (int i = 0; i < possible.size(); i++) {
                    final int idx = verified.size() + i;
                    if (i > 0) divider();
                    addCell(songRow(possible.get(i), new View.OnClickListener() {
                        @Override public void onClick(View v) { host.hideKeyboard(); host.play(queue, idx); }
                    }));
                }
                scroll.scrollTo(0, 0);
            }
        });
    }

    // Library results can be put in order: best match, A to Z, most played, newest.
    private static final String[] LIB_SORTS = {"Best match", "A to Z", "Most played", "Newest"};
    private int libSort;

    private View sortRow(final String q) {
        TextView v = text("Sort: " + LIB_SORTS[libSort], 14, VARIANT, 500);
        v.setGravity(Gravity.END);
        v.setPadding(dp(16), dp(10), dp(16), dp(2));
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) {
                Haptics.play(x, Haptics.Haptic.SELECT);
                libSort = (libSort + 1) % LIB_SORTS.length;
                renderLibrary(q);
            }
        });
        return v;
    }

    private void sortSongs(List<Song> songs) {
        if (libSort == 0 || songs.size() < 2) return;
        if (libSort == 1) {
            java.util.Collections.sort(songs, new java.util.Comparator<Song>() {
                @Override public int compare(Song a, Song b) { return a.title.compareToIgnoreCase(b.title); }
            });
        } else if (libSort == 2) {
            final java.util.Map<Long, Integer> plays = SmartLists.playCounts(act);
            java.util.Collections.sort(songs, new java.util.Comparator<Song>() {
                @Override public int compare(Song a, Song b) {
                    Integer x = plays.get(Long.valueOf(a.id)), y = plays.get(Long.valueOf(b.id));
                    int xv = x == null ? 0 : x.intValue(), yv = y == null ? 0 : y.intValue();
                    return xv == yv ? 0 : (xv > yv ? -1 : 1);
                }
            });
        } else {
            final java.util.Map<Long, Long> when = SmartLists.dateAdded(act);
            java.util.Collections.sort(songs, new java.util.Comparator<Song>() {
                @Override public int compare(Song a, Song b) {
                    Long x = when.get(Long.valueOf(a.id)), y = when.get(Long.valueOf(b.id));
                    long xv = x == null ? 0 : x.longValue(), yv = y == null ? 0 : y.longValue();
                    return xv == yv ? 0 : (xv > yv ? -1 : 1);
                }
            });
        }
    }

    private void failed(Exception e) {
        begin(false);
        String why = String.valueOf(e);
        if (why.length() > 300) why = why.substring(0, 300);
        message("Couldn't load. Check your connection and search again.\n\n" + why);
    }

    private void render(String q, int fil, Object what) {
        if (fil != filter) return;
        if (what instanceof YtMusic.AllResult) showResults(q, (YtMusic.AllResult) what);
        else showFiltered((Filtered) what);
    }

    /** The rows of one page of a filtered search, kept once each. */
    private void addRows(Filtered f, YtMusic.AllResult page, int fil) {
        if (fil == SONGS || fil == VIDEOS || fil == WEB || fil == CLOUD) {
            List<Song> l = fil == VIDEOS ? page.videos : page.songs;
            for (int i = 0; i < l.size(); i++) if (f.keys.add("s:" + l.get(i).videoId)) f.rows.add(l.get(i));
        } else {
            List<YtMusic.Entity> l = fil == ALBUMS ? page.albums : fil == ARTISTS ? page.artists : page.playlists;
            for (int i = 0; i < l.size(); i++) if (f.keys.add("e:" + l.get(i).url)) f.rows.add(l.get(i));
        }
    }

    // ------------------------------------------------------------ the unfiltered page

    private void showResults(String q, final YtMusic.AllResult r) {
        begin(false);
        setFilters(true);
        // The top result is the best name match, and a card only when it is a song: an artist, album or playlist
        // already heads its own section.
        Top top = topResult(q, r.songs, r.artists, r.albums, r.playlists);
        final List<Song> queue = new ArrayList<Song>();
        Song topSong = top != null && top.song != null ? top.song : null;
        if (topSong != null) {
            queue.add(topSong);
            content.addView(topSongCard(topSong), new LinearLayout.LayoutParams(-1, -2));
            arrivals++;
        }
        List<Song> rest = new ArrayList<Song>();
        for (int i = 0; i < r.songs.size(); i++) if (r.songs.get(i) != topSong) rest.add(r.songs.get(i));
        queue.addAll(rest);
        // A few rows of every kind, so none is buried under a long list; "Show all" opens its filter.
        int off = topSong == null ? 0 : 1;
        songSection("Songs", SONGS, rest.subList(0, Math.min(ALL_SONGS, rest.size())), queue, off);
        entitySection("Artists", ARTISTS, r.artists, ALL_ARTISTS);
        entitySection("Albums", ALBUMS, r.albums, ALL_ROWS);
        entitySection("Playlists", PLAYLISTS, r.playlists, ALL_ROWS);
        Set<String> shown = new HashSet<String>();
        for (int i = 0; i < r.songs.size(); i++) shown.add(r.songs.get(i).videoId);
        extraSection("Videos", VIDEOS, r.videos, shown, ALL_ROWS);
        // what the music catalogue does not have: the rest of YouTube, then SoundCloud
        extraSection("More from YouTube", WEB, r.web, shown, ALL_EXTRA);
        extraSection("From SoundCloud", CLOUD, r.cloud, shown, ALL_EXTRA);
        if (!r.missing.isEmpty()) missingNote(r);
        scroll.scrollTo(0, 0);
    }

    /** Says which kinds did not load, and tries the whole page again when tapped. */
    private void missingNote(YtMusic.AllResult r) {
        String why = String.valueOf(r.why);
        if (why.length() > 300) why = why.substring(0, 300);
        TextView v = text("Couldn't load: " + TextUtils.join(", ", r.missing) + ". Tap to try again.\n\n" + why, 13, MUTED, 400);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(22), dp(24), dp(22), dp(24));
        v.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View x) { cache.remove(ALL); runSearch(); }
        });
        addCell(v);
    }

    /** A section's title on the All page, with "Show all" at its end. */
    private void sectionHeader(String title, final int kind) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(title, 14, Color.WHITE, 500);
        t.setPadding(dp(16), dp(16), dp(16), dp(6));
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView all = text("Show all", 13, VARIANT, 500);
        all.setPadding(dp(16), dp(16), dp(16), dp(6));
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.SELECT); pickFilter(kind); }
        });
        row.addView(all, new LinearLayout.LayoutParams(-2, -2));
        addCell(row);
    }

    private void songSection(String title, int kind, List<Song> rows, final List<Song> queue, int queueOffset) {
        if (rows.isEmpty()) return;
        sectionHeader(title, kind);
        for (int i = 0; i < rows.size(); i++) {
            final Song s = rows.get(i);
            final int idx = queueOffset + i;
            if (i > 0) divider();
            addCell(songRow(s, new View.OnClickListener() {
                @Override public void onClick(View v) { saveRecent(songJson(s)); Taste.noteSong(act, s, lastQuery); host.hideKeyboard(); host.play(new ArrayList<Song>(queue), idx); }
            }));
        }
    }

    private void extraSection(String title, int kind, List<Song> from, Set<String> shown, int max) {
        List<Song> rows = new ArrayList<Song>();
        for (int i = 0; i < from.size() && rows.size() < max; i++) if (shown.add(from.get(i).videoId)) rows.add(from.get(i));
        songSection(title, kind, rows, rows, 0);
    }

    private void entitySection(String title, int kind, List<YtMusic.Entity> rows, int max) {
        if (rows.isEmpty()) return;
        sectionHeader(title, kind);
        for (int i = 0; i < rows.size() && i < max; i++) {
            if (i > 0) divider();
            addCell(entityRow(rows.get(i), kind == ARTISTS));
        }
    }

    // ------------------------------------------------------------ a filtered page

    private void showFiltered(Filtered f) {
        begin(false);
        setFilters(true);
        current = f;
        f.rendered = 0;
        appendRows(f, 0);
        scroll.scrollTo(0, 0);
        content.post(new Runnable() { @Override public void run() { maybeLoadMore(); } });
    }

    private void appendRows(final Filtered f, int from) {
        final List<Song> songs = new ArrayList<Song>();
        for (int i = 0; i < f.rows.size(); i++) if (f.rows.get(i) instanceof Song) songs.add((Song) f.rows.get(i));
        for (int i = from; i < f.rows.size(); i++) {
            Object o = f.rows.get(i);
            if (f.rendered > 0) divider();
            if (o instanceof Song) {
                final Song s = (Song) o;
                final int idx = songs.indexOf(s);
                addCell(songRow(s, new View.OnClickListener() {
                    @Override public void onClick(View v) { saveRecent(songJson(s)); Taste.noteSong(act, s, lastQuery); host.hideKeyboard(); host.play(new ArrayList<Song>(songs), Math.max(0, idx)); }
                }));
            } else {
                addCell(entityRow((YtMusic.Entity) o, filter == ARTISTS));
            }
            f.rendered++;
        }
    }

    /** Asks for the next page when the list is within a few rows of its end. */
    private void maybeLoadMore() {
        final Filtered f = current;
        if (f == null || mode != YT || filter == ALL || loadingMore || f.done || f.pager == null || !f.pager.hasMore()) return;
        int left = content.getHeight() - scroll.getScrollY() - scroll.getHeight();
        if (left > dp(260)) return;
        loadingMore = true;
        moreSkeleton = Skeletons.songRows(act, 3, filter == ARTISTS);
        content.addView(moreSkeleton, new LinearLayout.LayoutParams(-1, -2));
        final int my = gen, fil = filter;
        YtMusic.pageAsync(f.pager, new YtMusic.Cb<YtMusic.AllResult>() {
            @Override public void onResult(YtMusic.AllResult page) {
                if (my != gen || current != f) return;
                removeMoreSkeleton();
                int before = f.rows.size();
                addRows(f, page, fil);
                if (f.rows.size() == before) emptyPages++; else emptyPages = 0;
                if (!f.pager.hasMore() || emptyPages >= 3) f.done = true;
                typingPace = false;
                arrivals = SLOTS;   // rows that come from a scroll are simply there
                appendRows(f, before);
                loadingMore = false;
                content.post(new Runnable() { @Override public void run() { maybeLoadMore(); } });
            }
            @Override public void onError(Exception e) {
                if (my != gen || current != f) return;
                removeMoreSkeleton();
                f.done = true;
                loadingMore = false;
            }
        });
    }

    private void removeMoreSkeleton() {
        if (moreSkeleton != null) content.removeView(moreSkeleton);
        moreSkeleton = null;
    }

    // ------------------------------------------------------------ the Library source

    private void showLibrary(String q) {
        libQuery = q;
        libFound = host.librarySearch(q);
        renderLibrary(q);
    }

    private void renderLibrary(String q) {
        begin(false);
        if (libFound.isEmpty()) {
            setFilters(false);
            message("Nothing in your library matches \u201C" + q + "\u201D.");
            return;
        }
        final List<Song> songs = new ArrayList<Song>();
        List<Item> artists = new ArrayList<Item>(), albums = new ArrayList<Item>(), lists = new ArrayList<Item>();
        for (int i = 0; i < libFound.size(); i++) {
            Item it = libFound.get(i);
            if (it.type == Item.SONG) { if (it.art != null) songs.add(it.art); }
            else if (it.type == Item.ARTIST) artists.add(it);
            else if (it.type == Item.ALBUM) albums.add(it);
            else lists.add(it);
        }
        // One row of tabs: the kinds that have hits, and only when there is more than one kind.
        List<Integer> kinds = new ArrayList<Integer>();
        if (!songs.isEmpty()) kinds.add(SONGS);
        if (!albums.isEmpty()) kinds.add(ALBUMS);
        if (!artists.isEmpty()) kinds.add(ARTISTS);
        if (!lists.isEmpty()) kinds.add(PLAYLISTS);
        boolean tabbed = kinds.size() >= 2;
        if (tabbed) {
            int[] fs = new int[kinds.size() + 1];
            fs[0] = ALL;
            for (int i = 0; i < kinds.size(); i++) fs[i + 1] = kinds.get(i);
            if (libFilter != ALL && !kinds.contains(Integer.valueOf(libFilter))) libFilter = ALL;
            buildPills(fs, libFilter);
            setFilters(true);
        } else {
            libFilter = ALL;
            setFilters(false);
        }
        boolean all = libFilter == ALL;
        if (all) {
            View card = libraryTop(q, songs, artists, albums, lists);
            if (card != null) { content.addView(card, new LinearLayout.LayoutParams(-1, -2)); arrivals++; }
        }
        // The Library keeps its artists and albums above its songs, which can be many.
        int[] order = {ARTISTS, ALBUMS, PLAYLISTS, SONGS};
        for (int k = 0; k < order.length; k++) {
            int kind = order[k];
            if (!all && kind != libFilter) continue;
            boolean preview = all && tabbed && kind != SONGS;
            if (kind == SONGS) {
                if (songs.isEmpty()) continue;
                sortSongs(songs);
                if (all) sectionTitle("Songs");
                if (songs.size() >= 2) addCell(sortRow(q));
                for (int i = 0; i < songs.size(); i++) {
                    final int idx = i;
                    final Song s = songs.get(i);
                    if (i > 0) divider();
                    addCell(songRow(s, new View.OnClickListener() {
                        @Override public void onClick(View v) { host.hideKeyboard(); host.play(songs, idx); }
                    }));
                }
            } else {
                List<Item> src = kind == ARTISTS ? artists : kind == ALBUMS ? albums : lists;
                if (src.isEmpty()) continue;
                int n = preview ? Math.min(PREVIEW_ROWS, src.size()) : src.size();
                if (all) sectionTitle(FILTER_LABEL[kind]);
                for (int i = 0; i < n; i++) {
                    final Item it = src.get(i);
                    if (i > 0) divider();
                    addCell(browseRow(null, it.art, it.title, blankTo(it.sub, kind == ARTISTS ? "Artist" : kind == ALBUMS ? "Album" : "Playlist"),
                            kind == ARTISTS, new View.OnClickListener() {
                                @Override public void onClick(View v) { host.hideKeyboard(); host.libraryItem(it); }
                            }));
                }
            }
        }
        scroll.scrollTo(0, 0);
    }

    // ------------------------------------------------------------ the top result

    private static final class Top {
        Song song;                 // a song, or
        YtMusic.Entity entity;     // an artist, album or playlist
        Item item;                 // an item of the Library
    }

    private static String fold(String t) {
        if (t == null) return "";
        StringBuilder b = new StringBuilder();
        String l = t.toLowerCase(Locale.ROOT);
        boolean gap = true;
        for (int i = 0; i < l.length(); i++) {
            char c = l.charAt(i);
            if (Character.isLetterOrDigit(c)) { b.append(c); gap = false; }
            else if (!gap) { b.append(' '); gap = true; }
        }
        return b.toString().trim();
    }

    private static int nameScore(String name, String term) {
        String f = fold(name);
        if (f.equals(term)) return 4;
        if (f.startsWith(term)) return 3;
        if (f.contains(" " + term)) return 2;
        if (f.contains(term)) return 1;
        return 0;
    }

    private Top bestOf(String query, List<Song> songs, List<YtMusic.Entity> artists, List<YtMusic.Entity> albums,
                       List<YtMusic.Entity> lists, List<Item> libArtists, List<Item> libAlbums, List<Item> libLists) {
        String term = fold(query);
        if (term.length() == 0) return null;
        Top best = null;
        int bestScore = -1;
        // Artists first, then songs, albums and playlists: the order a tie is settled in.
        List<Object> pool = new ArrayList<Object>();
        if (artists != null) pool.addAll(artists);
        if (libArtists != null) pool.addAll(libArtists);
        pool.addAll(songs);
        if (albums != null) pool.addAll(albums);
        if (libAlbums != null) pool.addAll(libAlbums);
        if (lists != null) pool.addAll(lists);
        if (libLists != null) pool.addAll(libLists);
        for (int i = 0; i < pool.size(); i++) {
            Object o = pool.get(i);
            String name = o instanceof Song ? ((Song) o).title : o instanceof YtMusic.Entity ? ((YtMusic.Entity) o).name : ((Item) o).title;
            int score = nameScore(name, term);
            if (score > bestScore) {
                bestScore = score;
                Top t = new Top();
                if (o instanceof Song) t.song = (Song) o; else if (o instanceof YtMusic.Entity) t.entity = (YtMusic.Entity) o; else t.item = (Item) o;
                best = t;
            }
        }
        if (bestScore == 0 && !songs.isEmpty()) {
            Top t = new Top();
            t.song = songs.get(0);
            return t;
        }
        return best;
    }

    private Top topResult(String q, List<Song> songs, List<YtMusic.Entity> artists, List<YtMusic.Entity> albums, List<YtMusic.Entity> lists) {
        return bestOf(q, songs, artists, albums, lists, null, null, null);
    }

    private View libraryTop(String q, final List<Song> songs, List<Item> artists, List<Item> albums, List<Item> lists) {
        Top t = bestOf(q, songs, null, null, null, artists, albums, lists);
        if (t == null) return null;
        if (t.song != null) {
            final Song s = t.song;
            return topCard(s.title, s.artist, null, s, false, s, new View.OnClickListener() {
                @Override public void onClick(View v) { host.hideKeyboard(); host.play(songs, Math.max(0, songs.indexOf(s))); }
            });
        }
        final Item it = t.item;
        boolean round = it.type == Item.ARTIST;
        return topCard(it.title, blankTo(it.sub, round ? "Artist" : it.type == Item.ALBUM ? "Album" : "Playlist"), null, it.art, round, null,
                new View.OnClickListener() { @Override public void onClick(View v) { host.hideKeyboard(); host.libraryItem(it); } });
    }

    private View topSongCard(final Song s) {
        return topCard(s.title, s.artist, s.thumbUrl, null, false, s, new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveRecent(songJson(s));
                Taste.noteSong(act, s, lastQuery);
                host.hideKeyboard();
                List<Song> one = new ArrayList<Song>();
                one.add(s);
                host.play(one, 0);
            }
        });
    }

    /** A rounded card, faintly tinted with the artwork's own colour: "Top result", the art, its name, and Play / Playlist. */
    private View topCard(String title, String subtitle, String artUrl, Song localArt, boolean round, final Song song, View.OnClickListener open) {
        LinearLayout outer = new LinearLayout(act);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(16), dp(18), dp(16), dp(8));

        final LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        final GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(CARD_BASE);
        card.setBackground(bg);
        card.setOnClickListener(open);
        if (song != null) {
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { GlassMenu.holdNext = true; try { host.songMore(song, v); } finally { GlassMenu.holdNext = false; } return true; }
            });
        }
        outer.addView(card, new LinearLayout.LayoutParams(-1, -2));

        TextView label = text("Top result", 14, Color.WHITE, 500);
        card.addView(label, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(10);
        card.addView(row, rp);

        ImageView art = artView(72, round ? 36 : 10);
        loadArt(art, localArt, artUrl, new TintTarget() {
            @Override public void tint(int accent) { bg.setColor(ColorUtil.mix(CARD_BASE, accent | 0xFF000000, 0.16f)); }
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(72), dp(72));
        ap.rightMargin = dp(14);
        row.addView(art, ap);
        ArtLoader.shape(art, round ? null : artUrl);

        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title == null ? "" : title, 20, Color.WHITE, 700);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        TextView s = text(subtitle == null ? "" : subtitle, 14, MUTED, 400);
        s.setSingleLine(true);
        s.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = dp(4);
        tx.addView(t);
        tx.addView(s, sp);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));

        if (song != null) {
            ImageView more = new ImageView(act);
            more.setImageResource(R.drawable.ic_more_vert);
            more.setColorFilter(Color.WHITE);
            more.setPadding(dp(6), dp(6), dp(6), dp(6));
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { host.songMore(song, v); }
            });
            row.addView(more, new LinearLayout.LayoutParams(dp(36), dp(36)));

            // Filled, so they stand out against the tinted card.
            LinearLayout buttons = new LinearLayout(act);
            buttons.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
            bp.topMargin = dp(12);
            card.addView(buttons, bp);
            buttons.addView(pillButton("Play", R.drawable.ic_play, true, open), new LinearLayout.LayoutParams(-2, dp(40)));
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-2, dp(40));
            pp.leftMargin = dp(10);
            buttons.addView(pillButton("Playlist", R.drawable.ic_playlist_add, false, new View.OnClickListener() {
                @Override public void onClick(View v) { host.addToPlaylist(song); }
            }), pp);
        }
        return outer;
    }

    private View pillButton(String label, int icon, boolean filled, View.OnClickListener click) {
        LinearLayout b = new LinearLayout(act);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), 0, dp(24), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(filled ? Color.WHITE : 0x24FFFFFF);
        b.setBackground(bg);
        int ink = filled ? 0xFF111111 : Color.WHITE;
        ImageView i = new ImageView(act);
        i.setImageResource(icon);
        i.setColorFilter(ink);
        b.addView(i, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = text(label, 14, ink, 500);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(6);
        b.addView(t, tp);
        b.setOnClickListener(click);
        return b;
    }

    // ------------------------------------------------------------ search suggestions

    private boolean typeaheadWanted(int my, String q) {
        return my == sugGen && !submitted && mode == YT && q.equals(input.getText().toString().trim());
    }

    /** What YouTube Music would complete the half-typed query to. A failure is left on the floor: the field still works. */
    private void fetchSuggestions() {
        final String q = input.getText().toString().trim();
        if (q.length() == 0 || mode != YT || submitted) return;
        final int my = sugGen;
        InnerTube.suggestAsync(q, new YtMusic.Cb<List<String>>() {
            @Override public void onResult(List<String> l) {
                if (!typeaheadWanted(my, q)) return;
                sugList.clear();
                sugList.addAll(l);
                renderSuggestions(q);
            }
            @Override public void onError(Exception e) { }
        });
    }

    /** A few playable songs for the query, shown under the completions. */
    private void fetchTypeahead() {
        final String q = input.getText().toString().trim();
        if (q.length() < 2 || mode != YT || submitted) return;
        final int my = sugGen;
        YtMusic.searchAsync(q, new YtMusic.SearchCb() {
            @Override public void onResult(List<Song> l) {
                if (!typeaheadWanted(my, q)) return;
                typeSongs.clear();
                for (int i = 0; i < l.size() && i < TYPEAHEAD_MAX; i++) typeSongs.add(l.get(i));
                renderSuggestions(q);
            }
            @Override public void onError(Exception e) { }
        });
    }

    private void renderSuggestions(String q) {
        msg.setVisibility(View.GONE);
        begin(true);
        showingSuggest = true;
        setFilters(false);
        // A list-level inset, so the gap under the field stays put whatever the first row does.
        content.addView(new View(act), new LinearLayout.LayoutParams(-1, dp(8)));
        // Element 0 of YouTube's answer is often the text itself, already visible in the field: skip it.
        List<String> terms = new ArrayList<String>();
        for (int i = 0; i < sugList.size() && terms.size() < SUGGEST_MAX; i++) {
            String term = sugList.get(i);
            if (term.equalsIgnoreCase(q) || terms.contains(term)) continue;
            terms.add(term);
        }
        for (int i = 0; i < terms.size(); i++) addCell(suggestionRow(terms.get(i)));
        if (!typeSongs.isEmpty()) {
            View line = new View(act);
            line.setBackgroundColor(0x0FFFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
            lp.setMargins(dp(16), 0, dp(16), 0);
            content.addView(line, lp);
            final List<Song> songs = new ArrayList<Song>(typeSongs);
            for (int i = 0; i < songs.size(); i++) {
                final Song s = songs.get(i);
                addCell(typeaheadRow(s, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        saveRecent(songJson(s));
                        Taste.noteSong(act, s, input.getText().toString().trim());
                        host.hideKeyboard();
                        List<Song> one = new ArrayList<Song>();
                        one.add(s);
                        host.play(one, 0);
                    }
                }));
            }
        }
        scroll.scrollTo(0, 0);
    }

    /** One completion: tap the text to search it, or the arrow to put it in the field and keep typing. */
    private View suggestionRow(final String term) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));
        ImageView icon = new ImageView(act);
        icon.setImageResource(R.drawable.ic_search);
        icon.setColorFilter(MUTED);
        row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = text(term, 16, Color.WHITE, 600);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(16);
        row.addView(t, tp);
        ImageView fill = new ImageView(act);
        fill.setImageResource(R.drawable.ic_north_west);
        fill.setColorFilter(MUTED);
        fill.setPadding(dp(11), dp(11), dp(11), dp(11));
        fill.setContentDescription("Edit " + term);
        fill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                input.setText(term);    // the watcher asks for completions of the longer text
                input.setSelection(input.getText().length());
            }
        });
        row.addView(fill, new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchSuggestion(term); }
        });
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(52)));
        return row;
    }

    private void searchSuggestion(String term) {
        handler.removeCallbacks(debounced);
        suppress = true;
        input.setText(term);
        input.setSelection(input.getText().length());
        suppress = false;
        Taste.noteQuery(act, term);
        host.hideKeyboard();
        runSearch();
    }

    /** A media row of the typeahead: 52dp cover, title and artist. Tap plays it; hold opens the song menu. */
    private View typeaheadRow(final Song s, View.OnClickListener click) {
        View row = songRowBody(s, click, false);
        row.setPadding(dp(16), dp(6), dp(16), dp(6));
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { GlassMenu.holdNext = true; try { host.songMore(s, v); } finally { GlassMenu.holdNext = false; } return true; }
        });
        return row;
    }

    // ------------------------------------------------------------ recents

    private void showRecents() {
        showingSuggest = false;
        current = null;
        begin(false);
        setFilters(false);
        if (mode == SPOTIFY || mode == ADDONS) return;
        // The Library has no recents: its page is its own empty message until something is typed.
        final List<JSONObject> l = mode == LIB ? new ArrayList<JSONObject>() : recents();
        if (l.isEmpty()) {
            message(mode == LIB ? "Search the songs and artists in your library." : "Search millions of songs on YouTube Music.");
            return;
        }
        msg.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView t = text("Recent searches", 22, Color.WHITE, 700);
        head.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView clear = text("Clear", 16, Color.WHITE, 600);
        clear.setPadding(dp(10), dp(4), dp(10), dp(4));
        clear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Prefs.putRaw(act, RECENTS, "[]"); showRecents(); }
        });
        head.addView(clear);
        addCell(head);
        for (int i = 0; i < l.size(); i++) {
            final JSONObject o = l.get(i);
            final String kind = o.optString("k");
            if ("query".equals(kind)) addCell(recentTermRow(o));
            else addCell(recentEntityRow(o));
        }
    }

    /** What was searched for, as words: a clock, the words, and a cross. */
    private View recentTermRow(final JSONObject o) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));
        ImageView icon = new ImageView(act);
        icon.setImageResource(R.drawable.ic_clock);
        icon.setColorFilter(MUTED);
        row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = text(o.optString("n"), 16, Color.WHITE, 600);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(16);
        row.addView(t, tp);
        row.addView(removeButton(o), new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openRecent(o); }
        });
        return row;
    }

    /** A thing that was opened from the results: its cover, its name and what it is, and a cross. */
    private View recentEntityRow(final JSONObject o) {
        String kind = o.optString("k");
        String sub = o.optString("s");
        if (sub.length() == 0) sub = "artist".equals(kind) ? "Artist" : "album".equals(kind) ? "Album" : "Song";
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), dp(8), dp(6));
        FrameLayout box = new FrameLayout(act);
        ImageView art = artView(52, 8);
        loadArt(art, null, o.optString("t", null), null);
        box.addView(art, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(52), dp(52));
        ap.rightMargin = dp(14);
        row.addView(box, ap);
        ArtLoader.shape(box, o.optString("t", null));
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        boolean isSong = "song".equals(kind);
        if (isSong) sub = subtitleOf(sub, o.optLong("v"));
        TextView badge = explicitBadge(isSong && o.optBoolean("e"), Color.WHITE);
        TextView t = lineText(o.optString("n"), 16, Color.WHITE, 600, 24);
        TextView s = lineText(sub, 14, MUTED, 400, 20);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(2);
        tx.addView(titleLine(badge, t));
        tx.addView(s, sp);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(removeButton(o), new LinearLayout.LayoutParams(dp(40), dp(40)));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openRecent(o); }
        });
        if ("song".equals(kind)) {
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { GlassMenu.holdNext = true; try { host.songMore(songFrom(o), v); } finally { GlassMenu.holdNext = false; } return true; }
            });
            RowRef ref = new RowRef();
            ref.song = songFrom(o);
            ref.title = t;
            ref.badge = badge;
            ref.artBox = box;
            ref.wash = false;
            row.setTag(ref);
            applyCurrent(row, ref);
        }
        return row;
    }

    private View removeButton(final JSONObject o) {
        ImageView x = new ImageView(act);
        x.setImageResource(R.drawable.ic_close);
        x.setColorFilter(MUTED);
        x.setPadding(dp(11), dp(11), dp(11), dp(11));
        x.setContentDescription("Remove " + o.optString("n") + " from recent searches");
        x.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { removeRecent(o); showRecents(); }
        });
        return x;
    }

    private void openRecent(JSONObject o) {
        String kind = o.optString("k");
        host.hideKeyboard();
        if ("query".equals(kind)) {
            suppress = true;
            input.setText(o.optString("n"));
            input.setSelection(input.getText().length());
            suppress = false;
            handler.removeCallbacks(debounced);
            Taste.noteQuery(act, o.optString("n"));
            runSearch();
        } else if ("song".equals(kind)) {
            Song s = songFrom(o);
            List<Song> one = new ArrayList<Song>();
            one.add(s);
            host.play(one, 0);
        } else {
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = "album".equals(kind) ? YtMusic.Entity.ALBUM : YtMusic.Entity.ARTIST;
            e.name = o.optString("n"); e.sub = o.optString("s"); e.url = o.optString("u"); e.thumb = o.optString("t", null);
            if (e.kind == YtMusic.Entity.ALBUM) host.openAlbum(e); else host.openArtist(e);
        }
    }

    private List<JSONObject> recents() {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(act, RECENTS, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (Exception ignored) { }
        return out;
    }

    private void writeRecents(List<JSONObject> l) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < l.size() && i < 25; i++) a.put(l.get(i));
        Prefs.putRaw(act, RECENTS, a.toString());
    }

    private void saveRecent(JSONObject o) {
        List<JSONObject> l = recents();
        for (int i = l.size() - 1; i >= 0; i--) if (same(l.get(i), o)) l.remove(i);
        l.add(0, o);
        writeRecents(l);
    }

    private void removeRecent(JSONObject o) {
        List<JSONObject> l = recents();
        for (int i = l.size() - 1; i >= 0; i--) if (same(l.get(i), o)) l.remove(i);
        writeRecents(l);
    }

    private boolean same(JSONObject a, JSONObject b) {
        return a.optString("k").equals(b.optString("k")) && a.optString("n").equals(b.optString("n")) && a.optString("u").equals(b.optString("u")) && a.optString("id").equals(b.optString("id"));
    }

    private JSONObject queryJson(String q) {
        JSONObject o = new JSONObject();
        try { o.put("k", "query"); o.put("n", q); o.put("s", "Search"); } catch (Exception ignored) { }
        return o;
    }

    private JSONObject entityJson(YtMusic.Entity e) {
        JSONObject o = new JSONObject();
        try {
            o.put("k", e.kind == YtMusic.Entity.ALBUM ? "album" : "artist");
            o.put("n", e.name); o.put("s", e.sub == null ? "" : e.sub); o.put("u", e.url == null ? "" : e.url);
            if (e.thumb != null) o.put("t", e.thumb);
        } catch (Exception ignored) { }
        return o;
    }

    private JSONObject songJson(Song s) {
        JSONObject o = new JSONObject();
        try {
            o.put("k", "song"); o.put("n", s.title); o.put("s", s.artist == null ? "" : s.artist);
            o.put("id", s.videoId == null ? "" : s.videoId); o.put("w", s.webUrl == null ? "" : s.webUrl); o.put("dur", s.duration);
            o.put("e", s.explicit || InnerTube.isExplicit(s.videoId)); o.put("v", s.views);
            if (s.thumbUrl != null) o.put("t", s.thumbUrl);
        } catch (Exception ignored) { }
        return o;
    }

    private Song songFrom(JSONObject o) {
        Song s = new Song();
        s.remote = true;
        s.videoId = o.optString("id");
        s.webUrl = o.optString("w");
        s.id = Song.idFor(s.videoId);
        s.title = o.optString("n");
        s.artist = o.optString("s");
        s.album = "YouTube Music";
        s.duration = o.optLong("dur");
        s.explicit = o.optBoolean("e");
        s.views = o.optLong("v");
        s.thumbUrl = o.optString("t", null);
        return s;
    }

    // ------------------------------------------------------------ building the list

    /** A new list takes the place of the one before: it is cleared, and its rows come in from the top down. */
    private void begin(boolean typing) {
        content.removeAllViews();
        msg.setVisibility(View.GONE);
        arrivals = firstList ? SLOTS : 0;
        firstList = false;
        typingPace = typing;
    }

    /** Adds a row to the list; one of the first dozen of an arrival eases up into place. */
    private void addCell(View v) {
        content.addView(v, v.getLayoutParams() == null ? new LinearLayout.LayoutParams(-1, -2) : v.getLayoutParams());
        if (arrivals < SLOTS) {
            long step = typingPace ? TYPING_STEP : ARRIVE_STEP;
            v.setAlpha(0f);
            v.setTranslationY(dp(typingPace ? TYPING_RISE : ARRIVE_RISE));
            v.animate().alpha(1f).translationY(0f).setStartDelay(arrivals * step)
                    .setDuration(typingPace ? TYPING_MS : ARRIVE_MS).setInterpolator(new DecelerateInterpolator(2f)).start();
        }
        arrivals++;
    }

    /** A message at the top of the page, as the original's MessageState: centred text, room above and below. */
    private void message(String t) {
        TextView v = text(t, 16, MUTED, 400);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(22), dp(48), dp(22), dp(48));
        addCell(v);
    }

    private TextView text(String t, float sp, int color, int weight) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setTypeface(Fonts.of(v.getContext(), weight));
        return v;
    }

    private void sectionTitle(String t) {
        TextView v = text(t, 14, Color.WHITE, 500);
        v.setPadding(dp(16), dp(16), dp(16), dp(6));
        addCell(v);
    }

    /** The line between two rows of a section: hairline thin, starting clear of the artwork. */
    private void divider() {
        View line = new View(act);
        line.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
        lp.leftMargin = dp(84);
        content.addView(line, lp);
        if (arrivals < SLOTS) {
            line.setAlpha(0f);
            line.animate().alpha(1f).setStartDelay(arrivals * (typingPace ? TYPING_STEP : ARRIVE_STEP)).setDuration(typingPace ? TYPING_MS : ARRIVE_MS).start();
        }
    }

    private static String blankTo(String s, String fallback) { return s == null || s.trim().length() == 0 ? fallback : s; }

    /**
     * A line of a row as the original sets it: no font padding, a fixed line (24sp for the title, 20sp for
     * the second line, the Material title and body lines), one line, and always flush to the start so an
     * Arabic title sits at the left like a Latin one.
     */
    private TextView lineText(String t, float sp, int color, int weight, float lineSp) {
        TextView v = text(t, sp, color, weight);
        v.setIncludeFontPadding(false);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        v.setHeight(Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, lineSp, act.getResources().getDisplayMetrics())));
        return v;
    }

    /** The title with the outlined E ahead of it when the badge is shown: 6dp between, as the original has it. */
    private View titleLine(TextView badge, TextView title) {
        LinearLayout l = new LinearLayout(act);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.rightMargin = dp(6);
        l.addView(badge, bp);
        l.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        return l;
    }

    /** The catalogue's outlined E for explicit audio: 11sp, a 1dp line at 72%, 2dp corners, 3dp either side. */
    private TextView explicitBadge(boolean show, int color) {
        TextView b = text("E", 11, color, 500);
        b.setIncludeFontPadding(false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(3), 0, dp(3), 0);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(2));
        g.setColor(Color.TRANSPARENT);
        b.setBackground(g);
        tintBadge(b, color);
        b.setVisibility(show ? View.VISIBLE : View.GONE);
        return b;
    }

    private void tintBadge(TextView b, int color) {
        b.setTextColor(color);
        if (b.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) b.getBackground()).setStroke(Math.max(1, dp(1)), (color & 0x00FFFFFF) | 0xB8000000);
        }
    }

    /** A video's second line: who made it, then how often it was watched. */
    private static String subtitleOf(String artist, long views) {
        String a = artist == null ? "" : artist;
        if (views <= 0) return a;
        String v = count(views) + " views";
        return a.length() == 0 ? v : a + " \u2022 " + v;
    }

    /** The marks arrived after the rows were drawn: show the E on every row of a song that carries one. */
    private void refreshExplicit(View v) {
        Object tag = v.getTag();
        if (tag instanceof RowRef) {
            RowRef r = (RowRef) tag;
            if (r.badge != null && r.song != null && (r.song.explicit || InnerTube.isExplicit(r.song.videoId))) {
                r.badge.setVisibility(View.VISIBLE);
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) refreshExplicit(g.getChildAt(i));
        }
    }

    private static String count(long n) {
        if (n >= 1000000) return String.format(Locale.US, "%.1fM", n / 1000000f);
        if (n >= 1000) return String.format(Locale.US, "%.1fK", n / 1000f);
        return String.valueOf(n);
    }

    private static String time(long ms) {
        if (ms <= 0) return null;
        long s = ms / 1000, h = s / 3600, m = (s % 3600) / 60, r = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, r) : String.format(Locale.US, "%d:%02d", m, r);
    }

    private interface TintTarget { void tint(int accent); }

    private ImageView artView(final float sizeDp, final float radiusDp) {
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackgroundColor(0x22FFFFFF);
        art.setClipToOutline(true);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(radiusDp)); }
        });
        return art;
    }

    private void loadArt(final ImageView art, Song localArt, String artUrl, final TintTarget tint) {
        Song src = localArt;
        if (src == null && artUrl != null && artUrl.length() > 0) {
            src = new Song(); src.remote = true; src.thumbUrl = artUrl; src.videoId = artUrl; src.id = Song.idFor(artUrl);
        }
        if (src != null) ArtLoader.load(act, src, ArtLoader.S_ROW, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b == null) return;
                art.setImageBitmap(b);
                if (tint != null) {
                    int c = ColorUtil.dominant(b);
                    if (c != 0) tint.tint(c);
                }
            }
        });
    }

    /** What a row of the list keeps, so the one that is playing can be marked and unmarked as the player moves. */
    private static final class RowRef {
        Song song;
        TextView title;
        TextView badge;   // the outlined E before an explicit song's title
        FrameLayout artBox;
        WaveBars bars;
        boolean current;
        boolean wash = true;   // the results tint the current row; a recent search only recolours its title
    }

    /** A song row of the results: 52dp cover, title, artist, the length, and the song menu. */
    private View songRow(final Song s, View.OnClickListener click) {
        LinearLayout row = songRowBody(s, click, true);
        row.setPadding(dp(16), dp(4), dp(16), dp(4));
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { GlassMenu.holdNext = true; try { host.songMore(s, v); } finally { GlassMenu.holdNext = false; } return true; }
        });
        return row;
    }

    private LinearLayout songRowBody(final Song s, View.OnClickListener click, boolean trailing) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final RowRef ref = new RowRef();
        ref.song = s;
        FrameLayout box = new FrameLayout(act);
        ImageView art = artView(52, 8);
        loadArt(art, s.remote ? null : s, s.remote ? s.thumbUrl : null, null);
        box.addView(art, new FrameLayout.LayoutParams(-1, -1));
        ref.artBox = box;
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(52), dp(52));
        ap.rightMargin = dp(14);
        row.addView(box, ap);
        ArtLoader.shape(box, s.thumbUrl);
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView badge = explicitBadge(s.explicit || InnerTube.isExplicit(s.videoId), Color.WHITE);
        TextView t = lineText(s.title == null ? "" : s.title, 16, Color.WHITE, 600, 24);
        ref.title = t;
        ref.badge = badge;
        TextView sub = lineText(subtitleOf(s.artist, s.views), 14, MUTED, 400, 20);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(2);
        tx.addView(titleLine(badge, t));
        tx.addView(sub, sp);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        if (trailing) {
            String len = time(s.duration);
            if (len != null) {
                TextView dur = text(len, 12, MUTED, 600);
                LinearLayout.LayoutParams dp0 = new LinearLayout.LayoutParams(-2, -2);
                dp0.leftMargin = dp(8);
                row.addView(dur, dp0);
            }
            ImageView more = new ImageView(act);
            more.setImageResource(R.drawable.ic_more_vert);
            more.setColorFilter(MUTED);
            more.setPadding(dp(8), dp(8), dp(8), dp(8));
            more.setContentDescription("More");
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { host.songMore(s, v); }
            });
            row.addView(more, new LinearLayout.LayoutParams(dp(36), dp(36)));
        }
        row.setOnClickListener(click);
        row.setTag(ref);
        applyCurrent(row, ref);
        return row;
    }

    /** An artist, album or playlist row: 52dp cover (round for an artist), its name and what it is. */
    private View entityRow(final YtMusic.Entity e, final boolean artist) {
        String sub = artist ? (e.count > 0 ? "Artist \u2022 " + count(e.count) + " subscribers" : "Artist") : blankTo(e.sub, "Album");
        return browseRow(e.thumb, null, e.name, sub, artist, new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveRecent(entityJson(e));
                if (artist) Taste.noteArtist(act, e, lastQuery); else Taste.noteQuery(act, lastQuery);
                host.hideKeyboard();
                if (artist) host.openArtist(e); else host.openAlbum(e);
            }
        });
    }

    private View browseRow(String artUrl, Song localArt, String title, String sub, boolean circle, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(8), dp(16), dp(8));
        ImageView art = artView(52, circle ? 26 : 8);
        loadArt(art, localArt, artUrl, null);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(52), dp(52));
        ap.rightMargin = dp(14);
        row.addView(art, ap);
        ArtLoader.shape(art, circle ? null : artUrl);
        LinearLayout tx = new LinearLayout(act);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView t = lineText(title == null ? "" : title, 16, Color.WHITE, 600, 24);
        TextView s = lineText(sub == null ? "" : sub, 14, MUTED, 400, 20);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(2);
        tx.addView(t);
        tx.addView(s, sp);
        row.addView(tx, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(click);
        return row;
    }

    // ------------------------------------------------------------ the song that is playing

    private void refreshCurrent(View v) {
        Object tag = v.getTag();
        if (tag instanceof RowRef) applyCurrent(v, (RowRef) tag);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) refreshCurrent(g.getChildAt(i));
        }
    }

    /** The row of the song that is playing: its title and a faint wash in the song's colour, and bars over the cover while it plays. */
    private void applyCurrent(View row, RowRef ref) {
        long id = host.playingId();
        boolean cur = ref.song != null && id != -1 && ref.song.id == id;
        boolean playing = cur && host.isPlaying();
        int accent = host.accent() | 0xFF000000;
        ref.current = cur;
        ref.title.setTextColor(cur ? accent : Color.WHITE);
        if (ref.badge != null) tintBadge(ref.badge, cur ? accent : Color.WHITE);
        if (ref.wash) row.setBackgroundColor(cur ? (accent & 0x00FFFFFF) | 0x24000000 : Color.TRANSPARENT);
        if (playing && ref.bars == null) {
            ref.bars = new WaveBars(act);
            ref.artBox.addView(ref.bars, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        } else if (!playing && ref.bars != null) {
            ref.artBox.removeView(ref.bars);
            ref.bars = null;
        }
    }


}
