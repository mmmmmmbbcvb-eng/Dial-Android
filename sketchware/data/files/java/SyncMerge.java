package com.my.dial;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Puts two copies of Dial's data together. With a base (what both held after the last sync) a change on one side
 * wins over the side that did not change, and a removal stays removed. Without one, lists are joined and a single
 * value is taken from the side asked for. Plain Java over org.json, so it can be tested off the phone.
 */
final class SyncMerge {
    private SyncMerge() { }

    /** Kept on each phone for itself: what is playing, what is downloaded, pictures chosen from its own storage. */
    static boolean deviceOnly(String key) {
        return "last_session".equals(key) || "dl_entries".equals(key) || "dup_merged".equals(key)
                || key.startsWith("playlist_cover_");
    }

    private static final Set<String> ARRAYS = new HashSet<String>(Arrays.asList(
            "pins", "recent_searches", "rss_feeds", "local_playlists", "hide_songs", "hide_artists"));
    private static final Set<String> IDS = new HashSet<String>(Arrays.asList("favs", "recents"));

    static Map<String, String> settings(Map<String, String> base, Map<String, String> local,
            Map<String, String> remote, boolean preferRemote) {
        Set<String> keys = new java.util.LinkedHashSet<String>(local.keySet());
        keys.addAll(remote.keySet());
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (String k : keys) {
            if (deviceOnly(k)) continue;
            String b = base == null ? null : base.get(k), l = local.get(k), r = remote.get(k);
            String v;
            if (l == null) v = r;
            else if (r == null) v = l;
            else if (l.equals(r)) v = l;
            else if (IDS.contains(k)) v = ids(b, l, r, "recents".equals(k) ? 40 : Integer.MAX_VALUE, preferRemote);
            else if (ARRAYS.contains(k)) v = array(k, b, l, r, preferRemote);
            else v = pick(b, l, r, preferRemote);
            if (v != null) out.put(k, v);
        }
        return out;
    }

    private static String pick(String b, String l, String r, boolean preferRemote) {
        if (l.equals(r)) return l;
        if (b != null && l.equals(b)) return r;
        if (b != null && r.equals(b)) return l;
        return preferRemote ? r : l;
    }

