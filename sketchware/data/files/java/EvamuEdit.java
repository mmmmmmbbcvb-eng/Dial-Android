package com.my.dial;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import org.json.*;

/** Your photo, name, username and bio, saved in Evamu's own fields. */
class EvamuEdit extends EvamuScreen {
    private final JSONObject was;
    private Bitmap photo, cover;
    private boolean saving;

    private EvamuEdit(Activity a, JSONObject was) { super(a); this.was = was; }

    static void edit(Activity a, JSONObject profile, Runnable onClose) { open(new EvamuEdit(a, profile), onClose); }

    @Override void start() {
        final TextView save = EvamuKit.pill(act, "Save", true);
        save.setPadding(dp(18), 0, dp(18), 0);
        header("Edit profile", save);

        final ImageView banner = new ImageView(act);
        banner.setScaleType(ImageView.ScaleType.CENTER_CROP);
        banner.setBackground(new ChipGlassDrawable(act, 18));
        banner.setImageBitmap(EvamuKit.decode(was.optString("banner"), 360));
        banner.setClipToOutline(true);
        banner.setContentDescription("Change banner");
        banner.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                EvamuPick.waiting = new EvamuPick.Got() {
                    @Override public void got(Bitmap b) { cover = b; banner.setImageBitmap(b); }
                };
                act.startActivity(new Intent(act, EvamuPick.class));
            }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(120));
        bp.topMargin = dp(16);
        col.addView(banner, bp);

        final EvamuKit.Avatar face = new EvamuKit.Avatar(act, 34);
        face.name(was.optString("name"));
        face.set(EvamuKit.decode(was.optString("photo"), 320));
        face.setContentDescription("Change photo");
        face.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                EvamuPick.waiting = new EvamuPick.Got() {
                    @Override public void got(Bitmap b) { photo = b; face.set(b); }
                };
                act.startActivity(new Intent(act, EvamuPick.class));
            }
        });
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(dp(96), dp(96));
        fp.gravity = Gravity.CENTER_HORIZONTAL;
        fp.topMargin = dp(16);
        col.addView(face, fp);

        final EditText name = field("Name", was.optString("name"), 60);
        final EditText user = field("Username", was.optString("user"), 30);
        final EditText bio = field("Bio", was.optString("bio"), 300);
        final EditText site = field("Website", was.optString("website"), 200);
        final String oldLinks = links(was);
        final EditText more = field("Links, one per line", oldLinks, 1200);
        site.setSingleLine(true);
        name.setSingleLine(true);
        user.setSingleLine(true);

        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String n = name.getText().toString().trim();
                final String u = user.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                final String b = bio.getText().toString().trim();
                if (n.length() == 0) { toast("Enter your name"); return; }
                if (!u.matches("[a-z0-9_]{3,30}")) { toast("Username: 3-30 letters, numbers or _"); return; }
                final String w = web(site.getText().toString());
                final String typed = more.getText().toString().trim();
                final JSONArray list = new JSONArray();
                for (String line : typed.split("\n")) {
                    String l = web(line);
                    if (l.length() > 200) { toast("That link is too long"); return; }
                    if (l.length() > 0) list.put(l);
                }
                if (w.length() > 200) { toast("That link is too long"); return; }
                if (saving) return;
                saving = true;
                save.setText("Saving…");
                EvamuCloud.async(new EvamuCloud.Job() {
                    @Override public Object run() throws Exception { store(n, u, b, w, typed.equals(oldLinks) ? null : list); return null; }
                }, new EvamuCloud.Done() {
                    @Override public void done(Object r, String error) {
                        saving = false;
                        save.setText("Save");
                        if (error != null) toast(error);
                        else dismiss();
                    }
                });
            }
        });
    }

    /** The saved links as lines of text. */
    static String links(JSONObject profile) {
        Object raw = profile.opt("links");
        StringBuilder out = new StringBuilder();
        if (raw instanceof JSONArray) {
            JSONArray a = (JSONArray) raw;
            for (int i = 0; i < a.length(); i++) add(out, a.optString(i, ""));
        } else if (raw instanceof JSONObject) {
            JSONObject o = (JSONObject) raw;
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) add(out, o.optString(it.next()));
        }
        return out.toString();
    }

    private static void add(StringBuilder out, String link) {
        if (link.length() == 0 || link.equals("null")) return;
        if (out.length() > 0) out.append('\n');
        out.append(link);
    }

    static String web(String typed) {
        String t = typed.trim();
        return t.length() == 0 || t.contains("://") ? t : "https://" + t;
    }

    private EditText field(String label, String value, int max) {
        TextView t = text(label, 13, EvamuKit.GREY, 500);
        t.setPadding(dp(4), dp(16), 0, dp(6));
        col.addView(t);
        EditText e = new EditText(act);
        e.setText(value);
        e.setTextColor(Color.WHITE);
        e.setTextSize(15);
        e.setTypeface(Fonts.of(act, 500));
        e.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(max)});
        e.setBackground(new ChipGlassDrawable(act, 18));
        e.setPadding(dp(16), dp(12), dp(16), dp(12));
        col.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    private static String jpeg(Bitmap b, int max) {
        float k = Math.min(1f, max / (float) Math.max(b.getWidth(), b.getHeight()));
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true)
                .compress(Bitmap.CompressFormat.JPEG, 82, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    /** One write for everything, so a taken username changes nothing. */
    private void store(String name, String user, String bio, String site, JSONArray links) throws Exception {
        String me = EvamuCloud.uid(act), old = was.optString("user"), base = "users/" + me + "/";
        JSONObject up = new JSONObject().put(base + "displayName", name).put(base + "username", user).put(base + "bio", bio);
        if (!user.equals(old)) {
            String owner = EvamuCloud.string(EvamuCloud.db(act, "GET", "usernames/" + user, "", null));
            if (owner.length() > 0 && !owner.equals(me)) throw new java.io.IOException("This username is taken");
            up.put("usernames/" + user, me);
            if (old.length() > 0) up.put("usernames/" + old, JSONObject.NULL);
        }
        if (photo != null) up.put(base + "profileImageBase64", jpeg(photo, 256)).put("userAvatars/" + me, jpeg(photo, 720));
        up.put(base + "website", site.length() > 0 ? site : JSONObject.NULL);
        if (links != null) up.put(base + "socialLinks", links.length() > 0 ? links : JSONObject.NULL);
        if (cover != null) up.put(base + "bannerImageBase64", jpeg(cover, 640)).put("userBanners/" + me, jpeg(cover, 1280));
        EvamuCloud.db(act, "PATCH", "", "", up);
    }
}
