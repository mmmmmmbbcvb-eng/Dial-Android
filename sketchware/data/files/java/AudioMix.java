package com.my.dial;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

/** "Play with other apps": Dial asks for no audio focus, and watches for calls itself. */
final class AudioMix {
    private AudioMix() {}

    static final String KEY = "play_with_others";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Context app;
    private static boolean watching;

    static boolean on(Context c) { return AppSettings.flag(c, KEY, false); }

    /** Without focus nothing tells us about a call, so look once a second while music plays. */
    private static final Runnable LOOK = new Runnable() {
        @Override public void run() {
            PlayerHub hub = PlayerHub.get(app);
            if (!on(app) || !hub.isPlaying()) {
                watching = false;
                return;
            }
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getMode() != AudioManager.MODE_NORMAL) {   // ringing or in a call
                hub.toggle();
                watching = false;
                return;
            }
            MAIN.postDelayed(this, 1000);
        }
    };

    static void guard(Context c) {
        if (watching || !on(c)) return;
        app = c.getApplicationContext();
        watching = true;
        MAIN.postDelayed(LOOK, 1000);
    }
}
