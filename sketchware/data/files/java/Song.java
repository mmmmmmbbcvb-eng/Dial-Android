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

    // YouTube Music tracks (Phase 2). uri stays null; the stream is resolved at play time.
    public boolean remote;
    public String videoId;
    public String webUrl;
    public String thumbUrl;
    /** The YouTube channel of the song's artist (a link or an id), where the source gave one. */
    public String channelId;
    /** A podcast episode: its menu leads with Like / Dislike / Share, as the Podcast page shows it. */
    public boolean episode;
    /** Marked explicit by YouTube Music (the outlined E before the title), where the source said so. */
    public boolean explicit;
    /** How many times a video has been watched, or 0 where the source gave none. */
    public long views;

    /** Stable negative id for a remote track, so it never clashes with MediaStore ids. */
    public static long idFor(String videoId) {
        long h = 1125899906842597L;
        for (int i = 0; i < videoId.length(); i++) h = 31 * h + videoId.charAt(i);
        return -(h & Long.MAX_VALUE) - 2;
    }
}
