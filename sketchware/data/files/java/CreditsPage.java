package com.my.dial;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * What follows the player on the same page: the people behind the song, one row per name with its roles under it,
 * on glass cards. The player scrolls up with it (see [Follow]) over its own background, which stays where it is.
 * The names come from YouTube Music's own "Song credits" page.
 */
public class CreditsPage extends IosScrollView {

    public interface Host {
        void openArtist(String name);
        void openReviews(Song s);
        void explore(String heading, List<Song> songs);
    }

    /** The player moves with the page: [offset] is how far up it goes. */
    public interface Follow {
        void onOffset(int offset);
    }

    private static final class Credits {
        final Map<String, List<String>> people = new LinkedHashMap<String, List<String>>();
        String source;
    }

    private final Activity act;
    private final Host host;
    private final View spacer;
    private final LinearLayout panel, rows;
    private final List<View> panes = new ArrayList<View>();
    private View scene;
    private Follow follow;
    private float pull;
    private boolean live, dragging;
    private int dragFrom, topInset;
    private ObjectAnimator move;
    private Song song;
    private long loadedFor = Long.MIN_VALUE;
    private boolean passing;

    public CreditsPage(Activity a, Host h) {
        super(a);
        act = a;
        host = h;
        setVerticalScrollBarEnabled(false);
        setFillViewport(false);

        LinearLayout content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        spacer = new View(a);
        content.addView(spacer, new LinearLayout.LayoutParams(-1, 0));

        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);

        rows = new LinearLayout(a);
        rows.setOrientation(LinearLayout.VERTICAL);
        panel.addView(rows, new LinearLayout.LayoutParams(-1, -2));

