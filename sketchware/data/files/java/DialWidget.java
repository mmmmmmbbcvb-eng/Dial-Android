package com.my.dial;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.widget.RemoteViews;

/** The home screen widget: black, rounded, thin grey lines; the cover, the song and three controls. */
public class DialWidget extends AppWidgetProvider {
    private static final int ART_PX = 220;

    @Override
    public void onUpdate(Context c, AppWidgetManager manager, int[] ids) {
        refresh(c);
    }

    /** Draws every placed widget from what the player holds now. Does nothing when none is placed. */
    static void refresh(Context context) {
        try {
            final Context c = context.getApplicationContext();
            final AppWidgetManager manager = AppWidgetManager.getInstance(c);
            final int[] ids = manager.getAppWidgetIds(new ComponentName(c, DialWidget.class));
            if (ids == null || ids.length == 0) return;
            final PlayerHub hub = PlayerHub.get(c);
            final Song song = hub.current();
            Bitmap art = song == null ? null : hub.art();
            draw(c, manager, ids, song, hub.isPlaying(), art);
            if (song != null && art == null) {
                ArtLoader.load(c, song, ArtLoader.S_ROW, new ArtLoader.Callback() {
                    @Override public void onArt(Bitmap b) {
                        Song now = hub.current();
                        if (b != null && now != null && now.id == song.id) draw(c, manager, ids, now, hub.isPlaying(), b);
                    }
                });
            }
        } catch (Throwable t) {
            android.util.Log.w("DialWidget", "refresh failed", t);
        }
    }

    private static void draw(Context c, AppWidgetManager manager, int[] ids, Song song, boolean playing, Bitmap art) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.drawable.dial_widget);
        v.setTextViewText(R.id.w_title, song == null || song.title == null ? "Dial" : song.title);
        v.setTextViewText(R.id.w_artist, song == null || song.artist == null ? "Tap to choose a song" : song.artist);
        if (art != null) v.setImageViewBitmap(R.id.w_art, rounded(art));
        else v.setImageViewResource(R.id.w_art, R.drawable.ic_note);
        v.setImageViewResource(R.id.w_play, playing ? R.drawable.ic_pause : R.drawable.ic_play);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, DialActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags);
        v.setOnClickPendingIntent(R.id.w_root, open);
        // With nothing to play, the buttons open the app: the service would have nothing to show.
        v.setOnClickPendingIntent(R.id.w_prev, song == null ? open : control(c, PlayerService.A_PREV, 1, flags));
        v.setOnClickPendingIntent(R.id.w_play, song == null ? open : control(c, PlayerService.A_TOGGLE, 2, flags));
        v.setOnClickPendingIntent(R.id.w_next, song == null ? open : control(c, PlayerService.A_NEXT, 3, flags));
        manager.updateAppWidget(ids, v);
    }

    private static PendingIntent control(Context c, String action, int code, int flags) {
        Intent i = new Intent(c, PlayerService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(c, code, i, flags);
        return PendingIntent.getService(c, code, i, flags);
    }

    /** Widgets cannot clip a view, so the cover's corners are rounded in the picture itself. */
    private static Bitmap rounded(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(ART_PX, ART_PX, Bitmap.Config.ARGB_8888);
        float scale = ART_PX / (float) Math.min(src.getWidth(), src.getHeight());
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        m.postTranslate((ART_PX - src.getWidth() * scale) / 2f, (ART_PX - src.getHeight() * scale) / 2f);
        BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setLocalMatrix(m);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(shader);
        float r = ART_PX * 0.22f;
        new Canvas(out).drawRoundRect(new RectF(0, 0, ART_PX, ART_PX), r, r, p);
        return out;
    }
}
