package com.my.dial;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Playlists you make inside Dial, kept on this device (the original's "offline playlists").
 * Stored as one JSON array under "local_playlists" in Prefs:
 * [{id, name, created, songs: [{i, r, v, n, s, a, d, t, w}]}]
 * A YouTube song is rebuilt from its own fields; a device song is looked up by id in the library.
 */
public class LocalPlaylists {

    private static final String K = "local_playlists";

    public static class Playlist {
        public String id;
        public String name;
        public long created;
        public List<Song> songs = new ArrayList<Song>();
        /** Songs the library could not find any more (a deleted file); kept so nothing vanishes silently. */
        public int missing;
    }

    private static JSONArray raw(Context c) {
        try {
            return new JSONArray(Prefs.getRaw(c, K, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void save(Context c, JSONArray a) {
        Prefs.putRaw(c, K, a.toString());
    }

    /** Changes whenever any playlist does, so the page knows when to redraw. */
    public static String signature(Context c) {
        return String.valueOf(Prefs.getRaw(c, K, "[]").hashCode());
    }

    private static JSONObject songJson(Song s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("i", s.id);
        o.put("r", s.remote ? 1 : 0);
        o.put("v", s.videoId == null ? "" : s.videoId);
        o.put("n", s.title == null ? "" : s.title);
        o.put("s", s.artist == null ? "" : s.artist);
        o.put("a", s.album == null ? "" : s.album);
        o.put("d", s.duration);
        if (s.thumbUrl != null) o.put("t", s.thumbUrl);
        if (s.webUrl != null) o.put("w", s.webUrl);
        return o;
    }

    private static Song songFrom(JSONObject o, MusicRepo repo) {
        if (o.optInt("r") == 1) {
            String vid = o.optString("v");
            if (vid.length() == 0) return null;
            Song s = new Song();
            s.remote = true;
            s.videoId = vid;
            s.id = Song.idFor(vid);
            s.title = o.optString("n");
            s.artist = o.optString("s");
            s.album = o.optString("a", "YouTube Music");
            s.duration = o.optLong("d");
            s.thumbUrl = o.optString("t", null);
            s.webUrl = o.optString("w", "https://www.youtube.com/watch?v=" + vid);
            return s;
        }
        return repo == null ? null : repo.byId(o.optLong("i"));
    }

    private static Playlist read(JSONObject o, MusicRepo repo) {
        Playlist p = new Playlist();
        p.id = o.optString("id");
        p.name = o.optString("name");
        p.created = o.optLong("created");
        JSONArray a = o.optJSONArray("songs");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) {
                JSONObject so = a.optJSONObject(i);
                if (so == null) continue;
                Song s = songFrom(so, repo);
                if (s == null) p.missing++;
                else p.songs.add(s);
            }
        }
        return p;
    }

    /** Every playlist, the newest first. */
    public static List<Playlist> all(Context c, MusicRepo repo) {
        List<Playlist> out = new ArrayList<Playlist>();
        JSONArray a = raw(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null) out.add(read(o, repo));
        }
        return out;
    }

    public static Playlist get(Context c, String id, MusicRepo repo) {
        JSONArray a = raw(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return read(o, repo);
        }
        return null;
    }

    public static Playlist create(Context c, String name) {
        try {
            String clean = name == null ? "" : name.trim();
            if (clean.length() == 0) return null;
            JSONObject o = new JSONObject();
            String id = "pl" + System.currentTimeMillis() + Integer.toHexString((int) (Math.random() * 0xFFFF));
            o.put("id", id);
            o.put("name", clean);
            o.put("created", System.currentTimeMillis());
            o.put("songs", new JSONArray());
            JSONArray old = raw(c);
            JSONArray out = new JSONArray();
            out.put(o);
            for (int i = 0; i < old.length(); i++) out.put(old.get(i));
            save(c, out);
            return read(o, null);
        } catch (Exception e) {
            return null;
        }
    }

    public static void rename(Context c, String id, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.length() == 0) return;
        try {
            JSONArray a = raw(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) o.put("name", clean);
            }
            save(c, a);
        } catch (Exception ignored) { }
    }

    public static void delete(Context c, String id) {
        JSONArray a = raw(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) out.put(o);
        }
        save(c, out);
    }

    /** Adds the songs that are not already there; returns how many went in. */
    public static int add(Context c, String id, List<Song> songs) {
        int added = 0;
        try {
            JSONArray a = raw(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !id.equals(o.optString("id"))) continue;
                JSONArray list = o.optJSONArray("songs");
                if (list == null) { list = new JSONArray(); o.put("songs", list); }
                for (int k = 0; k < songs.size(); k++) {
                    Song s = songs.get(k);
                    if (s == null) continue;
                    boolean has = false;
                    for (int j = 0; j < list.length(); j++) {
                        JSONObject so = list.optJSONObject(j);
                        if (so != null && so.optLong("i") == s.id) { has = true; break; }
                    }
                    if (has) continue;
                    list.put(songJson(s));
                    added++;
                }
            }
            if (added > 0) save(c, a);
        } catch (Exception ignored) { }
        return added;
    }

    public static void removeSong(Context c, String id, long songId) {
        try {
            JSONArray a = raw(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || !id.equals(o.optString("id"))) continue;
                JSONArray list = o.optJSONArray("songs");
                if (list == null) continue;
                JSONArray out = new JSONArray();
                for (int j = 0; j < list.length(); j++) {
                    JSONObject so = list.optJSONObject(j);
                    if (so != null && so.optLong("i") != songId) out.put(so);
                }
                o.put("songs", out);
            }
            save(c, a);
        } catch (Exception ignored) { }
    }
    /** Moves every device song named in [map] (old id -> id to keep) to the one kept; a song never appears twice. */
    public static void remap(Context c, java.util.Map<Long, Long> map) {
        try {
            JSONArray a = raw(c);
            boolean changed = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                JSONArray list = o.optJSONArray("songs");
                if (list == null) continue;
                JSONArray out = new JSONArray();
                java.util.HashSet<Long> seen = new java.util.HashSet<Long>();
                for (int j = 0; j < list.length(); j++) {
                    JSONObject so = list.optJSONObject(j);
                    if (so == null) continue;
                    if (so.optInt("r") != 1) {
                        Long to = map.get(Long.valueOf(so.optLong("i")));
                        if (to != null) { so.put("i", to.longValue()); changed = true; }
                        if (!seen.add(Long.valueOf(so.optLong("i")))) { changed = true; continue; }
                    }
                    out.put(so);
                }
                o.put("songs", out);
            }
            if (changed) save(c, a);
        } catch (Exception ignored) { }
    }
}
