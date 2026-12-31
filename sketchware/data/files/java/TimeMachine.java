package com.my.dial;

import android.app.Activity;
import java.util.*;

/** "Play what I was listening to a year ago", from the history kept on this phone. */
final class TimeMachine {
    private TimeMachine() {}

    /** Days back, days either side, and what to call it; the oldest that has enough songs wins. */
    private static final int[][] WHEN = {{365, 10}, {180, 10}, {90, 7}, {30, 5}, {7, 2}};
    private static final String[] NAMES = {"A year ago", "Six months ago", "Three months ago", "A month ago", "A week ago"};

    static void show(final Activity a, final PlayerHub hub) {
        List<StatsEngine.Play> all = PlayLog.all(a);
        long day = 86400000L, now = System.currentTimeMillis();
        for (int w = 0; w < WHEN.length; w++) {
            long middle = now - WHEN[w][0] * day, side = WHEN[w][1] * day;
            final List<Song> songs = new ArrayList<Song>();
            Set<String> seen = new HashSet<String>();
            for (StatsEngine.Play p : all) {
                if (p.t < middle - side || p.t > middle + side || !p.counted()) continue;
                Song s = PlayLog.songOf(p);
                if (s != null && seen.add(p.title + "\n" + p.artist)) songs.add(s);
                if (songs.size() == 100) break;
            }
            if (songs.size() < 3) continue;
            String first = songs.get(0).title;
            EvamuGlass.alert(a, null, NAMES[w] + "\n" + songs.size() + " songs, starting with " + first, null,
                    new String[]{"Play"}, -1, new Runnable[]{new Runnable() {
                        @Override public void run() { hub.playList(songs, 0); }
                    }});
            return;
        }
        Notice.show(a, "Not enough history yet. Come back after a week of listening.");
    }
}
