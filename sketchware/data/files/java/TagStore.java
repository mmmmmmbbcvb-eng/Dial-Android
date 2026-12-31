package com.my.dial;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Tag edits for music on this phone (title, artist, album, cover), kept by Dial.
 *
 * The audio files themselves are never touched: Android does not let an app rewrite another app's files
 * without asking for every single one, and a rescan would undo a database change anyway. Dial keeps the edits
 * as one JSON object under "tag_edits" in Prefs, keyed by the MediaStore id, and applies them each time the
 * library is read. Because they live in Prefs, Export data and the automatic backup carry them too.
 *
 * A custom cover is copied into the app's own folder (files/tag_covers), so it survives a restart and the
 * picker's temporary permission running out.
 */
public final class TagStore {
    private TagStore() { }

    private static final String K = "tag_edits";

    public static final class Edit {
        public String title = "", artist = "", album = "", cover = "";

        public boolean isEmpty() {
            return title.length() == 0 && artist.length() == 0 && album.length() == 0 && cover.length() == 0;
        }
    }

    /** The edits as last read, for code that has no Context (the artwork cache key). */
    private static volatile Map<Long, Edit> current = new HashMap<Long, Edit>();

    public static Map<Long, Edit> load(Context c) {
        Map<Long, Edit> out = new HashMap<Long, Edit>();
        try {
            JSONObject root = new JSONObject(Prefs.getRaw(c, K, "{}"));
            Iterator<String> it = root.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                Edit e = new Edit();
                e.title = o.optString("t", "");
                e.artist = o.optString("a", "");
                e.album = o.optString("al", "");
                e.cover = o.optString("c", "");
                if (!e.isEmpty()) out.put(Long.valueOf(Long.parseLong(k)), e);
            }
        } catch (Exception ignored) {
        }
        current = out;
        return out;
    }

    /** Puts the edits over what the library read. Empty fields leave the file's own tag in place. */
    public static void apply(Map<Long, Edit> edits, Song s) {
        if (edits == null || edits.isEmpty()) return;
        Edit e = edits.get(Long.valueOf(s.id));
        if (e == null) return;
        if (e.title.length() > 0) s.title = e.title;
        if (e.artist.length() > 0) s.artist = e.artist;
        if (e.album.length() > 0) s.album = e.album;
    }

    public static boolean has(Context c, long id) {
        return load(c).containsKey(Long.valueOf(id));
    }

    /** Path of this song's own cover, or null. Cheap: reads the copy made by the last load. */
    public static String coverPath(long id) {
        Edit e = current.get(Long.valueOf(id));
        if (e == null || e.cover.length() == 0) return null;
        return new File(e.cover).exists() ? e.cover : null;
    }

    public static File coverFile(Context c, long id) {
        File dir = new File(c.getApplicationContext().getFilesDir(), "tag_covers");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "s" + id + ".jpg");
    }

    /** Stores the edit; an edit with nothing in it removes the entry. */
    public static void save(Context c, long id, Edit e) {
        try {
            JSONObject root = new JSONObject(Prefs.getRaw(c, K, "{}"));
            if (e == null || e.isEmpty()) {
                root.remove(String.valueOf(id));
            } else {
                JSONObject o = new JSONObject();
                if (e.title.length() > 0) o.put("t", e.title);
                if (e.artist.length() > 0) o.put("a", e.artist);
                if (e.album.length() > 0) o.put("al", e.album);
                if (e.cover.length() > 0) o.put("c", e.cover);
                root.put(String.valueOf(id), o);
            }
            Prefs.putRaw(c, K, root.toString());
            load(c);
        } catch (Exception ignored) {
        }
    }

    /** Back to what the file says: the edit and the cover copy are removed. */
    public static void reset(Context c, long id) {
        try { coverFile(c, id).delete(); } catch (Throwable ignored) { }
        save(c, id, null);
    }
}
