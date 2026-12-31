package com.my.dial;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MusicRepo {

    public static final MusicRepo I = new MusicRepo();

    public interface Done {
        void onDone();
    }

    public final List<Song> songs = new ArrayList<Song>();
    public final List<Item> albums = new ArrayList<Item>();
    public final List<Item> artists = new ArrayList<Item>();

    private final Map<Long, Song> byId = new HashMap<Long, Song>();
    private final Map<String, List<Song>> byAlbum = new HashMap<String, List<Song>>();
    private final Map<String, List<Song>> byArtist = new HashMap<String, List<Song>>();
    private final Map<String, Item> albumItems = new HashMap<String, Item>();
    private final Map<String, Item> artistItems = new HashMap<String, Item>();

    public void load(final Context ctx, final Done done) {
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Song> out = query(app);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        apply(out);
                        if (done != null) done.onDone();
                    }
                });
            }
        }).start();
    }

    static List<Song> query(Context c) {
        List<Song> out = new ArrayList<Song>();
        Cursor cur = null;
        try {
            Uri base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] proj = {
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION
            };
            String sel = MediaStore.Audio.Media.IS_MUSIC + "!=0";
            final long minDur = AppSettings.flag(c, "filter_short", true) ? 30000L : 0L;
            cur = c.getContentResolver().query(base, proj, sel, null, null);
            if (cur == null) return out;
            final java.util.Map<Long, TagStore.Edit> edits = TagStore.load(c);
            while (cur.moveToNext()) {
                long dur = cur.getLong(5);
                if (dur > 0 && dur < minDur) continue;
                if (DupFinder.isMerged(c, cur.getLong(0))) continue;
                Song s = new Song();
                s.id = cur.getLong(0);
                s.title = clean(cur.getString(1), "Unknown title");
                s.artist = clean(cur.getString(2), "Unknown artist");
                s.album = clean(cur.getString(3), "Unknown album");
                s.albumId = cur.getLong(4);
                s.duration = dur;
                s.uri = ContentUris.withAppendedId(base, s.id);
                TagStore.apply(edits, s);
                out.add(s);
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    private static String clean(String v, String fallback) {
        if (v == null || v.length() == 0 || "<unknown>".equals(v)) return fallback;
        return v;
    }

    private static final Comparator<Song> BY_TITLE = new Comparator<Song>() {
        @Override
        public int compare(Song a, Song b) {
            return a.title.compareToIgnoreCase(b.title);
        }
    };

    private static final Comparator<Item> BY_NAME = new Comparator<Item>() {
        @Override
        public int compare(Item a, Item b) {
            return a.title.compareToIgnoreCase(b.title);
        }
    };

    private static String count(int n) {
        return n + (n == 1 ? " song" : " songs");
    }

    private void apply(List<Song> list) {
        Collections.sort(list, BY_TITLE);
        songs.clear();
        songs.addAll(list);
        albums.clear();
        artists.clear();
        byId.clear();
        byAlbum.clear();
        byArtist.clear();
        albumItems.clear();
        artistItems.clear();
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            byId.put(Long.valueOf(s.id), s);
            String ak = String.valueOf(s.albumId);
            List<Song> la = byAlbum.get(ak);
            if (la == null) {
                la = new ArrayList<Song>();
                byAlbum.put(ak, la);
                Item it = new Item();
                it.type = Item.ALBUM;
                it.key = ak;
                it.title = s.album;
                it.art = s;
                albumItems.put(ak, it);
                albums.add(it);
            }
            la.add(s);
            List<Song> lr = byArtist.get(s.artist);
            if (lr == null) {
                lr = new ArrayList<Song>();
                byArtist.put(s.artist, lr);
                Item it = new Item();
                it.type = Item.ARTIST;
                it.key = s.artist;
                it.title = s.artist;
                it.art = s;
                artistItems.put(s.artist, it);
                artists.add(it);
            }
            lr.add(s);
        }
        for (int i = 0; i < albums.size(); i++) {
            Item it = albums.get(i);
            it.sub = it.art.artist + " \u00B7 " + count(byAlbum.get(it.key).size());
        }
        for (int i = 0; i < artists.size(); i++) {
            Item it = artists.get(i);
            it.sub = count(byArtist.get(it.key).size());
        }
        Collections.sort(albums, BY_NAME);
        Collections.sort(artists, BY_NAME);
    }

    public Song byId(long id) {
        Song s = byId.get(Long.valueOf(id));
        if (s == null && id < 0) s = YtStore.song(id);
        return s;
    }

    public Item find(int type, String key) {
        if (key != null && key.startsWith("yt:")) return YtStore.lookup(type, key);
        if (type == Item.SONG) {
            try {
                Song s = byId(Long.parseLong(key));
                return s == null ? null : Item.of(s);
            } catch (Exception e) {
                return null;
            }
        }
        if (type == Item.SPOTIFY) return SpotifyPage.pinnedItem(key);
        if (type == Item.ALBUM) return albumItems.get(key);
        return artistItems.get(key);
    }

    public List<Song> songsOf(Item it) {
        List<Song> out = new ArrayList<Song>();
        if (it.type == Item.SONG) {
            Song s = byId(Long.parseLong(it.key));
            if (s != null) out.add(s);
        } else if (it.type == Item.ALBUM) {
            List<Song> l = byAlbum.get(it.key);
            if (l != null) out.addAll(l);
        } else if (it.type == Item.ARTIST) {
            List<Song> l = byArtist.get(it.key);
            if (l != null) out.addAll(l);
        }
        return out;
    }

    public List<Item> search(String q) {
        List<Item> out = new ArrayList<Item>();
        String s = q.trim().toLowerCase();
        if (s.length() == 0) return out;
        for (int i = 0; i < artists.size(); i++) {
            if (artists.get(i).title.toLowerCase().contains(s)) out.add(artists.get(i));
        }
        for (int i = 0; i < albums.size(); i++) {
            if (albums.get(i).title.toLowerCase().contains(s)) out.add(albums.get(i));
        }
        int n = 0;
        for (int i = 0; i < songs.size() && n < 80; i++) {
            Song so = songs.get(i);
            if (so.title.toLowerCase().contains(s) || so.artist.toLowerCase().contains(s)) {
                out.add(Item.of(so));
                n++;
            }
        }
        return out;
    }
}
