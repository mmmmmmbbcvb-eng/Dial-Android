package com.my.dial;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

public class PlayerService extends Service {

    private static final String CHANNEL = "dial_playback";
    private static final int NOTIF_ID = 71;
    static final String A_TOGGLE = "com.my.dial.TOGGLE";
    static final String A_NEXT = "com.my.dial.NEXT";
    static final String A_PREV = "com.my.dial.PREV";
    private static final String A_START = "com.my.dial.START";

    private static PlayerService running;

    public static void sync(Context c) {
        PlayerHub hub = PlayerHub.get(c);
        DialWidget.refresh(c);
        if (running != null) {
            running.update(false);
            return;
        }
        if (hub.current() != null && hub.isPlaying()) {
            try {
                Intent i = new Intent(c, PlayerService.class).setAction(A_START);
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
                else c.startService(i);
            } catch (Throwable ignored) {
            }
        }
    }

    /** "Stop music on close from recents": swiping the app away ends playback, if the person asked for it. */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        PlayerHub.get(this).save();
        if (AppSettings.flag(this, AppSettings.STOP_CLOSE, false)) {
            PlayerHub hub = PlayerHub.get(this);
            if (hub.isPlaying()) hub.toggle();
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    private android.content.BroadcastReceiver lockWatch;

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        lockWatch = LockActivity.watch(this);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Playback",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        PlayerHub hub = PlayerHub.get(this);
        String a = intent == null ? null : intent.getAction();
        if (A_TOGGLE.equals(a)) hub.toggle();
        else if (A_NEXT.equals(a)) hub.next(true);
        else if (A_PREV.equals(a)) hub.prev();
        if (hub.current() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        update(true);
        return START_NOT_STICKY;
    }

    private PendingIntent action(String a, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(a);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        if (Build.VERSION.SDK_INT >= 26) return PendingIntent.getForegroundService(this, code, i, f);
        return PendingIntent.getService(this, code, i, f);
    }

    private void update(boolean forceForeground) {
        PlayerHub hub = PlayerHub.get(this);
        Song s = hub.current();
        if (s == null) {
            stopForeground(true);
            stopSelf();
            return;
        }
        boolean playing = hub.isPlaying();
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        int f = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) f |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, DialActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), f);
        b.setSmallIcon(R.drawable.ic_note)
                .setContentTitle(s.title)
                .setContentText(s.artist)
                .setContentIntent(open)
                .setShowWhen(false)
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (hub.art() != null) b.setLargeIcon(hub.art());
        b.addAction(R.drawable.ic_prev, "Previous", action(A_PREV, 1));
        b.addAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                playing ? "Pause" : "Play", action(A_TOGGLE, 2));
        b.addAction(R.drawable.ic_next, "Next", action(A_NEXT, 3));
        b.setStyle(new Notification.MediaStyle()
                .setMediaSession(hub.token())
                .setShowActionsInCompactView(0, 1, 2));
        Notification n = b.build();
        idle.removeCallbacks(release);
        if (playing || forceForeground) {
            startForeground(NOTIF_ID, n);
            inFront = true;
        }
        if (playing) {
            AudioMix.guard(this);
        } else {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTIF_ID, n);
            // stay in front for a while after a pause, so the phone doesn't drop the player
            if (inFront) idle.postDelayed(release, 10 * 60 * 1000L);
        }
    }

    private final android.os.Handler idle = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean inFront;
    private final Runnable release = new Runnable() {
        @Override public void run() {
            if (PlayerHub.get(PlayerService.this).isPlaying()) return;
            stopForeground(false);
            inFront = false;
        }
    };

    @Override
    public void onDestroy() {
        idle.removeCallbacks(release);
        running = null;
        if (lockWatch != null) unregisterReceiver(lockWatch);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
