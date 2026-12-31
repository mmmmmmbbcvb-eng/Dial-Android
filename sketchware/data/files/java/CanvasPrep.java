package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Gets a picked Canvas ready before the player asks for it: the video's picture stream is resolved and kept, and
 * the shift between the video and the song is measured and kept for good. A song with no picked video costs nothing.
 */
public final class CanvasPrep {
    private CanvasPrep() { }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final long PICK_LIFE_MS = 90L * 60L * 1000L;   // stream links expire after a few hours

    private static final class Cached {
        final YtMusic.VideoPick pick;
        final long at;
        Cached(YtMusic.VideoPick p) { pick = p; at = System.currentTimeMillis(); }
    }

    private static final Map<String, Cached> PICKS = new HashMap<String, Cached>();
    private static final Map<String, Boolean> BUSY = new HashMap<String, Boolean>();

    private static Context app;
    private static PlayerHub hub;
    private static Runnable onChange;
    private static String lastSong;
    private static boolean attached;

    /** Once, from the player: starts preparing every song as it starts. [change] is told when something became ready. */
    public static synchronized void attach(Context c, final PlayerHub h, Runnable change) {
        app = c.getApplicationContext();
        hub = h;
        onChange = change;
        if (attached) return;
        attached = true;
        h.addListener(new PlayerHub.Listener() {
            @Override public void onPlayerChanged() {
                Song s = hub.current();
                if (s == null || !s.remote || s.videoId == null) return;
                if (s.videoId.equals(lastSong)) return;
                lastSong = s.videoId;
                prepare(s);
            }
        });
        Song s = h.current();
        if (s != null && s.remote && s.videoId != null) { lastSong = s.videoId; prepare(s); }
    }

    /** The song's Canvas was changed by hand: prepare it afresh. */
    public static void refresh(Song s) {
        if (s == null) return;
        prepare(s);
    }

    public static synchronized YtMusic.VideoPick cachedPick(String videoId) {
        Cached c = PICKS.get(videoId);
        if (c == null) return null;
        if (System.currentTimeMillis() - c.at > PICK_LIFE_MS) { PICKS.remove(videoId); return null; }
        return c.pick;
    }

    /** Blocking: the picture stream of [videoId] no taller than [maxHeight], from the cache when it is there. */
    public static YtMusic.VideoPick pickFor(String videoId, int maxHeight) throws Exception {
        YtMusic.VideoPick p = cachedPick(videoId);
        if (p != null) return p;
        p = YtMusic.pickVideo("https://www.youtube.com/watch?v=" + videoId, maxHeight);
        synchronized (CanvasPrep.class) { PICKS.put(videoId, new Cached(p)); }
        return p;
    }

    private static void changed() {
        final Runnable r = onChange;
        if (r != null) UI.post(r);
    }

    private static void prepare(final Song s) {
        if (app == null) return;
        final String key = s.videoId;
        synchronized (CanvasPrep.class) {
            if (BUSY.containsKey(key)) return;
            BUSY.put(key, Boolean.TRUE);
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    run(s);
                } catch (Throwable ignored) {
                } finally {
                    synchronized (CanvasPrep.class) { BUSY.remove(key); }
                }
            }

            private void run(Song song) throws Exception {
                // 1. only a video picked by hand: nothing is searched for or downloaded on its own
                String video = CanvasStore.activeId(app, song);
                if (video != null && video.startsWith("file:")) video = null;
                if (video == null) return;
                // 2. its picture, resolved ahead
                try { pickFor(video, 1080); } catch (Throwable ignored) { }
                changed();
                // 3. where it sits against the song
                if (!CanvasStore.syncKnown(app, video, song)) {
                    Long off = CanvasSync.measure(song.videoId, video);
                    if (off != null) {
                        CanvasStore.setOffset(app, video, song, off.longValue());
                        CanvasEngine.offsetChanged();
                    }
                }
            }
        });
    }

    /** "Canvas is out of sync": measures the pair afresh and tells [done] on the main thread with the answer (null if it failed). */
    public static void remeasure(final Song s, final String video, final Callback done) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                Long off = null;
                try { off = CanvasSync.measure(s.videoId, video); } catch (Throwable ignored) { }
                if (off != null) CanvasStore.setOffset(app, video, s, off.longValue());
                final Long result = off;
                UI.post(new Runnable() {
                    @Override public void run() {
                        if (result != null) CanvasEngine.offsetChanged();
                        done.onDone(result);
                    }
                });
            }
        });
    }

    public interface Callback { void onDone(Long offsetMs); }
}
