package com.my.dial;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import org.json.*;

/** Evamu's people inside Dial: a profile, a followers or following list, and the people search. */
public class EvamuPage extends Dialog {
    private static final int PROFILE = 0, PEOPLE = 1, SEARCH = 2;

    private final Activity act;
    private final int mode;
    private final String who, kind;
    private LinearLayout col, results;
    private AmbientBackdropView glow;
    private JSONObject data;
    private boolean busy;
    private int shown = 20;
    private int asked;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable closed;
    private LinearLayout body;
    private int expected = 6;
    /** What was last read, so going back and forth is instant while the server is asked again. */
    private static final java.util.HashMap<String, Object> SEEN = new java.util.HashMap<String, Object>();

    static JSONObject seen(Activity a, String uid) { return (JSONObject) SEEN.get(EvamuCloud.uid(a) + "/profile/" + uid); }

    static void remember(Activity a, String uid, JSONObject profile) { SEEN.put(EvamuCloud.uid(a) + "/profile/" + uid, profile); }

    static void profile(Activity a, String uid) { show(new EvamuPage(a, PROFILE, uid, null), null); }

    static void profile(Activity a, String uid, Runnable onClose) { show(new EvamuPage(a, PROFILE, uid, null), onClose); }

    static void search(Activity a, Runnable onClose) { show(new EvamuPage(a, SEARCH, null, null), onClose); }

    static void people(Activity a, String uid, String kind, int count, Runnable onClose) {
        EvamuPage p = new EvamuPage(a, PEOPLE, uid, kind);
        p.expected = count;
        show(p, onClose);
    }

    private static void show(EvamuPage p, Runnable onClose) {
        if (p.act.isFinishing() || EvamuCloud.uid(p.act) == null) return;
        p.closed = onClose;
        p.show();
    }

    private EvamuPage(Activity a, int mode, String who, String kind) {
        super(a, android.R.style.Theme_Black_NoTitleBar);
        act = a;
        this.mode = mode;
        this.who = who;
        this.kind = kind;
    }

    private int dp(float v) { return EvamuKit.dp(act, v); }

