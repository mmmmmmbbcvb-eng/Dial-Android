package com.my.dial;

import android.app.*;
import android.content.DialogInterface;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

/**
 * The frame of Evamu's iOS screens: black, a back button, a large title, a scrolling column. It keeps the
 * last answer of each request so a page comes back instantly, and draws its own loading shape until then.
 */
abstract class EvamuScreen extends Dialog {
    final Activity act;
    LinearLayout col;
    private Runnable closed;
    private int asked;
    private static final java.util.HashMap<String, String> SEEN = new java.util.HashMap<String, String>();

    EvamuScreen(Activity a) {
        super(a, android.R.style.Theme_Black_NoTitleBar);
        act = a;
    }

    static void open(EvamuScreen s, Runnable onClose) {
        if (s.act.isFinishing() || EvamuCloud.uid(s.act) == null) return;
        s.closed = onClose;
        s.show();
    }

    int dp(float v) { return EvamuKit.dp(act, v); }

    TextView text(String s, float size, int color, int weight) { return EvamuKit.text(act, s, size, color, weight); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        ScrollView sv = new IosScrollView(act);
        col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        col.setPadding(dp(16), dp(12), dp(16), dp(32));
        sv.addView(col);
        sv.setBackgroundColor(Color.BLACK);
        setContentView(sv, new ViewGroup.LayoutParams(-1, -1));
        setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { if (closed != null) closed.run(); }
        });
        start();
    }

    abstract void start();

    /** Clears the page and puts the back button (with an optional action opposite it) and the title. */
    void header(String title, View action) {
        col.removeAllViews();
        FrameLayout top = new FrameLayout(act);
        FrameLayout back = new FrameLayout(act);
        back.setBackground(new ChipGlassDrawable(act, 20));
        back.setContentDescription("Back");
        back.addView(EvamuKit.icon(act, R.drawable.ic_chevron_back, 1f), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        EvamuKit.press(back);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dismiss(); } });
        top.addView(back, new FrameLayout.LayoutParams(dp(40), dp(40)));
        if (action != null) top.addView(action, new FrameLayout.LayoutParams(-2, dp(40), Gravity.RIGHT));
        col.addView(top, new LinearLayout.LayoutParams(-1, dp(40)));
        TextView name = text(title, 32, Color.WHITE, 800);
        name.setPadding(0, dp(10), 0, 0);
        col.addView(name);
    }

    /** iOS's segmented control. */
    void segments(String first, String second, final int chosen, final Pick pick) {
        LinearLayout bar = new LinearLayout(act);
        GradientDrawable track = new GradientDrawable();
        track.setColor(0x1FFFFFFF);
        track.setCornerRadius(dp(11));
        bar.setBackground(track);
        bar.setPadding(dp(2), dp(2), dp(2), dp(2));
        String[] labels = {first, second};
        for (int i = 0; i < 2; i++) {
            final int index = i;
            TextView t = text(labels[i], 13, Color.WHITE, i == chosen ? 700 : 500);
            t.setGravity(Gravity.CENTER);
            if (i == chosen) {
                GradientDrawable thumb = new GradientDrawable();
                thumb.setColor(0xFF636366);
                thumb.setCornerRadius(dp(9));
                t.setBackground(thumb);
            }
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (index == chosen) return;
                    Haptics.play(v, Haptics.Haptic.TAP);
                    pick.on(index);
                }
            });
            bar.addView(t, new LinearLayout.LayoutParams(0, -1, 1));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(36));
        lp.topMargin = dp(12);
        col.addView(bar, lp);
    }

    interface Pick { void on(int index); }

    interface Show { void show(Object result) throws Exception; }

    /**
     * Shows the remembered answer (or the loading shape), then asks the server and shows what is new.
     * [chrome] draws the header; [bones] adds the loading shape under it; [show] adds the content under it.
     */
    void load(final String key, final Runnable chrome, final Runnable bones, final EvamuCloud.Job job, final Show show) {
        final int mine = ++asked;
        final String k = EvamuCloud.uid(act) + "/" + key;
        final String last = SEEN.get(k);
        chrome.run();
        if (last != null) draw(last, chrome, show);
        else bones.run();
        EvamuCloud.async(job, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error == null) SEEN.put(k, r.toString());
                if (mine != asked || !isShowing()) return;
                if (error != null) {
                    if (last != null) return;
                    chrome.run();
                    note("Couldn't load: " + error);
                    TextView again = EvamuKit.pill(act, "Try again", true);
                    again.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { load(key, chrome, bones, job, show); }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.gravity = Gravity.CENTER_HORIZONTAL;
                    col.addView(again, lp);
                    return;
                }
                if (r.toString().equals(last)) return;
                chrome.run();
                draw(r.toString(), chrome, show);
            }
        });
    }

    private void draw(String json, Runnable chrome, Show show) {
        try {
            show.show(new org.json.JSONTokener(json).nextValue());
        } catch (Exception broken) {
            chrome.run();
            note("Couldn't show this page");
        }
    }

    static void forget(String start) {
        for (java.util.Iterator<String> it = SEEN.keySet().iterator(); it.hasNext(); ) if (it.next().contains("/" + start)) it.remove();
    }

    void note(String s) {
        TextView t = text(s, 14, EvamuKit.GREY, 500);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(40), dp(16), dp(16));
        col.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    void toast(String s) { EvamuGlass.note(act, s); }

    static String ago(long at) {
        if (at <= 0) return "";
        long m = Math.max(0, System.currentTimeMillis() - at) / 60000, h = m / 60, d = h / 24;
        if (m < 1) return "now";
        if (m < 60) return m + "m";
        if (h < 24) return h + "h";
        if (d < 7) return d + "d";
        return new java.text.SimpleDateFormat(d < 365 ? "d MMM" : "d MMM yyyy", java.util.Locale.US).format(new java.util.Date(at));
    }

    /** A person's photo, loaded, with the badge (when there is one) taking its colour. */
    EvamuKit.Avatar face(org.json.JSONObject author, float letter, final EvamuKit.Badge badge) {
        EvamuKit.Avatar f = new EvamuKit.Avatar(act, letter);
        f.name(author.optString("name"));
        f.load(act, author.optString("uid"), new EvamuKit.Avatar.Got() {
            @Override public void got(Bitmap b) { if (badge != null) badge.color(b); }
        });
        final String uid = author.optString("uid");
        f.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { EvamuPage.profile(act, uid); } });
        return f;
    }

    /** Name, verification mark and a grey tail on one line. */
    LinearLayout nameLine(org.json.JSONObject author, String tail, EvamuKit.Badge badge) {
        LinearLayout line = new LinearLayout(act);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(author.optString("name"), 15, Color.WHITE, 700);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth(act.getResources().getDisplayMetrics().widthPixels - dp(180));
        line.addView(name);
        if (badge != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(14), dp(14));
            bp.leftMargin = dp(4);
            line.addView(badge, bp);
        }
        TextView when = text(tail, 13, EvamuKit.GREY, 500);
        when.setSingleLine(true);
        when.setPadding(dp(6), 0, 0, 0);
        line.addView(when);
        return line;
    }

    ImageView art(String url, float radius) {
        ImageView a = new ImageView(act);
        a.setScaleType(ImageView.ScaleType.CENTER_CROP);
        a.setBackground(new ChipGlassDrawable(act, radius));
        a.setClipToOutline(true);
        EvamuKit.cover(a, url);
        return a;
    }

    TextView oneLine(String s, float size, int color, int weight) {
        TextView t = text(s, size, color, weight);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    static String stars(double rating) {
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= 5; i++) b.append(rating >= i - .25 ? "★" : "☆");
        if (rating != Math.floor(rating)) b.append("  ").append(rating);
        return b.toString();
    }
}
