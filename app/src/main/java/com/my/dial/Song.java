package com.my.dial;

import android.net.Uri;

public class Song {
    public long id;
    public String title;
    public String artist;
    public String album;
    public long albumId;
    public long duration;
    public Uri uri;

    public boolean remote;
    public String videoId;
    public String webUrl;
    public String thumbUrl;

    public static long idFor(String videoId) {
        long h = 1125899906842597L;
        for (int i = 0; i < videoId.length(); i++) h = 31 * h + videoId.charAt(i);
        return -(h & Long.MAX_VALUE) - 2;
    }
}
