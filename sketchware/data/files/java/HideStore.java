package com.my.dial;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * "Don't recommend": songs and artists the listener never wants suggested. They stay in the library and in
 * playlists made on purpose; they leave search results, Home, mixes, shelves and AutoPlay.
 *
 * Kept in Prefs as two JSON arrays. The sets the filters read are static, so a filter call costs one lookup and
 * needs no Context (AiMusicFilter's choke points have none).
 */
public final class HideStore {
    private HideStore() { }

    private static final String K_SONGS = "hide_songs", K_ARTISTS = "hide_artists";

    /** A hidden song or artist, as the manage page lists it. */
    public static final class Entry {
        public String key, title, sub;
    }

    private static volatile Set<String> songKeys = new HashSet<String>();
    private static volatile Set<String> artistKeys = new HashSet<String>();

    /** Reads what was saved. Call once at start. */
    public static void init(Context c) {
        songKeys = keysOf(readSongs(c), false);
        artistKeys = keysOf(readArtists(c), false);
        AiMusicFilter.hiddenChanged(c);
    }

    // ------------------------------------------------------------ keys

    public static String keyOf(Song s) {
        if (s == null) return "";
        if (s.remote && s.videoId != null && s.videoId.length() > 0) return "v:" + s.videoId;
        return "i:" + s.id;
    }

    public static String artistKey(String name) {
        if (name == null) return "";
        return name.trim().toLowerCase(Locale.ROOT);
    }

    // ------------------------------------------------------------ asking

    public static boolean songHidden(Song s) {
        return s != null && songKeys.contains(keyOf(s));
    }

    public static boolean artistHidden(String name) {
        if (artistKeys.isEmpty() || name == null) return false;
        return artistKeys.contains(artistKey(name));
    }

    /** True when the song itself, or its artist, is on the list. */
    public static boolean hidden(Song s) {
        if (s == null) return false;
        if (songKeys.isEmpty() && artistKeys.isEmpty()) return false;
        return songKeys.contains(keyOf(s)) || artistHidden(s.artist);
    }

    public static boolean any() { return !songKeys.isEmpty() || !artistKeys.isEmpty(); }

    /** [songs] without the hidden ones. Returns the same list when nothing is hidden. */
    public static List<Song> songs(List<Song> songs) {
        if (songs == null || !any()) return songs;
        List<Song> out = new ArrayList<Song>(songs.size());
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            if (s == null || !hidden(s)) out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------ changing

    public static void hideSong(Context c, Song s) {
        if (s == null) return;
        try {
            JSONArray a = readSongs(c);
            String key = keyOf(s);
            for (int i = 0; i < a.length(); i++) if (key.equals(a.getJSONObject(i).optString("k"))) return;
            JSONObject o = new JSONObject();
            o.put("k", key);
            o.put("n", s.title == null ? "" : s.title);
            o.put("a", s.artist == null ? "" : s.artist);
            a.put(o);
            Prefs.putRaw(c, K_SONGS, a.toString());
            songKeys = keysOf(a, false);
        } catch (Exception ignored) { }
    }

    public static void hideArtist(Context c, String name) {
        if (name == null || name.trim().length() == 0) return;
        try {
            JSONArray a = readArtists(c);
            String key = artistKey(name);
            for (int i = 0; i < a.length(); i++) if (key.equals(a.getJSONObject(i).optString("k"))) return;
            JSONObject o = new JSONObject();
            o.put("k", key);
            o.put("n", name.trim());
            a.put(o);
            Prefs.putRaw(c, K_ARTISTS, a.toString());
            artistKeys = keysOf(a, false);
            AiMusicFilter.hiddenChanged(c);
        } catch (Exception ignored) { }
    }

    public static void unhideSong(Context c, String key) {
        JSONArray a = without(readSongs(c), key);
        Prefs.putRaw(c, K_SONGS, a.toString());
        songKeys = keysOf(a, false);
    }

    public static void unhideArtist(Context c, String key) {
        JSONArray a = without(readArtists(c), key);
        Prefs.putRaw(c, K_ARTISTS, a.toString());
        artistKeys = keysOf(a, false);
        AiMusicFilter.hiddenChanged(c);
    }

    public static void clear(Context c) {
        Prefs.putRaw(c, K_SONGS, "[]");
        Prefs.putRaw(c, K_ARTISTS, "[]");
        songKeys = new HashSet<String>();
        artistKeys = new HashSet<String>();
        AiMusicFilter.hiddenChanged(c);
    }

    // ------------------------------------------------------------ listing

    public static List<Entry> listSongs(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        JSONArray a = readSongs(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry();
            e.key = o.optString("k");
            e.title = o.optString("n");
            e.sub = o.optString("a");
            out.add(e);
        }
        return out;
    }

    public static List<Entry> listArtists(Context c) {
        List<Entry> out = new ArrayList<Entry>();
        JSONArray a = readArtists(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            Entry e = new Entry();
            e.key = o.optString("k");
            e.title = o.optString("n");
            e.sub = "Artist";
            out.add(e);
        }
        return out;
    }

    public static int count(Context c) {
        return readSongs(c).length() + readArtists(c).length();
    }

    // ------------------------------------------------------------ storage

    private static JSONArray readSongs(Context c) {
        try { return new JSONArray(Prefs.getRaw(c, K_SONGS, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private static JSONArray readArtists(Context c) {
        try { return new JSONArray(Prefs.getRaw(c, K_ARTISTS, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    private static Set<String> keysOf(JSONArray a, boolean unused) {
        Set<String> out = new HashSet<String>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optString("k").length() > 0) out.add(o.optString("k"));
        }
        return out;
    }

    private static JSONArray without(JSONArray a, String key) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !key.equals(o.optString("k"))) out.put(o);
        }
        return out;
    }

    // ------------------------------------------------------------ the list, as a sheet

    /** Opens the list of what is not recommended, each with an Allow button. [changed] runs after any change. */
    public static void show(final android.app.Activity a, final int accent, final Runnable changed) {
        final ListSheet.Sheet sh = ListSheet.show(a, "Don't recommend", "", null);
        render(a, sh, accent, changed);
    }

    private static void render(final android.app.Activity a, final ListSheet.Sheet sh, final int accent, final Runnable changed) {
        sh.list.removeAllViews();
        List<Entry> artists = listArtists(a);
        List<Entry> songs = listSongs(a);
        int n = artists.size() + songs.size();
        sh.setSub(n == 0 ? "Nothing is hidden" : n + (n == 1 ? " item" : " items") + " kept out of search, Home, mixes and AutoPlay");
        if (n == 0) {
            sh.list.addView(ListSheet.message(a, "Use \u201CDon't recommend\u201D in a song or artist menu to keep it from being suggested."));
            return;
        }
        for (int i = 0; i < artists.size(); i++) {
            final Entry e = artists.get(i);
            sh.list.addView(ListSheet.row(a, e.title, "Artist", "Allow", accent, new Runnable() {
                @Override public void run() {
                    unhideArtist(a, e.key);
                    if (changed != null) changed.run();
                    render(a, sh, accent, changed);
                }
            }));
        }
        for (int i = 0; i < songs.size(); i++) {
            final Entry e = songs.get(i);
            sh.list.addView(ListSheet.row(a, e.title, e.sub, "Allow", accent, new Runnable() {
                @Override public void run() {
                    unhideSong(a, e.key);
                    if (changed != null) changed.run();
                    render(a, sh, accent, changed);
                }
            }));
        }
        sh.list.addView(ListSheet.button(a, "Allow all", 0x24FFFFFF, 0xFFFFFFFF, new Runnable() {
            @Override public void run() {
                clear(a);
                if (changed != null) changed.run();
                render(a, sh, accent, changed);
            }
        }));
    }
}
