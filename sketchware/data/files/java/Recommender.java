package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The three shelves on Home, and the taste-based ordering of the rest of Home's feed:
 *
 *  - Artists you should know: artists close to what the person likes that they have not met yet.
 *  - More of what you love:   songs by the artists they like, in the style they keep coming back to.
 *  - Especially for you:      albums from the sub-styles their own history leans towards.
 *
 * Everything is anchored on the person's taste (Taste), learned on the device from what they search for,
 * open and play. A search term can still stand in for it (the shelves take a query), and a brand new
 * profile borrows a hint from the feed itself. Each shelf is its own job so the first one that is ready
 * shows without waiting for the others.
 *
 * personalize() and rankChips() then re-order what YouTube Music sent for Home (suggestions, videos,
 * music) so the shelves, and the cards inside them, that match the person's taste come first.
 */
public class Recommender {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    /** "Fans might also like" for an artist, kept so the two shelves that need it ask once. */
    private static final Map<String, List<YtMusic.Entity>> RELATED = Collections.synchronizedMap(new HashMap<String, List<YtMusic.Entity>>());

    private static final int ARTISTS_MAX = 10, SONGS_MAX = 8, ALBUMS_MAX = 8;

    private static <T> void async(final Callable<T> job, final YtMusic.Cb<T> cb) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    final T v = job.call();
                    UI.post(new Runnable() { @Override public void run() { cb.onResult(v); } });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { cb.onError(e); } });
                }
            }
        });
    }

    /** [r] is the result list the person is looking at (null on the empty search page). */
    public static void artistsAsync(final Context c, final String q, final YtMusic.AllResult r, YtMusic.Cb<List<YtMusic.Entity>> cb) {
        async(new Callable<List<YtMusic.Entity>>() {
            @Override public List<YtMusic.Entity> call() throws Exception { return artists(c, q, r); }
        }, cb);
    }

    public static void lovedAsync(final Context c, final String q, final YtMusic.AllResult r, YtMusic.Cb<List<Song>> cb) {
        async(new Callable<List<Song>>() {
            @Override public List<Song> call() throws Exception { return loved(c, q, r); }
        }, cb);
    }

    public static void forYouAsync(final Context c, final String q, final YtMusic.AllResult r, YtMusic.Cb<List<YtMusic.Entity>> cb) {
        async(new Callable<List<YtMusic.Entity>>() {
            @Override public List<YtMusic.Entity> call() throws Exception { return forYou(c, q, r); }
        }, cb);
    }

    // ------------------------------------------------------------ the search the shelves hang on

    /** What the shelves are about: the search itself, or the person's top two words when nothing was typed. */
    private static String base(Context c, String q) {
        if (q != null && q.trim().length() > 0) return q.trim();
        // Connected to Spotify: Home is about the artists of their own library, taking turns through the day.
        if (SpotifyTaste.ready(c)) {
            String a = SpotifyTaste.homeArtist(c);
            if (a.length() > 0) return a;
        }
        List<String> top = Taste.topTerms(c, 2);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < top.size(); i++) { if (i > 0) sb.append(' '); sb.append(top.get(i)); }
        return sb.toString();
    }

    private static void fail(Exception e) { android.util.Log.w("DialRec", "source failed: " + e); }

    private static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.US).trim(); }

    // ------------------------------------------------------------ Artists you should know

    static List<YtMusic.Entity> artists(Context c, String q, YtMusic.AllResult r) throws Exception {
        String base = base(c, q);
        List<YtMusic.Entity> out = new ArrayList<YtMusic.Entity>();
        if (base.length() == 0) return out;

        // The top artists of the search are already on screen above this shelf.
        Set<String> skip = new HashSet<String>();
        if (r != null) for (int i = 0; i < r.artists.size() && i < 3; i++) skip.add(lower(r.artists.get(i).name));

        List<List<YtMusic.Entity>> sources = new ArrayList<List<YtMusic.Entity>>();
        YtMusic.Entity seed = seed(c, q, r);
        if (seed != null) {
            try { sources.add(related(seed)); } catch (Exception ignored) { fail(ignored); }
        }
        // On Home with a Spotify library: the neighbours of three more of their favourite artists, not only one.
        if ((q == null || q.trim().length() == 0) && SpotifyTaste.ready(c)) {
            List<String> favs = SpotifyTaste.artists(c, 5);
            int added = 0;
            for (int i = 0; i < favs.size() && added < 3; i++) {
                if (lower(favs.get(i)).equals(lower(base))) continue;
                try {
                    List<YtMusic.Entity> found = YtMusic.artists(favs.get(i));
                    if (found.isEmpty()) continue;
                    sources.add(related(found.get(0)));
                    added++;
                } catch (Exception ignored) { fail(ignored); }
            }
        }
        List<String> styles = Taste.relatedStyles(c, base);
        for (int i = 0; i < styles.size() && i < 2; i++) {
            try { sources.add(YtMusic.artists(styles.get(i))); } catch (Exception ignored) { fail(ignored); }
        }
        try {
            List<YtMusic.Entity> plain = YtMusic.artists(base);
            sources.add(plain.size() > 3 ? new ArrayList<YtMusic.Entity>(plain.subList(3, plain.size())) : plain);
        } catch (Exception ignored) { fail(ignored); }
        if (styles.isEmpty()) {
            try { sources.add(YtMusic.artists("artists like " + base)); } catch (Exception ignored) { fail(ignored); }
        }

        Set<String> seen = new HashSet<String>();
        List<YtMusic.Entity> merged = interleave(sources);
        // Artists the person has never searched, opened or played come first: that is what "should know" means.
        for (int pass = 0; pass < 2 && out.size() < ARTISTS_MAX; pass++) {
            for (int i = 0; i < merged.size() && out.size() < ARTISTS_MAX; i++) {
                YtMusic.Entity e = merged.get(i);
                String key = lower(e.name);
                if (key.length() == 0 || skip.contains(key) || seen.contains(key)) continue;
                boolean known = Taste.knows(c, e.name);
                if (pass == 0 && known) continue;
                if (pass == 1 && !known) continue;
                seen.add(key);
                out.add(e);
            }
        }
        return out;
    }

    /** The artist the search is closest to, whose neighbours make the best suggestions. */
    private static YtMusic.Entity seed(Context c, String q, YtMusic.AllResult r) {
        if (r != null && !r.artists.isEmpty()) return r.artists.get(0);
        List<Taste.Entry> fav = Taste.artistsFor(c, q, 1);
        if (fav.isEmpty()) return null;
        Taste.Entry f = fav.get(0);
        if (f.url == null || f.url.length() == 0) {
            try {
                List<YtMusic.Entity> found = YtMusic.artists(f.name);
                return found.isEmpty() ? null : found.get(0);
            } catch (Exception e) { fail(e); return null; }
        }
        YtMusic.Entity e = new YtMusic.Entity();
        e.kind = YtMusic.Entity.ARTIST;
        e.name = f.name; e.url = f.url; e.thumb = f.thumb; e.sub = "Artist";
        return e;
    }

    /** Names of artists like [name]. Blocking. */
    static List<String> alike(String name) throws Exception {
        List<String> out = new ArrayList<String>();
        List<YtMusic.Entity> found = YtMusic.artists(name);
        if (found.isEmpty()) return out;
        for (YtMusic.Entity e : related(found.get(0))) out.add(e.name);
        return out;
    }

    /** YouTube Music's own "Fans might also like" shelf on the artist's page. */
    private static List<YtMusic.Entity> related(YtMusic.Entity seed) throws Exception {
        if (seed == null || seed.url == null) return new ArrayList<YtMusic.Entity>();
        List<YtMusic.Entity> cached = RELATED.get(seed.url);
        if (cached != null) return cached;
        List<YtMusic.Entity> out = new ArrayList<YtMusic.Entity>();
        String id = seed.url.substring(seed.url.lastIndexOf('/') + 1);
        int q = id.indexOf('?');
        if (q > 0) id = id.substring(0, q);
        if (id.length() == 0) return out;
        InnerTube.Page p = InnerTube.browse(id, null);
        for (int i = 0; i < p.shelves.size() && out.isEmpty(); i++) {
            InnerTube.Shelf s = p.shelves.get(i);
            String t = lower(s.title);
            if (!(t.contains("like") || t.contains("similar") || t.contains("fans"))) continue;
            for (int k = 0; k < s.cards.size(); k++) {
                InnerTube.Card cd = s.cards.get(k);
                if (cd.kind != InnerTube.ARTIST || cd.browseId == null || cd.title == null) continue;
                if (lower(cd.title).equals(lower(seed.name))) continue;
                YtMusic.Entity e = new YtMusic.Entity();
                e.kind = YtMusic.Entity.ARTIST;
                e.name = cd.title;
                e.url = "https://www.youtube.com/channel/" + cd.browseId;
                e.thumb = cd.thumb;
                e.sub = cd.sub != null && cd.sub.length() > 0 ? cd.sub : "Artist";
                out.add(e);
            }
        }
        RELATED.put(seed.url, out);
        return out;
    }

    // ------------------------------------------------------------ More of what you love

    static List<Song> loved(Context c, String q, YtMusic.AllResult r) throws Exception {
        String base = base(c, q);
        List<Song> out = new ArrayList<Song>();
        if (base.length() == 0) return out;

        Set<String> seen = new HashSet<String>();
        if (r != null) for (int i = 0; i < r.songs.size(); i++) if (r.songs.get(i).videoId != null) seen.add(r.songs.get(i).videoId);

        List<List<Song>> sources = new ArrayList<List<Song>>();
        // 1. The artists the person likes that belong to this kind of search: their songs, not other people's.
        boolean library = (q == null || q.trim().length() == 0) && SpotifyTaste.ready(c);
        List<Taste.Entry> fav = Taste.artistsFor(c, q, library ? 4 : 2);
        for (int i = 0; i < fav.size(); i++) {
            String name = fav.get(i).name;
            try {
                List<Song> all = YtMusic.songs(name);
                List<Song> mine = new ArrayList<Song>();
                for (int k = 0; k < all.size(); k++) {
                    String a = lower(all.get(k).artist);
                    if (a.length() > 0 && a.contains(lower(name))) mine.add(all.get(k));
                }
                sources.add(mine);
            } catch (Exception ignored) { fail(ignored); }
        }
        // 2. The search crossed with the word they like most besides it ("metal" + "instrumental").
        List<String> baseToks = Taste.tokens(base);
        List<String> top = Taste.topTerms(c, 4);
        for (int i = 0; i < top.size(); i++) {
            if (baseToks.contains(top.get(i))) continue;
            try { sources.add(YtMusic.songs(base + " " + top.get(i))); } catch (Exception ignored) { fail(ignored); }
            break;
        }
        // 3. The style closest to their history, or the search itself when it names no genre.
        List<String> styles = Taste.relatedStyles(c, base);
        try { sources.add(YtMusic.songs(styles.isEmpty() ? base + " best songs" : styles.get(0))); } catch (Exception ignored) { fail(ignored); }

        List<Song> merged = interleave(sources);
        for (int i = 0; i < merged.size() && out.size() < SONGS_MAX; i++) {
            Song s = merged.get(i);
            if (s.videoId == null || seen.contains(s.videoId)) continue;
            seen.add(s.videoId);
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------ Especially for you

    static List<YtMusic.Entity> forYou(Context c, String q, YtMusic.AllResult r) throws Exception {
        String base = base(c, q);
        List<YtMusic.Entity> out = new ArrayList<YtMusic.Entity>();
        if (base.length() == 0) return out;

        Set<String> seen = new HashSet<String>();
        if (r != null) for (int i = 0; i < r.albums.size(); i++) seen.add(albumKey(r.albums.get(i)));

        List<List<YtMusic.Entity>> sources = new ArrayList<List<YtMusic.Entity>>();
        List<String> styles = Taste.relatedStyles(c, base);
        if (!styles.isEmpty()) {
            // A genre: the sub-styles their history leans towards, skipping the one "More of what you love" used.
            for (int i = 1; i < styles.size() && i <= 3; i++) {
                try { sources.add(YtMusic.albums(styles.get(i))); } catch (Exception ignored) { fail(ignored); }
            }
            if (styles.size() == 1) {
                try { sources.add(YtMusic.albums(styles.get(0))); } catch (Exception ignored) { fail(ignored); }
            }
        } else {
            // An artist or a song: albums of the artists next to it.
            YtMusic.Entity seed = seed(c, q, r);
            List<YtMusic.Entity> near = new ArrayList<YtMusic.Entity>();
            try { near = related(seed); } catch (Exception ignored) { fail(ignored); }
            for (int i = 0; i < near.size() && i < 3; i++) {
                final String name = near.get(i).name;
                try {
                    List<YtMusic.Entity> all = YtMusic.albums(name);
                    List<YtMusic.Entity> mine = new ArrayList<YtMusic.Entity>();
                    for (int k = 0; k < all.size(); k++) if (lower(all.get(k).sub).contains(lower(name))) mine.add(all.get(k));
                    sources.add(mine);
                } catch (Exception ignored) { fail(ignored); }
            }
        }
        // Whatever the search itself still has beyond the albums already shown above.
        try {
            List<YtMusic.Entity> plain = YtMusic.albums(base);
            sources.add(plain.size() > 6 ? new ArrayList<YtMusic.Entity>(plain.subList(6, plain.size())) : plain);
        } catch (Exception ignored) { fail(ignored); }

        List<YtMusic.Entity> merged = interleave(sources);
        for (int i = 0; i < merged.size() && out.size() < ALBUMS_MAX; i++) {
            YtMusic.Entity e = merged.get(i);
            String key = albumKey(e);
            if (seen.contains(key)) continue;
            seen.add(key);
            out.add(e);
        }
        return out;
    }

    private static String albumKey(YtMusic.Entity e) {
        return lower(e.name) + "|" + lower(e.sub);
    }

    // ------------------------------------------------------------ Home: shelves from the results above

    private static final String ARTISTS_TITLE = "Artists you should know";
    private static final String LOVED_TITLE = "More of what you love";
    private static final String FOR_YOU_TITLE = "Especially for you";

    public static InnerTube.Shelf artistsShelf(List<YtMusic.Entity> l) {
        InnerTube.Shelf s = new InnerTube.Shelf();
        s.title = ARTISTS_TITLE;
        s.strap = "Close to what you play";
        for (int i = 0; i < l.size(); i++) {
            YtMusic.Entity e = l.get(i);
            InnerTube.Card c = new InnerTube.Card();
            c.kind = InnerTube.ARTIST;
            c.title = e.name;
            c.sub = e.sub == null || e.sub.length() == 0 ? "Artist" : e.sub;
            c.thumb = e.thumb;
            c.entity = e;
            c.browseId = channelId(e.url);
            s.cards.add(c);
        }
        return s;
    }

    public static InnerTube.Shelf lovedShelf(List<Song> l) {
        InnerTube.Shelf s = new InnerTube.Shelf();
        s.title = LOVED_TITLE;
        s.strap = "In the style you keep coming back to";
        s.style = InnerTube.STYLE_LIST;
        for (int i = 0; i < l.size(); i++) {
            Song g = l.get(i);
            InnerTube.Card c = new InnerTube.Card();
            c.kind = InnerTube.SONG;
            c.title = g.title;
            c.sub = g.artist;
            c.thumb = g.thumbUrl;
            c.videoId = g.videoId;
            c.song = g;
            s.cards.add(c);
        }
        return s;
    }

    public static InnerTube.Shelf forYouShelf(List<YtMusic.Entity> l) {
        InnerTube.Shelf s = new InnerTube.Shelf();
        s.title = FOR_YOU_TITLE;
        s.strap = "Albums picked from your own listening";
        for (int i = 0; i < l.size(); i++) {
            YtMusic.Entity e = l.get(i);
            InnerTube.Card c = new InnerTube.Card();
            c.kind = InnerTube.ALBUM;
            c.title = e.name;
            c.sub = e.sub;
            c.thumb = e.thumb;
            c.entity = e;
            s.cards.add(c);
        }
        return s;
    }

    private static String channelId(String url) {
        if (url == null) return null;
        String id = url.substring(url.lastIndexOf('/') + 1);
        int q = id.indexOf('?');
        return q > 0 ? id.substring(0, q) : id;
    }

    /**
     * What to anchor the shelves on while the person has no history yet: the first artist Home itself
     * offers (YouTube Music's feed already follows the signed-in account). Empty once Taste has something.
     */
    public static String feedHint(Context c, List<InnerTube.Shelf> shelves) {
        if (!Taste.isEmpty(c) || shelves == null) return "";
        for (int i = 0; i < shelves.size(); i++) {
            InnerTube.Shelf sh = shelves.get(i);
            if (sh == null || sh.cards == null) continue;
            for (int k = 0; k < sh.cards.size(); k++) {
                InnerTube.Card cd = sh.cards.get(k);
                if (cd.kind == InnerTube.ARTIST && cd.title != null && cd.title.trim().length() > 0) return cd.title.trim();
            }
        }
        for (int i = 0; i < shelves.size(); i++) {
            InnerTube.Shelf sh = shelves.get(i);
            if (sh == null || sh.cards == null) continue;
            for (int k = 0; k < sh.cards.size(); k++) {
                InnerTube.Card cd = sh.cards.get(k);
                if (cd.kind != InnerTube.SONG || cd.sub == null) continue;
                String[] parts = cd.sub.split(" \u2022 ");
                for (int j = 0; j < parts.length; j++) {
                    String t = parts[j].trim();
                    String l = lower(t);
                    if (t.length() == 0 || l.equals("song") || l.equals("video") || l.equals("single") || l.equals("ep")
                            || l.equals("album") || l.endsWith("views") || l.endsWith("plays")) continue;
                    return t;
                }
            }
        }
        return "";
    }

    // ------------------------------------------------------------ Home: the feed, ordered by taste

    /**
     * Puts what the person is most likely to want first, for every kind of shelf Home gets (suggestions,
     * videos, music): inside each shelf the cards that match their taste move forward, and the shelves
     * that match best move up. Nothing is dropped, and what matches nothing keeps the order YouTube Music
     * gave it. With [pinFirst] the first shelf (Home's tall Top Picks row) stays first.
     */
    public static void personalize(Context c, List<InnerTube.Shelf> shelves, boolean pinFirst) {
        if (shelves == null || shelves.isEmpty()) return;
        final Taste.Profile p = Taste.profile(c);
        if (p.isEmpty()) return;

        final Map<InnerTube.Shelf, Double> score = new HashMap<InnerTube.Shelf, Double>();
        final List<Integer> slots = new ArrayList<Integer>();
        for (int i = 0; i < shelves.size(); i++) {
            InnerTube.Shelf sh = shelves.get(i);
            if (sh == null || sh.cards == null || sh.cards.isEmpty()) continue;
            if (sh.style != InnerTube.STYLE_CAROUSEL && sh.style != InnerTube.STYLE_LIST) continue;
            double top = rankCards(p, sh.cards);
            double titled = p.score(sh.title);
            score.put(sh, Double.valueOf(titled * 2d + top));
            if (!(pinFirst && i == 0)) slots.add(Integer.valueOf(i));
        }
        if (slots.size() < 2) return;

        final List<InnerTube.Shelf> picked = new ArrayList<InnerTube.Shelf>();
        for (int i = 0; i < slots.size(); i++) picked.add(shelves.get(slots.get(i).intValue()));
        Collections.sort(picked, new java.util.Comparator<InnerTube.Shelf>() {
            @Override public int compare(InnerTube.Shelf a, InnerTube.Shelf b) {
                return Double.compare(score.get(b).doubleValue(), score.get(a).doubleValue());
            }
        });
        for (int i = 0; i < slots.size(); i++) shelves.set(slots.get(i).intValue(), picked.get(i));
    }

    /** Orders the cards of one shelf by how well they fit; returns the mean of the best three scores. */
    private static double rankCards(final Taste.Profile p, List<InnerTube.Card> cards) {
        final Map<InnerTube.Card, Double> s = new HashMap<InnerTube.Card, Double>();
        List<Double> all = new ArrayList<Double>();
        for (int i = 0; i < cards.size(); i++) {
            InnerTube.Card cd = cards.get(i);
            double v = p.score((cd.title == null ? "" : cd.title) + " " + (cd.sub == null ? "" : cd.sub));
            s.put(cd, Double.valueOf(v));
            all.add(Double.valueOf(v));
        }
        List<InnerTube.Card> sorted = new ArrayList<InnerTube.Card>(cards);
        Collections.sort(sorted, new java.util.Comparator<InnerTube.Card>() {
            @Override public int compare(InnerTube.Card a, InnerTube.Card b) {
                return Double.compare(s.get(b).doubleValue(), s.get(a).doubleValue());
            }
        });
        cards.clear();
        cards.addAll(sorted);
        Collections.sort(all, Collections.reverseOrder());
        double sum = 0;
        int n = Math.min(3, all.size());
        for (int i = 0; i < n; i++) sum += all.get(i).doubleValue();
        return n == 0 ? 0 : sum / n;
    }

    /** Home's category pills: the ones that match what the person listens to come first. */
    public static void rankChips(Context c, List<InnerTube.Card> chips) {
        if (chips == null || chips.size() < 2) return;
        final Taste.Profile p = Taste.profile(c);
        if (p.isEmpty()) return;
        final Map<InnerTube.Card, Double> s = new HashMap<InnerTube.Card, Double>();
        for (int i = 0; i < chips.size(); i++) s.put(chips.get(i), Double.valueOf(p.score(chips.get(i).title)));
        List<InnerTube.Card> sorted = new ArrayList<InnerTube.Card>(chips);
        Collections.sort(sorted, new java.util.Comparator<InnerTube.Card>() {
            @Override public int compare(InnerTube.Card a, InnerTube.Card b) {
                return Double.compare(s.get(b).doubleValue(), s.get(a).doubleValue());
            }
        });
        chips.clear();
        chips.addAll(sorted);
    }

    // ------------------------------------------------------------ helpers

    /** Takes one from each list in turn, so no single source fills the whole shelf. */
    private static <T> List<T> interleave(List<List<T>> sources) {
        List<T> out = new ArrayList<T>();
        for (int round = 0; ; round++) {
            boolean any = false;
            for (int i = 0; i < sources.size(); i++) {
                List<T> l = sources.get(i);
                if (round < l.size()) { out.add(l.get(round)); any = true; }
            }
            if (!any) break;
        }
        return out;
    }
}
