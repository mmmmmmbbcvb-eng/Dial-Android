package com.my.dial;

import android.app.Activity;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Evamu's charts, and your Want to listen and Listened shelves. */
class EvamuShelf extends EvamuScreen {
    private static int chartTab, shelfTab;
    private final boolean charts;

    private EvamuShelf(Activity a, boolean charts) { super(a); this.charts = charts; }

    static void charts(Activity a, Runnable onClose) { open(new EvamuShelf(a, true), onClose); }

    static void library(Activity a, Runnable onClose) { open(new EvamuShelf(a, false), onClose); }

    @Override void start() {
        final int tab = charts ? chartTab : shelfTab;
        final String node = tab == 0 ? "wantToListen" : "listened";
        load((charts ? "charts/" : "shelf/") + tab, new Runnable() {
            @Override public void run() {
                header(charts ? "Charts" : "Library", null);
                segments(charts ? "This week" : "Want to listen", charts ? "All time" : "Listened", tab, new Pick() {
                    @Override public void on(int i) {
                        if (charts) chartTab = i; else shelfTab = i;
                        start();
                    }
                });
            }
        }, new Runnable() {
            @Override public void run() {
                for (int i = 0; i < 5; i++) row(new ShimmerView(act).radius(dp(10)),
                        EvamuKit.bone(act, 16, 700, 150, false), EvamuKit.bone(act, 13, 500, 90, false));
            }
        }, new EvamuCloud.Job() {
            @Override public Object run() throws Exception { return charts ? ranked(tab == 0) : shelf(node); }
        }, new Show() {
            @Override public void show(Object r) throws Exception {
                final JSONArray songs = (JSONArray) r;
                if (songs.length() == 0) note(charts ? "Nothing ranked yet" : "No songs yet");
                for (int i = 0; i < songs.length(); i++) {
                    final int index = i;
                    final JSONObject s = songs.getJSONObject(i);
                    String under = s.optString("artist");
                    if (charts) under = "#" + (i + 1) + "  ·  " + under + "  ·  ★ " + s.optString("avg") + " (" + s.optInt("count") + ")";
                    View row = row(art(s.optString("artwork"), 10), oneLine(s.optString("trackName"), 16, Color.WHITE, 700),
                            oneLine(under, 13, EvamuKit.GREY, 500));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { EvamuPlay.play(act, songs, index); }
                    });
                }
            }
        });
    }

    private View row(View art, View first, View second) {
        LinearLayout row = new LinearLayout(act);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        row.addView(art, new LinearLayout.LayoutParams(dp(54), dp(54)));
        LinearLayout words = new LinearLayout(act);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(first);
        words.addView(second);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(12);
        row.addView(words, lp);
        col.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private JSONArray shelf(String node) throws Exception {
        JSONObject all = EvamuCloud.object(EvamuCloud.db(act, "GET", node + "/" + EvamuCloud.uid(act), "", null));
        List<JSONObject> rows = new ArrayList<JSONObject>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject o = all.optJSONObject(it.next());
            if (o != null) rows.add(o);
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Long.valueOf(b.optLong("timestamp")).compareTo(a.optLong("timestamp")); }
        });
        return new JSONArray(rows);
    }

    /** Evamu's ranking: the average pulled towards 3.5 by two imaginary ratings. */
    private JSONArray ranked(boolean week) throws Exception {
        String query = "&orderBy=%22createdAt%22" + (week
                ? "&startAt=" + (System.currentTimeMillis() - 7L * 86400000L) + "&limitToLast=1000" : "&limitToLast=2000");
        JSONObject all = EvamuCloud.object(EvamuCloud.db(act, "GET", "reviews", query, null));
        Set<String> hidden = new HashSet<String>(EvamuCloud.keys(act, "blocks/" + EvamuCloud.uid(act)));
        Map<String, JSONObject> songs = new HashMap<String, JSONObject>();
        for (Iterator<String> it = all.keys(); it.hasNext(); ) {
            JSONObject v = all.optJSONObject(it.next());
            if (v == null || v.optDouble("rating", 0) <= 0 || v.optString("trackId").length() == 0
                    || hidden.contains(v.optString("uid"))) continue;
            JSONObject s = songs.get(v.optString("trackId"));
            if (s == null) {
                s = new JSONObject().put("trackName", v.optString("trackName")).put("artist", v.optString("artist"))
                        .put("artwork", v.optString("artwork"));
                songs.put(v.optString("trackId"), s);
            }
            s.put("sum", s.optDouble("sum", 0) + v.optDouble("rating")).put("count", s.optInt("count") + 1);
        }
        List<JSONObject> rows = new ArrayList<JSONObject>(songs.values());
        for (JSONObject s : rows) {
            s.put("score", (s.optDouble("sum") + 7) / (s.optInt("count") + 2));
            s.put("avg", String.format(Locale.US, "%.1f", s.optDouble("sum") / s.optInt("count")));
        }
        Collections.sort(rows, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) { return Double.compare(b.optDouble("score"), a.optDouble("score")); }
        });
        return new JSONArray(rows.size() > 50 ? rows.subList(0, 50) : rows);
    }

    /** The player's Save button. */
    static void save(final Activity act, final Song song, View page) {
        if (song == null || EvamuCloud.uid(act) == null) return;
        EvamuGlass.alert(act, page, "Save song", null, new String[]{"Want to listen", "Listened", "Add to list"}, -1, new Runnable[]{
                new Runnable() { @Override public void run() { toggle(act, song, "wantToListen"); } },
                new Runnable() { @Override public void run() { toggle(act, song, "listened"); } },
                new Runnable() { @Override public void run() { EvamuLists.add(act, song); } }});
    }

    private static void toggle(final Activity act, final Song song, final String node) {
        EvamuCloud.async(new EvamuCloud.Job() {
            @Override public Object run() throws Exception {
                EvamuCloud.Track t = EvamuCloud.track(song);
                String me = EvamuCloud.uid(act), path = node + "/" + me + "/" + t.id;
                boolean had = !EvamuCloud.db(act, "GET", path, "", null).trim().equals("null");
                if (had) EvamuCloud.db(act, "DELETE", path, "", null);
                else EvamuCloud.db(act, "PUT", path, "", new JSONObject().put("trackId", t.id).put("trackName", t.name)
                        .put("artist", t.artist).put("artwork", t.art).put("timestamp", System.currentTimeMillis()));
                if (node.equals("listened")) EvamuCloud.bump(act, "users/" + me + "/listenedCount", had ? -1 : 1, false);
                return had ? "Removed" : "Saved";
            }
        }, new EvamuCloud.Done() {
            @Override public void done(Object r, String error) {
                if (error == null) forget("shelf/");
                EvamuGlass.note(act, error != null ? error : (String) r);
            }
        });
    }
}
