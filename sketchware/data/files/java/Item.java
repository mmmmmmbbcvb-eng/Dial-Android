package com.my.dial;

public class Item {
    public static final int SONG = 0;
    public static final int ALBUM = 1;
    public static final int ARTIST = 2;
    public static final int FAVS = 3;
    public static final int HISTORY = 4;
    /** A playlist made inside Dial (LocalPlaylists); key is its id. */
    public static final int PLAYLIST = 5;
    /** A list in the signed-in YouTube Music account (liked songs, a library playlist); key is its browse id. */
    public static final int YTLIB = 6;
    /** A playlist of the linked Spotify account (liked songs or a library playlist); key is its Spotify id. */
    public static final int SPOTIFY = 7;
    /** A list that fills itself from a rule (SmartLists); key is the rule's id. */
    public static final int SMART = 8;

    public int type;
    public String key;
    public String title;
    public String sub;
    public Song art;

    /** Set for a YouTube artist/album/playlist tile (opens its page instead of a device list). */
    public YtMusic.Entity entity;
    /** Set for a feed album tile; its playlist is looked up when it is opened. */
    public InnerTube.Card card;

    public static Item of(Song s) {
        Item it = new Item();
        it.type = SONG;
        it.key = String.valueOf(s.id);
        it.title = s.title;
        it.sub = s.artist;
        it.art = s;
        return it;
    }

    public static String typeName(int t) {
        if (t == SONG) return "song";
        if (t == ALBUM) return "album";
        if (t == SPOTIFY) return "spotify";
        if (t == SMART) return "smart";
        return "artist";
    }

    public static int typeOf(String n) {
        if ("song".equals(n)) return SONG;
        if ("album".equals(n)) return ALBUM;
        if ("spotify".equals(n)) return SPOTIFY;
        if ("smart".equals(n)) return SMART;
        return ARTIST;
    }
}
