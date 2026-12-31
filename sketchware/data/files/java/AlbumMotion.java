package com.my.dial;

import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An album's moving sleeve and Apple's own note on it, the way the original reads them (AppleMusicCanvas.searchAlbum):
 * Apple Music's catalog API, asked with `extend=editorialVideo` for albums, returns an HLS loop for the releases that
 * have one and the editorial note that Apple Music's album page prints under the tracks.
 *
 * The API wants a bearer token. It is the read-only one the web player mints for anonymous visitors, so it is read the
 * way the browser gets it (the web player's page, its script bundle, the JWT inside it) and held until shortly before
 * it expires. A search will return a plausible wrong album for almost anything, so every hit is scored: the artist
 * has to match, compilations and playlists are dropped, and what does not clear the bar is ignored. A wrong sleeve is
 * worse than none.
 *
 * Answers, misses included, are remembered for the process; a network or token failure is not. Never throws.
 */
public final class AlbumMotion {
    private AlbumMotion() { }

    /** [video] is the loop (HLS), [alt] another rendition of it to retry with, [notes] Apple's text. Any may be null. */
    public static final class Info {
        public String video, alt, notes;
        /** The portrait loop (3:4), where Apple has one: what the lock screen fills itself with. */
        public String tall;
        /** The catalog's id of the matched album, and Apple Music's "You might also like" for it (may be empty). */
        public String id;
        public List<Rel> related = new ArrayList<Rel>();
        boolean empty() { return video == null && notes == null && related.isEmpty(); }
    }

    /** One album of Apple's "You might also like" shelf. */
    public static final class Rel {
        public String id, name, artist, art, year;
    }

    public interface Cb { void onInfo(Info info); }

    /** Told as soon as the loop is known, before the slower "You might also like" requests. */
    public interface Early { void onVideo(String video, String alt); }

    /** Fetches the token ahead of the first lookup, which would otherwise wait for it. */
    public static void warm() {
        POOL.execute(new Runnable() { @Override public void run() { token(); } });
    }

    private static final String AMP = "https://amp-api.music.apple.com/v1/catalog";
    private static final String WEB_PLAYER = "https://music.apple.com/us/browse";
    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36";
    private static final int MIN_SCORE = 12;
    private static final long TOKEN_RETRY_MS = 30L * 60L * 1000L;
    private static final int BODY_LIMIT = 16 * 1024 * 1024;

    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final ConcurrentHashMap<String, Info> KNOWN = new ConcurrentHashMap<String, Info>();
    private static final Info NONE = new Info();

    private static String cachedToken;
    private static long tokenExpiresAt, retryTokenAfter;
    private static final Set<String> REJECTED = new HashSet<String>();

    /** Looks the album up; [cb] runs on the UI thread, with null when there is nothing. */
    public static void find(final String album, final String artist, final Cb cb) {
        find(album, artist, null, cb);
    }

    public static void find(final String album, final String artist, final Early early, final Cb cb) {
        final String key = ArtistPhotos.matchKey(album) + "|" + ArtistPhotos.matchKey(artist);
        if (ArtistPhotos.matchKey(album).length() == 0 || ArtistPhotos.matchKey(artist).length() == 0) { cb.onInfo(null); return; }
        Info hit = KNOWN.get(key);
        if (hit != null) { cb.onInfo(hit == NONE ? null : hit); return; }
        MotionLog.add("album '" + album + "' by " + artist + ": looking up");
        POOL.execute(new Runnable() {
            @Override public void run() {
                Info found = null;
                boolean failed = false;
                try {
                    found = lookup(album, artist, early);
                    if (found == null) found = NONE;
                } catch (Throwable e) {
                    failed = true;
                }
                if (!failed) KNOWN.put(key, found);
                final Info out = found == null || found == NONE ? null : found;
                UI.post(new Runnable() { @Override public void run() { cb.onInfo(out); } });
            }
        });
    }

    // ------------------------------------------------------------ the search

    private static Info lookup(String album, String artist, Early early) throws Exception {
        String bearer = token();
        if (bearer == null) throw new Exception("no token");
        String term = album.toLowerCase(Locale.ROOT).contains(artist.toLowerCase(Locale.ROOT)) ? album : artist + " " + album;
        String store = AppSettings.gl().toLowerCase(Locale.ROOT);
        String clean = album.replaceAll("\\s*[\\(\\[].*?[\\)\\]]", "").replaceAll("(?i)\\s*-\\s*(single|ep)\\s*$", "").trim();
        Info got = search(store, term, album, artist, bearer, early);
        if (got == null && clean.length() > 0 && !clean.equals(album)) got = search(store, artist + " " + clean, album, artist, bearer, early);
        if (got == null && !store.equals("us")) got = search("us", term, album, artist, bearer, early);
        return got;
    }

    private static Info search(String store, String term, String album, String artist, String bearer, final Early early) throws Exception {
        String url = AMP + "/" + store + "/search?term=" + URLEncoder.encode(term, "UTF-8")
                + "&types=albums&limit=10&extend=editorialVideo";
        String body = authGet(url, bearer);
        if (body == null) throw new Exception("search failed");
        JSONObject root = new JSONObject(body);
        JSONObject albums = root.optJSONObject("results") == null ? null : root.optJSONObject("results").optJSONObject("albums");
        JSONArray data = albums == null ? null : albums.optJSONArray("data");
        if (data == null) return null;

        final List<Object[]> ranked = new ArrayList<Object[]>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject rec = data.optJSONObject(i);
            if (rec == null) continue;
            Integer sc = score(rec, album, artist);
            if (sc != null && sc >= MIN_SCORE) ranked.add(new Object[]{sc, rec});
        }
        Collections.sort(ranked, new Comparator<Object[]>() {
            @Override public int compare(Object[] a, Object[] b) { return ((Integer) b[0]).compareTo((Integer) a[0]); }
        });
        MotionLog.add("  album search " + store + " '" + album + "': " + data.length() + " hits, " + ranked.size() + " matched");
        Info out = new Info();
        for (int i = 0; i < ranked.size(); i++) {
            JSONObject attrs = ((JSONObject) ranked.get(i)[1]).optJSONObject("attributes");
            if (attrs == null) continue;
            if (out.notes == null) out.notes = notesOf(attrs);
            if (out.video == null) {
                JSONObject ev = attrs.optJSONObject("editorialVideo");
                if (ev != null) {
                    String square = link(ev, "motionDetailSquare", "motionSquareVideo1x1");
                    String raw = link(ev, "motionDetailRaw", null);
                    String tall = link(ev, "motionDetailTall", "motionTallVideo3x4");
                    String primary = square != null ? square : raw != null ? raw : tall;
                    if (primary != null) {
                        out.video = primary;
                        out.tall = tall;
                        String[] opts = {square, raw, tall};
                        for (int k = 0; k < opts.length; k++) if (opts[k] != null && !opts[k].equals(primary)) { out.alt = opts[k]; break; }
                    }
                }
            }
            if (out.notes != null && out.video != null) break;
        }
        if (early != null && out.video != null) {
            final String video = out.video, alt = out.alt;
            UI.post(new Runnable() { @Override public void run() { early.onVideo(video, alt); } });
        }
        if (!ranked.isEmpty()) {
            String id = ((JSONObject) ranked.get(0)[1]).optString("id", "");
            if (id.length() > 0) {
                out.id = id;
                // the user's shop may not carry the shelf (Iraq's does not), so the US shop is asked as well
                String[] shops = store.equals("us") ? new String[]{"us"} : new String[]{store, "us"};
                for (int k = 0; k < shops.length && out.related.isEmpty(); k++) {
                    try { out.related = related(shops[k], id, bearer); } catch (Throwable t) { MotionLog.add("  related " + shops[k] + " failed: " + t); }
                }
            }
        }
        MotionLog.add("  album '" + album + "': " + (out.video != null ? "has a loop" : "no loop") + ", " + (out.notes != null ? "has a note" : "no note")
                + ", " + out.related.size() + " related");
        return out.empty() ? null : out;
    }

    /**
     * The albums Apple Music's own album page lists under "You might also like": the catalog's `related-albums` view of
     * the album. Empty when Apple has none; throws on a network failure.
     */
    private static List<Rel> related(String store, String albumId, String bearer) throws Exception {
        // 1. the album's own `related-albums` view, asked for as an endpoint and then as a view of the album
        String body = authGet(AMP + "/" + store + "/albums/" + albumId + "/view/related-albums?limit=12", bearer);
        if (body == null) throw new Exception("related failed");
        JSONObject root = new JSONObject(body);
        List<Rel> out = parseAlbums(root.optJSONArray("data"), albumId);
        MotionLog.add("  related " + store + " " + albumId + " view endpoint: " + out.size() + (out.isEmpty() ? " " + snippet(body) : ""));
        if (!out.isEmpty()) return out;
        body = authGet(AMP + "/" + store + "/albums/" + albumId + "?views=related-albums", bearer);
        if (body == null) throw new Exception("related failed");
        root = new JSONObject(body);
        JSONArray data = root.optJSONArray("data");
        JSONObject rec = data == null || data.length() == 0 ? null : data.optJSONObject(0);
        JSONObject views = rec == null ? null : rec.optJSONObject("views");
        JSONObject view = views == null ? null : views.optJSONObject("related-albums");
        out = parseAlbums(view == null ? null : view.optJSONArray("data"), albumId);
        MotionLog.add("  related " + store + " " + albumId + " views param: " + out.size());
        if (!out.isEmpty()) return out;
        // 2. Apple does not list any: the albums of the artists Apple calls similar to this album's artist
        body = authGet(AMP + "/" + store + "/albums/" + albumId + "/artists", bearer);
        if (body == null) throw new Exception("related failed");
        data = new JSONObject(body).optJSONArray("data");
        String artistId = data == null || data.length() == 0 ? "" : data.optJSONObject(0).optString("id", "");
        if (artistId.length() == 0) return out;
        body = authGet(AMP + "/" + store + "/artists/" + artistId + "/view/similar-artists?limit=8", bearer);
        if (body == null) throw new Exception("related failed");
        JSONArray similar = new JSONObject(body).optJSONArray("data");
        MotionLog.add("  similar artists of " + artistId + ": " + (similar == null ? 0 : similar.length()));
        Set<String> seen = new HashSet<String>();
        for (int i = 0; similar != null && i < similar.length() && out.size() < 10; i++) {
            JSONObject sa = similar.optJSONObject(i);
            String sid = sa == null ? "" : sa.optString("id", "");
            if (sid.length() == 0) continue;
            String ab = authGet(AMP + "/" + store + "/artists/" + sid + "/albums?limit=2", bearer);
            if (ab == null) continue;
            List<Rel> theirs = parseAlbums(new JSONObject(ab).optJSONArray("data"), albumId);
            for (int k = 0; k < theirs.size() && k < 1; k++) if (seen.add(theirs.get(k).id)) out.add(theirs.get(k));
        }
        MotionLog.add("  related " + store + " " + albumId + " from similar artists: " + out.size());
        return out;
    }

    private static String snippet(String body) {
        return body.length() > 160 ? body.substring(0, 160).replace('\n', ' ') : body.replace('\n', ' ');
    }

    private static List<Rel> parseAlbums(JSONArray list, String exceptId) {
        List<Rel> out = new ArrayList<Rel>();
        if (list == null) return out;
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            JSONObject a = r == null ? null : r.optJSONObject("attributes");
            if (a == null) continue;
            String id = r.optString("id", "");
            String name = a.optString("name", "");
            String artist = a.optString("artistName", "");
            if (name.length() == 0 || artist.length() == 0 || id.equals(exceptId) || !seen.add(id)) continue;
            JSONObject art = a.optJSONObject("artwork");
            String url = art == null ? "" : art.optString("url", "");
            if (url.length() == 0) continue;
            Rel rel = new Rel();
            rel.id = id; rel.name = name; rel.artist = artist;
            rel.art = url.replace("{w}", "600").replace("{h}", "600").replace("{c}", "bb").replace("{f}", "jpg");
            String date = a.optString("releaseDate", "");
            rel.year = date.length() >= 4 ? date.substring(0, 4) : null;
            out.add(rel);
        }
        return out;
    }

    /**
     * An artist's moving cover from the catalog itself (`editorialVideo` on the artist), the source Apple Music's own app
     * reads, in the shop of the person's country first and the US shop after. Used when the artist's web page does not
     * carry it. Throws on a token or network failure (so a miss is not remembered); null when Apple has none.
     */
    static String artistVideo(long artistId) throws Exception {
        String bearer = token();
        if (bearer == null) throw new Exception("no token");
        String own = AppSettings.gl().toLowerCase(Locale.ROOT);
        String[] stores = own.equals("us") ? new String[]{"us"} : new String[]{own, "us"};
        for (int i = 0; i < stores.length; i++) {
            String body = authGet(AMP + "/" + stores[i] + "/artists/" + artistId + "?extend=editorialVideo", bearer);
            if (body == null) throw new Exception("catalog read failed");
            JSONObject root = new JSONObject(body);
            JSONArray data = root.optJSONArray("data");
            JSONObject rec = data == null || data.length() == 0 ? null : data.optJSONObject(0);
            JSONObject attrs = rec == null ? null : rec.optJSONObject("attributes");
            JSONObject ev = attrs == null ? null : attrs.optJSONObject("editorialVideo");
            StringBuilder names = new StringBuilder();
            if (ev != null) {
                java.util.Iterator<String> it = ev.keys();
                while (it.hasNext()) names.append(it.next()).append(' ');
            }
            MotionLog.add("  catalog " + stores[i] + " artist " + artistId + ": " + (rec == null ? "no record" : ev == null ? "no editorialVideo" : "editorialVideo [" + names.toString().trim() + "]"));
            if (ev != null) {
                String v = ArtistMotion.pickVideo(ev);
                if (v != null) return v;
            }
        }
        return null;
    }

    private static String notesOf(JSONObject attrs) {
        JSONObject n = attrs.optJSONObject("editorialNotes");
        if (n == null) return null;
        String s = n.optString("standard", "");
        if (s.length() == 0) s = n.optString("short", "");
        if (s.length() == 0) return null;
        String text = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().trim();
        return text.length() == 0 ? null : text;
    }

    private static String link(JSONObject video, String key, String key2) {
        String v = linkOf(video.optJSONObject(key));
        if (v == null && key2 != null) v = linkOf(video.optJSONObject(key2));
        return v;
    }

    private static String linkOf(JSONObject asset) {
        if (asset == null) return null;
        String[] names = {"video", "videoUrl", "hlsUrl", "url"};
        for (int i = 0; i < names.length; i++) {
            String s = asset.optString(names[i], "");
            if (s.length() > 0 && !"null".equals(s)) return s;
        }
        return null;
    }

    // ------------------------------------------------------------ scoring

    private static final String[] EDITION_WORDS = {"deluxe", "expanded", "remastered", "remix", "version", "edit", "mix", "bonus"};
    private static final String[] COMPILATION = {"playlist", "set list", "essentials", "dj mix", "mixed", "apple music", "today's hits", "session"};

    /** How well a hit lines up with the album asked for, or null to reject it outright. */
    private static Integer score(JSONObject rec, String album, String artist) {
        JSONObject attrs = rec.optJSONObject("attributes");
        if (attrs == null) return null;
        String hitName = attrs.optString("name", "");
        String hitArtist = attrs.optString("artistName", "");
        if (isCompilation(hitName)) return null;
        List<String> wanted = splitArtists(artist), credited = splitArtists(hitArtist);
        if (wanted.isEmpty() || credited.isEmpty()) return null;
        for (int i = 0; i < wanted.size(); i++) if (!credited.contains(wanted.get(i))) return null;
        int score = 10;
        String want = norm(album), got = norm(hitName);
        if (got.equals(want)) score += 15;
        else if (got.contains(want) || want.contains(got)) score += 7;
        else score -= 10;
        // the album is its own album here: exact 20, near 10
        if (got.equals(want)) score += 20;
        else if (got.contains(want) || want.contains(got)) score += 10;
        for (int i = 0; i < EDITION_WORDS.length; i++) {
            boolean inWanted = album.toLowerCase(Locale.ROOT).contains(EDITION_WORDS[i]);
            boolean inHit = hitName.toLowerCase(Locale.ROOT).contains(EDITION_WORDS[i]);
            if (inWanted && inHit) score += 5; else if (inHit) score -= 3;
        }
        return score;
    }

    private static boolean isCompilation(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        for (int i = 0; i < COMPILATION.length; i++) if (l.contains(COMPILATION[i])) return true;
        return false;
    }

    private static final Pattern MARKS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern SEPARATORS = Pattern.compile(
            "(?:\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b)", Pattern.CASE_INSENSITIVE);

    /** Case, accents and punctuation differ between services for the same release. */
    private static String norm(String s) {
        String n = MARKS.matcher(Normalizer.normalize(s, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        return n.replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
    }

    private static List<String> splitArtists(String raw) {
        List<String> out = new ArrayList<String>();
        String[] parts = SEPARATORS.split(raw);
        for (int i = 0; i < parts.length; i++) {
            String n = norm(parts[i]);
            if (n.length() > 0) out.add(n);
        }
        return out;
    }

    // ------------------------------------------------------------ the token

    /**
     * The anonymous bearer token of the Apple Music web player: the web player's page names its script bundle, the bundle
     * carries several unrelated JWTs, and only the web player's own is accepted, so it is picked by issuer. A failed
     * scrape backs off for half an hour rather than asking again for every album.
     */
    private static synchronized String token() {
        long now = System.currentTimeMillis();
        if (cachedToken != null && now < tokenExpiresAt - 60000L) return cachedToken;
        if (now < retryTokenAfter) return null;
        try {
            String html = plainGet(WEB_PLAYER);
            List<String> scripts = new ArrayList<String>();
            if (html != null) {
                Matcher m = Pattern.compile("/assets/index(?:-legacy)?[~-][A-Za-z0-9_-]+\\.js").matcher(html);
                while (m.find()) if (!scripts.contains(m.group())) scripts.add(m.group());
            }
            for (int i = 0; i < scripts.size(); i++) {
                String js = plainGet("https://music.apple.com" + scripts.get(i));
                if (js == null) continue;
                Matcher m = Pattern.compile("ey[A-Za-z0-9_-]+\\.ey[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+").matcher(js);
                String best = null, any = null;
                long bestExp = 0, anyExp = 0;
                Set<String> seen = new HashSet<String>();
                while (m.find()) {
                    String jwt = m.group();
                    if (!seen.add(jwt) || REJECTED.contains(jwt)) continue;
                    long exp = expiry(jwt);
                    if (exp <= now) continue;
                    if (any == null) { any = jwt; anyExp = exp; }
                    if (best == null && isWebPlayerToken(jwt)) { best = jwt; bestExp = exp; }
                }
                if (best == null) { best = any; bestExp = anyExp; }
                if (best != null) {
                    cachedToken = best;
                    tokenExpiresAt = bestExp;
                    MotionLog.add("  token: found in the web player's script");
                    return best;
                }
            }
            MotionLog.add("  token: none found in " + scripts.size() + " script(s)");
        } catch (Throwable e) { MotionLog.add("  token: failed " + e); }
        retryTokenAfter = now + TOKEN_RETRY_MS;
        return null;
    }

    private static boolean isWebPlayerToken(String jwt) {
        try {
            String[] p = jwt.split("\\.");
            String head = new String(Base64.decode(p[0], Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), "UTF-8");
            String pay = new String(Base64.decode(p[1], Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), "UTF-8");
            return head.contains("WebPlayKid") || pay.contains("AMPWebPlay");
        } catch (Throwable e) {
            return false;
        }
    }

    /** A JWT's exp in millis, or 0 when this is not one that can be read. */
    private static long expiry(String jwt) {
        try {
            String pay = new String(Base64.decode(jwt.split("\\.")[1], Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), "UTF-8");
            Matcher m = Pattern.compile("\"exp\"\\s*:\\s*(\\d+)").matcher(pay);
            return m.find() ? Long.parseLong(m.group(1)) * 1000L : 0L;
        } catch (Throwable e) {
            return 0L;
        }
    }

    // ------------------------------------------------------------ plumbing

    /** An editorial or catalog read with the web player's token, asked once more if that token is refused. */
    static String editorial(String url) throws Exception {
        String bearer = token();
        if (bearer == null) return null;
        String body = authGet(url, bearer);
        if (body == null) {
            bearer = token();
            if (bearer != null) body = authGet(url, bearer);
        }
        return body;
    }

    /** A catalog read. A 401 means the token picked is not the one this endpoint honours: it is struck off and re-scraped. */
    private static String authGet(String url, String bearer) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(7000);
            c.setReadTimeout(12000);
            c.setRequestProperty("Authorization", "Bearer " + bearer);
            c.setRequestProperty("Origin", "https://music.apple.com");
            c.setRequestProperty("Referer", "https://music.apple.com/");
            c.setRequestProperty("User-Agent", UA);
            int code = c.getResponseCode();
            if (code != 200) MotionLog.add("  catalog answered " + code);
            if (code == 401) {
                synchronized (AlbumMotion.class) {
                    REJECTED.add(bearer);
                    if (bearer.equals(cachedToken)) { cachedToken = null; tokenExpiresAt = 0L; }
                }
                return null;
            }
            if (code == 400 || code == 404) return "{}";       // a storefront the catalog does not have: no hits
            if (code != 200) return null;
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static String plainGet(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(7000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            return read(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > BODY_LIMIT) return null;
            }
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}