        content.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        addView(content, new FrameLayout.LayoutParams(-1, -2));
        setBlockTopBounce(true);     // the player's top is the page's top
        setVerticalFadingEdgeEnabled(true);
    }

    /** [sceneBehind] is what the glass cards blur: the player's background, which does not scroll. */
    public void attach(View sceneBehind, Follow f) {
        scene = sceneBehind;
        follow = f;
    }

    /** While the player is up the cards are read ahead, so they are there as soon as the page is scrolled. */
    public void setLive(boolean on) {
        live = on;
        if (on && song != null) load();
    }

    public void setInsets(int top, int bottom) {
        panel.setPadding(0, dp(8), 0, bottom + dp(12));
        topInset = top;
        setFadingEdgeLength(top + dp(16));
    }

    @Override protected float getBottomFadingEdgeStrength() { return 0f; }

    @Override protected void onMeasure(int w, int h) {
        spacer.getLayoutParams().height = MeasureSpec.getSize(h);
        super.onMeasure(w, h);
    }

    /** Above the cards is the player itself: its touches are left to it (a drag there scrolls through [drag]). */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            stop();
            passing = onPlayer(e.getY());
        }
        if (passing) return false;
        return super.dispatchTouchEvent(e);
    }

    @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
        super.onScrollChanged(l, t, ol, ot);
        if (t > 0 && song != null) load();
        moved();
    }

    /** The rubber band at the foot of the page takes the player along too. */
    @Override public void applyTranslation(float t) {
        super.applyTranslation(t);
        pull = t;
        moved();
    }

    private void moved() {
        if (follow != null) follow.onOffset(Math.max(0, getScrollY() - Math.round(pull)));
        if (panes != null) for (View v : panes) v.invalidate();   // glass samples what is behind it where it is now
    }

    /** The song on the player; its credits are read while the player is up, or once the page is scrolled. */
    public void setSong(Song s) {
        song = s;
        if (s != null && (live || getScrollY() > 0)) load();
    }

    public boolean shown() { return getScrollY() > 0; }

    /** True when [y] (on screen, from the top of the page) is on the player rather than on the cards under it. */
    public boolean onPlayer(float y) { return y + getScrollY() < spacer.getHeight(); }

    private void stop() {
        if (move != null) move.cancel();
    }

    /** Stops a fling where it is: of two smooth scrolls in a row, the second aborts the scroller. */
    private void halt() {
        smoothScrollBy(0, 0);
        smoothScrollBy(0, 0);
    }

    private int maxScroll() {
        View c = getChildAt(0);
        return c == null ? 0 : Math.max(0, c.getHeight() - getHeight());
    }

    /** A finger on the player, [delta] px above where it went down: the whole page follows it. */
    public void drag(float delta) {
        if (!dragging) {
            dragging = true;
            stop();
            halt();
            dragFrom = getScrollY();
        }
        scrollTo(0, Math.max(0, Math.min(maxScroll(), dragFrom + Math.round(delta))));
    }

    public void release(float velocityY) {
        dragging = false;
        if (Math.abs(velocityY) > 300f) fling(Math.round(-velocityY));
    }

    /** Scrolls on to the cards, or back to the top of the player. */
    public void glide(boolean up) {
        stop();
        halt();
        if (up && song != null) load();
        move = ObjectAnimator.ofInt(this, "scrollY", getScrollY(), up ? Math.min(maxScroll(), getHeight() - topInset) : 0);
        move.setDuration(420);
        move.setInterpolator(new PathInterpolator(0.2f, 0f, 0f, 1f));
        move.start();
    }

    public void reset() {
        stop();
        halt();
        dragging = false;
        scrollTo(0, 0);
    }

    private void load() {
        final Song s = song;
        if (s.id == loadedFor) return;
        loadedFor = s.id;
        rows.setMinimumHeight(getScrollY() > 0 ? rows.getHeight() : 0);
        rows.removeAllViews();
        panes.clear();
        if (s.videoId == null) {
            fill(s, new Credits());
            return;
        }
        LinearLayout waiting = card();
        heading(waiting, s);
        waiting.addView(ListSheet.message(act, "Loading credits"));
        InnerTube.async(new Callable<Credits>() {
            @Override public Credits call() throws Exception {
                Credits c = new Credits();
                read(new JSONObject(InnerTube.creditsRaw(s.videoId)), c);
                return c;
            }
        }, new YtMusic.Cb<Credits>() {
            @Override public void onResult(Credits c) { if (loadedFor == s.id) fill(s, c); }
            @Override public void onError(Exception e) {
                if (loadedFor != s.id) return;
                fill(s, new Credits());
                loadedFor = Long.MIN_VALUE;     // tried again the next time the page is looked at
            }
        });
    }

    private void fill(final Song s, Credits c) {
        rows.setMinimumHeight(0);
        rows.removeAllViews();
        panes.clear();
        LinearLayout people = card();
        heading(people, s);
        String main = s.artist == null ? "" : s.artist.trim();
        String mainLow = main.toLowerCase(java.util.Locale.ROOT);
        boolean listed = false;
        for (String n : c.people.keySet()) {
            if (mainLow.contains(n.toLowerCase(java.util.Locale.ROOT))) listed = true;
        }
        if (!listed && main.length() > 0) people.addView(person(main, "Main Artist", true));
        for (Map.Entry<String, List<String>> e : c.people.entrySet()) {
            String n = e.getKey();
            boolean isMain = mainLow.contains(n.toLowerCase(java.util.Locale.ROOT));
            StringBuilder roles = new StringBuilder(isMain ? "Main Artist" : "");
            for (String role : e.getValue()) {
                if (roles.length() > 0) roles.append(" \u00B7 ");
                roles.append(role);
            }
            people.addView(person(n, roles.toString(), isMain));
        }
        if (c.people.isEmpty()) people.addView(note("No more credits for this song"));
        if (c.source != null) people.addView(note("Source: " + c.source));

        if (ArtistExplore.suits(s)) {
            ArtistExplore.build(act, card(), s, new ArtistExplore.Open() {
                @Override public void open(String heading, List<Song> songs) { host.explore(heading, songs); }
            });
        }

        LinearLayout reviews = card();
        reviews.addView(ListSheet.row(act, "Reviews", "What listeners say about this song", "Open", 0xFFFFFFFF,
                new Runnable() { @Override public void run() { host.openReviews(s); } }));
    }

    private void heading(LinearLayout into, Song s) {
        TextView h = text(act, "Let's explore the creations from:", 20, 0xFFFFFFFF, 700);
        h.setPadding(dp(20), dp(14), dp(20), dp(4));
        into.addView(h);
        TextView name = text(act, ColorUtil.clean(s.title), 14, 0xB3FFFFFF, 400);
        name.setPadding(dp(20), 0, dp(20), dp(8));
        into.addView(name);
    }

    private View person(final String name, String roles, boolean view) {
        Runnable open = !view ? null : new Runnable() {
            @Override public void run() { host.openArtist(name); }
        };
        return ListSheet.row(act, name, roles, view ? "View" : null, 0xFFFFFFFF, open);
    }

    /** A new glass card at the end of the page; returns the box its rows go in. */
    private LinearLayout card() {
        FrameLayout f = new FrameLayout(act);
        LiquidGlassSurface glass = new LiquidGlassSurface(act);
        glass.setGlass(28f, 14f);
        glass.setMenu(true, 0x26000000);
        glass.setReadableBlur(36f);
        if (scene != null) glass.setBackdropRoot(scene);
        f.addView(glass, new FrameLayout.LayoutParams(-1, -1));
        panes.add(glass);

        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(0, dp(6), 0, dp(6));
        c.setBackground(new CommunityShelf.GlassEdge(act, 28f));
        f.addView(c, new FrameLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(14), 0, dp(14), dp(12));
        rows.addView(f, p);
        return c;
    }

    private View note(String s) {
        TextView t = text(act, s, 13, 0x99FFFFFF, 400);
        t.setPadding(dp(20), dp(4), dp(20), dp(8));
        return t;
    }

    private int dp(int v) { return ListSheet.dp(getContext(), v); }

    // ------------------------------------------------------------ YouTube Music's credits dialog

    private static void read(Object node, Credits out) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject section = o.optJSONObject("dismissableDialogContentSectionRenderer");
            if (section != null) {
                add(section, out);
                return;
            }
            Iterator<String> it = o.keys();
            while (it.hasNext()) read(o.opt(it.next()), out);
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) read(arr.opt(i), out);
        }
    }

    private static void add(JSONObject section, Credits out) {
        String title = "";
        for (String t : runs(section.optJSONObject("title"))) title += t;
        title = title.trim();
        List<String> names = new ArrayList<String>();
        for (String run : runs(section.optJSONObject("subtitle"))) {
            for (String line : run.split("\n")) {
                String n = line.trim();
                if (n.length() > 0 && !",".equals(n) && !"&".equals(n) && !"\u2022".equals(n)) names.add(n);
            }
        }
        if (title.length() == 0 || names.isEmpty()) return;
        String low = title.toLowerCase(java.util.Locale.ROOT);
        if (low.contains("metadata")) {
            out.source = names.get(0);
            return;
        }
        String role = low.startsWith("performed") ? "Performer"
                : low.startsWith("written") ? "Songwriter"
                : low.startsWith("produced") ? "Producer" : title;
        for (String n : names) {
            List<String> roles = out.people.get(n);
            if (roles == null) {
                roles = new ArrayList<String>();
                out.people.put(n, roles);
            }
            if (!roles.contains(role)) roles.add(role);
        }
    }

    private static List<String> runs(JSONObject text) {
        List<String> out = new ArrayList<String>();
        JSONArray r = text == null ? null : text.optJSONArray("runs");
        for (int i = 0; r != null && i < r.length(); i++) {
            JSONObject run = r.optJSONObject(i);
            if (run != null) out.add(run.optString("text", ""));
        }
        return out;
    }

    private static TextView text(Context c, String s, float sp, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(c, weight));
        return t;
    }
}
