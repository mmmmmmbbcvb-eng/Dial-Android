package com.my.dial;

import android.content.Context;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

/**
 * Media3 engine. Only ever instantiated after PlayerHub confirmed
 * androidx.media3.exoplayer.ExoPlayer is on the classpath.
 */
public class ExoEngine implements AudioEngine {

    private final ExoPlayer player;
    private Callback cb;

    private final Context mixContext;

    public ExoEngine(Context app) {
        mixContext = app;
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(YtMusic.UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(20000);
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        player = new ExoPlayer.Builder(app)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(app, http)))
                .setAudioAttributes(attrs, !AudioMix.on(app))
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        player.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int state) {
                if (cb == null) return;
                if (state == Player.STATE_READY) cb.onReady();
                if (state == Player.STATE_ENDED) cb.onEnded();
                else cb.onChanged();
            }

            @Override
            public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
                if (cb != null) cb.onPlayWhenReady(playWhenReady);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                if (cb != null) cb.onError();
            }
        });
    }

    @Override
    public void setCallback(Callback c) {
        cb = c;
    }

    @Override
    public void load(String uri, boolean playWhenReady) {
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        applyMix(playWhenReady);
        player.setPlayWhenReady(playWhenReady);
    }

    @Override
    public void setPlayWhenReady(boolean on) {
        applyMix(on);
        player.setPlayWhenReady(on);
    }

    @Override
    public boolean getPlayWhenReady() {
        return player.getPlayWhenReady();
    }

    @Override
    public void setVolume(float volume) {
        player.setVolume(volume);
    }

    @Override
    public void setSurface(android.view.Surface surface) {
        player.setVideoSurface(surface);
    }

    @Override
    public float videoAspect() {
        androidx.media3.common.VideoSize v = player.getVideoSize();
        return v.height > 0 ? v.width / (float) v.height : 0f;
    }

    @Override
    public void setSpeed(float speed) {
        player.setPlaybackSpeed(speed);
    }

    @Override
    public void seekTo(long ms) {
        player.seekTo(ms);
    }

    @Override
    public long position() {
        return Math.max(0L, player.getCurrentPosition());
    }

    @Override
    public long duration() {
        long d = player.getDuration();
        return d == C.TIME_UNSET || d <= 0 ? -1L : d;
    }

    @Override
    public boolean isIdle() {
        return player.getPlaybackState() == Player.STATE_IDLE;
    }

    @Override
    public boolean isEnded() {
        return player.getPlaybackState() == Player.STATE_ENDED;
    }

    @Override
    public void stop() {
        player.stop();
        player.clearMediaItems();
    }

    @Override
    public String name() {
        return "Media3 ExoPlayer";
    }

    private void applyMix(boolean playing) {
        if (!playing) return;
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(), !AudioMix.on(mixContext));
    }
}
