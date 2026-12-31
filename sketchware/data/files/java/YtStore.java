package com.my.dial;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Where the speed dial gets its tiles from: what you played on YouTube Music, what you searched
 * for and opened, and the YouTube Music home feed. Nothing here reads songs off the device.
 *
 * - Played songs: Prefs.recents() holds the ids, this class remembers the songs behind them.
 * - Search history: SearchPage already keeps it under "recent_items"; it is read from there.
 * - Opened pages: artists and albums opened from anywhere (feed, search, player) are noted here.
 * - Feed: the cards of Home's shelves are cached so the dial is full at launch, before the network answers.
 */
public class YtStore {

    private static final String K_KNOWN = "yt_known";
    private static final String K_FEED = "yt_feed";
    private static final String K_OPENED = "yt_opened";
    private static final String K_SAVED = "yt_saved_albums";
    private static final String K_FAV_ARTISTS = "yt_fav_artists";
    private static final String K_SEARCH = "recent_items";
    private static final int MAX_KNOWN = 300;
    private static final int MAX_FEED = 90;
    private static final int MAX_OPENED = 40;

    /** item key -> how to rebuild it. Lets pins, favourites and history survive a restart. */
    private static final Map<String, JSONObject> known = new LinkedHashMap<String, JSONObject>();
    private static boolean loaded;
    private static boolean dirty;

    /** Bumped whenever the cached feed changes, so Home knows to deal the dial again. */
    public static int feedVersion;