    private TextView text(String s, float size, int color, int weight) { return EvamuKit.text(act, s, size, color, weight); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        FrameLayout page = new FrameLayout(act);
        page.setBackgroundColor(Color.BLACK);
        glow = new AmbientBackdropView(act);
        glow.setAlpha(0f);
        glow.setMotionEnabled(!AppSettings.flag(act, AppSettings.STATIC, false));
        page.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        ScrollView sv = new IosScrollView(act);
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        col.setPadding(0, 0, 0, dp(32));
        sv.addView(col);
        page.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(page, new ViewGroup.LayoutParams(-1, -1));
        setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { if (closed != null) closed.run(); }
        });
        if (mode == SEARCH) buildSearch();
        else load();
    }

    /** A new padded column under whatever is already on the page. */
    private LinearLayout section(int top) {
        LinearLayout s = new LinearLayout(act);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setPadding(dp(16), dp(top), dp(16), 0);
        col.addView(s, new LinearLayout.LayoutParams(-1, -2));
        return s;
    }

    private View back() {
        FrameLayout b = new FrameLayout(act);
        b.setBackground(new ChipGlassDrawable(act, 20));
        b.setContentDescription("Back");
        b.addView(EvamuKit.icon(act, R.drawable.ic_chevron_back, 1f), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        EvamuKit.press(b);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dismiss(); } });
        return b;
    }

    /** The back button and the large title under it. */
    private void header(String title) {
        LinearLayout s = section(12);
        s.addView(back(), new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = text(title, 32, Color.WHITE, 800);
        name.setPadding(0, dp(10), 0, 0);
        s.addView(name);
    }

    private void note(LinearLayout into, String s) {
        TextView t = text(s, 14, EvamuKit.GREY, 500);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(36), dp(16), dp(16));
        into.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    private String listTitle() { return "followers".equals(kind) ? "Followers" : "Following"; }

    private String key() {
        return EvamuCloud.uid(act) + (mode == PEOPLE ? "/" + kind + "/" : "/profile/") + who;
    }

    private void load() {
        Object last = SEEN.get(key());
        if (last != null) draw(last);
        else skeleton();
        read(last != null);
    }

    private void read(final boolean quiet) {
        final String key = key();
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception {
                return mode == PEOPLE ? EvamuCloud.people(act, who, kind) : EvamuCloud.profile(act, who);
            }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error == null) SEEN.put(key, r);
                if (!isShowing() || busy) return;
                if (error != null) { if (!quiet) failed(error); return; }
                // the same answer again would only make the page blink
                if (quiet && data != null && r.toString().equals(data.toString())) return;
                draw(r);
            }
        });
    }

    private void draw(Object r) {
        if (mode == PROFILE) {
            data = (JSONObject) r;
            render();
            return;
        }
        col.removeAllViews();
        header(listTitle());
        LinearLayout s = section(0);
        JSONArray all = (JSONArray) r;
        if (all.length() == 0) note(s, "followers".equals(kind) ? "No followers yet" : "Not following anyone yet");
        else list(s, all);
    }

    private void skeleton() {
        col.removeAllViews();
        if (mode == PEOPLE) {
            header(listTitle());
            rowBones(section(0), Math.max(1, Math.min(9, expected)));
            return;
        }
        profileSkeleton();
    }

    private void failed(String error) {
        col.removeAllViews();
        header("");
        LinearLayout s = section(0);
        note(s, "Couldn't load: " + error);
        TextView again = EvamuKit.pill(act, "Try again", true);
        again.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        s.addView(again, lp);
    }

    // ------------------------------------------------------------ people rows

    /** The row's frame, shared by the real rows and their loading shapes so both measure the same. */
    private LinearLayout rowFrame(LinearLayout group, View face, View first, View second) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(14), 0);
        row.addView(face, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout names = new LinearLayout(act);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(first);
        names.addView(second);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
        np.leftMargin = dp(12);
        row.addView(names, np);
        row.addView(EvamuKit.icon(act, R.drawable.ic_chevron_right, .35f), new LinearLayout.LayoutParams(dp(18), dp(18)));
        group.addView(row, new LinearLayout.LayoutParams(-1, dp(72)));
        return row;
    }

    private void rowBones(LinearLayout into, int count) {
        LinearLayout g = EvamuKit.group(act, into, 14);
        for (int i = 0; i < count; i++) {
            if (i > 0) EvamuKit.hairline(act, g, 74);
            rowFrame(g, EvamuKit.circle(act), EvamuKit.bone(act, 16, 700, 110 + (i % 3) * 28, false),
                    EvamuKit.bone(act, 13, 500, 72 + (i % 2) * 20, false));
        }
    }

    /** One grouped list of people: photo, name, @username; tapping opens the profile. */
    private void list(LinearLayout into, JSONArray all) {
        LinearLayout g = EvamuKit.group(act, into, 14);
        for (int i = 0; i < all.length(); i++) {
            if (i > 0) EvamuKit.hairline(act, g, 74);
            row(g, all.optJSONObject(i));
        }
    }

    private void row(LinearLayout group, final JSONObject p) {
        EvamuKit.Avatar face = new EvamuKit.Avatar(act, 17);
        face.name(p.optString("name"));
        LinearLayout line = new LinearLayout(act);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(p.optString("name"), 16, Color.WHITE, 700);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth(act.getResources().getDisplayMetrics().widthPixels - dp(160));
        line.addView(name);
        EvamuKit.Badge badge = null;
        if (p.optBoolean("verified")) {
            badge = new EvamuKit.Badge(act);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(15), dp(15));
            bp.leftMargin = dp(4);
            line.addView(badge, bp);
        }
        TextView user = text("@" + p.optString("user"), 13, EvamuKit.GREY, 500);
        user.setSingleLine(true);
        LinearLayout row = rowFrame(group, face, line, user);
        final EvamuKit.Badge mark = badge;
        face.load(act, p.optString("uid"), new EvamuKit.Avatar.Got() {
            @Override public void got(Bitmap b) { if (mark != null) mark.color(b); }
        });
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { profile(act, p.optString("uid")); }
        });
    }

    // ------------------------------------------------------------ search

    private void buildSearch() {
        header("Search");
        LinearLayout s = section(14);
        final EditText box = new EditText(act);
        box.setHint("Name or @username");
        box.setSingleLine(true);
        box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        box.setTextColor(Color.WHITE);
        box.setHintTextColor(EvamuKit.GREY);
        box.setTypeface(Fonts.of(act, 500));
        box.setBackground(new ChipGlassDrawable(act, 18));
        box.setPadding(dp(16), dp(12), dp(16), dp(12));
        s.addView(box, new LinearLayout.LayoutParams(-1, -2));
        results = new LinearLayout(act);
        results.setOrientation(LinearLayout.VERTICAL);
        s.addView(results);
        note(results, "Find your friends on Evamu");
        final Runnable look = new Runnable() {
            @Override public void run() { find(box.getText().toString()); }
        };
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                ui.removeCallbacks(look);
                ui.postDelayed(look, 400);
            }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        box.requestFocus();
    }

    private void find(final String q) {
        final int mine = ++asked;
        results.removeAllViews();
        if (q.trim().length() == 0) { note(results, "Find your friends on Evamu"); return; }
        rowBones(results, 4);
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuCloud.search(act, q); }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (mine != asked || !isShowing()) return;   // an older answer
                results.removeAllViews();
                if (error != null) { note(results, "Couldn't search: " + error); return; }
                JSONArray all = (JSONArray) r;
                if (all.length() == 0) note(results, "No one found");
                else list(results, all);
            }
        });
    }

    // ------------------------------------------------------------ profile

    private static final int BANNER = 176, FACE = 92;

    /** Banner across the screen, the photo standing over its lower edge on the left, the action on the right. */
    private void top(View banner, View face, View action) {
        FrameLayout top = new FrameLayout(act);
        FrameLayout fade = new FrameLayout(act) {
            private final Paint mask = new Paint();
            { mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN)); }
            @Override protected void dispatchDraw(Canvas c) {
                int save = c.saveLayer(0, 0, getWidth(), getHeight(), null);
                super.dispatchDraw(c);
                mask.setShader(new LinearGradient(0, getHeight() * .4f, 0, getHeight(), 0xFF000000, 0, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, getWidth(), getHeight(), mask);
                c.restoreToCount(save);
            }
        };
        fade.addView(banner, new FrameLayout.LayoutParams(-1, -1));
        top.addView(fade, new FrameLayout.LayoutParams(-1, dp(BANNER)));
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(FACE), dp(FACE));
        fp.leftMargin = dp(16);
        fp.topMargin = dp(BANNER - FACE / 2);
        top.addView(face, fp);
        if (action != null) {
            FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(dp(118), dp(38), Gravity.RIGHT);
            ap.rightMargin = dp(16);
            ap.topMargin = dp(BANNER + 8);
            top.addView(action, ap);
        }
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(40), dp(40));
        bp.leftMargin = dp(16);
        bp.topMargin = dp(12);
        top.addView(back(), bp);
        col.addView(top, new LinearLayout.LayoutParams(-1, dp(BANNER + FACE / 2)));
    }

    /** Reviews, followers, following: three equal columns with hairlines between. */
    private void statsCard(LinearLayout into, View a, View b, View c) {
        LinearLayout g = EvamuKit.group(act, into, 16);
        g.setOrientation(LinearLayout.HORIZONTAL);
        View[] all = {a, b, c};
        for (int i = 0; i < 3; i++) {
            if (i > 0) {
                View line = new View(act);
                line.setBackgroundColor(0x1FFFFFFF);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.max(1, dp(.5f)), dp(32));
                lp.gravity = Gravity.CENTER_VERTICAL;
                g.addView(line, lp);
            }
            g.addView(all[i], new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private LinearLayout column(View value, View label) {
        LinearLayout one = new LinearLayout(act);
        one.setOrientation(LinearLayout.VERTICAL);
        one.setPadding(0, dp(12), 0, dp(12));
        one.addView(value, new LinearLayout.LayoutParams(-1, -2));
        one.addView(label, new LinearLayout.LayoutParams(-1, -2));
        return one;
    }

    private View stat(int value, String label, final String open) {
        TextView n = text(String.valueOf(value), 20, Color.WHITE, 800);
        n.setGravity(Gravity.CENTER);
        TextView l = text(label, 12, EvamuKit.GREY, 500);
        l.setGravity(Gravity.CENTER);
        LinearLayout one = column(n, l);
        if (open == null) return one;
        EvamuKit.press(one);
        final int count = value;
        one.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                people(act, who, open, count, new Runnable() { @Override public void run() { if (isShowing()) read(true); } });
            }
        });
        return one;
    }

    private View boneStat() {
        return column(EvamuKit.bone(act, 20, 800, 34, true), EvamuKit.bone(act, 12, 500, 56, true));
    }

    private void streakFrame(LinearLayout into, View flame, View first, View second) {
        LinearLayout g = EvamuKit.group(act, into, 12);
        g.setOrientation(LinearLayout.HORIZONTAL);
        g.setGravity(Gravity.CENTER_VERTICAL);
        g.setPadding(dp(14), 0, dp(14), 0);
        g.getLayoutParams().height = dp(64);
        g.addView(flame, new LinearLayout.LayoutParams(dp(26), dp(32)));
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(first);
        words.addView(second);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = dp(12);
        g.addView(words, wp);
    }

    private void streak(LinearLayout into, JSONObject s) {
        if (s == null) return;
        int n = s.optInt("count");
        streakFrame(into, new EvamuKit.Flame(act, s.optBoolean("lit")),
                text(n + (n == 1 ? " day streak" : " days streak"), 16, Color.WHITE, 700),
                text("Best " + s.optInt("best"), 13, EvamuKit.GREY, 500));
    }

    private void heading(LinearLayout into) {
        TextView t = text("Reviews", 22, Color.WHITE, 700);
        t.setPadding(0, dp(24), 0, 0);
        into.addView(t);
    }

    /** A review card's frame, shared with its loading shape. */
    private LinearLayout reviewFrame(LinearLayout into, View art, View title, View artist, View stars) {
        LinearLayout c = EvamuKit.card(act, into);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(art, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout names = new LinearLayout(act);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(title);
        names.addView(artist);
        names.addView(stars);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
        np.leftMargin = dp(12);
        head.addView(names, np);
        c.addView(head);
        return c;
    }

    private void safety(LinearLayout into, final String who) {
        LinearLayout row = new LinearLayout(act);
        for (final String label : new String[]{"Block", "Report"}) {
            TextView t = text(label, 14, EvamuKit.GREY, 600);
            t.setPadding(dp(4), dp(12), dp(20), dp(8));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    View page = findViewById(android.R.id.content);
                    if (label.equals("Block")) EvamuSafety.block(act, page, who);
                    else EvamuSafety.report(act, page, "user", null, who);
                }
            });
            row.addView(t);
        }
        into.addView(row);
    }

    private void links(LinearLayout into, JSONObject data) {
        String all = EvamuEdit.web(data.optString("website")) + "\n" + EvamuEdit.links(data);
        for (final String url : all.split("\n")) {
            if (url.length() == 0) continue;
            TextView t = text(url.replaceFirst("^https?://(www\\.)?", ""), 14, 0xFF64A8FF, 500);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setPadding(dp(4), dp(8), dp(4), 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String u = EvamuEdit.web(url);
                    if (!u.startsWith("http://") && !u.startsWith("https://")) return;
                    try {
                        act.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u)));
                    } catch (Exception none) { EvamuGlass.note(act, "No app can open this link"); }
                }
            });
            into.addView(t);
        }
    }

    /** Your own corners of Evamu, in one glass group. */
    private void shortcuts(LinearLayout into) {
        LinearLayout g = EvamuKit.group(act, into, 12);
        shortcut(g, R.drawable.ic_library_lines, "Lists", new Runnable() {
            @Override public void run() { EvamuLists.all(act, null); }
        });
        EvamuKit.hairline(act, g, 54);
        shortcut(g, R.drawable.ic_tab_library, "Library", new Runnable() {
            @Override public void run() { EvamuShelf.library(act, null); }
        });
        EvamuKit.hairline(act, g, 54);
        shortcut(g, R.drawable.ic_bar_chart_filled, "Charts", new Runnable() {
            @Override public void run() { EvamuShelf.charts(act, null); }
        });
        EvamuKit.hairline(act, g, 54);
        shortcut(g, R.drawable.ic_search, "Find people", new Runnable() {
            @Override public void run() { search(act, null); }
        });
    }

    private void shortcut(LinearLayout group, int icon, String label, final Runnable open) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), 0, dp(14), 0);
        row.addView(EvamuKit.icon(act, icon, 1f), new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView t = text(label, 16, Color.WHITE, 600);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(16);
        row.addView(t, lp);
        row.addView(EvamuKit.icon(act, R.drawable.ic_chevron_right, .35f), new LinearLayout.LayoutParams(dp(18), dp(18)));
        row.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { open.run(); } });
        group.addView(row, new LinearLayout.LayoutParams(-1, dp(54)));
    }

    private void profileSkeleton() {
        top(new ShimmerView(act), EvamuKit.circle(act),
                who.equals(EvamuCloud.uid(act)) ? null : new ShimmerView(act).radius(dp(20)));
        LinearLayout s = section(10);
        s.addView(EvamuKit.bone(act, 24, 800, 140, false));
        s.addView(EvamuKit.bone(act, 14, 500, 80, false));
        View one = EvamuKit.bone(act, 14, 400, 300, false), two = EvamuKit.bone(act, 14, 400, 210, false);
        ((LinearLayout.LayoutParams) one.getLayoutParams()).topMargin = dp(10);
        s.addView(one);
        s.addView(two);
        statsCard(s, boneStat(), boneStat(), boneStat());
        streakFrame(s, new ShimmerView(act).circle(), EvamuKit.bone(act, 16, 700, 110, false), EvamuKit.bone(act, 13, 500, 70, false));
        if (who.equals(EvamuCloud.uid(act))) shortcuts(s);
        heading(s);
        for (int i = 0; i < 3; i++) {
            reviewFrame(s, new ShimmerView(act).radius(dp(10)), EvamuKit.bone(act, 16, 700, 150 - i * 18, false),
                    EvamuKit.bone(act, 13, 500, 90 + i * 14, false), EvamuKit.bone(act, 13, 700, 76, false));
        }
    }

    private void render() {
        col.removeAllViews();
        final String name = data.optString("name").length() == 0 ? data.optString("user") : data.optString("name");
        final boolean mine = who.equals(EvamuCloud.uid(act));
        Bitmap photo = EvamuKit.decode(data.optString("photo"), 320);
        Bitmap wide = EvamuKit.decode(data.optString("banner"), 360);

        ImageView banner = new ImageView(act);
        banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
        banner.setBackgroundColor(0xFF161618);
        banner.setImageBitmap(wide);
        EvamuKit.Avatar face = new EvamuKit.Avatar(act, 34);
        face.name(name);
        face.set(photo);
        TextView follow = null;
        if (!mine) {
            boolean followed = data.optBoolean("followed");
            follow = EvamuKit.pill(act, followed ? "Following" : "Follow", !followed);
            follow.setPadding(0, 0, 0, 0);
            follow.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { toggle(v); } });
        } else {
            follow = EvamuKit.pill(act, "Edit profile", false);
            follow.setPadding(0, 0, 0, 0);
            follow.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    EvamuEdit.edit(act, data, new Runnable() { @Override public void run() { if (isShowing()) read(true); } });
                }
            });
        }
        top(banner, face, follow);

        LinearLayout s = section(10);
        LinearLayout line = new LinearLayout(act);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text(name, 24, Color.WHITE, 800);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setMaxWidth(act.getResources().getDisplayMetrics().widthPixels - dp(64));
        line.addView(title);
        if (data.optBoolean("verified")) {
            EvamuKit.Badge badge = new EvamuKit.Badge(act);
            badge.color(photo);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(20), dp(20));
            bp.leftMargin = dp(6);
            line.addView(badge, bp);
        }
        s.addView(line);
        s.addView(text("@" + data.optString("user"), 14, EvamuKit.GREY, 500));
        if (data.optString("bio").length() > 0) {
            TextView bio = text(data.optString("bio"), 14, 0xFFD1D1D6, 400);
            left(bio);
            bio.setPadding(0, dp(10), 0, 0);
            s.addView(bio);
        }

        final JSONArray reviews = data.optJSONArray("reviews");
        statsCard(s, stat(reviews.length(), "Reviews", null), stat(data.optInt("followers"), "Followers", "followers"),
                stat(data.optInt("following"), "Following", "following"));
        links(s, data);
        streak(s, data.optJSONObject("streak"));
        if (mine) shortcuts(s);
        else safety(s, data.optString("uid"));

        heading(s);
        if (reviews.length() == 0) note(s, "No reviews yet");
        for (int i = 0; i < reviews.length() && i < shown; i++) review(s, reviews.optJSONObject(i));
        if (reviews.length() > shown) {
            TextView more = EvamuKit.pill(act, "Show more", false);
            more.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { shown += 20; render(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(14);
            s.addView(more, lp);
        }

        int tint = photo == null ? 0 : ColorUtil.dominant(photo);
        if (tint != 0) {
            glow.setAccentColor(tint);
            if (glow.getAlpha() == 0f) glow.animate().alpha(1f).setDuration(700).start();
        }
    }

    /** Arabic and English alike start at the left edge. */
    private static void left(TextView t) {
        t.setTextDirection(View.TEXT_DIRECTION_LTR);
        t.setGravity(Gravity.LEFT);
    }

    private void toggle(View v) {
        if (busy) return;
        busy = true;
        Haptics.play(v, Haptics.Haptic.TAP);
        final boolean on = !data.optBoolean("followed");
        final int before = data.optInt("followers");
        try {
            data.put("followed", on).put("followers", Math.max(0, before + (on ? 1 : -1)));
        } catch (JSONException ignored) { }
        render();
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { EvamuCloud.follow(act, who, on); return null; }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                busy = false;
                if (error == null) { SEEN.put(key(), data); return; }
                try {
                    data.put("followed", !on).put("followers", before);
                } catch (JSONException ignored) { }
                if (isShowing()) render();
                EvamuGlass.note(act, error);
            }
        });
    }

    private void review(LinearLayout into, JSONObject o) {
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(new ChipGlassDrawable(act, 10));
        art.setClipToOutline(true);
        EvamuKit.cover(art, o.optString("artwork"));
        TextView song = text(o.optString("trackName"), 16, Color.WHITE, 700);
        song.setSingleLine(true);
        song.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView by = text(o.optString("artist"), 13, EvamuKit.GREY, 500);
        by.setSingleLine(true);
        by.setEllipsize(android.text.TextUtils.TruncateAt.END);
        double rating = o.optDouble("rating", 0);
        StringBuilder marks = new StringBuilder();
        for (int i = 1; i <= 5; i++) marks.append(rating >= i - .25 ? "★" : "☆");
        if (rating != Math.floor(rating)) marks.append("  ").append(rating);
        TextView stars = text(marks.toString(), 13, 0xFFFFCC33, 700);
        stars.setContentDescription(rating + " of 5");
        LinearLayout c = reviewFrame(into, art, song, by, stars);
        if (o.optString("text").length() > 0) {
            TextView words = text(o.optString("text"), 15, Color.WHITE, 400);
            left(words);
            words.setPadding(0, dp(12), 0, 0);
            c.addView(words, new LinearLayout.LayoutParams(-1, -2));
        }
    }
}
