package com.my.dial;

public class Item {
    public static final int SONG = 0;
    public static final int ALBUM = 1;
    public static final int ARTIST = 2;
    public static final int FAVS = 3;
    public static final int HISTORY = 4;
    public static final int PLAYLIST = 5;
    public static final int YTLIB = 6;

    public int type;
    public String key;
    public String title;
    public String sub;
    public Song art;
    public YtMusic.Entity entity;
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
        return "artist";
    }

    public static int typeOf(String n) {
        if ("song".equals(n)) return SONG;
        if ("album".equals(n)) return ALBUM;
        return ARTIST;
    }
}
