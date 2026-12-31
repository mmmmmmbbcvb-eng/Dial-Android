package com.my.dial;

import android.content.Context;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;

/** Keeps each opened artist on the phone, so the same page can be drawn with no connection. */
final class ArtistCache {
    private static File file(Context c, String name) {
        File d = new File(c.getFilesDir(), "artists");
        if (!d.isDirectory()) d.mkdirs();
        return new File(d, Uri.encode(name.toLowerCase()) + ".json");
    }

    /** A full answer is saved; an empty one is filled from the save, or from the songs on the phone. */
    static void sync(Context c, YtMusic.ArtistData a) {
        if (a == null || a.name == null) return;
        try {
            File f = file(c, a.name);
            if (!a.songs.isEmpty() || !a.albums.isEmpty()) {
                JSONObject o = write(a);
                JSONArray s = new JSONArray(), al = new JSONArray();
                for (Song x : a.songs) s.put(write(x));
                for (YtMusic.Entity x : a.albums) al.put(write(x));
                o.put("songs", s).put("albums", al);
                FileOutputStream out = new FileOutputStream(f);
                try { out.write(o.toString().getBytes("UTF-8")); } finally { out.close(); }
                return;
            }
            if (f.isFile()) {
                byte[] b = new byte[(int) f.length()];
                FileInputStream in = new FileInputStream(f);
                try { new java.io.DataInputStream(in).readFully(b); } finally { in.close(); }
                JSONObject o = new JSONObject(new String(b, "UTF-8"));
                read(o, a);
                JSONArray s = o.getJSONArray("songs"), al = o.getJSONArray("albums");
                for (int i = 0; i < s.length(); i++) { Song x = new Song(); read(s.getJSONObject(i), x); a.songs.add(x); }
                for (int i = 0; i < al.length(); i++) { YtMusic.Entity x = new YtMusic.Entity(); read(al.getJSONObject(i), x); a.albums.add(x); }
                return;
            }
        } catch (Exception ignored) { }
        for (Song x : MusicRepo.query(c)) if (x.artist != null && x.artist.equalsIgnoreCase(a.name)) a.songs.add(x);
    }

    private static JSONObject write(Object o) throws Exception {
        JSONObject j = new JSONObject();
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Class<?> t = f.getType();
            if (t == String.class || t == Uri.class) { Object v = f.get(o); if (v != null) j.put(f.getName(), v.toString()); }
            else if (t.isPrimitive()) j.put(f.getName(), f.get(o));
        }
        return j;
    }

    private static void read(JSONObject j, Object o) throws Exception {
        for (Field f : o.getClass().getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || !j.has(f.getName())) continue;
            Class<?> t = f.getType();
            if (t == String.class) f.set(o, j.getString(f.getName()));
            else if (t == Uri.class) f.set(o, Uri.parse(j.getString(f.getName())));
            else if (t == long.class) f.setLong(o, j.getLong(f.getName()));
            else if (t == int.class) f.setInt(o, j.getInt(f.getName()));
            else if (t == boolean.class) f.setBoolean(o, j.getBoolean(f.getName()));
        }
    }
}