    public static synchronized void init(Context c) {
        if (loaded) return;
        loaded = true;
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_KNOWN, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String key = o.optString("key");
                if (key.length() > 0) known.put(key, o);
            }
        } catch (Exception ignored) {
        }
    }

    public static synchronized void flush(Context c) {
        if (!dirty) return;
        dirty = false;
        JSONArray a = new JSONArray();
        List<String> keys = new ArrayList<String>(known.keySet());
        int from = Math.max(0, keys.size() - MAX_KNOWN);
        for (int i = from; i < keys.size(); i++) a.put(known.get(keys.get(i)));
        Prefs.putRaw(c, K_KNOWN, a.toString());
    }

    // ------------------------------------------------------------ songs

    public static Song songOfCard(InnerTube.Card c) {
        Song s = new Song();
        s.remote = true;
        s.videoId = c.videoId;
        s.webUrl = "https://www.youtube.com/watch?v=" + c.videoId;
        s.id = Song.idFor(c.videoId);
        s.title = c.title == null ? "" : c.title;
        s.album = "YouTube Music";
        s.thumbUrl = c.thumb;
        String artist = "";
        if (c.sub != null) {
            String[] parts = c.sub.split(" \u2022 ");
            for (int i = 0; i < parts.length; i++) {
                String q = parts[i].trim();
                String l = q.toLowerCase();
                if (q.length() == 0 || l.equals("song") || l.equals("video") || l.equals("single") || l.equals("ep")
                        || l.equals("album") || l.endsWith("views") || l.endsWith("plays") || l.endsWith("subscribers")) continue;
                artist = q;
                break;
            }
        }
        s.artist = artist;
        return s;
    }

    private static JSONObject songJson(Song s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("key", String.valueOf(s.id));
        o.put("k", "song");
        o.put("id", s.videoId == null ? "" : s.videoId);
        o.put("n", s.title == null ? "" : s.title);
        o.put("s", s.artist == null ? "" : s.artist);
        o.put("w", s.webUrl == null ? "" : s.webUrl);
        o.put("dur", s.duration);
        if (s.thumbUrl != null) o.put("t", s.thumbUrl);
        return o;
    }

    private static Song songFrom(JSONObject o) {
        Song s = new Song();
        s.remote = true;
        s.videoId = o.optString("id");
        if (s.videoId.length() == 0) return null;
        s.webUrl = o.optString("w");
        if (s.webUrl.length() == 0) s.webUrl = "https://www.youtube.com/watch?v=" + s.videoId;
        s.id = Song.idFor(s.videoId);
        s.title = o.optString("n");
        s.artist = o.optString("s");
        s.album = "YouTube Music";
        s.duration = o.optLong("dur");
        s.thumbUrl = o.optString("t", null);
        return s;
    }

    /** Keeps a YouTube song so history, favourites and pins can find it again. */
    public static synchronized void remember(Song s) {
        if (s == null || !s.remote || s.videoId == null || s.videoId.length() == 0) return;
        try {
            String key = String.valueOf(s.id);
            known.remove(key);
            known.put(key, songJson(s));
            dirty = true;
        } catch (Exception ignored) {
        }
    }

    /** A song played (or marked) earlier, by its negative id; null if unknown. */
    public static synchronized Song song(long id) {
        JSONObject o = known.get(String.valueOf(id));
        return o == null ? null : songFrom(o);
    }

    public static void addPlayed(Context c, Song s) {
        remember(s);
        flush(c);
    }

    // ------------------------------------------------------------ entities (artists, albums, playlists)

    private static String entityKey(YtMusic.Entity e) {
        String name = e.name == null ? "" : e.name.trim().toLowerCase();
        return "yt:" + (e.kind == YtMusic.Entity.ALBUM ? "a" : "r") + ":" + name;
    }

    private static Song artOf(String key, String title, String sub, String thumb) {
        Song s = new Song();
        s.remote = true;
        s.videoId = "x" + Integer.toHexString(key.hashCode());
        s.id = Song.idFor(s.videoId);
        s.title = title;
        s.artist = sub == null ? "" : sub;
        s.album = "";
        s.thumbUrl = thumb;
        return s;
    }

    public static Item entityItem(YtMusic.Entity e) {
        Item it = new Item();
        it.type = e.kind == YtMusic.Entity.ALBUM ? Item.ALBUM : Item.ARTIST;
        it.key = entityKey(e);
        it.title = e.name == null ? "" : e.name;
        it.sub = e.sub == null ? "" : e.sub;
        it.entity = e;
        it.art = artOf(it.key, it.title, it.sub, e.thumb);
        return it;
    }

    private static JSONObject entityJson(YtMusic.Entity e) throws Exception {
        JSONObject o = new JSONObject();
        o.put("key", entityKey(e));
        o.put("k", e.kind == YtMusic.Entity.ALBUM ? "album" : "artist");
        o.put("n", e.name == null ? "" : e.name);
        o.put("s", e.sub == null ? "" : e.sub);
        o.put("u", e.url == null ? "" : e.url);
        if (e.thumb != null) o.put("t", e.thumb);
        return o;
    }

    private static YtMusic.Entity entityFrom(JSONObject o) {
        YtMusic.Entity e = new YtMusic.Entity();
        e.kind = "album".equals(o.optString("k")) ? YtMusic.Entity.ALBUM : YtMusic.Entity.ARTIST;
        e.name = o.optString("n");
        e.sub = o.optString("s");
        e.url = o.optString("u");
        e.thumb = o.optString("t", null);
        return e.name.length() == 0 ? null : e;
    }

    /** An artist or album page was opened: keep it for the dial's Artists and Albums pages. */
    public static synchronized void noteOpened(Context c, YtMusic.Entity e) {
        if (e == null || e.name == null || e.name.length() == 0) return;
        try {
            JSONArray old = new JSONArray(Prefs.getRaw(c, K_OPENED, "[]"));
            JSONArray out = new JSONArray();
            out.put(entityJson(e));
            String key = entityKey(e);
            for (int i = 0; i < old.length() && out.length() < MAX_OPENED; i++) {
                JSONObject o = old.getJSONObject(i);
                if (!key.equals(o.optString("key"))) out.put(o);
            }
            Prefs.putRaw(c, K_OPENED, out.toString());
            known.remove(key);
            known.put(key, entityJson(e));
            dirty = true;
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------ feed cards

    private static String cardKey(InnerTube.Card c) {
        return "yt:c:" + (c.browseId != null ? c.browseId : (c.playlistId != null ? c.playlistId : c.title));
    }

    private static boolean preferredShelf(String title) {
        if (title == null) return false;
        String t = title.trim().toLowerCase();
        return t.contains("listen again") || t.contains("quick picks") || t.contains("forgotten")
                || t.contains("speed dial") || t.contains("from your")
                || t.contains("albums for you") || t.contains("similar to");
    }

    private static boolean usable(InnerTube.Card c) {
        if (c == null || c.title == null || c.title.length() == 0) return false;
        if (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO) return c.videoId != null && c.videoId.length() > 0;
        if (c.kind == InnerTube.ARTIST || c.kind == InnerTube.ALBUM) return c.browseId != null && c.browseId.length() > 0;
        if (c.kind == InnerTube.PLAYLIST) return c.playlistId != null || c.browseId != null;
        return false;
    }

    private static JSONObject cardJson(InnerTube.Card c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("k", "card");
        o.put("ck", c.kind);
        o.put("n", c.title);
        o.put("s", c.sub == null ? "" : c.sub);
        if (c.thumb != null) o.put("t", c.thumb);
        if (c.videoId != null) o.put("v", c.videoId);
        if (c.browseId != null) o.put("b", c.browseId);
        if (c.playlistId != null) o.put("p", c.playlistId);
        return o;
    }

    private static InnerTube.Card cardFrom(JSONObject o) {
        InnerTube.Card c = new InnerTube.Card();
        c.kind = o.optInt("ck", InnerTube.SONG);
        c.title = o.optString("n");
        c.sub = o.optString("s");
        c.thumb = o.optString("t", null);
        c.videoId = o.optString("v", null);
        c.browseId = o.optString("b", null);
        c.playlistId = o.optString("p", null);
        return c;
    }

    /** Called when Home's feed arrives: keeps its cards, the "listen again" kind of shelf first. */
    public static synchronized void cacheFeed(Context c, InnerTube.Page page) {
        if (page == null) return;
        MixesDeal.noteHome(c, page);
        try {
            JSONArray out = new JSONArray();
            Set<String> seen = new HashSet<String>();
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < page.shelves.size() && out.length() < MAX_FEED; i++) {
                    InnerTube.Shelf sh = page.shelves.get(i);
                    if (sh.style == InnerTube.STYLE_ABOUT || sh.style == InnerTube.STYLE_MOODS) continue;
                    if (preferredShelf(sh.title) != (pass == 0)) continue;
                    for (int j = 0; j < sh.cards.size() && out.length() < MAX_FEED; j++) {
                        InnerTube.Card card = sh.cards.get(j);
                        if (!usable(card)) continue;
                        String id = card.kind + "|" + (card.videoId != null ? card.videoId : cardKey(card));
                        if (!seen.add(id)) continue;
                        out.put(cardJson(card));
                    }
                }
            }
            if (out.length() == 0) return;
            String next = out.toString();
            if (next.equals(Prefs.getRaw(c, K_FEED, ""))) return;
            Prefs.putRaw(c, K_FEED, next);
            feedVersion++;
        } catch (Exception ignored) {
        }
    }

    /** One feed card as a dial tile; null for kinds that have no page. */
    public static Item cardItem(InnerTube.Card c) {
        if (!usable(c)) return null;
        if (c.kind == InnerTube.SONG || c.kind == InnerTube.VIDEO) {
            Song s = songOfCard(c);
            remember(s);
            return Item.of(s);
        }
        if (c.kind == InnerTube.ARTIST) {
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ARTIST;
            e.name = c.title;
            e.thumb = c.thumb;
            e.sub = "Artist";
            e.url = "https://www.youtube.com/channel/" + c.browseId;
            return entityItem(e);
        }
        if (c.kind == InnerTube.PLAYLIST) {
            String id = c.playlistId != null ? c.playlistId
                    : (c.browseId.startsWith("VL") ? c.browseId.substring(2) : c.browseId);
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ALBUM;
            e.name = c.title;
            e.thumb = c.thumb;
            e.sub = "Playlist \u2022 " + (c.sub == null ? "" : c.sub);
            e.url = "https://music.youtube.com/playlist?list=" + id;
            return entityItem(e);
        }
        // An album: its playlist id is looked up when it is opened.
        Item it = new Item();
        it.type = Item.ALBUM;
        it.key = cardKey(c);
        it.title = c.title;
        it.sub = c.sub == null ? "" : c.sub;
        it.card = c;
        it.art = artOf(it.key, it.title, it.sub, c.thumb);
        return it;
    }

    private static List<InnerTube.Card> feedCards(Context c) {
        List<InnerTube.Card> out = new ArrayList<InnerTube.Card>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_FEED, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(cardFrom(a.getJSONObject(i)));
        } catch (Exception ignored) {
        }
        return out;
    }

    // ------------------------------------------------------------ sources for the dial

    private static boolean has(Set<String> seen, Item it) {
        return !seen.add(it.type + ":" + it.key);
    }

    /** What you played lately on YouTube Music, newest first. */
    private static List<Item> played(Context c) {
        List<Item> out = new ArrayList<Item>();
        List<Long> ids = Prefs.recents(c);
        for (int i = 0; i < ids.size(); i++) {
            long id = ids.get(i).longValue();
            if (id >= 0) continue;
            Song s = song(id);
            if (s != null) out.add(Item.of(s));
        }
        return out;
    }

    /** Songs, artists and albums you searched for and tapped, newest first. */
    private static List<Item> searched(Context c) {
        List<Item> out = new ArrayList<Item>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_SEARCH, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                String k = o.optString("k");
                if ("song".equals(k)) {
                    Song s = songFrom(o);
                    if (s != null) {
                        remember(s);
                        out.add(Item.of(s));
                    }
                } else if ("artist".equals(k) || "album".equals(k)) {
                    YtMusic.Entity e = entityFrom(o);
                    if (e != null) out.add(entityItem(e));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** Artist and album pages opened from the feed, search or the player. */
    private static List<Item> opened(Context c) {
        List<Item> out = new ArrayList<Item>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_OPENED, "[]"));
            for (int i = 0; i < a.length(); i++) {
                YtMusic.Entity e = entityFrom(a.getJSONObject(i));
                if (e != null) out.add(entityItem(e));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static List<Item> fromFeed(Context c) {
        List<Item> out = new ArrayList<Item>();
        List<InnerTube.Card> cards = feedCards(c);
        for (int i = 0; i < cards.size(); i++) {
            Item it = cardItem(cards.get(i));
            if (it != null) out.add(it);
        }
        return out;
    }

    private static void take(List<Item> from, int type, List<Item> out, Set<String> seen, int limit) {
        for (int i = 0; i < from.size() && out.size() < limit; i++) {
            Item it = from.get(i);
            if (type >= 0 && it.type != type) continue;
            if (!has(seen, it)) out.add(it);
        }
    }

    /**
     * The tiles for the main dial, past the pins. Played songs, searched-for things and the feed
     * take turns, so the dial mixes songs, artists and albums instead of showing one kind.
     */
    public static List<Item> dialPool(Context c, int limit, Set<String> skip) {
        return dialPool(c, limit, skip, 1);
    }

    /**
     * The dial's tiles by where the person wants them from (the dial menu's "Speed dial picks"):
     * 0 = History (what was played, then what was searched and opened), 1 = YT Music (all three lanes
     * taking turns, the feed among them), 2 = Spotify (what Spotify recommends after what you played, then the same as YT Music).
     */
    public static List<Item> dialPool(Context c, int limit, Set<String> skip, int source) {
        init(c);
        List<List<Item>> lanes = new ArrayList<List<Item>>();
        lanes.add(played(c));
        List<Item> s = searched(c);
        s.addAll(opened(c));
        lanes.add(s);
        if (source != 0) lanes.add(fromFeed(c));
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        if (skip != null) seen.addAll(skip);
        // Spotify's picks (its taste, found on YouTube Music) go ahead of the rest, which fills what Spotify could not.
        if (source == 2 && SpotifyRecs.on(c)) {
            List<Song> sp = SpotifyRecs.dialCached();
            for (int i = 0; i < sp.size() && out.size() < limit; i++) {
                Item it = Item.of(sp.get(i));
                if (!has(seen, it)) out.add(it);
            }
        }
        int[] at = new int[lanes.size()];
        boolean moved = true;
        while (out.size() < limit && moved) {
            moved = false;
            for (int l = 0; l < lanes.size() && out.size() < limit; l++) {
                List<Item> lane = lanes.get(l);
                while (at[l] < lane.size()) {
                    Item it = lane.get(at[l]++);
                    if (!has(seen, it)) {
                        out.add(it);
                        moved = true;
                        break;
                    }
                }
            }
        }
        flush(c);
        return out;
    }

    /** The Mixes page: the feed's playlists, the radio-style mixes (Supermix, Discover, Daily) first. */
    public static List<Item> mixItems(Context c, int limit) {
        init(c);
        List<Item> mixes = new ArrayList<Item>();
        List<Item> other = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        List<InnerTube.Card> cards = feedCards(c);
        for (int i = 0; i < cards.size(); i++) {
            InnerTube.Card card = cards.get(i);
            if (card.kind != InnerTube.PLAYLIST) continue;
            Item it = cardItem(card);
            if (it == null || has(seen, it)) continue;
            String id = card.playlistId != null ? card.playlistId : card.browseId;
            boolean mix = id != null && (id.startsWith("RD") || id.startsWith("VLRD"));
            if (mix) mixes.add(it); else other.add(it);
        }
        mixes.addAll(other);
        while (mixes.size() > limit) mixes.remove(mixes.size() - 1);
        return mixes;
    }

    /** Artists for the dial's Artists page: searched and opened first, then who you played, then the feed. */
    public static List<Item> artistItems(Context c, int limit) {
        init(c);
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        take(favArtists(c), Item.ARTIST, out, seen, limit);
        take(searched(c), Item.ARTIST, out, seen, limit);
        take(opened(c), Item.ARTIST, out, seen, limit);
        List<Item> p = played(c);
        for (int i = 0; i < p.size() && out.size() < limit; i++) {
            Song s = p.get(i).art;
            if (s == null || s.artist == null || s.artist.trim().length() == 0) continue;
            YtMusic.Entity e = new YtMusic.Entity();
            e.kind = YtMusic.Entity.ARTIST;
            e.name = s.artist.trim();
            e.sub = "Artist";
            e.url = "";                       // found by name when it is opened
            e.thumb = s.thumbUrl;
            Item it = entityItem(e);
            if (!has(seen, it)) out.add(it);
        }
        take(fromFeed(c), Item.ARTIST, out, seen, limit);
        flush(c);
        return out;
    }

    // ------------------------------------------------------------ starred artists

    public static boolean isFavArtist(Context c, YtMusic.Entity e) {
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_FAV_ARTISTS, "[]"));
            String key = entityKey(e);
            for (int i = 0; i < a.length(); i++) if (key.equals(a.getJSONObject(i).optString("key"))) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** Stars the artist, or takes the star back; returns whether they are starred now. */
    public static synchronized boolean toggleFavArtist(Context c, YtMusic.Entity e) {
        boolean now = true;
        try {
            JSONArray old = new JSONArray(Prefs.getRaw(c, K_FAV_ARTISTS, "[]"));
            String key = entityKey(e);
            JSONArray out = new JSONArray();
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                if (key.equals(o.optString("key"))) now = false;
                else out.put(o);
            }
            if (now) {
                JSONArray withNew = new JSONArray();
                withNew.put(entityJson(e));
                for (int i = 0; i < out.length(); i++) withNew.put(out.get(i));
                out = withNew;
            }
            Prefs.putRaw(c, K_FAV_ARTISTS, out.toString());
        } catch (Exception ignored) { }
        return now;
    }

    private static List<Item> favArtists(Context c) {
        List<Item> out = new ArrayList<Item>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_FAV_ARTISTS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                YtMusic.Entity e = entityFrom(a.getJSONObject(i));
                if (e != null) out.add(entityItem(e));
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ------------------------------------------------------------ the library's saved albums

    public static boolean isSaved(Context c, YtMusic.Entity e) {
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_SAVED, "[]"));
            String key = entityKey(e);
            for (int i = 0; i < a.length(); i++) if (key.equals(a.getJSONObject(i).optString("key"))) return true;
        } catch (Exception ignored) { }
        return false;
    }

    /** Adds the album to the library, or takes it out; returns whether it is saved now. */
    public static synchronized boolean toggleSaved(Context c, YtMusic.Entity e) {
        boolean now = true;
        try {
            JSONArray old = new JSONArray(Prefs.getRaw(c, K_SAVED, "[]"));
            String key = entityKey(e);
            JSONArray out = new JSONArray();
            boolean had = false;
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                if (key.equals(o.optString("key"))) { had = true; continue; }
                out.put(o);
            }
            if (had) now = false;
            else {
                JSONArray withNew = new JSONArray();
                withNew.put(entityJson(e));
                for (int i = 0; i < out.length(); i++) withNew.put(out.get(i));
                out = withNew;
            }
            Prefs.putRaw(c, K_SAVED, out.toString());
        } catch (Exception ignored) { }
        return now;
    }

    private static List<Item> saved(Context c) {
        List<Item> out = new ArrayList<Item>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, K_SAVED, "[]"));
            for (int i = 0; i < a.length(); i++) {
                YtMusic.Entity e = entityFrom(a.getJSONObject(i));
                if (e != null) out.add(entityItem(e));
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Albums and playlists for the dial's Albums page. */
    public static List<Item> albumItems(Context c, int limit) {
        init(c);
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        take(saved(c), Item.ALBUM, out, seen, limit);
        take(searched(c), Item.ALBUM, out, seen, limit);
        take(opened(c), Item.ALBUM, out, seen, limit);
        take(fromFeed(c), Item.ALBUM, out, seen, limit);
        flush(c);
        return out;
    }

    /** Pinned items and anything else addressed by key. */
    public static Item lookup(int type, String key) {
        JSONObject o;
        synchronized (YtStore.class) {
            o = known.get(key);
        }
        if (o == null) return null;
        String k = o.optString("k");
        if ("song".equals(k)) {
            Song s = songFrom(o);
            return s == null ? null : Item.of(s);
        }
        if ("card".equals(k)) return cardItem(cardFrom(o));
        YtMusic.Entity e = entityFrom(o);
        return e == null ? null : entityItem(e);
    }

    /** Keeps a dial tile's item so a pin on it survives a restart. */
    public static synchronized void keep(Item it) {
        if (it == null) return;
        try {
            if (it.type == Item.SONG && it.art != null) {
                remember(it.art);
            } else if (it.entity != null) {
                known.remove(it.key);
                known.put(it.key, entityJson(it.entity));
                dirty = true;
            } else if (it.card != null) {
                JSONObject o = cardJson(it.card);
                o.put("key", it.key);
                known.remove(it.key);
                known.put(it.key, o);
                dirty = true;
            }
        } catch (Exception ignored) {
        }
    }
}
