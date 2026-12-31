package com.my.dial;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class Prefs {

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("dial", Context.MODE_PRIVATE);
    }

    public static List<String[]> pins(Context c) {
        List<String[]> out = new ArrayList<String[]>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("pins", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new String[]{o.getString("t"), o.getString("k")});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void savePins(Context c, List<String[]> pins) {
        JSONArray a = new JSONArray();
        try {
            for (int i = 0; i < pins.size(); i++) {
                JSONObject o = new JSONObject();
                o.put("t", pins.get(i)[0]);
                o.put("k", pins.get(i)[1]);
                a.put(o);
            }
        } catch (Exception ignored) {
        }
        sp(c).edit().putString("pins", a.toString()).apply();
    }

    public static boolean isPinned(Context c, String type, String key) {
        List<String[]> l = pins(c);
        for (int i = 0; i < l.size(); i++) {
            if (l.get(i)[0].equals(type) && l.get(i)[1].equals(key)) return true;
        }
        return false;
    }

    public static void pin(Context c, String type, String key) {
        if (isPinned(c, type, key)) return;
        List<String[]> l = pins(c);
        l.add(new String[]{type, key});
        savePins(c, l);
    }

    public static void unpin(Context c, String type, String key) {
        List<String[]> l = pins(c);
        for (int i = l.size() - 1; i >= 0; i--) {
            if (l.get(i)[0].equals(type) && l.get(i)[1].equals(key)) l.remove(i);
        }
        savePins(c, l);
    }


    public static boolean isPlaylistBackdropOn(Context c, String key) {
        if (key == null) return true;
        return sp(c).getBoolean("playlist_backdrop_" + Integer.toHexString(key.hashCode()), true);
    }

    public static void setPlaylistBackdropOn(Context c, String key, boolean on) {
        if (key == null) return;
        sp(c).edit().putBoolean("playlist_backdrop_" + Integer.toHexString(key.hashCode()), on).apply();
    }

    public static void setPlaylistCustomCover(Context c, String key, String uri) {
        if (key == null) return;
        sp(c).edit().putString("playlist_cover_" + Integer.toHexString(key.hashCode()), uri == null ? "" : uri).apply();
    }

    public static String playlistCustomCover(Context c, String key) {
        if (key == null) return "";
        return sp(c).getString("playlist_cover_" + Integer.toHexString(key.hashCode()), "");
    }

    private static List<Long> readIds(Context c, String key) {
        List<Long> out = new ArrayList<Long>();
        String s = sp(c).getString(key, "");
        if (s.length() == 0) return out;
        String[] parts = s.split(",");
        for (int i = 0; i < parts.length; i++) {
            try {
                out.add(Long.valueOf(parts[i]));
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static void writeIds(Context c, String key, List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(ids.get(i).longValue());
        }
        sp(c).edit().putString(key, sb.toString()).apply();
    }

    /** Points favourites and recents that name a song in [map] (old id -> id to keep) at the one kept. */
    public static void remapIds(Context c, java.util.Map<Long, Long> map) {
        String[] keys = {"favs", "recents"};
        for (int k = 0; k < keys.length; k++) {
            List<Long> in = readIds(c, keys[k]);
            List<Long> out = new ArrayList<Long>();
            boolean changed = false;
            for (int i = 0; i < in.size(); i++) {
                Long id = in.get(i);
                Long to = map.get(id);
                if (to != null) { id = to; changed = true; }
                if (!out.contains(id)) out.add(id); else changed = true;
            }
            if (changed) writeIds(c, keys[k], out);
        }
    }

    public static List<Long> favs(Context c) {
        return readIds(c, "favs");
    }

    public static boolean isFav(Context c, long id) {
        return favs(c).contains(Long.valueOf(id));
    }

    public static boolean toggleFav(Context c, long id) {
        List<Long> l = favs(c);
        boolean now;
        if (l.contains(Long.valueOf(id))) {
            l.remove(Long.valueOf(id));
            now = false;
        } else {
            l.add(0, Long.valueOf(id));
            now = true;
        }
        writeIds(c, "favs", l);
        return now;
    }

    public static List<Long> recents(Context c) {
        return readIds(c, "recents");
    }

    public static void addRecent(Context c, long id) {
        List<Long> l = recents(c);
        l.remove(Long.valueOf(id));
        l.add(0, Long.valueOf(id));
        while (l.size() > 40) l.remove(l.size() - 1);
        writeIds(c, "recents", l);
    }

    public static List<String> recentSearches(Context c) {
        List<String> out = new ArrayList<String>();
        try {
            JSONArray a = new JSONArray(sp(c).getString("recent_searches", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveRecentSearches(Context c, List<String> l) {
        JSONArray a = new JSONArray();
        for (int i = 0; i < l.size() && i < 30; i++) a.put(l.get(i));
        sp(c).edit().putString("recent_searches", a.toString()).apply();
    }

    public static void addRecentSearch(Context c, String q) {
        List<String> l = recentSearches(c);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).equalsIgnoreCase(q)) l.remove(i);
        l.add(0, q);
        saveRecentSearches(c, l);
    }

    public static void removeRecentSearch(Context c, String q) {
        List<String> l = recentSearches(c);
        l.remove(q);
        saveRecentSearches(c, l);
    }

    public static void clearRecentSearches(Context c) {
        sp(c).edit().remove("recent_searches").apply();
    }

    public static String getRaw(Context c, String key, String def) { return sp(c).getString(key, def); }

    public static void putRaw(Context c, String key, String value) { sp(c).edit().putString(key, value).apply(); }

    public static void remove(Context c, String key) { sp(c).edit().remove(key).apply(); }

    /** Every stored value, for Export data. */
    public static java.util.Map<String, ?> all(Context c) { return sp(c).getAll(); }

    public static void putAll(Context c, java.util.Map<String, String> values) {
        SharedPreferences.Editor e = sp(c).edit();
        for (java.util.Map.Entry<String, String> en : values.entrySet()) e.putString(en.getKey(), en.getValue());
        e.apply();
    }
}