    private static String ids(String b, String l, String r, int max, boolean preferRemote) {
        Map<String, String> bm = tokens(b), lm = tokens(l), rm = tokens(r);
        boolean remoteOrder = b != null ? l.equals(b) : preferRemote;
        List<String> out = join(bm, lm, rm, remoteOrder);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < out.size() && i < max; i++) {
            if (s.length() > 0) s.append(',');
            s.append(out.get(i));
        }
        return s.toString();
    }

    private static Map<String, String> tokens(String s) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (s == null) return m;
        for (String p : s.split(",")) if (p.length() > 0) m.put(p, p);
        return m;
    }

    /** The keys that survive, in the leading side's order, what only the other side has at the end. */
    private static List<String> join(Map<String, String> base, Map<String, String> local,
            Map<String, String> remote, boolean remoteFirst) {
        Map<String, String> first = remoteFirst ? remote : local, second = remoteFirst ? local : remote;
        List<String> out = new ArrayList<String>();
        List<String> fresh = new ArrayList<String>();
        for (String k : first.keySet()) if (second.containsKey(k) || !base.containsKey(k)) out.add(k);
        for (String k : second.keySet()) if (!first.containsKey(k) && !base.containsKey(k)) fresh.add(k);
        out.addAll(0, fresh);   // lists here are newest first
        return out;
    }

    private static String array(String key, String b, String l, String r, boolean preferRemote) {
        try {
            Map<String, String> bm = entries(b), lm = entries(l), rm = entries(r);
            boolean remoteOrder = b != null ? l.equals(b) : preferRemote;
            List<String> keep = join(bm, lm, rm, remoteOrder);
            boolean strings = isStrings(l) && isStrings(r);
            JSONArray out = new JSONArray();
            for (int i = 0; i < keep.size(); i++) {
                String id = keep.get(i), a = lm.get(id), c = rm.get(id);
                String v = a == null ? c : c == null ? a : pick(bm.get(id), a, c, preferRemote);
                if (strings) out.put(v);
                else if (a != null && c != null && "local_playlists".equals(key) && !a.equals(c))
                    out.put(playlist(bm.get(id), a, c, v, preferRemote));
                else out.put(new JSONObject(v));
            }
            return out.toString();
        } catch (Exception e) {
            return pick(b, l, r, preferRemote);   // not the shape expected: taken whole
        }
    }

    /** One playlist changed on both sides: its songs are merged, the rest is taken from the winner. */
    private static JSONObject playlist(String b, String l, String r, String winner, boolean preferRemote) throws Exception {
        JSONObject out = new JSONObject(winner);
        JSONArray bs = b == null ? null : new JSONObject(b).optJSONArray("songs");
        JSONArray ls = new JSONObject(l).optJSONArray("songs"), rs = new JSONObject(r).optJSONArray("songs");
        if (ls != null && rs != null) {
            out.put("songs", new JSONArray(array("songs", bs == null ? null : bs.toString(),
                    ls.toString(), rs.toString(), preferRemote)));
        }
        return out;
    }

    private static boolean isStrings(String s) throws Exception {
        JSONArray a = new JSONArray(s);
        return a.length() == 0 || a.get(0) instanceof String;
    }

    private static Map<String, String> entries(String s) throws Exception {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (s == null || s.length() == 0) return m;
        JSONArray a = new JSONArray(s);
        for (int i = 0; i < a.length(); i++) {
            Object o = a.get(i);
            m.put(identity(o), o.toString());
        }
        return m;
    }

    private static String identity(Object o) {
        if (!(o instanceof JSONObject)) return String.valueOf(o);
        JSONObject j = (JSONObject) o;
        if (j.has("id")) return "id:" + j.optString("id");
        if (j.has("u") && j.has("title")) return "u:" + j.optString("u");
        if (j.has("k")) return "k:" + j.optString("t") + '\u0001' + j.optString("k");
        if (j.optString("v").length() > 0) return "v:" + j.optString("v");
        if (j.has("i")) return "i:" + j.optString("i");
        return j.toString();
    }

    /** Listening history: every play of either side, once, oldest first. */
    static String plays(String a, String b) {
        java.util.TreeMap<String, String> all = new java.util.TreeMap<String, String>();
        for (String lines : new String[]{a, b}) {
            if (lines == null) continue;
            for (String line : lines.split("\n")) {
                if (line.length() < 8) continue;
                try {
                    JSONObject o = new JSONObject(line);
                    String key = String.format(java.util.Locale.US, "%020d:%s:%s", o.optLong("t"), o.optString("i"), o.optString("v"));
                    if (!all.containsKey(key)) all.put(key, line);
                } catch (Exception ignored) {
                }
            }
        }
        StringBuilder s = new StringBuilder();
        for (String line : all.values()) s.append(line).append('\n');
        return s.toString();
    }

    static Map<String, String> map(JSONObject o) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (o == null) return m;
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            m.put(k, o.optString(k));
        }
        return m;
    }

    /** Two whole sync documents as one. [base] is the "settings" agreed last time, or null. */
    static JSONObject documents(Map<String, String> base, JSONObject local, JSONObject remote, boolean preferRemote) throws Exception {
        JSONObject out = new JSONObject();
        out.put("app", "dial");
        out.put("kind", "sync");
        out.put("time", System.currentTimeMillis());
        out.put("settings", new JSONObject(settings(base, map(local.optJSONObject("settings")),
                map(remote.optJSONObject("settings")), preferRemote)));
        String plays = plays(local.optString("plays", ""), remote.optString("plays", ""));
        if (plays.length() > 0) out.put("plays", plays);
        return out;
    }
}
