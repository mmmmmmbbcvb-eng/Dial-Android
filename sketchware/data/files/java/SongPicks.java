package com.my.dial;

import android.content.Context;

import org.json.JSONObject;

/** "Incorrect song version": the song a person picked to play in place of another, kept for good. */
public final class SongPicks {
    private SongPicks() { }

    private static final String KEY = "song_pick_";

    public static Song of(Context c, String videoId) {
        if (videoId == null) return null;
        String raw = Prefs.getRaw(c, KEY + videoId, null);
        if (raw == null) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Song s = new Song();
            s.remote = true;
            s.videoId = o.getString("id");
            s.title = o.optString("title", "");
            s.artist = o.optString("artist", "");
            s.album = o.has("album") ? o.optString("album") : null;
            s.thumbUrl = o.has("thumb") ? o.optString("thumb") : null;
            s.duration = o.optLong("dur", 0L);
            s.webUrl = "https://www.youtube.com/watch?v=" + s.videoId;
            s.id = Song.idFor(s.videoId);
            return s;
        } catch (Throwable e) {
            return null;
        }
    }

    public static void set(Context c, String forVideoId, Song pick) {
        if (forVideoId == null || pick == null || pick.videoId == null) return;
        try {
            JSONObject o = new JSONObject();
            o.put("id", pick.videoId);
            o.put("title", pick.title == null ? "" : pick.title);
            o.put("artist", pick.artist == null ? "" : pick.artist);
            if (pick.album != null) o.put("album", pick.album);
            if (pick.thumbUrl != null) o.put("thumb", pick.thumbUrl);
            o.put("dur", pick.duration);
            Prefs.putRaw(c, KEY + forVideoId, o.toString());
        } catch (Throwable ignored) { }
    }

    public static void clear(Context c, String forVideoId) {
        if (forVideoId != null) Prefs.remove(c, KEY + forVideoId);
    }

    public static boolean has(Context c, String forVideoId) {
        return forVideoId != null && Prefs.getRaw(c, KEY + forVideoId, null) != null;
    }
}
