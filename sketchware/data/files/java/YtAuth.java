package com.my.dial;

import android.content.Context;
import android.content.SharedPreferences;

import java.net.HttpURLConnection;
import java.security.MessageDigest;

/**
 * The signed-in YouTube Music session (AuthStore): the cookie jar taken from the sign-in page, and what the
 * page itself said about the identity (its ytcfg): the channel for a brand account, the account index, the
 * visitor id and the client version.
 *
 * Requests are signed the way the web client signs them: an "Authorization: SAPISIDHASH" header made from the
 * time and the SAPISID cookie, next to the cookie itself. The password never reaches this app; only the
 * cookies the page was given do, kept in the app's private storage.
 */
public final class YtAuth {
    private YtAuth() { }

    public static final String ORIGIN = "https://music.youtube.com";

    private static final String P = "dial_auth";
    private static Context app;
    private static String cookie, pageId, dataSyncId, authUser, visitorData, clientVersion;
    private static String name, handle, avatar;
    private static boolean premium;
    private static boolean loaded;

    public static synchronized void init(Context c) {
        if (loaded) return;
        loaded = true;
        app = c.getApplicationContext();
        SharedPreferences sp = app.getSharedPreferences(P, Context.MODE_PRIVATE);
        cookie = sp.getString("cookie", null);
        pageId = sp.getString("page_id", null);
        dataSyncId = sp.getString("data_sync_id", null);
        authUser = sp.getString("auth_user", null);
        visitorData = sp.getString("visitor_data", null);
        clientVersion = sp.getString("client_version", null);
        name = sp.getString("name", null);
        handle = sp.getString("handle", null);
        avatar = sp.getString("avatar", null);
        premium = sp.getBoolean("premium", false);
    }

    // ------------------------------------------------------------ state

    public static synchronized boolean signedIn() {
        return cookie != null && hasApiSid(cookie);
    }

    public static synchronized String name() { return name; }

    public static synchronized String handle() { return handle; }

    public static synchronized String avatar() { return avatar; }

    /** The account has a YouTube Premium subscription (read from its menu at the last refresh). */
    public static synchronized boolean premium() { return premium; }

    public static synchronized String clientVersion() { return clientVersion; }

    public static synchronized String visitorData() { return visitorData; }

    /** Set for a brand account (a delegated channel); null for a personal one. */
    public static synchronized String onBehalfOf() { return pageId; }

    /** A cookie jar that can sign a request has one of these. */
    public static boolean hasApiSid(String cookieHeader) {
        return valueOf(cookieHeader, "SAPISID") != null
                || valueOf(cookieHeader, "__Secure-3PAPISID") != null
                || valueOf(cookieHeader, "__Secure-1PAPISID") != null;
    }

    private static String valueOf(String header, String key) {
        if (header == null) return null;
        String[] parts = header.split(";");
        for (int i = 0; i < parts.length; i++) {
            String e = parts[i].trim();
            int eq = e.indexOf('=');
            if (eq <= 0) continue;
            if (e.substring(0, eq).trim().equals(key)) {
                String v = e.substring(eq + 1).trim();
                return v.length() == 0 ? null : v;
            }
        }
        return null;
    }

    // ------------------------------------------------------------ keeping a session

    public static synchronized void save(String cookieHeader, String page, String dataSync, String user,
                                         String visitor, String version) {
        cookie = cookieHeader;
        pageId = empty(page) ? null : page;
        dataSyncId = empty(dataSync) ? null : dataSync;
        authUser = empty(user) ? null : user;
        visitorData = empty(visitor) ? null : visitor;
        clientVersion = empty(version) ? null : version;
        name = null;
        handle = null;
        avatar = null;
        write();
    }

    public static synchronized void saveProfile(String n, String h, String a) {
        name = n;
        handle = h;
        avatar = a;
        write();
    }

    public static synchronized void saveProfile(String n, String h, String a, boolean hasPremium) {
        premium = hasPremium;
        saveProfile(n, h, a);
    }

    public static synchronized void signOut() {
        cookie = pageId = dataSyncId = authUser = visitorData = clientVersion = null;
        name = handle = avatar = null;
        premium = false;
        write();
    }

    private static boolean empty(String s) {
        return s == null || s.length() == 0 || "null".equals(s);
    }

    private static void write() {
        if (app == null) return;
        SharedPreferences.Editor e = app.getSharedPreferences(P, Context.MODE_PRIVATE).edit();
        e.putString("cookie", cookie);
        e.putString("page_id", pageId);
        e.putString("data_sync_id", dataSyncId);
        e.putString("auth_user", authUser);
        e.putString("visitor_data", visitorData);
        e.putString("client_version", clientVersion);
        e.putString("name", name);
        e.putString("handle", handle);
        e.putString("avatar", avatar);
        e.putBoolean("premium", premium);
        e.apply();
    }

    // ------------------------------------------------------------ signing

    /** Adds the cookie and the signature to a request to music.youtube.com. Does nothing when signed out. */
    public static synchronized void sign(HttpURLConnection c) {
        if (!signedIn()) return;
        long ts = System.currentTimeMillis() / 1000L;
        StringBuilder auth = new StringBuilder();
        String sapisid = valueOf(cookie, "SAPISID");
        String one = valueOf(cookie, "__Secure-1PAPISID");
        String three = valueOf(cookie, "__Secure-3PAPISID");
        if (sapisid == null) sapisid = three != null ? three : one;
        if (sapisid != null) auth.append("SAPISIDHASH ").append(ts).append('_').append(sha1(ts + " " + sapisid + " " + ORIGIN));
        if (one != null) auth.append(" SAPISID1PHASH ").append(ts).append('_').append(sha1(ts + " " + one + " " + ORIGIN));
        if (three != null) auth.append(" SAPISID3PHASH ").append(ts).append('_').append(sha1(ts + " " + three + " " + ORIGIN));
        c.setRequestProperty("Cookie", cookie);
        c.setRequestProperty("Authorization", auth.toString());
        c.setRequestProperty("X-Goog-AuthUser", authUser == null ? "0" : authUser);
        c.setRequestProperty("X-Origin", ORIGIN);
        if (visitorData != null) c.setRequestProperty("X-Goog-Visitor-Id", visitorData);
        if (pageId != null) c.setRequestProperty("X-Goog-PageId", pageId);
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) sb.append(String.format("%02x", d[i] & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
