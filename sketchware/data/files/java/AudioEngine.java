package com.my.dial;

/**
 * Tiny playback abstraction so the app keeps working even when the Media3 jars
 * are not packed into the APK (Sketchware Pro drops a library silently if its
 * dex step fails). PlayerHub picks ExoEngine when Media3 is present and
 * MpEngine (android.media.MediaPlayer) otherwise.
 */
public interface AudioEngine {

    interface Callback {
        /** Source is prepared and can play. */
        void onReady();

        /** Track finished. */
        void onEnded();

        /** Any other state change worth redrawing. */
        void onChanged();

        /** Play/pause flipped by the engine itself (audio focus, headset unplugged). */
        void onPlayWhenReady(boolean on);

        void onError();
    }

    void setCallback(Callback cb);

    /** Loads a new source and prepares it. Replaces whatever was loaded. */
    void load(String uri, boolean playWhenReady);

    void setPlayWhenReady(boolean on);

    boolean getPlayWhenReady();

    void seekTo(long ms);

    /** Playback speed, 1 = normal. */
    void setSpeed(float speed);

    /** Where the picture goes, or null for sound only. */
    void setSurface(android.view.Surface surface);

    /** Width over height of the playing picture, 0 while unknown. */
    float videoAspect();

    /** 0 to 1, on top of the phone volume. */
    void setVolume(float volume);

    long position();

    /** Duration in ms, or -1 when not known yet. */
    long duration();

    /** True when nothing is loaded (before load, or after stop). */
    boolean isIdle();

    boolean isEnded();

    void stop();

    String name();
}
