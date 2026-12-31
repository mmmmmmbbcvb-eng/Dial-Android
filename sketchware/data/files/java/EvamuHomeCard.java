package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import org.json.*;

/** Evamu's section of Home: your account at a glance, with the way to your profile and to people. */
final class EvamuHomeCard {
    private final Activity act;
    private final LinearLayout root;
    private String shownFor;
    private JSONObject data;
    private long readAt;
    private boolean reading;
    private int unread;

    private void link(LinearLayout group, int icon, String label, final Runnable open) {
        EvamuKit.hairline(act, group, 80);
        LinearLayout r = row(group, EvamuKit.icon(act, icon, 1f), 22, EvamuKit.text(act, label, 16, Color.WHITE, 600), 56);
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { open.run(); } });
    }

    private void count() {
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return Integer.valueOf(EvamuSocial.unread(act)); }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error != null || EvamuCloud.uid(act) == null || (Integer) r == unread) return;
                unread = (Integer) r;
                draw();
            }
        });
    }

    EvamuHomeCard(Activity a) {
        act = a;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setPadding(EvamuKit.dp(a, 16), EvamuKit.dp(a, 8), EvamuKit.dp(a, 16), EvamuKit.dp(a, 16));
        draw();
    }

    View view() { return root; }

    /** Draws what is known and reads the account again when it is older than a minute. */
    void refresh() {
        final String uid = EvamuCloud.uid(act);
        if (uid == null) {
            if (shownFor != null) { shownFor = null; data = null; unread = 0; draw(); }
            return;
        }
        if (!uid.equals(shownFor)) {
            shownFor = uid;
            data = EvamuPage.seen(act, uid);
            readAt = 0;
            draw();
        }
        if (reading || System.currentTimeMillis() - readAt < 60000L) return;
        reading = true;
        count();
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return EvamuCloud.profile(act, uid); }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                reading = false;
                if (error != null || !uid.equals(EvamuCloud.uid(act))) return;
                readAt = System.currentTimeMillis();
                data = (JSONObject) r;
                EvamuPage.remember(act, uid, data);
                draw();
            }
        });
    }

    private final Runnable changed = new Runnable() {
        @Override public void run() { readAt = 0; refresh(); }
    };

    /** One row of the grouped card; the loading shape uses it too, so nothing moves when data lands. */
    private LinearLayout row(LinearLayout group, View lead, int leadSize, View words, int height) {
        LinearLayout r = new LinearLayout(act);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(EvamuKit.dp(act, 14), 0, EvamuKit.dp(act, 14), 0);
        FrameLayout slot = new FrameLayout(act);
        slot.addView(lead, new FrameLayout.LayoutParams(EvamuKit.dp(act, leadSize), EvamuKit.dp(act, leadSize), Gravity.CENTER));
        r.addView(slot, new LinearLayout.LayoutParams(EvamuKit.dp(act, 54), EvamuKit.dp(act, 54)));
        LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(0, -2, 1);
        wp.leftMargin = EvamuKit.dp(act, 12);
        r.addView(words, wp);
        r.addView(EvamuKit.icon(act, R.drawable.ic_chevron_right, .35f),
                new LinearLayout.LayoutParams(EvamuKit.dp(act, 18), EvamuKit.dp(act, 18)));
        group.addView(r, new LinearLayout.LayoutParams(-1, EvamuKit.dp(act, height)));
        return r;
    }

    private void draw() {
        root.removeAllViews();
        final String uid = EvamuCloud.uid(act);
        if (uid == null) {
            LinearLayout c = EvamuKit.card(act, root);
            c.addView(EvamuKit.text(act, "Your friends and their reviews", 16, Color.WHITE, 700));
            c.addView(EvamuKit.text(act, "Sign in with your Evamu account.", 13, EvamuKit.GREY, 500));
            TextView google = EvamuKit.pill(act, "Continue with Google", true);
            google.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { act.startActivity(new Intent(act, GoogleSignActivity.class)); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, EvamuKit.dp(act, 44));
            lp.topMargin = EvamuKit.dp(act, 12);
            c.addView(google, lp);
            TextView mail = EvamuKit.pill(act, "Use email", false);
            mail.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { emailSignIn(); } });
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, EvamuKit.dp(act, 44));
            mp.topMargin = EvamuKit.dp(act, 8);
            c.addView(mail, mp);
            return;
        }
        LinearLayout g = EvamuKit.group(act, root, 12);
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        View lead;
        if (data == null) {
            lead = EvamuKit.circle(act);
            words.addView(EvamuKit.bone(act, 16, 700, 130, false));
            words.addView(EvamuKit.bone(act, 13, 500, 170, false));
        } else {
            EvamuKit.Avatar face = new EvamuKit.Avatar(act, 20);
            face.name(data.optString("name"));
            face.set(EvamuKit.decode(data.optString("photo"), 128));
            lead = face;
            TextView name = EvamuKit.text(act, data.optString("name"), 16, Color.WHITE, 700);
            name.setSingleLine(true);
            // an Arabic name starts at the left edge like the line under it
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            name.setGravity(Gravity.LEFT);
            words.addView(name);
            TextView counts = EvamuKit.text(act, data.optInt("followers") + " followers  ·  " + data.optInt("following") + " following",
                    13, EvamuKit.GREY, 500);
            counts.setSingleLine(true);
            words.addView(counts);
        }
        LinearLayout mine = row(g, lead, 54, words, 80);
        mine.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { EvamuPage.profile(act, uid, changed); }
        });
        link(g, R.drawable.ic_home, "Feed", new Runnable() {
            @Override public void run() { EvamuFeed.feed(act, changed); }
        });
        link(g, R.drawable.ic_heart_outline, unread > 0 ? "Notifications  ·  " + unread + " new" : "Notifications", new Runnable() {
            @Override public void run() { unread = 0; draw(); EvamuInbox.inbox(act, changed); }
        });
    }

    private EditText field(LinearLayout into, String hint, int type) {
        EditText e = new EditText(act);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(EvamuKit.GREY);
        e.setBackground(new ChipGlassDrawable(act, 16));
        int p = EvamuKit.dp(act, 12);
        e.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = EvamuKit.dp(act, 8);
        into.addView(e, lp);
        return e;
    }

    /** The two fields open inside the card itself. */
    private void emailSignIn() {
        root.removeAllViews();
        LinearLayout c = EvamuKit.card(act, root);
        final EditText mail = field(c, "Email", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        final EditText pass = field(c, "Password", android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        final TextView go = EvamuKit.pill(act, "Sign In", true);
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String m = mail.getText().toString().trim(), p = pass.getText().toString();
                if (m.length() == 0 || p.length() == 0 || !go.isEnabled()) return;
                go.setEnabled(false);
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { EvamuCloud.signIn(act, m, p); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        go.setEnabled(true);
                        if (error != null) EvamuGlass.note(act, error);
                        else refresh();
                    }
                });
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, EvamuKit.dp(act, 44));
        lp.topMargin = EvamuKit.dp(act, 12);
        c.addView(go, lp);
    }
}
