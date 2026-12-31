package com.my.dial;

import android.content.Context;

/**
 * What a song wears behind the player, kept per song for good, the way the original keeps its "Song fixes":
 * the music video picked by hand (it outranks everything), the one the app found by itself, a switch that
 * turns the Canvas off without forgetting, how far the picture has to be shifted to sit on the song, and
 * whether the lyrics are drawn light or dark over the sleeve and over the Canvas.
 */
public final class CanvasStore {
    private CanvasStore() { }

    private static final String VIDEO = "canvas_video_";
    private static final String OFF = "canvas_off_";
    private static final String FOUND = "canvas_found_";
    private static final String SYNC = "canvas_sync_";
    private static final String INK_ART = "lyric_ink_art_";
    private static final String INK_CANVAS = "lyric_ink_canvas_";

    /** How long a search that found nothing is believed before the song is looked up again. */
    private static final long MISS_MS = 14L * 24L * 3600L * 1000L;

    public static final int INK_AUTO = 0, INK_LIGHT = 1, INK_DARK = 2;

    private static boolean usable(Song s) {
        return s != null && s.remote && s.videoId != null && s.videoId.length() > 0;
    }

    // ------------------------------------------------------------ which video

    /** The video picked by hand for [s], or null. */
    public static String chosen(Context c, Song s) {
        if (!usable(s)) return null;
        String v = Prefs.getRaw(c, VIDEO + s.videoId, null);
        return v == null || v.length() == 0 ? null : v;
    }

    /** The video the app found for [s] on its own (its music video), or null. */
    public static String found(Context c, Song s) {
        if (!usable(s)) return null;
        String v = Prefs.getRaw(c, FOUND + s.videoId, null);
        if (v == null || v.length() == 0 || v.startsWith("-")) return null;
        return v;
    }

    /** True when [s] was looked up and nothing fit (and the answer is still fresh), or a person said the video was wrong. */
    public static boolean lookedUp(Context c, Song s) {
        if (!usable(s)) return true;
        String v = Prefs.getRaw(c, FOUND + s.videoId, null);
        if (v == null || v.length() == 0) return false;
        if (!v.startsWith("-")) return true;
        if (v.equals("-ban")) return true;
        try {
            long at = Long.parseLong(v.substring(2));
            return System.currentTimeMillis() - at < MISS_MS;
        } catch (Throwable e) {
            return false;
        }
    }

    public static void setFound(Context c, Song s, String videoId) {
        if (!usable(s)) return;
        if (videoId == null || videoId.length() == 0) Prefs.putRaw(c, FOUND + s.videoId, "-:" + System.currentTimeMillis());
        else Prefs.putRaw(c, FOUND + s.videoId, videoId);
    }

    public static boolean disabled(Context c, Song s) {
        return usable(s) && "1".equals(Prefs.getRaw(c, OFF + s.videoId, "0"));
    }

    /** The video to show right now behind [s]: only one the listener picked, unless the Canvas is switched off. */
    public static String activeId(Context c, Song s) {
        if (!usable(s) || disabled(c, s)) return null;
        return chosen(c, s);
    }

    /** True when [s] has any fix to undo. */
    public static boolean hasAny(Context c, Song s) {
        if (!usable(s)) return false;
        if (chosen(c, s) != null || disabled(c, s)) return true;
        if ("-ban".equals(Prefs.getRaw(c, FOUND + s.videoId, null))) return true;
        if (ink(c, s, false) != INK_AUTO || ink(c, s, true) != INK_AUTO) return true;
        String v = activeId(c, s);
        return v != null && syncKnown(c, v, s);
    }

    public static void set(Context c, Song s, String videoId) {
        if (!usable(s) || videoId == null || videoId.length() == 0) return;
        Prefs.putRaw(c, VIDEO + s.videoId, videoId);
        Prefs.remove(c, OFF + s.videoId);
    }

    public static void setDisabled(Context c, Song s, boolean off) {
        if (!usable(s)) return;
        if (off) Prefs.putRaw(c, OFF + s.videoId, "1");
        else Prefs.remove(c, OFF + s.videoId);
    }

    /** "Video doesn't match the song": stop using the video, whether it was picked or found. */
    public static void clearChoice(Context c, Song s) {
        if (!usable(s)) return;
        Prefs.remove(c, VIDEO + s.videoId);
        Prefs.putRaw(c, FOUND + s.videoId, "-ban");
    }

    /** "Undo fixes for this song": the app looks for the song's own music video again. */
    public static void undo(Context c, Song s) {
        if (!usable(s)) return;
        String v = activeId(c, s);
        Prefs.remove(c, VIDEO + s.videoId);
        Prefs.remove(c, OFF + s.videoId);
        Prefs.remove(c, FOUND + s.videoId);
        Prefs.remove(c, INK_ART + s.videoId);
        Prefs.remove(c, INK_CANVAS + s.videoId);
        if (v != null) Prefs.remove(c, SYNC + v + "_" + s.videoId);
    }

    // ------------------------------------------------------------ how far the picture sits from the song

    private static String syncKey(String video, Song s) { return SYNC + video + "_" + s.videoId; }

    public static boolean syncKnown(Context c, String video, Song s) {
        return usable(s) && Prefs.getRaw(c, syncKey(video, s), null) != null;
    }

    /** Song time = video time + offset. Null when it has not been measured. */
    public static Long offset(Context c, String video, Song s) {
        if (!usable(s) || video == null) return null;
        String v = Prefs.getRaw(c, syncKey(video, s), null);
        if (v == null) return null;
        try { return Long.valueOf(Long.parseLong(v)); } catch (Throwable e) { return null; }
    }

    public static void setOffset(Context c, String video, Song s, long ms) {
        if (!usable(s) || video == null) return;
        Prefs.putRaw(c, syncKey(video, s), Long.toString(ms));
    }

    public static void forgetOffset(Context c, String video, Song s) {
        if (!usable(s) || video == null) return;
        Prefs.remove(c, syncKey(video, s));
    }

    // ------------------------------------------------------------ light or dark lyrics

    /** INK_AUTO, INK_LIGHT or INK_DARK for the lyrics over the album art, or over the Canvas. */
    public static int ink(Context c, Song s, boolean overCanvas) {
        if (!usable(s)) return INK_AUTO;
        String v = Prefs.getRaw(c, (overCanvas ? INK_CANVAS : INK_ART) + s.videoId, null);
        if ("L".equals(v)) return INK_LIGHT;
        if ("D".equals(v)) return INK_DARK;
        return INK_AUTO;
    }

    /** Auto, Light, Dark and round again, as the original's rows step. */
    public static int cycleInk(Context c, Song s, boolean overCanvas) {
        if (!usable(s)) return INK_AUTO;
        int next = (ink(c, s, overCanvas) + 1) % 3;
        String key = (overCanvas ? INK_CANVAS : INK_ART) + s.videoId;
        if (next == INK_AUTO) Prefs.remove(c, key);
        else Prefs.putRaw(c, key, next == INK_LIGHT ? "L" : "D");
        return next;
    }
}
