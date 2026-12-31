package com.my.dial;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * What the moving covers did, step by step, kept in memory for the process (the last 80 lines). Settings can copy it
 * out, so a cover that does not play can be traced to the step that stopped it. Nothing here is ever shown by itself.
 */
public final class MotionLog {
    private MotionLog() { }

    private static final List<String> LINES = new ArrayList<String>();
    private static final SimpleDateFormat CLOCK = new SimpleDateFormat("HH:mm:ss", Locale.US);

    public static synchronized void add(String line) {
        LINES.add(CLOCK.format(new Date()) + "  " + line);
        while (LINES.size() > 80) LINES.remove(0);
    }

    public static synchronized String dump() {
        if (LINES.isEmpty()) return "(nothing yet: open an artist or an album first)";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < LINES.size(); i++) b.append(LINES.get(i)).append('\n');
        return b.toString();
    }
}
