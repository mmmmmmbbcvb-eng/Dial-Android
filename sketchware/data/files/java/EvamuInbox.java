package com.my.dial;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import org.json.*;

/** Notifications: everything, or only replies and mentions. */
class EvamuInbox extends EvamuScreen {
    private static int tab;

    private EvamuInbox(Activity a) { super(a); }

    static void inbox(Activity a, Runnable onClose) { open(new EvamuInbox(a), onClose); }

    @Override void start() {
        load("inbox", new Runnable() {
            @Override public void run() {
                header("Notifications", null);
                segments("All", "Mentions", tab, new Pick() {
                    @Override public void on(int i) { tab = i; start(); }
                });
            }
        }, new Runnable() {
            @Override public void run() {
                LinearLayout g = EvamuKit.group(act, col, 14);
                for (int i = 0; i < 6; i++) {
                    if (i > 0) EvamuKit.hairline(act, g, 72);
                    frame(g, EvamuKit.circle(act), EvamuKit.bone(act, 15, 700, 120 + (i % 3) * 20, false),
                            EvamuKit.bone(act, 13, 500, 180 - (i % 2) * 30, false), new ShimmerView(act).radius(dp(8)));
                }
            }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuSocial.notifications(act); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                final JSONArray all = (JSONArray) r;
                LinearLayout g = null;
                for (int i = 0; i < all.length(); i++) {
                    JSONObject o = all.getJSONObject(i);
                    String type = o.optString("type");
                    if (tab == 1 && !type.equals("reply") && !type.equals("mention") && !type.equals("quote")) continue;
                    if (g == null) g = EvamuKit.group(act, col, 14);
                    else EvamuKit.hairline(act, g, 72);
                    row(g, o);
                }
                if (g == null) note("Nothing here yet");
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuSocial.markRead(act, all); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object x, String error) { }
                });
            }
        });
    }

    private static String said(String type) {
        if (type.equals("like")) return "liked your review";
        if (type.equals("reply")) return "replied";
        if (type.equals("follow")) return "followed you";
        if (type.equals("cosign")) return "co-signed your review";
        if (type.equals("quote")) return "quoted your review";
        if (type.equals("mention")) return "mentioned you";
        if (type.equals("listlike")) return "liked your list";
        if (type.equals("collab")) return "invited you to a list";
        if (type.equals("collabjoin")) return "joined your list";
        return "";
    }

    private LinearLayout frame(LinearLayout group, View face, View first, View second, View art) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), 0, dp(14), 0);
        row.addView(face, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(first);
        words.addView(second);
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = dp(12);
        row.addView(words, wp);
        if (art != null) {
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(42), dp(42));
            ap.leftMargin = dp(10);
            row.addView(art, ap);
        }
        group.addView(row, new LinearLayout.LayoutParams(-1, dp(76)));
        return row;
    }

    private void row(LinearLayout group, final JSONObject o) throws JSONException {
        JSONObject author = o.getJSONObject("author");
        EvamuKit.Badge badge = author.optBoolean("verified") ? new EvamuKit.Badge(act) : null;
        final String type = o.optString("type"), ref = o.optString("refId");
        String detail = said(type);
        if (o.optString("text").length() > 0) detail += ": " + o.optString("text");
        else if (o.optString("trackName").length() > 0) detail += "  ·  " + o.optString("trackName");
        LinearLayout first = nameLine(author, ago(o.optLong("createdAt")), badge);
        if (!o.optBoolean("read")) {
            View dot = new View(act);
            GradientDrawable blue = new GradientDrawable();
            blue.setShape(GradientDrawable.OVAL);
            blue.setColor(0xFF0A84FF);
            dot.setBackground(blue);
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(8), dp(8));
            dl.leftMargin = dp(8);
            first.addView(dot, dl);
        }
        LinearLayout row = frame(group, face(author, 16, badge), first, oneLine(detail, 13, EvamuKit.GREY, 500),
                o.optString("artwork").length() > 0 ? art(o.optString("artwork"), 8) : null);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (type.equals("listlike") || type.equals("collab") || type.equals("collabjoin")) EvamuLists.list(act, ref, null);
                else if (ref.length() > 0 && !type.equals("follow")) EvamuFeed.thread(act, ref, null);
                else EvamuPage.profile(act, o.optString("fromUid"));
            }
        });
    }
}
