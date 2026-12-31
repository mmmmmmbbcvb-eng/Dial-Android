package com.my.dial;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

/** The launcher icon's long-press shortcuts, drawn in code to match Dial's glass, and where they lead. */
public final class QuickActions {
    static final String PLAY = "com.my.dial.quick.PLAY";
    static final String SHUFFLE = "com.my.dial.quick.SHUFFLE";
    static final String SEARCH = "com.my.dial.quick.SEARCH";
    static final String DOWNLOADS = "com.my.dial.quick.DOWNLOADS";

    private QuickActions() { }

    public static void publish(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            ShortcutManager m = c.getSystemService(ShortcutManager.class);
            List<ShortcutInfo> list = new ArrayList<ShortcutInfo>();
            list.add(make(c, "play", "Play", R.drawable.ic_play, QuickPanelActivity.class, PLAY, 0));
            list.add(make(c, "shuffle", "Shuffle", R.drawable.ic_shuffle, QuickPanelActivity.class, SHUFFLE, 1));
            list.add(make(c, "search", "Search", R.drawable.ic_search, DialActivity.class, SEARCH, 2));
            list.add(make(c, "downloads", "Downloads", R.drawable.ic_download, DialActivity.class, DOWNLOADS, 3));
            m.setDynamicShortcuts(list);
        } catch (Throwable ignored) { }   // shortcuts are a convenience: never stop the app over them
    }

    private static ShortcutInfo make(Context c, String id, String label, int glyph, Class<?> to, String action, int rank) {
        return new ShortcutInfo.Builder(c, id)
                .setShortLabel(label)
                .setRank(rank)
                .setIcon(Icon.createWithAdaptiveBitmap(icon(c, glyph)))
                .setIntent(new Intent(c, to).setAction(action))
                .build();
    }

    /** A dark field, a glass disc with a lit rim, and the white glyph. */
    private static Bitmap icon(Context c, int glyph) {
        int s = Math.round(108 * c.getResources().getDisplayMetrics().density);
        Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, s, s, 0xFF3A3A40, 0xFF0B0B0D, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, s, s, p);
        float mid = s / 2f, r = s * .29f;
        p.setShader(new LinearGradient(mid, mid - r, mid, mid + r, 0x40FFFFFF, 0x14FFFFFF, Shader.TileMode.CLAMP));
        cv.drawCircle(mid, mid, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * .006f);
        p.setShader(new LinearGradient(mid - r, mid - r, mid + r, mid + r,
                new int[]{0xB3FFFFFF, 0x1AFFFFFF, 0x66FFFFFF}, null, Shader.TileMode.CLAMP));
        cv.drawCircle(mid, mid, r, p);
        Drawable d = c.getResources().getDrawable(glyph, null).mutate();
        d.setTint(Color.WHITE);
        int h = Math.round(s * .14f);
        d.setBounds(s / 2 - h, s / 2 - h, s / 2 + h, s / 2 + h);
        d.draw(cv);
        return b;
    }

    /** Opens the app on the page a shortcut (or the panel) asked for. */
    static Intent page(Context c, String action) {
        return new Intent(c, DialActivity.class).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    /** The action DialActivity was started for, or null (also null when reopened from recents). */
    static String requested(Activity a) {
        Intent in = a.getIntent();
        if (in == null || (in.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return null;
        return in.getAction();
    }
}
