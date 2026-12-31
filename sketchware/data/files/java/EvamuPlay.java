package com.my.dial;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.*;
import org.json.*;

/** Evamu names a song by its title and artist; this finds it on YouTube Music and hands it to Dial's player. */
final class EvamuPlay {
    private EvamuPlay() {}

    private static int asked;

    private static Song find(JSONObject o) {
        try {
            String title = o.optString("trackName"), artist = o.optString("artist");
            List<Song> found = YtMusic.searchBlocking(title + " " + artist);
            String want = EvamuMatch.title(title, artist);
            for (Song s : found) if (EvamuMatch.title(s.title, s.artist).equals(want) && EvamuMatch.sameArtist(s.artist, artist)) return s;
            for (Song s : found) if (EvamuMatch.sameArtist(s.artist, artist)) return s;
        } catch (Exception offline) { }
        return null;
    }

    /** Plays [songs] starting at [index]; the others that are found queue with it (50 at most). */
    static void play(final Activity act, final JSONArray songs, final int index) {
        if (!(act instanceof DialActivity) || songs.length() == 0) return;
        final int mine = ++asked;
        EvamuGlass.note(act, "Finding " + songs.optJSONObject(index).optString("trackName") + "…");
        new Thread(new Runnable() {
            @Override public void run() {
                int from = Math.max(0, Math.min(index, songs.length() - 50));
                final List<Song> queue = new ArrayList<Song>();
                int start = -1;
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
                List<java.util.concurrent.Future<Song>> jobs = new ArrayList<java.util.concurrent.Future<Song>>();
                for (int i = from; i < songs.length() && i < from + 50; i++) {
                    final JSONObject o = songs.optJSONObject(i);
                    jobs.add(pool.submit(new java.util.concurrent.Callable<Song>() {
                        @Override public Song call() { return find(o); }
                    }));
                }
                for (int i = 0; i < jobs.size(); i++) {
                    Song s = null;
                    try { s = jobs.get(i).get(); } catch (Exception ignored) { }
                    if (s == null) continue;
                    if (i + from == index) start = queue.size();
                    queue.add(s);
                }
                pool.shutdown();
                final int at = start;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (mine != asked || act.isFinishing()) return;   // a newer tap won
                        if (at < 0) EvamuGlass.note(act, "Couldn't find this song");
                        else ((DialActivity) act).playEvamu(queue, at);
                    }
                });
            }
        }).start();
    }

    static void play(Activity act, JSONObject song) {
        play(act, new JSONArray().put(song), 0);
    }
}
