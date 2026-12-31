package com.my.dial;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Dial's button in the quick-settings shade: it opens the glass player. */
public class QuickTileService extends TileService {
    @Override public void onStartListening() {
        super.onStartListening();
        Tile t = getQsTile();
        if (t == null) return;
        PlayerHub hub = PlayerHub.get(this);
        boolean on = hub.isPlaying();
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("Dial");
        if (Build.VERSION.SDK_INT >= 29) {
            Song s = hub.current();
            t.setSubtitle(on && s != null ? s.title : "Quick player");
        }
        t.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(new Runnable() { @Override public void run() { open(); } });
        else open();
    }

    @SuppressWarnings("deprecation")
    private void open() {
        Intent in = new Intent(this, QuickPanelActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 7, in,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            startActivityAndCollapse(in);
        }
    }
}
