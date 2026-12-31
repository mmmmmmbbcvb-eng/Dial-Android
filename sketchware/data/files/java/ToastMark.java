package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.Locale;

/** The mark a toast leads with (DialToast.kt's ToastGlyph), drawn on a 24 unit grid. */
public class ToastMark extends View {
    public static final int NONE = 0, DONE = 1, REMOVED = 2, STOPPED = 3, ERROR = 4, BLOCKED = 5, DOWNLOAD = 6,
            SYNC = 7, WARNING = 8, INFO = 9, WIFI_OFF = 10;

    private static final int GREEN = 0xFF30D158, RED = 0xFFFF453A, ORANGE = 0xFFFF9F0A,
            WHITE = 0xFFFFFFFF, GROUND = 0xFF16161A;

    private final int kind;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public ToastMark(Context c, int kind) {
        super(c);
        this.kind = kind;
    }

    /** Which mark a message asks for, read from its words; none where no mark fits. */
    public static int of(String message) {
        String m = message.toLowerCase(Locale.ROOT);
        if (has(m, "wi-fi", "offline", "back online")) return WIFI_OFF;
        if (has(m, "couldn't", "could not", "can't", "failed", "damaged", "not a dial", "doesn't look like")) return ERROR;
        if (has(m, "session ended", "session has ended", "card is full")) return WARNING;
        if (m.startsWith("won't")) return BLOCKED;
        if (has(m, "cancelled")) return STOPPED;
        if (has(m, "deleted", "removed", "cleared", "unpinned", "freed ")) return REMOVED;
        if (m.startsWith("downloading") || has(m, "download all queued", "download resumed")) return DOWNLOAD;
        if (has(m, "syncing", "backing up", "checking for updates")) return SYNC;
        if (m.startsWith("no ") || m.startsWith("not ") || has(m, "nothing", "already", "first", "listen to some")) return INFO;
        if (has(m, "added", "saved", "copied", "folder set", "cover set", "restored", "imported", "merged", "signed in",
                " connected", "reset", "pinned", "ready", "lined up", "downloaded", "up to date", "synced",
                "play next", "to queue", "undone")) return DONE;
        return NONE;
    }

    private static boolean has(String m, String... words) {
        for (int i = 0; i < words.length; i++) if (m.contains(words[i])) return true;
        return false;
    }

    @Override protected void onDraw(Canvas c) {
        float u = Math.min(getWidth(), getHeight()) / 24f;
        c.save();
        c.scale(u, u);
        switch (kind) {
            case DONE:
                fill(GREEN); c.drawCircle(12, 12, 11.3f, paint);
                line(WHITE, 2.6f); path.reset(); path.moveTo(6.8f, 12.4f); path.lineTo(10.4f, 16f); path.lineTo(17.2f, 8.8f); c.drawPath(path, paint);
                break;
            case STOPPED:
                fill(RED); c.drawRoundRect(3, 3, 21, 21, 4, 4, paint);
                break;
            case REMOVED:
                fill(RED);
                c.drawRoundRect(4, 4.5f, 20, 6.8f, 1, 1, paint);
                c.drawRoundRect(9, 2.5f, 15, 5, 1, 1, paint);
                c.drawRoundRect(5.8f, 8.2f, 18.2f, 21.5f, 2.2f, 2.2f, paint);
                break;
            case ERROR:
                line(RED, 2f); c.drawCircle(12, 12, 9.5f, paint);
                c.drawLine(12, 7.5f, 12, 12.8f, paint);
                fill(RED); c.drawCircle(12, 16.4f, 1.3f, paint);
                break;
            case BLOCKED:
                line(RED, 2.2f); c.drawCircle(12, 12, 9.5f, paint);
                c.drawLine(5.4f, 5.4f, 18.6f, 18.6f, paint);
                break;
            case DOWNLOAD:
                line(WHITE, 2.2f);
                c.drawLine(12, 4, 12, 14.5f, paint);
                path.reset(); path.moveTo(7, 10.5f); path.lineTo(12, 15.5f); path.lineTo(17, 10.5f); c.drawPath(path, paint);
                c.drawLine(5.5f, 20, 18.5f, 20, paint);
                break;
            case SYNC:
                line(WHITE, 2.2f);
                c.drawArc(4.5f, 4.5f, 19.5f, 19.5f, 195, 130, false, paint);
                c.drawArc(4.5f, 4.5f, 19.5f, 19.5f, 15, 130, false, paint);
                path.reset(); path.moveTo(19.8f, 4.6f); path.lineTo(19.2f, 9.2f); path.lineTo(14.6f, 8.6f); c.drawPath(path, paint);
                path.reset(); path.moveTo(4.2f, 19.4f); path.lineTo(4.8f, 14.8f); path.lineTo(9.4f, 15.4f); c.drawPath(path, paint);
                break;
            case WARNING:
                fill(ORANGE); path.reset(); path.moveTo(12, 2.5f); path.lineTo(23, 21.5f); path.lineTo(1, 21.5f); path.close(); c.drawPath(path, paint);
                line(GROUND, 2.2f); c.drawLine(12, 10, 12, 14.5f, paint);
                fill(GROUND); c.drawCircle(12, 18, 1.3f, paint);
                break;
            case INFO:
                fill(WHITE); c.drawCircle(12, 12, 11f, paint);
                line(GROUND, 2.4f); c.drawLine(12, 11, 12, 17, paint);
                fill(GROUND); c.drawCircle(12, 7.4f, 1.5f, paint);
                break;
            case WIFI_OFF:
                line(ORANGE, 2.2f);
                c.drawArc(1, 5, 23, 27, 225, 90, false, paint);
                c.drawArc(5.5f, 9.5f, 18.5f, 22.5f, 225, 90, false, paint);
                fill(ORANGE); c.drawCircle(12, 18.5f, 1.8f, paint);
                line(ORANGE, 2.2f); c.drawLine(4, 3, 21, 20, paint);
                break;
        }
        c.restore();
    }

    private void fill(int color) { paint.setStyle(Paint.Style.FILL); paint.setColor(color); }

    private void line(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(color);
    }
}
