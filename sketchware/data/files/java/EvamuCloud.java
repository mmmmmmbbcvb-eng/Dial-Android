package com.my.dial;

import android.content.*;
import android.os.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/** Evamu's accounts and reviews over Firebase's REST interface, so no Firebase library is needed. */
public class EvamuCloud {
    private static final String KEY = "AIzaSyAQkc9He1-lDUvAD_LVm5bwxXFizwn2oAw";
    private static final String DB = "https://project-c8d5c-default-rtdb.firebaseio.com/";

    public interface Job { Object run() throws Exception; }
    public interface Done { void done(Object result, String error); }

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("evamu", 0); }
    public static String uid(Context c) { return sp(c).getString("uid", null); }

    public static void async(final Job job, final Done done) {
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                Object out = null;
                String err = null;
                try { out = job.run(); }
                catch (Exception e) { err = e.getMessage() == null ? "Network error" : e.getMessage(); }
                final Object o = out;
                final String x = err;
                ui.post(new Runnable() { @Override public void run() { done.done(o, x); } });
            }
        }).start();
    }

    static String http(String method, String url, String body) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(12000);
        h.setReadTimeout(12000);
        if (method.equals("PATCH")) {
            h.setRequestMethod("POST");
            h.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        } else h.setRequestMethod(method);
        h.setRequestProperty("Content-Type", "application/json");
        h.setRequestProperty("X-Android-Package", "com.my.dial");
        h.setRequestProperty("X-Android-Cert", "61ED377E85D386A8DFEE6B864BD85B0BFAA5AF81");
        if (body != null) {
            h.setDoOutput(true);
            OutputStream os = h.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.close();
        }
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        for (int n; in != null && (n = in.read(chunk)) > 0; ) buf.write(chunk, 0, n);
        String text = buf.toString("UTF-8");
        if (code >= 400) {
            String why = "Error " + code;
            try {
                Object e = new JSONObject(text).get("error");
                why = e instanceof JSONObject ? ((JSONObject) e).optString("message", why) : String.valueOf(e);
            } catch (JSONException ignored) { }
            throw new IOException(why);
        }
        return text;
    }

    public static void signIn(Context c, String email, String password) throws Exception {
        JSONObject r = new JSONObject(http("POST",
                "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=" + KEY,
                new JSONObject().put("email", email).put("password", password).put("returnSecureToken", true).toString()));
        sp(c).edit().putString("uid", r.getString("localId")).putString("id", r.getString("idToken"))
                .putString("refresh", r.getString("refreshToken"))
                .putLong("until", System.currentTimeMillis() + 3300000L).apply();
    }

    public static void signInGoogle(Context c, String googleToken, String name) throws Exception {
        JSONObject r = new JSONObject(http("POST",
                "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=" + KEY,
                new JSONObject().put("postBody", "id_token=" + googleToken + "&providerId=google.com")
                        .put("requestUri", "https://project-c8d5c.firebaseapp.com").put("returnSecureToken", true).toString()));
        String uid = r.getString("localId");
        sp(c).edit().putString("uid", uid).putString("id", r.getString("idToken"))
                .putString("refresh", r.getString("refreshToken"))
                .putLong("until", System.currentTimeMillis() + 3300000L).apply();
        // a first-time user gets the profile Evamu expects
        String have = db(c, "GET", "users/" + uid + "/username", "", null);
        if (have.equals("null")) {
            String user = "user_" + uid.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            if (user.length() > 20) user = user.substring(0, 20);
            String shown = name == null || name.length() == 0 ? "User" : name;
            if (shown.length() > 60) shown = shown.substring(0, 60);
            db(c, "PATCH", "", "", new JSONObject()
                    .put("users/" + uid, new JSONObject().put("displayName", shown).put("username", user)
                            .put("createdAt", System.currentTimeMillis()))
                    .put("usernames/" + user, uid));
        }
    }

    private static synchronized String token(Context c) throws Exception {
        SharedPreferences p = sp(c);
        if (System.currentTimeMillis() < p.getLong("until", 0)) return p.getString("id", "");
        JSONObject r = new JSONObject(http("POST", "https://securetoken.googleapis.com/v1/token?key=" + KEY,
                new JSONObject().put("grant_type", "refresh_token").put("refresh_token", p.getString("refresh", "")).toString()));
        p.edit().putString("id", r.getString("id_token")).putString("refresh", r.getString("refresh_token"))
                .putLong("until", System.currentTimeMillis() + 3300000L).apply();
        return r.getString("id_token");
    }

    static String db(Context c, String method, String path, String query, Object body) throws Exception {
        return http(method, DB + path + ".json?auth=" + token(c) + query, body == null ? null : body.toString());
    }

    static JSONObject object(String json) throws JSONException {
        return json == null || json.equals("null") ? new JSONObject() : new JSONObject(json);
    }

    /** Dial's own id for a song iTunes does not know. */
    public static String trackId(Song s) throws Exception {
        String k = (s.title + "|" + s.artist).toLowerCase(Locale.ROOT)
                .replaceAll("\\([^)]*(official|video|audio|lyric)[^)]*\\)|\\[[^\\]]*(official|video|audio|lyric)[^\\]]*\\]| - topic", "")
                .replaceAll("\\s+", " ").trim();
        byte[] h = java.security.MessageDigest.getInstance("MD5").digest(k.getBytes("UTF-8"));
        StringBuilder b = new StringBuilder("dl_");
        for (byte x : h) b.append(String.format("%02x", x & 255));
        return b.toString();
    }

    /** The song as Evamu knows it: Evamu keys every review by the iTunes track id. */
    static class Track {
        String id, name, artist, art = "", genre = "", title;
        final Set<String> ids = new LinkedHashSet<String>(), artists = new LinkedHashSet<String>();
    }

    private static final Map<String, Track> TRACKS = new HashMap<String, Track>();

    static synchronized Track track(Song s) throws Exception {
        String key = s.title + "|" + s.artist;
        Track t = TRACKS.get(key);
        if (t != null) return t;
        t = new Track();
        String artist = EvamuMatch.artist(s.artist);
        t.title = EvamuMatch.title(s.title, artist);
        t.name = s.title;
        t.artist = artist;
        t.art = s.thumbUrl == null ? "" : s.thumbUrl;
        JSONArray found = new JSONObject(http("GET", "https://itunes.apple.com/search?media=music&entity=song&limit=50&term="
                + URLEncoder.encode(t.title + " " + artist, "UTF-8"), null)).optJSONArray("results");
        for (int i = 0; found != null && i < found.length(); i++) {
            JSONObject o = found.getJSONObject(i);
            String name = o.optString("trackName"), by = o.optString("artistName");
            if (!EvamuMatch.title(name, by).equals(t.title) || !EvamuMatch.sameArtist(by, artist)) continue;
            String id = String.valueOf(o.optLong("trackId"));
            if (t.id == null) {
                t.id = id;
                t.name = name;
                t.artist = by;
                t.art = o.optString("artworkUrl100", t.art);
                t.genre = o.optString("primaryGenreName");
            }
            if (t.ids.size() < 6) t.ids.add(id);
            if (t.artists.size() < 3) t.artists.add(by);
        }
        if (t.id == null) t.id = trackId(s);
        t.ids.add(trackId(s));
        t.artists.add(artist);
        TRACKS.put(key, t);
        return t;
    }

    static String equalTo(String child, String value) throws Exception {
        return "&orderBy=%22" + child + "%22&equalTo=" + URLEncoder.encode(JSONObject.quote(value), "UTF-8").replace("+", "%20");
    }

    /** Every review of this song, by id: under any of its iTunes ids, or under the same artist and name. */
    private static Map<String, JSONObject> find(Context c, Track t) throws Exception {
        Map<String, JSONObject> out = new LinkedHashMap<String, JSONObject>();
        for (String id : t.ids) {
            JSONObject all = object(db(c, "GET", "reviews", equalTo("trackId", id), null));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String k = it.next();
                out.put(k, all.getJSONObject(k));
            }
        }
        for (String by : t.artists) {
            JSONObject all = object(db(c, "GET", "reviews", equalTo("artist", by), null));
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = all.getJSONObject(k);
                if (EvamuMatch.title(v.optString("trackName"), by).equals(t.title)) out.put(k, v);
            }
        }
        return out;
    }

    private static String name(Context c, String uid, Map<String, String> seen) {
        String n = seen.get(uid);
        if (n == null) {
            try { n = new JSONTokener(db(c, "GET", "users/" + uid + "/displayName", "", null)).nextValue().toString(); }
            catch (Exception e) { n = "User"; }
            if (n.equals("null")) n = "User";
            seen.put(uid, n);
        }
        return n;
    }

    /** The owner account: Evamu always shows it verified. */
    private static final String OWNER = "x6imADaG2PVI5i5z3aXs8Jythkd2";

    private static Set<String> badgeCache;
    private static long badgeAt;

    /** Uids whose verification badge is live (Evamu's verified/{uid}, plus the owner). */
    static synchronized Set<String> verified(Context c) {
        if (badgeCache != null && System.currentTimeMillis() - badgeAt < 300000L) return badgeCache;
        Set<String> out = new HashSet<String>();
        out.add(OWNER);
        try {
            JSONObject all = object(db(c, "GET", "verified", "", null));
            long now = System.currentTimeMillis();
            for (Iterator<String> it = all.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = all.optJSONObject(k);
                long until = v == null ? 0L : v.optLong("until", 0L);
                if (until == 0L || until > now) out.add(k);
            }
            badgeCache = out;
            badgeAt = System.currentTimeMillis();
        } catch (Exception ignored) { }   // no badges is better than no reviews
        return out;
    }

    static String string(String json) throws JSONException {
        return json == null || json.trim().equals("null") ? "" : String.valueOf(new JSONTokener(json).nextValue());
    }

    /** A user's profile photo as Evamu stores it (Base64), or "" when there is none. */
    public static String photo(Context c, String uid) throws Exception {
        String p = string(db(c, "GET", "users/" + uid + "/profileImageBase64", "", null));
        if (p.length() == 0) p = string(db(c, "GET", "users/" + uid + "/profileBase64", "", null));
        return p;
    }

    /** This song's reviews, newest first, each with its author, likes and replies. */
    public static JSONArray reviews(Context c, Song s) throws Exception {
        Map<String, JSONObject> all = find(c, track(s));
        List<JSONObject> rows = new ArrayList<JSONObject>();
        Map<String, String> seen = new HashMap<String, String>();
        Set<String> badges = all.isEmpty() ? new HashSet<String>() : verified(c);
        for (Map.Entry<String, JSONObject> entry : all.entrySet()) {
            String id = entry.getKey();
            JSONObject v = entry.getValue();
            JSONObject likes = object(db(c, "GET", "reviewLikes/" + id, "", null));
            JSONObject replies = object(db(c, "GET", "replies/" + id, "", null));
            JSONArray r = new JSONArray();
            List<String> keys = new ArrayList<String>();
            for (Iterator<String> k = replies.keys(); k.hasNext(); ) keys.add(k.next());
            Collections.sort(keys);
            for (String k : keys) {
                JSONObject one = replies.getJSONObject(k);
                r.put(name(c, one.optString("uid"), seen) + "\n" + one.optString("text"));
            }
            rows.add(new JSONObject().put("id", id).put("s", (int) Math.round(v.optDouble("rating", 0)))
                    .put("v", v.optDouble("rating", 0))
                    .put("t", v.optString("text")).put("g", v.optString("tags")).put("at", v.optLong("createdAt"))
                    .put("name", name(c, v.optString("uid"), seen))
                    .put("uid", v.optString("uid")).put("edited", v.optLong("editedAt") > 0)
                    .put("verified", badges.contains(v.optString("uid")))
                    .put("l", likes.has(uid(c))).put("likes", likes.length()).put("r", r));
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(b.optLong("at")).compareTo(a.optLong("at")); }
        });
        return new JSONArray(rows);
    }

    /** One review per person per song; posting again edits it, wherever it was first written. */
    public static void post(Context c, Song s, int stars, String text, String tags) throws Exception {
        Track t = track(s);
        String me = uid(c), mine = null;
        JSONObject old = null;
        Map<String, Integer> votes = new HashMap<String, Integer>();
        String common = null;
        for (Map.Entry<String, JSONObject> e : find(c, t).entrySet()) {
            JSONObject v = e.getValue();
            String id = v.optString("trackId");
            boolean shared = !id.startsWith("dl_");
            if (shared) {
                int n = votes.containsKey(id) ? votes.get(id) + 1 : 1;
                votes.put(id, n);
                if (common == null || n > votes.get(common)) common = id;
            }
            // a review Evamu can see wins over one kept under Dial's own id
            if (me.equals(v.optString("uid")) && (shared || mine == null && t.id.startsWith("dl_"))) {
                mine = e.getKey();
                old = v;
            }
        }
        String track = common != null ? common : t.id;
        String path = "reviews/" + (mine != null ? mine : me + "_" + track);
        if (old == null) old = object(db(c, "GET", path, "", null));
        boolean fresh = !old.has("createdAt");
        long now = System.currentTimeMillis();
        JSONObject v = old;
        if (fresh) {
            v.put("uid", me).put("trackId", track).put("trackName", t.name).put("artist", t.artist)
                    .put("artwork", t.art).put("createdAt", now);
            if (t.genre.length() > 0) v.put("genre", t.genre);
        } else v.put("editedAt", now);
        v.put("rating", stars).put("text", text).put("tags", tags);
        db(c, "PUT", path, "", v);
        if (fresh) {
            bump(c, "users/" + me + "/reviewCount", 1, true);
            EvamuSocial.recordStreak(c);
        }
    }

    /** Moves one of Evamu's counters by one. A failure only leaves the number behind, so it is ignored. */
    static void bump(Context c, String path, int by, boolean create) {
        try {
            String have = db(c, "GET", path, "", null).trim();
            if (have.equals("null") && !create) return;   // Evamu counts the list itself the first time
            long n = have.equals("null") ? 0 : Long.parseLong(have);
            db(c, "PUT", path, "", String.valueOf(Math.max(0, n + by)));
        } catch (Exception ignored) { }
    }

    public static void like(Context c, String review, boolean on) throws Exception {
        db(c, on ? "PUT" : "DELETE", "reviewLikes/" + review + "/" + uid(c), "", on ? "true" : null);
        bump(c, "reviewStats/" + review + "/likes", on ? 1 : -1, false);
        EvamuSocial.notifyReview(c, review, on ? "like" : "unlike", "");
    }

    public static void reply(Context c, String review, String text) throws Exception {
        db(c, "POST", "replies/" + review, "",
                new JSONObject().put("uid", uid(c)).put("text", text).put("createdAt", System.currentTimeMillis()));
        bump(c, "reviewStats/" + review + "/replies", 1, false);
        EvamuSocial.notifyReview(c, review, "reply", text);
    }

    // ------------------------------------------------------------ people and following

    static String text(JSONObject o, String key) { return o.isNull(key) ? "" : o.optString(key, ""); }

    /** The keys under a node without downloading what is under them. */
    static List<String> keys(Context c, String path) throws Exception {
        JSONObject all = object(db(c, "GET", path, "&shallow=true", null));
        List<String> out = new ArrayList<String>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) out.add(it.next());
        return out;
    }

    /** One person as a row: uid, name, user, verified. Null when the account no longer exists. */
    static JSONObject person(Context c, String uid, Set<String> badges) throws Exception {
        String user = string(db(c, "GET", "users/" + uid + "/username", "", null));
        if (user.length() == 0) return null;
        String name = string(db(c, "GET", "users/" + uid + "/displayName", "", null));
        return new JSONObject().put("uid", uid).put("user", user).put("name", name.length() == 0 ? user : name)
                .put("verified", badges.contains(uid));
    }

    public static boolean isFollowing(Context c, String target) throws Exception {
        return db(c, "GET", "following/" + uid(c) + "/" + target, "", null).trim().equals("true");
    }

    static final java.util.concurrent.ExecutorService NET = java.util.concurrent.Executors.newFixedThreadPool(8);

    static java.util.concurrent.Future<String> get(final Context c, final String path, final String query) {
        return NET.submit(new java.util.concurrent.Callable<String>() {
            @Override public String call() throws Exception { return db(c, "GET", path, query, null); }
        });
    }

    static String value(java.util.concurrent.Future<String> f) throws Exception {
        try { return f.get(); }
        catch (java.util.concurrent.ExecutionException e) {
            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
        }
    }

    /** The raw answer of a read that may be missing or refused. */
    private static String optional(java.util.concurrent.Future<String> f, boolean raw) {
        try { return value(f); } catch (Exception e) { return "null"; }
    }

    private static String optional(java.util.concurrent.Future<String> f) {
        try { return string(value(f)); } catch (Exception e) { return ""; }
    }

    /** Everything a profile page shows, in Evamu's own fields. The reads run side by side. */
    public static JSONObject profile(final Context c, String who) throws Exception {
        String me = uid(c);
        java.util.concurrent.Future<String> user = get(c, "users/" + who, ""),
                avatar = get(c, "userAvatars/" + who, ""), cover = get(c, "userBanners/" + who, ""),
                mine = get(c, "reviews", equalTo("uid", who)),
                followers = get(c, "followers/" + who, "&shallow=true"),
                following = get(c, "following/" + who, "&shallow=true"),
                followed = get(c, "following/" + me + "/" + who, "");
        java.util.concurrent.Future<String> flame = get(c, "streaks/" + who, "");
        java.util.concurrent.Future<Set<String>> badges = NET.submit(new java.util.concurrent.Callable<Set<String>>() {
            @Override public Set<String> call() { return verified(c); }
        });

        JSONObject u = object(value(user));
        if (!u.has("username")) throw new IOException("This account no longer exists");
        String photo = optional(avatar), banner = optional(cover);
        if (photo.length() == 0) photo = text(u, "profileImageBase64");
        if (photo.length() == 0) photo = text(u, "profileBase64");
        if (banner.length() == 0) banner = text(u, "bannerImageBase64");
        if (banner.length() == 0) banner = text(u, "bannerBase64");

        JSONObject all = object(value(mine));
        List<JSONObject> rows = new ArrayList<JSONObject>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) {
            String id = it.next();
            rows.add(all.getJSONObject(id).put("id", id));
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(b.optLong("createdAt")).compareTo(a.optLong("createdAt")); }
        });

        return new JSONObject().put("uid", who).put("name", text(u, "displayName")).put("user", text(u, "username"))
                .put("bio", text(u, "bio")).put("website", text(u, "website"))
                .put("links", u.opt("socialLinks")).put("photo", photo).put("banner", banner)
                .put("verified", badges.get().contains(who))
                .put("followers", object(value(followers)).length())
                .put("following", object(value(following)).length())
                .put("followed", !who.equals(me) && value(followed).trim().equals("true"))
                .put("reviews", new JSONArray(rows))
                .put("streak", EvamuSocial.streak(optional(flame, true)));
    }

    private static JSONArray persons(final Context c, List<String> ids) throws Exception {
        final Set<String> badges = verified(c);
        List<java.util.concurrent.Callable<JSONObject>> jobs = new ArrayList<java.util.concurrent.Callable<JSONObject>>();
        for (final String id : ids) jobs.add(new java.util.concurrent.Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception { return person(c, id, badges); }
        });
        JSONArray out = new JSONArray();
        for (java.util.concurrent.Future<JSONObject> f : NET.invokeAll(jobs)) {
            JSONObject p = f.get();
            if (p != null) out.put(p);
        }
        return out;
    }

    /** Followers ("followers") or followed accounts ("following") of one person. */
    public static JSONArray people(Context c, String who, String kind) throws Exception {
        Set<String> hidden = new HashSet<String>(keys(c, "blocks/" + uid(c)));
        List<String> ids = keys(c, kind + "/" + who);
        ids.removeAll(hidden);
        return persons(c, ids.size() > 100 ? ids.subList(0, 100) : ids);
    }

    private static String startsWith(String q) throws Exception {
        return "&orderBy=%22%24key%22&startAt=" + URLEncoder.encode(JSONObject.quote(q), "UTF-8").replace("+", "%20")
                + "&endAt=" + URLEncoder.encode(JSONObject.quote(q + "\uf8ff"), "UTF-8").replace("+", "%20")
                + "&limitToFirst=20";
    }

    /** By username, and by any word of the display name (Evamu's nameIndex). */
    public static JSONArray search(Context c, String query) throws Exception {
        String q = query.trim().toLowerCase(Locale.ROOT);
        if (q.startsWith("@")) q = q.substring(1);
        JSONArray out = new JSONArray();
        if (q.length() == 0) return out;
        Set<String> ids = new LinkedHashSet<String>();
        JSONObject names = object(db(c, "GET", "usernames", startsWith(q), null));
        for (Iterator<String> it = names.keys(); it.hasNext(); ) ids.add(names.optString(it.next()));
        try {
            JSONObject words = object(db(c, "GET", "nameIndex", startsWith(q), null));
            for (Iterator<String> it = words.keys(); it.hasNext(); ) {
                String k = it.next();
                ids.add(k.substring(k.lastIndexOf('~') + 1));
            }
        } catch (Exception ignored) { }   // usernames alone still find people
        ids.removeAll(keys(c, "blocks/" + uid(c)));
        List<String> first = new ArrayList<String>(ids);
        return persons(c, first.size() > 25 ? first.subList(0, 25) : first);
    }

    /** Both lists change in one write, as Evamu does it; then the counters and the notification. */
    public static void follow(Context c, String target, boolean on) throws Exception {
        String me = uid(c);
        if (me == null || me.equals(target) || isFollowing(c, target) == on) return;
        Object value = on ? Boolean.TRUE : JSONObject.NULL;
        db(c, "PATCH", "", "", new JSONObject()
                .put("following/" + me + "/" + target, value)
                .put("followers/" + target + "/" + me, value));
        bump(c, "users/" + me + "/followingCount", on ? 1 : -1, true);
        bump(c, "users/" + target + "/followersCount", on ? 1 : -1, true);
        try {
            String path = "notifications/" + target + "/follow_" + me;
            if (on) db(c, "PUT", path, "", new JSONObject().put("type", "follow").put("fromUid", me)
                    .put("createdAt", new JSONObject().put(".sv", "timestamp")).put("read", false));
            else db(c, "DELETE", path, "", null);
        } catch (Exception ignored) { }   // the follow itself is saved
    }
}
