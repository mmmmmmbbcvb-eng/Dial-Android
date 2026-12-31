package com.my.dial;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.SSLSocketFactory;
import org.json.*;

/** Listen Together: server client, playback sync and UI. */
public class ListenTogetherPage {
    private static ListenTogetherPage I;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Activity a; private Dialog d; private LinearLayout root;
    private SharedPreferences p; private PlayerHub hub;
    private String code, token, lastSent = ""; private JSONObject party;
    private volatile Socket sock; private OutputStream out;
    private long offset, lastPos, lastAt, quiet; private boolean wasPlaying, animate = true;
    private String me = "", lastQueue = ""; private JSONArray queue;
    private final ArrayList<String> log = new ArrayList<String>();

    private OverlayMotion motion;
    private View page;
    private boolean closing;

    public static void open(Activity a) {
        if (I == null) I = new ListenTogetherPage();
        I.a = a; I.p = a.getSharedPreferences("party", 0); I.hub = PlayerHub.get(a); I.show();
    }
    private int dp(int v) { return (int) (v * a.getResources().getDisplayMetrics().density); }
    private void toast(String s) { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }
    private TextView item(String s, int sp, boolean pill, final Runnable r) {
        final TextView t = new TextView(a); t.setText(s); t.setTextSize(sp);
        t.setGravity(Gravity.CENTER); t.setPadding(dp(16), dp(14), dp(16), dp(14));
        t.setTextColor(pill ? Color.BLACK : Color.WHITE);
        if (pill) { GradientDrawable g = new GradientDrawable(); g.setColor(Color.WHITE); g.setCornerRadius(dp(28)); t.setBackground(g); }
        if (r != null) t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) {
            v.setScaleX(.95f); v.setScaleY(.95f); v.animate().scaleX(1).scaleY(1).setDuration(180); r.run(); } });
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-1, -2); l.topMargin = dp(10);
        if (!pill && r != null) t.setBackground(glass());
        root.addView(t, l);
        if (animate) { t.setAlpha(0); t.setTranslationY(dp(24)); t.animate().alpha(1).translationY(0).setStartDelay(root.getChildCount() * 45).setDuration(300).start(); }
        return t;
    }
    private GradientDrawable glass() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x2EFFFFFF, 0x12FFFFFF});
        g.setCornerRadius(dp(24)); g.setStroke(dp(1), 0x33FFFFFF); return g;
    }
    private void show() {
        animate = true;
        closing = false;
        motion = new OverlayMotion(a, OverlayMotion.SLIDE);
        // Translucent, so the page under is seen moving while this one slides over it.
        d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar) {
            @Override public void onBackPressed() { close(); }
        };
        root = new LinearLayout(a); root.setOrientation(1); root.setPadding(dp(24), dp(24), dp(24), dp(40));
        final ScrollView s = new IosScrollView(a); s.setFillViewport(true); s.setBackgroundColor(Color.BLACK); s.addView(root);
        page = s;
        d.setContentView(s);
        android.view.Window w = d.getWindow();
        w.setWindowAnimations(0);
        w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setLayout(-1, -1);
        if (android.os.Build.VERSION.SDK_INT >= 21) w.setStatusBarColor(Color.BLACK);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface x) { motion.reset(); }
        });
        MenuBackHook.attach(s, new MenuBackHook.Cb() {
            @Override public void progress(float f) { if (!closing && !BackMotion.reduced()) motion.swipe(s, f); }
            @Override public void commit() {
                if (closing) return;
                closing = true;
                motion.commit(s, gone());
            }
            @Override public void cancel() { if (!closing) motion.cancel(s); }
        });
        d.show(); render();
        motion.in(s);
    }
    private void close() {
        if (closing) return;
        closing = true;
        motion.out(page, gone());
    }
    private Runnable gone() {
        final Dialog shown = d;
        return new Runnable() { public void run() { try { shown.dismiss(); } catch (Throwable ignored) { } } };
    }
    private void render() {
        if (root == null) return;
        root.removeAllViews();
        item("Listen Together", 32, false, null);
        if (code == null) {
            item("Start a party", 28, false, null);
            item("Because music sounds better together. Invite friends to listen in real time.", 15, false, null);
            item("Create a party", 16, true, new Runnable() { public void run() {
                ask("Your name", p.getString("name", ""), new Done() { public void ok(String n) { enter(null, n); } }); } });
            item("Join existing", 16, false, new Runnable() { public void run() {
                ask("Party code (6)", "", new Done() { public void ok(String c) { enter(c.toUpperCase(Locale.US), p.getString("name", "Guest")); } }); } });
            item("Server: " + p.getString("server", "not set"), 14, false, new Runnable() { public void run() {
                ask("https://your-server", p.getString("server", ""), new Done() { public void ok(String v) {
                    p.edit().putString("server", v.replaceAll("/+$", "")).apply(); render(); } }); } });
            return;
        }
        item("PARTY CODE\n" + code, 30, false, null);
        item("Copy code", 16, false, new Runnable() { public void run() {
            ((ClipboardManager) a.getSystemService("clipboard")).setPrimaryClip(ClipData.newPlainText("code", code)); toast("Copied"); } });
        item("Share", 16, false, new Runnable() { public void run() {
            a.startActivity(Intent.createChooser(new Intent("android.intent.action.SEND").setType("text/plain").putExtra("android.intent.extra.TEXT", "Party code: " + code), "Share")); } });
        if (party != null) {
            JSONArray m = party.optJSONArray("members");
            item("LISTENING · " + (m == null ? 0 : m.length()) + " OF " + party.optInt("maxMembers"), 13, false, null);
            for (int i = 0; m != null && i < m.length(); i++) {
                JSONObject o = m.optJSONObject(i);
                final String mid = o.optString("memberId"), nm = o.optString("displayName");
                item(nm + (o.optBoolean("isHost") ? "  · HOST" : ""), 17, false, !isHost() || mid.equals(me) ? null : new Runnable() { public void run() {
                    new AlertDialog.Builder(a).setMessage("Remove " + nm + "?").setPositiveButton("Remove", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface x, int w) { control("kick", "memberId", mid); } }).setNegativeButton("Cancel", null).show(); } });
            }
        }
        animate = animate && party == null;
        if (party != null) host();
        item("Leave the party", 16, true, new Runnable() { public void run() { leave(); } });
    }
    private boolean isHost() {
        JSONArray m = party == null ? null : party.optJSONArray("members");
        for (int i = 0; m != null && i < m.length(); i++) {
            JSONObject o = m.optJSONObject(i);
            if (o.optString("memberId").equals(me)) return o.optBoolean("isHost");
        }
        return false;
    }
    private void host() {
        if (isHost()) {
            final int max = party.optInt("maxMembers"); final boolean only = party.optBoolean("hostOnlyControl");
            item("Only I control the music: " + (only ? "ON" : "OFF"), 16, false, new Runnable() { public void run() { control("setHostOnlyControl", "enabled", !only); } });
            item("Party size " + max + "  +", 16, false, new Runnable() { public void run() { control("setMaxMembers", "maxMembers", max + 1); } });
            item("Party size " + max + "  −", 16, false, new Runnable() { public void run() { control("setMaxMembers", "maxMembers", max - 1); } });
        }
        if (!log.isEmpty()) item("RECENT ACTIVITY\n" + android.text.TextUtils.join("\n", log), 13, false, null);
    }
    private void control(String action, String k, Object v) {
        try { send(new JSONObject().put("type", "control").put("action", action).put(k, v)); } catch (JSONException ignored) {}
    }
    interface Done { void ok(String s); }
    private void ask(String hint, String old, final Done done) {
        final EditText e = new EditText(a); e.setHint(hint); e.setText(old); e.setSingleLine();
        new AlertDialog.Builder(a, AlertDialog.THEME_DEVICE_DEFAULT_DARK).setView(e)
            .setPositiveButton("OK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface x, int w) {
                String s = e.getText().toString().trim(); if (s.length() > 0) done.ok(s); } })
            .setNegativeButton("Cancel", null).show();
    }
    private String id(String k) {
        String v = p.getString(k, null);
        if (v == null) { v = UUID.randomUUID().toString(); p.edit().putString(k, v).apply(); }
        return v;
    }
    private String post(String url, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST"); c.setDoOutput(true); c.setConnectTimeout(15000); c.setReadTimeout(60000);
        c.setRequestProperty("Content-Type", "application/json");
        if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
        c.getOutputStream().write(body.toString().getBytes("UTF-8"));
        boolean ok = c.getResponseCode() < 300;
        InputStream in = ok ? c.getInputStream() : c.getErrorStream();
        String r = in == null ? "" : new Scanner(in, "UTF-8").useDelimiter("\\A").next();
        if (!ok) throw new IOException(r);
        return r;
    }
    private void enter(final String join, final String name) {
        final String base = p.getString("server", "");
        if (base.length() == 0) { toast("Set the server first"); return; }
        p.edit().putString("name", name).apply();
        new Thread() { public void run() {
            try {
                JSONObject b = new JSONObject().put("userId", id("user")).put("deviceId", id("device")).put("displayName", name);
                if (join == null) b.put("maxMembers", 5);
                final JSONObject r = new JSONObject(post(base + "/api/parties" + (join == null ? "" : "/" + join + "/join"), b));
                code = r.getString("code"); token = r.getString("token");
                ui.post(new Runnable() { public void run() { render(); ui.post(tick); } });
                while (code != null) {
                    try { listen(base); } catch (Exception lost) { Thread.sleep(3000); }
                }
            } catch (final Exception e) { ui.post(new Runnable() { public void run() { toast("Error: " + e.getMessage()); } }); }
        } }.start();
    }
    private void leave() {
        final String base = p.getString("server", ""), c = code;
        new Thread() { public void run() {
            try { post(base + "/api/parties/" + c + "/leave", new JSONObject()); } catch (Exception ignored) {}
            token = null;
        } }.start();
        code = null; party = null; ui.removeCallbacks(tick);
        try { if (sock != null) sock.close(); } catch (IOException ignored) {}
        render();
    }
    // Minimal RFC 6455 client
    private void listen(String base) throws Exception {
        URL u = new URL(base); boolean tls = u.getProtocol().equals("https");
        int port = u.getPort() > 0 ? u.getPort() : u.getDefaultPort();
        sock = tls ? SSLSocketFactory.getDefault().createSocket(u.getHost(), port) : new Socket(u.getHost(), port);
        DataInputStream in = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
        out = sock.getOutputStream();
        out.write(("GET " + u.getPath() + "/ws/parties/" + code + " HTTP/1.1\r\nHost: " + u.getHost()
            + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nAuthorization: Bearer " + token + "\r\n\r\n").getBytes("UTF-8"));
        String line = in.readLine();
        if (line == null || !line.contains("101")) throw new IOException("" + line);
        while ((line = in.readLine()) != null && line.length() > 0) {}
        while (code != null) {
            int op = in.readUnsignedByte() & 15; long n = in.readUnsignedByte() & 127;
            if (n == 126) n = in.readUnsignedShort(); else if (n == 127) n = in.readLong();
            byte[] b = new byte[(int) n]; in.readFully(b);
            if (op == 8) break;
            if (op == 9) write(10, b);
            if (op != 1) continue;
            final JSONObject f = new JSONObject(new String(b, "UTF-8"));
            ui.post(new Runnable() { public void run() { frame(f); } });
        }
        sock.close();
    }
    private synchronized void write(int op, byte[] b) {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(128 | op);
            if (b.length < 126) o.write(128 | b.length); else { o.write(254); o.write(b.length >> 8); o.write(b.length); }
            o.write(new byte[4]); o.write(b); // zero mask
            out.write(o.toByteArray()); out.flush();
        } catch (Exception ignored) {}
    }
    private void send(final JSONObject j) {
        new Thread() { public void run() { write(1, j.toString().getBytes()); } }.start();
    }
    private void frame(JSONObject f) {
        String type = f.optString("type");
        if (type.equals("welcome")) { party = f.optJSONObject("party"); JSONObject y = f.optJSONObject("you"); if (y != null) me = y.optString("memberId");
            takeQueue(party.optJSONObject("queue")); render(); apply(party.optJSONObject("playback")); }
        else if (type.equals("state")) apply(f.optJSONObject("playback"));
        else if (type.equals("queue")) takeQueue(f.optJSONObject("queue"));
        else if (type.equals("activity")) { log.add(0, f.optString("by") + ": " + f.optString("action") + " " + f.optString("detail")); if (log.size() > 8) log.remove(8); render(); }
        else if (type.equals("pong")) offset = f.optLong("serverMs") - (f.optLong("clientMs") + System.currentTimeMillis()) / 2;
        else if (type.equals("error")) toast(f.optString("message"));
        else if (type.equals("members") && party != null) {
            try { for (String k : new String[]{"members", "maxMembers", "hostOnlyControl"}) if (f.has(k) && !f.isNull(k)) party.put(k, f.get(k)); } catch (JSONException ignored) {}
            render();
        }
    }
    private void apply(JSONObject s) {
        JSONObject t = s == null ? null : s.optJSONObject("track");
        if (t == null) return;
        String v = t.optString("videoId");
        boolean play = s.optBoolean("isPlaying");
        long pos = s.optLong("positionMs") + (play ? Math.max(0, System.currentTimeMillis() + offset - s.optLong("anchorMs")) : 0);
        Song cur = hub.current();
        lastSent = v; wasPlaying = play;
        if (cur == null || !v.equals(cur.videoId)) {
            List<Song> list = new ArrayList<Song>(); int at = -1;
            for (int i = 0; queue != null && i < queue.length(); i++) {
                JSONObject o = queue.optJSONObject(i);
                if (v.equals(o.optString("videoId"))) at = i;
                list.add(song(o));
            }
            if (at < 0) { list.clear(); list.add(song(t)); at = 0; }
            hub.playList(list, at); lastQueue = sig(hub.queue());
            quiet = System.currentTimeMillis() + 5000;
            if (!play && hub.isPlaying()) hub.toggle();
            if (pos > 2000) { final int to = (int) pos; ui.postDelayed(new Runnable() { public void run() { hub.seekTo(to); } }, 2500); }
        } else {
            if (Math.abs(hub.position() - pos) > 2000) hub.seekTo((int) pos);
            if (hub.isPlaying() != play) hub.toggle();
        }
    }
    private Song song(JSONObject t) {
        Song n = new Song();
        n.remote = true; n.videoId = t.optString("videoId"); n.id = Song.idFor(n.videoId);
        n.title = t.optString("title"); n.artist = t.optString("artist");
        n.thumbUrl = t.optString("thumbnailUrl"); n.duration = t.optLong("durationMs");
        return n;
    }
    private JSONObject track(Song s) throws JSONException {
        return new JSONObject().put("videoId", s.videoId).put("title", s.title).put("artist", s.artist)
            .put("thumbnailUrl", s.thumbUrl).put("durationMs", s.duration);
    }
    private String sig(List<Song> l) {
        String x = ""; for (Song s : l) if (s.videoId != null) x += s.videoId + ","; return x;
    }
    private void takeQueue(JSONObject q) {
        if (q == null || (queue = q.optJSONArray("items")) == null) return;
    }
    private final Runnable tick = new Runnable() { public void run() {
        if (code == null) return;
        try {
            send(new JSONObject().put("type", "ping").put("clientMs", System.currentTimeMillis()));
            Song s = hub.current();
            long now = System.currentTimeMillis();
            if (party != null && s != null && s.videoId != null) {
                boolean play = hub.isPlaying(); long pos = hub.position();
                if (now > quiet && (isHost() || !party.optBoolean("hostOnlyControl"))) {
                    String q = sig(hub.queue());
                    if (!q.equals(lastQueue)) {
                        JSONArray arr = new JSONArray(); int index = 0;
                        for (Song x : hub.queue()) if (x.videoId != null) { if (x.videoId.equals(s.videoId)) index = arr.length(); arr.put(track(x)); }
                        send(new JSONObject().put("type", "control").put("action", "setQueue").put("queue", arr).put("queueIndex", index));
                        lastQueue = q;
                    }
                    if (!s.videoId.equals(lastSent)) {
                        send(new JSONObject().put("type", "control").put("action", "setTrack").put("track", track(s)).put("positionMs", pos).put("isPlaying", play));
                    } else if (play != wasPlaying) {
                        control(play ? "play" : "pause", "positionMs", pos);
                    } else if (Math.abs(pos - lastPos - (play ? now - lastAt : 0)) > 3000) {
                        control("seek", "positionMs", pos);
                    }
                }
                lastSent = s.videoId; wasPlaying = play; lastPos = pos; lastAt = now;
            }
        } catch (JSONException ignored) {}
        ui.postDelayed(this, 2000);
    } };
}
