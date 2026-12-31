package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The Mixes Dial, as the original deals it: YouTube Music's mixes (Home's feed, its "Mixed for you" page and
 * "From the community" shelf) and, while an account is signed in, the playlists Spotify made for it (Daily Mixes,
 * Discover Weekly and the like from the library, and Home's "Your top mixes"), shuffled together and taken from in
 * turn, so neither app fills the page alone. Up to three of Explore's "Decades" playlists take a turn too; what room
 * is left goes to "Trending community playlists". One mix of a kind is dealt ({@link #mixType}), and sleep mixes only
 * at night (9:30pm to 4:00am). A tile from either community shelf shows its name; a mix's art carries its own.
 *
 * Everything is read in the background and kept (Prefs), so the page is dealt at once from what was read last time.
 */
public class MixesDeal {

    public static final int SIZE = 12;
    private static final int DECADES_LIMIT = 3;
    private static final String COMMUNITY = "from the community";
    private static final String TRENDING = "trending community playlists";

    private static final String K_YT = "mix_yt";
    private static final String K_DEC = "mix_dec";
    private static final String K_SP = "mix_sp";
    private static final int MAX_YT = 260;
    private static final long REFRESH_GAP_MS = 20L * 60L * 1000L;

    /** A deal is fixed for the run of the app: the same reads give the same page, so it doesn't reshuffle as it is rebuilt. */
    private static final long SEED = System.nanoTime();
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static final String[] SPOTIFY_PERSONAL = {"discover weekly", "release radar", "on repeat", "repeat rewind",
            "daylist", "your top songs", "time capsule"};

    /** The tiles of the last deal that are from the community's shelves: only these show their name. */
    private static final Set<String> named = new HashSet<String>();
    private static long lastRefresh;
    private static boolean refreshing;

    public static boolean isNamed(Item it) {
        if (it == null) return false;
        synchronized (named) { return named.contains(key(it)); }
    }

    private static String key(Item it) {
        return it.type + ":" + it.key;
    }

    // ------------------------------------------------------------ what is kept

    private static String idOf(InnerTube.Card c) {
        if (c.playlistId != null && c.playlistId.length() > 0) return c.playlistId;
        if (c.browseId == null) return null;
        return c.browseId.startsWith("VL") ? c.browseId.substring(2) : c.browseId;
    }

    private static boolean playlistCard(InnerTube.Card c) {
        return c != null && c.kind == InnerTube.PLAYLIST && c.title != null && c.title.length() > 0 && idOf(c) != null;
    }

    private static JSONObject json(InnerTube.Card c, String group) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", idOf(c));
        o.put("n", c.title);
        o.put("s", c.sub == null ? "" : c.sub);
        if (c.thumb != null) o.put("t", c.thumb);
        if (c.browseId != null) o.put("b", c.browseId);
        if (c.playlistId != null) o.put("p", c.playlistId);
        o.put("g", group);
        return o;
    }

    private static InnerTube.Card card(JSONObject o) {
        InnerTube.Card c = new InnerTube.Card();
        c.kind = InnerTube.PLAYLIST;
        c.title = o.optString("n");
        c.sub = o.optString("s");
        c.thumb = o.optString("t", null);
        c.browseId = o.optString("b", null);
        c.playlistId = o.optString("p", null);
        return c;
    }

    private static String groupOf(String shelfTitle) {
        String t = shelfTitle == null ? "" : shelfTitle.trim().toLowerCase(Locale.US);
        if (t.equals(COMMUNITY)) return "cm";
        if (t.equals(TRENDING)) return "tr";
        return "yt";
    }

    /** Home's feed arrived (or "Mixed for you"): its playlists are kept, new ones first, old ones after, up to a cap. */
    public static synchronized void noteHome(Context c, InnerTube.Page page) {
        if (page == null) return;
        try {
            LinkedHashMap<String, JSONObject> merged = new LinkedHashMap<String, JSONObject>();
            for (int i = 0; i < page.shelves.size(); i++) {
                InnerTube.Shelf sh = page.shelves.get(i);
                String g = groupOf(sh.title);
                for (int j = 0; j < sh.cards.size(); j++) {
                    InnerTube.Card card = sh.cards.get(j);
                    if (!playlistCard(card)) continue;
                    String id = idOf(card);
                    if (!merged.containsKey(id)) merged.put(id, json(card, g));
                }
            }
            if (merged.isEmpty()) return;
            String before = Prefs.getRaw(c, K_YT, "[]");
            JSONArray old = new JSONArray(before);
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                String id = o.optString("id");
                if (id.length() > 0 && !merged.containsKey(id)) merged.put(id, o);
            }
            JSONArray out = new JSONArray();
            for (Map.Entry<String, JSONObject> e : merged.entrySet()) {
                if (out.length() >= MAX_YT) break;
                out.put(e.getValue());
            }
            String next = out.toString();
            if (!next.equals(before)) Prefs.putRaw(c, K_YT, next);
        } catch (Exception ignored) {
        }
    }

    private static boolean saveDecades(Context c, InnerTube.Page page) {
        try {
            JSONArray out = new JSONArray();
            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < page.shelves.size(); i++) {
                InnerTube.Shelf sh = page.shelves.get(i);
                for (int j = 0; j < sh.cards.size(); j++) {
                    InnerTube.Card card = sh.cards.get(j);
                    if (!playlistCard(card) || !seen.add(idOf(card))) continue;
                    out.put(json(card, "dec"));
                }
            }
            if (out.length() == 0) return false;
            String next = out.toString();
            if (next.equals(Prefs.getRaw(c, K_DEC, ""))) return false;
            Prefs.putRaw(c, K_DEC, next);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ reading the accounts

    /** Reads, in the background and at most every 20 minutes, what the two accounts offer; [changed] runs (on the UI thread) when a read brought something new. */
    public static void refresh(final Context ctx, final Runnable changed) {
        final Context app = ctx.getApplicationContext();
        long now = SystemClock.elapsedRealtime();
        synchronized (MixesDeal.class) {
            if (refreshing || (lastRefresh != 0L && now - lastRefresh < REFRESH_GAP_MS)) return;
            refreshing = true;
            lastRefresh = now;
        }
        final AtomicInteger left = new AtomicInteger(3);
        final Runnable done = new Runnable() {
            @Override public void run() {
                if (left.decrementAndGet() == 0) {
                    synchronized (MixesDeal.class) { refreshing = false; }
                }
            }
        };
        final Runnable tell = new Runnable() {
            @Override public void run() { if (changed != null) changed.run(); }
        };

        // YouTube Music's "Mixed for you" page.
        InnerTube.browseAsync("FEmusic_mixed_for_you", null, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                String before = Prefs.getRaw(app, K_YT, "[]");
                noteHome(app, page);
                if (!before.equals(Prefs.getRaw(app, K_YT, "[]"))) tell.run();
                done.run();
            }
            @Override public void onError(Exception e) { done.run(); }
        });

        // Explore's "Decades" category, found once and kept.
        if (Prefs.getRaw(app, K_DEC, "").length() > 0 && Prefs.getRaw(app, K_DEC, "").length() > 2) {
            done.run();
        } else {
            InnerTube.browseAsync("FEmusic_moods_and_genres", null, new YtMusic.Cb<InnerTube.Page>() {
                @Override public void onResult(InnerTube.Page page) {
                    InnerTube.Card found = null;
                    for (int i = 0; i < page.shelves.size() && found == null; i++) {
                        List<InnerTube.Card> cards = page.shelves.get(i).cards;
                        for (int j = 0; j < cards.size() && found == null; j++) {
                            InnerTube.Card x = cards.get(j);
                            if (x.kind == InnerTube.MOOD && x.title != null && x.title.trim().equalsIgnoreCase("Decades")
                                    && x.browseId != null) found = x;
                        }
                    }
                    if (found == null) { done.run(); return; }
                    InnerTube.browseAsync(found.browseId, found.params, new YtMusic.Cb<InnerTube.Page>() {
                        @Override public void onResult(InnerTube.Page decades) {
                            if (saveDecades(app, decades)) tell.run();
                            done.run();
                        }
                        @Override public void onError(Exception e) { done.run(); }
                    });
                }
                @Override public void onError(Exception e) { done.run(); }
            });
        }

        // Spotify's mixes, while an account is signed in.
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                boolean changedNow = false;
                try {
                    String before = Prefs.getRaw(app, K_SP, "[]");
                    if (!SpotifyAuth.signedIn(app)) {
                        if (!"[]".equals(before)) { Prefs.putRaw(app, K_SP, "[]"); changedNow = true; }
                    } else {
                        List<SpotifyApi.Playlist> mixes = new ArrayList<SpotifyApi.Playlist>();
                        boolean read = false;
                        try {
                            List<SpotifyApi.Playlist> lib = SpotifyApi.playlists(app);
                            for (int i = 0; i < lib.size(); i++) if (isSpotifyMix(lib.get(i))) mixes.add(lib.get(i));
                            read = true;
                        } catch (Exception ignored) { }
                        try {
                            List<SpotifyApi.Playlist> top = SpotifyApi.topMixes(app);
                            for (int i = 0; i < top.size(); i++) {
                                boolean dup = false;
                                for (int k = 0; k < mixes.size(); k++) if (top.get(i).id.equals(mixes.get(k).id)) dup = true;
                                if (!dup) mixes.add(top.get(i));
                            }
                            read = true;
                        } catch (Exception ignored) { }
                        if (read) {
                            JSONArray out = new JSONArray();
                            for (int i = 0; i < mixes.size(); i++) {
                                SpotifyApi.Playlist p = mixes.get(i);
                                JSONObject o = new JSONObject();
                                o.put("id", p.id);
                                o.put("n", p.name);
                                if (p.owner != null) o.put("o", p.owner);
                                if (p.image != null) o.put("i", p.image);
                                out.put(o);
                            }
                            String next = out.toString();
                            if (!next.equals(before)) { Prefs.putRaw(app, K_SP, next); changedNow = true; }
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (changedNow) UI.post(tell);
                done.run();
            }
        }, "spotify-mixes");
        t.setDaemon(true);
        t.start();
    }

    // ------------------------------------------------------------ what a mix is

    /** A playlist Spotify made for this listener, rather than an editorial one or the listener's own. */
    static boolean isSpotifyMix(SpotifyApi.Playlist p) {
        if (SpotifyApi.LIKED_ID.equals(p.id)) return false;
        if (p.owner == null || !p.owner.equalsIgnoreCase("Spotify")) return false;
        String name = p.name == null ? "" : p.name.trim().toLowerCase(Locale.US);
        if (name.contains("mix")) return true;
        for (int i = 0; i < SPOTIFY_PERSONAL.length; i++) {
            if (name.equals(SPOTIFY_PERSONAL[i]) || name.startsWith(SPOTIFY_PERSONAL[i])) return true;
        }
        return false;
    }

    /** A YouTube Music mix: the account's own (RDTMAK...) or any playlist that calls itself one. */
    static boolean isYouTubeMix(InnerTube.Card c) {
        String id = idOf(c);
        if (id == null) return false;
        if (id.startsWith("RDTMAK")) return true;
        boolean playlist = id.startsWith("RD") || id.startsWith("PL") || id.startsWith("OLAK");
        return playlist && c.title.toLowerCase(Locale.US).contains("mix");
    }

    static boolean isYouTubePlaylist(InnerTube.Card c) {
        String id = idOf(c);
        return id != null && (id.startsWith("PL") || id.startsWith("RD") || id.startsWith("OLAK"));
    }

    /** The kind of mix a title names: without case, spacing, punctuation or a number at its end ("Chill Mix 01" and "Chill Mix 02" are one). */
    static String mixType(String title) {
        String[] parts = title.toLowerCase(Locale.US).split("[^\\p{L}\\p{N}]+");
        List<String> words = new ArrayList<String>();
        for (int i = 0; i < parts.length; i++) if (parts[i].length() > 0) words.add(parts[i]);
        int end = words.size();
        while (end > 0 && allDigits(words.get(end - 1))) end--;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < end; i++) b.append(words.get(i));
        if (b.length() > 0) return b.toString();
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < words.size(); i++) all.append(words.get(i));
        return all.length() > 0 ? all.toString() : title.trim().toLowerCase(Locale.US);
    }

    private static boolean allDigits(String w) {
        for (int i = 0; i < w.length(); i++) if (!Character.isDigit(w.charAt(i))) return false;
        return true;
    }

    private static boolean isSleepTime() {
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        return m >= 21 * 60 + 30 || m <= 4 * 60;
    }

    private static boolean sleepMix(Item it) {
        return it.title != null && it.title.toLowerCase(Locale.US).contains("sleep");
    }

    // ------------------------------------------------------------ the deal

    private static List<JSONObject> read(Context c, String k) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        try {
            JSONArray a = new JSONArray(Prefs.getRaw(c, k, "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getJSONObject(i));
        } catch (Exception ignored) { }
        return out;
    }

    private static Item spotifyItem(JSONObject o) {
        Item it = new Item();
        it.type = Item.SPOTIFY;
        it.key = o.optString("id");
        it.title = o.optString("n");
        it.sub = "Playlist";
        String image = o.optString("i", "");
        if (image.length() > 0) {
            Song pic = new Song();
            pic.remote = true;
            pic.videoId = "spcover:" + Integer.toHexString(image.hashCode());
            pic.id = Song.idFor(pic.videoId);
            pic.thumbUrl = image;
            it.art = pic;
        }
        return it;
    }

    /** The Mixes page as it is dealt now, from what the two accounts gave last. */
    public static List<Item> deal(Context c, int limit) {
        YtStore.init(c);
        boolean sleep = isSleepTime();
        List<Item> yt = new ArrayList<Item>(), community = new ArrayList<Item>(), trending = new ArrayList<Item>();
        List<Item> decades = new ArrayList<Item>(), sp = new ArrayList<Item>();
        Set<String> namedNow = new HashSet<String>();

        List<JSONObject> saved = read(c, K_YT);
        for (int i = 0; i < saved.size(); i++) {
            InnerTube.Card card = card(saved.get(i));
            String g = saved.get(i).optString("g", "yt");
            if (!playlistCard(card)) continue;
            Item it = YtStore.cardItem(card);
            if (it == null) continue;
            if (g.equals("cm") || g.equals("tr")) {
                namedNow.add(key(it));
                if (!isYouTubePlaylist(card) || (!sleep && sleepMix(it))) continue;
                (g.equals("cm") ? community : trending).add(it);
            } else {
                if (!isYouTubeMix(card) || (!sleep && sleepMix(it))) continue;
                yt.add(it);
            }
        }
        // Before Home has been read once, what the feed cache holds stands in.
        if (yt.isEmpty() && community.isEmpty()) {
            List<Item> early = YtStore.mixItems(c, 60);
            for (int i = 0; i < early.size(); i++) if (sleep || !sleepMix(early.get(i))) yt.add(early.get(i));
        }
        List<JSONObject> dec = read(c, K_DEC);
        for (int i = 0; i < dec.size(); i++) {
            InnerTube.Card card = card(dec.get(i));
            if (!playlistCard(card) || !isYouTubePlaylist(card)) continue;
            Item it = YtStore.cardItem(card);
            if (it != null && (sleep || !sleepMix(it))) decades.add(it);
        }
        if (SpotifyAuth.signedIn(c)) {
            List<JSONObject> s = read(c, K_SP);
            for (int i = 0; i < s.size(); i++) {
                Item it = spotifyItem(s.get(i));
                if (it.key.length() > 0 && it.title.length() > 0 && (sleep || !sleepMix(it))) sp.add(it);
            }
        }
        synchronized (named) {
            named.clear();
            named.addAll(namedNow);
        }
        yt.addAll(community);
        return pick(yt, sp, new Random(SEED), limit, trending, decades, DECADES_LIMIT);
    }

    /**
     * Up to [limit] mixes: each source shuffled, then taken from in turn (which of the two leads is chosen at random),
     * the decades' playlists taking their turn too until [decadesLimit] are dealt; duplicates and a second mix of a
     * kind already dealt go; the filler is only dealt from once both sources have run out.
     */
    static List<Item> pick(List<Item> youTube, List<Item> spotify, Random random, int limit,
                           List<Item> filler, List<Item> decades, int decadesLimit) {
        List<Item> yt = distinct(youTube);
        Collections.shuffle(yt, random);
        List<Item> sp = distinct(spotify);
        Collections.shuffle(sp, random);
        final List<Item> dealt = new ArrayList<Item>();
        final Set<String> ids = new HashSet<String>();
        final Set<String> types = new HashSet<String>();
        List<List<Item>> sources = new ArrayList<List<Item>>();
        if (random.nextBoolean()) { sources.add(yt); sources.add(sp); } else { sources.add(sp); sources.add(yt); }

        List<Item> dec = decadesLimit > 0 ? distinct(decades) : new ArrayList<Item>();
        Collections.shuffle(dec, random);
        Iterator<Item> byDecade = dec.iterator();
        int decadesTurn = byDecade.hasNext() ? random.nextInt(sources.size() + 1) : -1;
        int decadesDealt = 0;
        int i = 0;
        while (dealt.size() < limit && (i < Math.max(yt.size(), sp.size()) || (decadesDealt < decadesLimit && byDecade.hasNext()))) {
            for (int turn = 0; turn <= sources.size(); turn++) {
                if (turn == decadesTurn) {
                    // One of the decades' playlists, passing over any already on the page; a turn is not lost to those.
                    while (dealt.size() < limit && decadesDealt < decadesLimit && byDecade.hasNext()) {
                        Item item = byDecade.next();
                        if (fresh(item, ids, types)) { dealt.add(item); decadesDealt++; break; }
                    }
                }
                if (turn >= sources.size()) continue;
                List<Item> src = sources.get(turn);
                if (i >= src.size()) continue;
                Item item = src.get(i);
                if (dealt.size() < limit && fresh(item, ids, types)) dealt.add(item);
            }
            i++;
        }
        List<Item> rest = distinct(filler);
        Collections.shuffle(rest, random);
        for (int k = 0; k < rest.size() && dealt.size() < limit; k++) {
            if (fresh(rest.get(k), ids, types)) dealt.add(rest.get(k));
        }
        return dealt;
    }

    private static boolean fresh(Item item, Set<String> ids, Set<String> types) {
        String type = mixType(item.title == null ? "" : item.title);
        String k = key(item);
        if (ids.contains(k) || types.contains(type)) return false;
        ids.add(k);
        types.add(type);
        return true;
    }

    private static List<Item> distinct(List<Item> in) {
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < in.size(); i++) if (seen.add(key(in.get(i)))) out.add(in.get(i));
        return out;
    }
}
