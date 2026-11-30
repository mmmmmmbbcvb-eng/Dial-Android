package com.my.dial;
public interface AudioEngine {
 interface Callback{void onReady();void onEnded();void onChanged();void onPlayWhenReady(boolean on);void onError();}
 void setCallback(Callback cb); void load(String uri,boolean playWhenReady); void setPlayWhenReady(boolean on); boolean getPlayWhenReady(); void seekTo(long ms); long position(); long duration(); boolean isIdle(); boolean isEnded(); void stop(); String name();
}
