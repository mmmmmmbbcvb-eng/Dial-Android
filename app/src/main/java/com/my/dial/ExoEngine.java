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

public class ExoEngine implements AudioEngine {
 private final ExoPlayer player; private Callback cb;
 public ExoEngine(Context app){
  DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory().setUserAgent(YtMusic.UA).setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15000).setReadTimeoutMs(20000);
  AudioAttributes attrs=new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
  player=new ExoPlayer.Builder(app).setMediaSourceFactory(new DefaultMediaSourceFactory(new DefaultDataSource.Factory(app,http))).setAudioAttributes(attrs,true).setHandleAudioBecomingNoisy(true).setWakeMode(C.WAKE_MODE_NETWORK).build();
  player.addListener(new Player.Listener(){
   @Override public void onPlaybackStateChanged(int state){if(cb==null)return;if(state==Player.STATE_READY)cb.onReady();if(state==Player.STATE_ENDED)cb.onEnded();else cb.onChanged();}
   @Override public void onPlayWhenReadyChanged(boolean playWhenReady,int reason){if(cb!=null)cb.onPlayWhenReady(playWhenReady);}
   @Override public void onPlayerError(PlaybackException error){if(cb!=null)cb.onError();}
  });
 }
 public void setCallback(Callback c){cb=c;}
 public void load(String uri,boolean playWhenReady){player.setMediaItem(MediaItem.fromUri(uri));player.prepare();player.setPlayWhenReady(playWhenReady);}
 public void setPlayWhenReady(boolean on){player.setPlayWhenReady(on);}
 public boolean getPlayWhenReady(){return player.getPlayWhenReady();}
 public void seekTo(long ms){player.seekTo(ms);}
 public long position(){return Math.max(0L,player.getCurrentPosition());}
 public long duration(){long d=player.getDuration();return d==C.TIME_UNSET||d<=0?-1L:d;}
 public boolean isIdle(){return player.getPlaybackState()==Player.STATE_IDLE;}
 public boolean isEnded(){return player.getPlaybackState()==Player.STATE_ENDED;}
 public void stop(){player.stop();player.clearMediaItems();}
 public String name(){return "Media3 ExoPlayer";}
}
