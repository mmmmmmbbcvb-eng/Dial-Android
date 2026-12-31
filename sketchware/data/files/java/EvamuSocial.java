package com.my.dial;

import android.content.Context;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import org.json.*;

/** The feed, review threads, notifications, lists and the streak, written the way Evamu writes them. */
final class EvamuSocial {
    private EvamuSocial() {}

    private static final long DAY = 24L * 60L * 60L * 1000L;

    private static JSONObject stamp() throws JSONException { return new JSONObject().put(".sv", "timestamp"); }

    private static String cut(String s, int max) { return s == null ? "" : s.length() > max ? s.substring(0, max) : s; }

    private static JSONObject node(Context c, String path, String query) throws Exception {
        return EvamuCloud.object(EvamuCloud.db(c, "GET", path, query, null));
    }

    private static List<JSONObject> withIds(JSONObject all) throws JSONException {
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) {
            String id = it.next();
            JSONObject o = all.optJSONObject(id);
            if (o != null) out.add(o.put("id", id));
        }
        return out;
    }

    private static void newestFirst(List<JSONObject> rows) {
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(b.optLong("createdAt")).compareTo(a.optLong("createdAt")); }
        });
    }

    /** Runs the jobs side by side and returns their answers in order. */
    private static <T> List<T> all(List<Callable<T>> jobs) throws Exception {
        List<T> out = new ArrayList<T>();
        for (Future<T> f : EvamuCloud.NET.invokeAll(jobs)) out.add(f.get());
        return out;
    }

    private static Set<String> blocked(Context c) throws Exception {
        return new HashSet<String>(EvamuCloud.keys(c, "blocks/" + EvamuCloud.uid(c)));
    }

    /** Adds each review's author, likes and replies count. */
    private static JSONArray dress(final Context c, List<JSONObject> rows) throws Exception {
        final Set<String> badges = EvamuCloud.verified(c);
        final String me = EvamuCloud.uid(c);
        Set<String> authors = new LinkedHashSet<String>();
        for (JSONObject r : rows) authors.add(r.optString("uid"));
        List<Callable<JSONObject>> who = new ArrayList<Callable<JSONObject>>();
        for (final String id : authors) who.add(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception { return EvamuCloud.person(c, id, badges); }
        });
        Map<String, JSONObject> people = new HashMap<String, JSONObject>();
        for (JSONObject p : all(who)) if (p != null) people.put(p.optString("uid"), p);

        List<Callable<List<String>>> counts = new ArrayList<Callable<List<String>>>();
        for (final JSONObject r : rows) {
            counts.add(new Callable<List<String>>() {
                @Override public List<String> call() throws Exception { return EvamuCloud.keys(c, "reviewLikes/" + r.optString("id")); }
            });
            counts.add(new Callable<List<String>>() {
                @Override public List<String> call() throws Exception { return EvamuCloud.keys(c, "replies/" + r.optString("id")); }
            });
        }
        List<List<String>> got = all(counts);
        JSONArray out = new JSONArray();
        for (int i = 0; i < rows.size(); i++) {
            JSONObject r = rows.get(i), p = people.get(r.optString("uid"));
            if (p == null) continue;   // the account was deleted
            out.put(r.put("author", p).put("likes", got.get(i * 2).size()).put("liked", got.get(i * 2).contains(me))
                    .put("replies", got.get(i * 2 + 1).size()));
        }
        return out;
    }

    /** The newest reviews of everyone, or only of the people you follow. */
    static JSONArray feed(final Context c, boolean following, int count) throws Exception {
        Set<String> hidden = blocked(c);
        List<JSONObject> rows = new ArrayList<JSONObject>();
        if (following) {
            List<String> ids = EvamuCloud.keys(c, "following/" + EvamuCloud.uid(c));
            ids.removeAll(hidden);
            List<Callable<JSONObject>> jobs = new ArrayList<Callable<JSONObject>>();
            for (final String id : ids) jobs.add(new Callable<JSONObject>() {
                @Override public JSONObject call() throws Exception { return node(c, "reviews", EvamuCloud.equalTo("uid", id)); }
            });
            for (JSONObject one : all(jobs)) rows.addAll(withIds(one));
        } else {
            rows = withIds(node(c, "reviews", "&orderBy=%22createdAt%22&limitToLast=" + (count + hidden.size() * 3)));
            for (Iterator<JSONObject> it = rows.iterator(); it.hasNext(); ) if (hidden.contains(it.next().optString("uid"))) it.remove();
        }
        newestFirst(rows);
        if (rows.size() > count) rows = rows.subList(0, count);
        return dress(c, rows);
    }

    /** One review with its replies, oldest reply first. */
    static JSONObject thread(final Context c, String id) throws Exception {
        JSONObject review = node(c, "reviews/" + id, "");
        if (!review.has("uid")) throw new java.io.IOException("This review was removed");
        List<JSONObject> one = new ArrayList<JSONObject>();
        one.add(review.put("id", id));
        JSONArray dressed = dress(c, one);
        if (dressed.length() == 0) throw new java.io.IOException("This review was removed");

        List<JSONObject> replies = withIds(node(c, "replies/" + id, ""));
        Collections.sort(replies, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(a.optLong("createdAt")).compareTo(b.optLong("createdAt")); }
        });
        final Set<String> badges = EvamuCloud.verified(c);
        Set<String> hidden = blocked(c);
        List<Callable<JSONObject>> who = new ArrayList<Callable<JSONObject>>();
        for (final JSONObject r : replies) who.add(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception { return EvamuCloud.person(c, r.optString("uid"), badges); }
        });
        List<JSONObject> authors = all(who);
        JSONArray out = new JSONArray();
        for (int i = 0; i < replies.size(); i++)
            if (authors.get(i) != null && !hidden.contains(replies.get(i).optString("uid"))) out.put(replies.get(i).put("author", authors.get(i)));
        return dressed.getJSONObject(0).put("thread", out);
    }

    // ------------------------------------------------------------ notifications

    /** Tells a review's author about a like or a reply, with Evamu's ids and fields. Never fails the action. */
    static void notifyReview(Context c, String review, String what, String words) {
        try {
            String me = EvamuCloud.uid(c);
            JSONObject v = node(c, "reviews/" + review, "");
            String to = v.optString("uid");
            if (to.length() == 0 || to.equals(me)) return;
            String like = "notifications/" + to + "/like_" + review + "_" + me;
            if (what.equals("unlike")) { EvamuCloud.db(c, "DELETE", like, "", null); return; }
            JSONObject n = new JSONObject().put("type", what).put("fromUid", me).put("createdAt", stamp()).put("read", false)
                    .put("refId", review);
            if (v.optString("trackId").length() > 0) n.put("trackId", cut(v.optString("trackId"), 50));
            if (v.optString("trackName").length() > 0) n.put("trackName", cut(v.optString("trackName"), 200));
            if (v.optString("artwork").length() > 0) n.put("artwork", cut(v.optString("artwork"), 500));
            if (words.length() > 0) n.put("text", cut(words, 200));
            if (what.equals("like")) EvamuCloud.db(c, "PUT", like, "", n);
            else EvamuCloud.db(c, "POST", "notifications/" + to, "", n);
        } catch (Exception ignored) { }
    }

    private static List<JSONObject> mine(Context c) throws Exception {
        List<JSONObject> rows = withIds(node(c, "notifications/" + EvamuCloud.uid(c), "&orderBy=%22createdAt%22&limitToLast=50"));
        newestFirst(rows);
        return rows;
    }

    static int unread(Context c) throws Exception {
        int n = 0;
        for (JSONObject o : mine(c)) if (!o.optBoolean("read")) n++;
        return n;
    }

    static JSONArray notifications(final Context c) throws Exception {
        List<JSONObject> rows = mine(c);
        final Set<String> badges = EvamuCloud.verified(c);
        Set<String> from = new LinkedHashSet<String>();
        for (JSONObject r : rows) from.add(r.optString("fromUid"));
        List<Callable<JSONObject>> who = new ArrayList<Callable<JSONObject>>();
        for (final String id : from) who.add(new Callable<JSONObject>() {
            @Override public JSONObject call() throws Exception { return EvamuCloud.person(c, id, badges); }
        });
        Map<String, JSONObject> people = new HashMap<String, JSONObject>();
        for (JSONObject p : all(who)) if (p != null) people.put(p.optString("uid"), p);
        Set<String> hidden = blocked(c);
        JSONArray out = new JSONArray();
        for (JSONObject r : rows) {
            JSONObject p = people.get(r.optString("fromUid"));
            if (p != null && !hidden.contains(r.optString("fromUid"))) out.put(r.put("author", p));
        }
        return out;
    }

    static void markRead(Context c, JSONArray shown) throws Exception {
        JSONObject up = new JSONObject();
        for (int i = 0; i < shown.length(); i++) {
            JSONObject o = shown.optJSONObject(i);
            if (!o.optBoolean("read")) up.put(o.optString("id") + "/read", true);
        }
        if (up.length() > 0) EvamuCloud.db(c, "PATCH", "notifications/" + EvamuCloud.uid(c), "", up);
    }

    // ------------------------------------------------------------ lists

    private static List<JSONObject> lists(final Context c, List<String> ids) throws Exception {
        List<Callable<JSONObject>> jobs = new ArrayList<Callable<JSONObject>>();
        for (final String id : ids) jobs.add(new Callable<JSONObject>() {
            @Override public JSONObject call() {
                try {
                    JSONObject o = node(c, "lists/" + id, "");
                    return o.has("uid") ? o.put("id", id) : null;
                } catch (Exception hidden) { return null; }   // private, or gone
            }
        });
        List<JSONObject> out = new ArrayList<JSONObject>();
        for (JSONObject o : all(jobs)) if (o != null) out.add(o);
        return out;
    }

    /** Your own lists, or the newest public ones. */
    static JSONArray lists(Context c, boolean own) throws Exception {
        List<JSONObject> out;
        if (own) out = lists(c, EvamuCloud.keys(c, "userLists/" + EvamuCloud.uid(c)));
        else {
            JSONObject newest = node(c, "publicLists", "&orderBy=%22%24value%22&limitToLast=30");
            List<String> ids = new ArrayList<String>();
            for (Iterator<String> it = newest.keys(); it.hasNext(); ) ids.add(it.next());
            out = lists(c, ids);
            Set<String> hidden = blocked(c);
            for (Iterator<JSONObject> it = out.iterator(); it.hasNext(); ) if (hidden.contains(it.next().optString("uid"))) it.remove();
        }
        newestFirst(out);
        return new JSONArray(out);
    }

    static JSONObject list(Context c, String id) throws Exception {
        JSONObject info = node(c, "lists/" + id, "");
        if (!info.has("uid")) throw new java.io.IOException("This list was removed");
        List<JSONObject> songs = withIds(node(c, "listSongs/" + id, ""));
        Collections.sort(songs, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(a.optLong("position")).compareTo(b.optLong("position")); }
        });
        return info.put("id", id).put("songs", new JSONArray(songs));
    }

    /** The list first, then its place in the indexes: Evamu's rules want the list to exist before them. */
    static void createList(Context c, String name, boolean open) throws Exception {
        String me = EvamuCloud.uid(c);
        long now = System.currentTimeMillis();
        String visibility = open ? "public" : "private";
        String id = new JSONObject(EvamuCloud.db(c, "POST", "lists", "", new JSONObject()
                .put("uid", me).put("name", cut(name, 80)).put("description", "").put("visibility", visibility)
                .put("createdAt", now).put("updatedAt", now).put("songCount", 0).put("hasBanner", false))).getString("name");
        JSONObject index = new JSONObject().put("userLists/" + me + "/" + id, visibility);
        if (open) index.put("publicLists/" + id, now);
        EvamuCloud.db(c, "PATCH", "", "", index);
    }

    static void addSong(Context c, String listId, Song s) throws Exception {
        EvamuCloud.Track t = EvamuCloud.track(s);
        String key = t.id.replaceAll("[.#$\\[\\]/]", "_");
        JSONObject l = list(c, listId);
        JSONArray songs = l.getJSONArray("songs");
        long position = 0;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject o = songs.getJSONObject(i);
            if (o.optString("id").equals(key)) throw new java.io.IOException("Already in this list");
            position = Math.max(position, o.optLong("position") + 1);
        }
        boolean verified = EvamuCloud.verified(c).contains(EvamuCloud.uid(c));
        if (songs.length() >= (verified ? 1000 : 200)) throw new java.io.IOException("This list is full");
        long now = System.currentTimeMillis();
        EvamuCloud.db(c, "PATCH", "", "", new JSONObject()
                .put("listSongs/" + listId + "/" + key, new JSONObject().put("trackId", cut(t.id, 64))
                        .put("trackName", cut(t.name, 200)).put("artist", cut(t.artist, 200)).put("artwork", cut(t.art, 400))
                        .put("position", position).put("addedAt", now).put("addedBy", EvamuCloud.uid(c)))
                .put("lists/" + listId + "/songCount", songs.length() + 1)
                .put("lists/" + listId + "/updatedAt", now));
    }

    static void removeSong(Context c, String listId, String key) throws Exception {
        int count = list(c, listId).getJSONArray("songs").length();
        EvamuCloud.db(c, "PATCH", "", "", new JSONObject()
                .put("listSongs/" + listId + "/" + key, JSONObject.NULL)
                .put("lists/" + listId + "/songCount", Math.max(0, count - 1))
                .put("lists/" + listId + "/updatedAt", System.currentTimeMillis()));
    }

    // ------------------------------------------------------------ the listening streak

    private static String day(long ms) { return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms)); }

    private static long deadline(long lastAt, int freezes) { return lastAt + 2 * DAY + DAY * Math.max(0, freezes); }

    /** count (0 once it froze), best, lit (rated in the last 24h). */
    static JSONObject streak(String json) throws Exception {
        JSONObject s = EvamuCloud.object(json);
        long now = System.currentTimeMillis(), last = s.optLong("lastAt");
        int count = s.optInt("count");
        boolean alive = last > 0 && now < deadline(last, s.optInt("freezes"));
        return new JSONObject().put("count", alive ? count : 0).put("best", Math.max(count, s.optInt("best")))
                .put("lit", alive && now - last < DAY);
    }

    /** Evamu's StreakRepo rule, applied after a new rating. A failure never loses the review. */
    static void recordStreak(Context c) {
        try {
            String me = EvamuCloud.uid(c);
            JSONObject s = node(c, "streaks/" + me, "");
            long now = System.currentTimeMillis(), last = s.optLong("lastAt");
            String today = day(now);
            int count = Math.max(0, s.optInt("count")), best = Math.max(0, s.optInt("best"));
            int freezes = Math.max(0, Math.min(2, s.optInt("freezes"))), repair = Math.max(0, s.optInt("repairGot"));
            JSONObject up = new JSONObject();

            long month = Long.parseLong(new SimpleDateFormat("yyyyMM", Locale.US).format(new Date(now)));
            if (s.has("count") && freezes < 2 && s.optLong("freezeMonth") != month && EvamuCloud.verified(c).contains(me)) {
                freezes++;
                up.put("freezeMonth", month);
            }

            boolean fresh = last <= 0, alive = !fresh && now < deadline(last, freezes);
            int next, before;
            if (fresh) {
                next = 1;
                before = 0;
                freezes = 0;
                repair = 0;
            } else if (alive) {
                before = count;
                long age = now - last;
                if (age > 2 * DAY) freezes -= Math.max(1, Math.min(freezes, (int) Math.ceil((age - 2 * DAY) / (double) DAY)));
                next = today.equals(s.optString("lastDay")) ? Math.max(1, count) : count + 1;
                repair = 0;
            } else if (count > 0 && now < deadline(last, freezes) + DAY) {
                before = 0;
                if (repair + 1 < 3) {   // three ratings repair a freshly lost streak
                    EvamuCloud.db(c, "PATCH", "streaks/" + me, "", up.put("repairGot", repair + 1));
                    return;
                }
                next = count + 1;
                repair = 0;
                freezes = 0;
            } else {
                before = 0;
                next = 1;
                freezes = 0;
                repair = 0;
            }
            if (next > before && next % 7 == 0 && freezes < 2) freezes++;

            up.put("count", next).put("best", Math.max(best, next)).put("lastAt", now).put("lastDay", today)
                    .put("freezes", freezes).put("repairGot", repair);
            if (next > best) up.put("bestAt", now);
            if (!today.equals(s.optString("lastDay"))) {
                JSONObject months = s.optJSONObject("months");
                up.put("months/" + month, (months == null ? 0 : months.optInt(String.valueOf(month))) + 1);
            }
            EvamuCloud.db(c, "PATCH", "streaks/" + me, "", up);
        } catch (Exception ignored) { }
    }
}
