package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.view.WindowManager;
import java.util.Locale;

public final class AppSettings {
    private AppSettings() {}
    public static final String REDUCE="reduce_motion", AMBIENT="ambient_bg", STATIC="static_colors", ACCENT_ART="accent_art", REFRESH="refresh_rate", START="start_tab", STOP_CLOSE="stop_on_close", COUNTRY="country", HIDE_USER="hide_user", AUTOPLAY="autoplay";
    private static volatile String gl="";
    public static volatile boolean reduceNow;
    public static boolean flag(Context c,String key,boolean def){String v=Prefs.getRaw(c,key,def?"1":"0");return !"0".equals(v);}
    public static void setFlag(Context c,String key,boolean on){Prefs.putRaw(c,key,on?"1":"0");}
    public static int number(Context c,String key,int def){try{return Integer.parseInt(Prefs.getRaw(c,key,String.valueOf(def)));}catch(Exception e){return def;}}
    public static void setNumber(Context c,String key,int v){Prefs.putRaw(c,key,String.valueOf(v));}
    public static boolean reduceMotion(Context c){return flag(c,REDUCE,false);}
    public static void setReduce(Context c,boolean on){setFlag(c,REDUCE,on);reduceNow=on;}
    public static boolean hideUser(Context c){return flag(c,HIDE_USER,false);}
    public static String gl(){String g=gl;if(g!=null&&g.length()==2)return g;String s=Locale.getDefault().getCountry();return s==null||s.length()!=2?"US":s;}
    public static void setCountry(Context c,String code){Prefs.putRaw(c,COUNTRY,code==null?"":code);gl=code==null?"":code;}
    public static String country(Context c){return Prefs.getRaw(c,COUNTRY,"");}
    public static String countryName(String code){if(code==null||code.length()!=2)return "Automatic";return new Locale("",code).getDisplayCountry(Locale.ENGLISH);}
    public static final String[] COUNTRIES={"US","GB","CA","AU","NZ","IE","DE","AT","CH","FR","BE","NL","LU","ES","PT","IT","SE","NO","DK","FI","IS","PL","CZ","SK","HU","RO","BG","GR","TR","RU","UA","BR","AR","CL","CO","PE","MX","IN","PK","BD","ID","MY","SG","TH","VN","PH","JP","KR","TW","HK","IQ","SA","AE","KW","QA","BH","OM","JO","LB","EG","MA","DZ","TN","ZA","NG","KE","IL"};
    public static void load(Activity a){gl=country(a);reduceNow=reduceMotion(a);applyRefresh(a);}
    public static void resetAll(Context c){String[] keys={REDUCE,AMBIENT,STATIC,ACCENT_ART,REFRESH,START,STOP_CLOSE,COUNTRY,HIDE_USER,HomeDialPanel.K_DIALS,HomeDialPanel.K_SOURCE,HomeDialPanel.K_ROWS,HomeDialPanel.K_ARTISTS,HomeDialPanel.K_MIXES,HomeDialPanel.K_LUCKY,HomeDialPanel.K_LABELS,HomeDialPanel.K_PIN,HomeDialPanel.K_STYLE,"filter_short"};for(String k:keys)Prefs.remove(c,k);gl="";DownloadStore.setWifiOnly(c,false);DownloadStore.setSaver(c,false);DownloadStore.setLimitMb(c,0);DownloadStore.setSort(c,0);Haptics.setEnabled(c,true);c.getApplicationContext().getSharedPreferences("dial_player",Context.MODE_PRIVATE).edit().remove(AUTOPLAY).apply();}
    public static void applyRefresh(Activity a){int hz=number(a,REFRESH,0);WindowManager.LayoutParams lp=a.getWindow().getAttributes();lp.preferredRefreshRate=hz;a.getWindow().setAttributes(lp);}
}
