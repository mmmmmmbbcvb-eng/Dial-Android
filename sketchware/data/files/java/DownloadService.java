package com.my.dial;

import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the process alive (and shows the progress notification) while songs download with the app in
 * the background. Optional: if it is not declared in the manifest, Downloads still works while the app
 * is open or music is playing. Declare it as:
 *   <service android:name=".DownloadService" android:exported="false" android:foregroundServiceType="dataSync"/>
 */
public class DownloadService extends Service {

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Downloads.init(this);
        if (!Downloads.busy()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            startForeground(Downloads.notificationId(), Downloads.buildNotification(this));
        } catch (Throwable t) {
            // Android 14 without the dataSync permission: carry on without the foreground promotion.
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
