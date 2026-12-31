package com.my.dial;

import android.app.Activity;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import org.json.*;

/** For You and Following, and one review with its replies. */
class EvamuFeed extends EvamuScreen {
    private static int tab;
    private final String review;
    private int count = 20;
    private String draft = "";

    private EvamuFeed(Activity a, String review) {
        super(a);
        this.review = review;
    }

    static void feed(Activity a, Runnable onClose) { open(new EvamuFeed(a, null), onClose); }

    static void thread(Activity a, String reviewId, Runnable onClose) { open(new EvamuFeed(a, reviewId), onClose); }

    @Override void start() {
        if (review == null) showFeed();
        else showThread();
    }

    private void showFeed() {
        final boolean following = tab == 1;
        final int wanted = count;
        load("feed/" + tab, new Runnable() {
            @Override public void run() {
                header("Feed", null);
                segments("For You", "Following", tab, new Pick() {
                    @Override public void on(int i) { tab = i; count = 20; showFeed(); }
                });
            }
        }, new Runnable() {
            @Override public void run() { for (int i = 0; i < 3; i++) bones(); }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuSocial.feed(act, following, wanted); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                JSONArray all = (JSONArray) r;
                if (all.length() == 0) note(following ? "Follow people to see their reviews here" : "No reviews yet");
                for (int i = 0; i < all.length(); i++) card(all.getJSONObject(i), true);
                if (all.length() >= wanted) {
                    TextView more = EvamuKit.pill(act, "Show more", false);
                    more.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { count += 20; showFeed(); }
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.gravity = Gravity.CENTER_HORIZONTAL;
                    lp.topMargin = dp(14);
                    col.addView(more, lp);
                }
            }
        });
    }

    // ------------------------------------------------------------ the card and its loading shape

    /** Both the real card and the bones are built here, so their measures are the same. */
    private LinearLayout frame(View face, View name, View user, View art, View title, View artist, View stars, View words, View actions) {
        LinearLayout c = EvamuKit.card(act, col);
        c.setPadding(dp(14), dp(14), dp(14), dp(10));
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(face, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout who = new LinearLayout(act);
        who.setOrientation(LinearLayout.VERTICAL);
        who.addView(name);
        who.addView(user);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = dp(10);
        head.addView(who, wp);
        c.addView(head);

        LinearLayout song = new LinearLayout(act);
        song.setGravity(Gravity.CENTER_VERTICAL);
        song.addView(art, new LinearLayout.LayoutParams(dp(60), dp(60)));
        LinearLayout names = new LinearLayout(act);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(title);
        names.addView(artist);
        names.addView(stars);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, -2, 1);
        np.leftMargin = dp(12);
        song.addView(names, np);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.topMargin = dp(12);
        c.addView(song, sp);

        if (words != null) {
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, -2);
            tp.topMargin = dp(10);
            c.addView(words, tp);
        }
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(38));
        ap.topMargin = dp(6);
        c.addView(actions, ap);
        return c;
    }

    private void bones() {
        LinearLayout actions = new LinearLayout(act);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        actions.addView(EvamuKit.bone(act, 13, 600, 44, false));
        View second = EvamuKit.bone(act, 13, 600, 44, false);
        ((LinearLayout.LayoutParams) second.getLayoutParams()).leftMargin = dp(28);
        actions.addView(second);
        frame(EvamuKit.circle(act), EvamuKit.bone(act, 15, 700, 120, false), EvamuKit.bone(act, 12, 500, 80, false),
                new ShimmerView(act).radius(dp(10)), EvamuKit.bone(act, 16, 700, 150, false),
                EvamuKit.bone(act, 13, 500, 100, false), EvamuKit.bone(act, 13, 700, 76, false),
                EvamuKit.bone(act, 15, 400, 240, false), actions);
    }

    private void card(final JSONObject o, boolean openable) throws JSONException {
        JSONObject author = o.getJSONObject("author");
        EvamuKit.Badge badge = author.optBoolean("verified") ? new EvamuKit.Badge(act) : null;
        TextView words = null;
        if (o.optString("text").length() > 0) {
            words = text(o.optString("text"), 15, Color.WHITE, 400);
            words.setTextDirection(View.TEXT_DIRECTION_LTR);
            words.setGravity(Gravity.LEFT);
        }

        LinearLayout actions = new LinearLayout(act);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        final ImageView heart = new ImageView(act);
        final TextView likes = text("", 13, EvamuKit.GREY, 600);
        LinearLayout like = new LinearLayout(act);
        like.setGravity(Gravity.CENTER_VERTICAL);
        like.addView(heart, new LinearLayout.LayoutParams(dp(20), dp(20)));
        likes.setPadding(dp(6), 0, dp(10), 0);
        like.addView(likes);
        paint(o, heart, likes);
        like.setContentDescription("Like");
        like.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { like(v, o, heart, likes); } });
        actions.addView(like, new LinearLayout.LayoutParams(dp(72), -1));
        TextView replies = text("Reply  " + o.optInt("replies"), 13, EvamuKit.GREY, 600);
        replies.setGravity(Gravity.CENTER_VERTICAL);
        actions.addView(replies, new LinearLayout.LayoutParams(0, -1, 1));
        TextView play = EvamuKit.pill(act, "Play", false);
        play.setPadding(dp(18), 0, dp(18), 0);
        play.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { EvamuPlay.play(act, o); } });
        actions.addView(play, new LinearLayout.LayoutParams(-2, dp(34)));

        LinearLayout c = frame(face(author, 17, badge), nameLine(author, ago(o.optLong("createdAt")), badge),
                oneLine("@" + author.optString("user"), 12, EvamuKit.GREY, 500), art(o.optString("artwork"), 10),
                oneLine(o.optString("trackName"), 16, Color.WHITE, 700), oneLine(o.optString("artist"), 13, EvamuKit.GREY, 500),
                text(stars(o.optDouble("rating", 0)), 13, 0xFFFFCC33, 700), words, actions);
        if (openable) {
            View.OnClickListener open = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    thread(act, o.optString("id"), new Runnable() {
                        @Override public void run() { if (isShowing()) showFeed(); }
                    });
                }
            };
            c.setOnClickListener(open);
            replies.setOnClickListener(open);
        }
    }

    private void paint(JSONObject o, ImageView heart, TextView likes) {
        boolean on = o.optBoolean("liked");
        heart.setImageResource(on ? R.drawable.ic_heart : R.drawable.ic_heart_outline);
        heart.setColorFilter(on ? 0xFFFF375F : EvamuKit.GREY);
        likes.setText(String.valueOf(o.optInt("likes")));
    }

    private void like(View v, final JSONObject o, final ImageView heart, final TextView likes) {
        Haptics.play(v, Haptics.Haptic.TAP);
        final boolean on = !o.optBoolean("liked");
        flip(o, on);
        paint(o, heart, likes);
        heart.setScaleX(.6f);
        heart.setScaleY(.6f);
        heart.animate().scaleX(1f).scaleY(1f).setDuration(320)
                .setInterpolator(new android.view.animation.OvershootInterpolator(4f)).start();
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { EvamuCloud.like(act, o.optString("id"), on); return null; }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error == null) { forget("feed/"); forget("thread/" + o.optString("id")); return; }
                flip(o, !on);
                paint(o, heart, likes);
                toast(error);
            }
        });
    }

    private static void flip(JSONObject o, boolean on) {
        try {
            o.put("liked", on).put("likes", Math.max(0, o.optInt("likes") + (on ? 1 : -1)));
        } catch (JSONException ignored) { }
    }

    // ------------------------------------------------------------ one review and its replies

    private void showThread() {
        load("thread/" + review, new Runnable() {
            @Override public void run() { header("Review", null); }
        }, new Runnable() {
            @Override public void run() { bones(); }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuSocial.thread(act, review); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                JSONObject o = (JSONObject) r;
                card(o, false);
                composer();
                JSONArray all = o.getJSONArray("thread");
                if (all.length() == 0) { note("No replies yet"); return; }
                LinearLayout g = EvamuKit.group(act, col, 12);
                for (int i = 0; i < all.length(); i++) {
                    if (i > 0) EvamuKit.hairline(act, g, 64);
                    reply(g, all.getJSONObject(i));
                }
            }
        });
    }

    private void reply(LinearLayout group, JSONObject o) throws JSONException {
        JSONObject author = o.getJSONObject("author");
        EvamuKit.Badge badge = author.optBoolean("verified") ? new EvamuKit.Badge(act) : null;
        LinearLayout row = new LinearLayout(act);
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.addView(face(author, 14, badge), new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(nameLine(author, ago(o.optLong("createdAt")), badge));
        TextView t = text(o.optString("text"), 14, Color.WHITE, 400);
        t.setTextDirection(View.TEXT_DIRECTION_LTR);
        t.setGravity(Gravity.LEFT);
        words.addView(t, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = dp(12);
        row.addView(words, wp);
        group.addView(row);
    }

    private void composer() {
        LinearLayout bar = new LinearLayout(act);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        final EditText box = new EditText(act);
        box.setHint("Reply");
        box.setText(draft);
        box.setTextColor(Color.WHITE);
        box.setHintTextColor(EvamuKit.GREY);
        box.setTextSize(15);
        box.setMaxLines(4);
        box.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(280)});
        box.setBackground(new ChipGlassDrawable(act, 20));
        box.setPadding(dp(16), dp(10), dp(16), dp(10));
        box.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { draft = s.toString(); }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        bar.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        final TextView send = EvamuKit.pill(act, "Send", true);
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String words = box.getText().toString().trim();
                if (words.length() == 0 || !send.isEnabled()) return;
                send.setEnabled(false);
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.reply(act, review, words); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        send.setEnabled(true);
                        if (error != null) { toast(error); return; }
                        draft = "";
                        forget("thread/" + review);
                        forget("feed/");
                        showThread();
                    }
                });
            }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, dp(40));
        sp.leftMargin = dp(8);
        bar.addView(send, sp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        col.addView(bar, lp);
    }
}
