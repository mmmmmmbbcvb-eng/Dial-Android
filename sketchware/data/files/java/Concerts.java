package com.my.dial;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Upcoming concerts, as Apple Music's "All upcoming concerts" shows them. Apple has no public API for them, so
 * the shows come from the two open sources the same listings come from: Ticketmaster's Discovery API and
 * Bandsintown. Each needs the person's own free key (kept in the app's preferences); with only one of them
 * set, that one is used, with both the two lists are merged and de-duplicated.
 *
 * A show only counts for an artist when the source itself names that artist in its line-up (a keyword search
 * alone also finds tribute nights and other bands with the same word in the name). Answers are kept for half an
 * hour. Nothing here throws: a failed source is a source with no shows.
 */
public final class Concerts {
    private Concerts() { }

    /** One show. The date and time are the venue's own wall clock, as printed on the ticket. */
    public static final class Concert {
        public String artist = "", venue = "", city = "", region = "", country = "", countryCode = "";
        public String url, image, source = "";
        public String localDate = "", localTime = "";   // "2026-12-20", "20:00" (empty when unknown)
        /** The wall-clock date and time read as UTC: only for ordering and for the day, month and weekday. */
        public long sort;

        public String place() {
            StringBuilder b = new StringBuilder();
            if (city.length() > 0) b.append(city);
            if (region.length() > 0 && region.length() <= 3) b.append(b.length() > 0 ? ", " : "").append(region);
            String c = country.length() > 0 ? country : countryCode;
            if (c.length() > 0) b.append(b.length() > 0 ? ", " : "").append(c);
            return b.toString();
        }

        String key() { return ArtistPhotos.matchKey(artist) + "|" + localDate + "|" + ArtistPhotos.matchKey(venue); }
    }

    public interface OneCb { void onResult(List<Concert> list); }

    /** [all] is everything found so far, soonest first; [done] of [total] artists have answered. UI thread. */
    public interface ManyCb { void onBatch(List<Concert> all, int done, int total); }

    private static final String K_TM = "concerts_tm_key", K_BIT = "concerts_bit_id";
    private static final long TTL = 30L * 60L * 1000L;
    private static final int MAX_ARTISTS = 14;
    private static final String UA = "Dial/1.0 (Android)";

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static final class Cached {
        final long at = System.currentTimeMillis();
        final List<Concert> list;
        Cached(List<Concert> l) { list = l; }
    }

    private static final Map<String, Cached> CACHE = new HashMap<String, Cached>();

    // ------------------------------------------------------------ the person's keys

    public static String tmKey(Context c) { return Prefs.getRaw(c, K_TM, "").trim(); }

    public static String bitId(Context c) { return Prefs.getRaw(c, K_BIT, "").trim(); }

    public static boolean configured(Context c) { return tmKey(c).length() > 0 || bitId(c).length() > 0; }

    public static void setTmKey(Context c, String v) {
        Prefs.putRaw(c, K_TM, v == null ? "" : v.trim());
        clearCache();
    }

    public static void setBitId(Context c, String v) {
        Prefs.putRaw(c, K_BIT, v == null ? "" : v.trim());
        clearCache();
    }

    public static synchronized void clearCache() { CACHE.clear(); }

    /** The device's country (an ISO code like "IQ"), or "" when it has none. */
    public static String deviceCountry() {
        String cc = Locale.getDefault().getCountry();
        return cc == null ? "" : cc.toUpperCase(Locale.ROOT);
    }

    public static String countryName(String code) {
        if (code == null || code.length() == 0) return "";
        return new Locale("", code).getDisplayCountry(Locale.ENGLISH);
    }

    // ------------------------------------------------------------ whose shows

    /** The artists the person listens to most (play log first, then what Dial learned of their taste). */
    public static List<String> myArtists(Context c, int n) {
        Map<String, Long> ms = new LinkedHashMap<String, Long>();
        Map<String, String> names = new HashMap<String, String>();
        try {
            List<StatsEngine.Play> all = PlayLog.all(c);
            for (int i = 0; i < all.size(); i++) {
                StatsEngine.Play p = all.get(i);
                String a = StatsEngine.primaryArtist(p.artist);
                if (a.equals("Unknown artist")) continue;
                String k = ArtistPhotos.matchKey(a);
                if (k.length() == 0) continue;
                Long old = ms.get(k);
                ms.put(k, (old == null ? 0L : old.longValue()) + Math.max(1L, p.ms));
                if (!names.containsKey(k)) names.put(k, a);
            }
        } catch (Throwable ignored) { }
        List<Map.Entry<String, Long>> sorted = new ArrayList<Map.Entry<String, Long>>(ms.entrySet());
        Collections.sort(sorted, new Comparator<Map.Entry<String, Long>>() {
            @Override public int compare(Map.Entry<String, Long> x, Map.Entry<String, Long> y) { return y.getValue().compareTo(x.getValue()); }
        });
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < sorted.size() && out.size() < n; i++) {
            String k = sorted.get(i).getKey();
            if (seen.add(k)) out.add(names.get(k));
        }
        try {
            List<Taste.Entry> liked = Taste.artistsFor(c, "", n);
            for (int i = 0; i < liked.size() && out.size() < n; i++) {
                String a = liked.get(i).name;
                String k = ArtistPhotos.matchKey(a);
                if (k.length() > 0 && seen.add(k)) out.add(a);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    // ------------------------------------------------------------ one artist

    /** [countryCode] limits the shows to one country; null or "" for all of them. */
    public static void forArtist(final Context ctx, final String artist, final String countryCode, final OneCb cb) {
        final Context app = ctx.getApplicationContext();
        final String cc = countryCode == null ? "" : countryCode.toUpperCase(Locale.ROOT);
        final String ck = ArtistPhotos.matchKey(artist) + "|" + cc + "|" + tmKey(app).hashCode() + "|" + bitId(app).hashCode();
        if (ArtistPhotos.matchKey(artist).length() == 0 || !configured(app)) { cb.onResult(new ArrayList<Concert>()); return; }
        synchronized (Concerts.class) {
            Cached hit = CACHE.get(ck);
            if (hit != null && System.currentTimeMillis() - hit.at < TTL) { cb.onResult(new ArrayList<Concert>(hit.list)); return; }
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                final List<Concert> out = new ArrayList<Concert>();
                boolean failed = false;
                String key = tmKey(app), bit = bitId(app);
                if (key.length() > 0) {
                    try { out.addAll(fromTicketmaster(key, artist, cc)); } catch (Throwable e) { failed = true; }
                }
                if (bit.length() > 0) {
                    try { out.addAll(fromBandsintown(bit, artist, cc)); } catch (Throwable e) { failed = true; }
                }
                final List<Concert> merged = mergeSorted(out);
                // a network failure is not remembered: the next look tries again
                if (!(failed && merged.isEmpty())) {
                    synchronized (Concerts.class) { CACHE.put(ck, new Cached(merged)); }
                }
                UI.post(new Runnable() { @Override public void run() { cb.onResult(new ArrayList<Concert>(merged)); } });
            }
        });
    }

    // ------------------------------------------------------------ many artists

    public static void forArtists(final Context ctx, final List<String> artists, final String countryCode, final ManyCb cb) {
        final int total = Math.min(MAX_ARTISTS, artists.size());
        if (total == 0) { cb.onBatch(new ArrayList<Concert>(), 0, 0); return; }
        final List<Concert> acc = new ArrayList<Concert>();
        final int[] done = {0};
        for (int i = 0; i < total; i++) {
            forArtist(ctx, artists.get(i), countryCode, new OneCb() {
                @Override public void onResult(List<Concert> list) {
                    acc.addAll(list);
                    done[0]++;
                    cb.onBatch(mergeSorted(acc), done[0], total);
                }
            });
        }
    }

    // ------------------------------------------------------------ Ticketmaster

    private static List<Concert> fromTicketmaster(String key, String artist, String cc) throws Exception {
        String url = "https://app.ticketmaster.com/discovery/v2/events.json?apikey=" + enc(key)
                + "&keyword=" + enc(artist) + "&classificationName=music&sort=date,asc&size=50"
                + (cc.length() > 0 ? "&countryCode=" + enc(cc) : "");
        String body = get(url);
        if (body == null) throw new Exception("no answer");
        List<Concert> out = new ArrayList<Concert>();
        JSONObject root = new JSONObject(body);
        JSONObject emb = root.optJSONObject("_embedded");
        if (emb == null) return out;
        JSONArray events = emb.optJSONArray("events");
        if (events == null) return out;
        String want = ArtistPhotos.matchKey(artist);
        for (int i = 0; i < events.length(); i++) {
            JSONObject e = events.optJSONObject(i);
            if (e == null) continue;
            JSONObject ee = e.optJSONObject("_embedded");
            boolean match = false;
            String shown = artist;
            if (ee != null) {
                JSONArray at = ee.optJSONArray("attractions");
                for (int k = 0; at != null && k < at.length(); k++) {
                    JSONObject a = at.optJSONObject(k);
                    if (a != null && ArtistPhotos.matchKey(a.optString("name")).equals(want)) { match = true; shown = a.optString("name", artist); break; }
                }
            }
            if (!match) continue;
            JSONObject dates = e.optJSONObject("dates");
            JSONObject start = dates == null ? null : dates.optJSONObject("start");
            if (start == null) continue;
            JSONObject status = dates.optJSONObject("status");
            String code = status == null ? "" : status.optString("code");
            if ("cancelled".equalsIgnoreCase(code) || "canceled".equalsIgnoreCase(code)) continue;
            Concert c = new Concert();
            c.artist = shown;
            c.source = "Ticketmaster";
            c.localDate = start.optString("localDate");
            String lt = start.optString("localTime");
            c.localTime = lt.length() >= 5 ? lt.substring(0, 5) : "";
            c.url = e.optString("url", null);
            JSONArray venues = ee.optJSONArray("venues");
            JSONObject v = venues == null ? null : venues.optJSONObject(0);
            if (v != null) {
                c.venue = v.optString("name");
                JSONObject city = v.optJSONObject("city");
                if (city != null) c.city = city.optString("name");
                JSONObject st = v.optJSONObject("state");
                if (st != null) c.region = st.optString("stateCode");
                JSONObject co = v.optJSONObject("country");
                if (co != null) { c.country = co.optString("name"); c.countryCode = co.optString("countryCode"); }
            }
            c.image = bestImage(e.optJSONArray("images"));
            c.sort = sortOf(c.localDate, c.localTime);
            if (c.sort > 0) out.add(c);
        }
        return out;
    }

    /** A wide picture of a sensible size (about 640px across), else whatever there is. */
    private static String bestImage(JSONArray imgs) {
        if (imgs == null) return null;
        String best = null;
        int bestW = Integer.MAX_VALUE;
        for (int i = 0; i < imgs.length(); i++) {
            JSONObject o = imgs.optJSONObject(i);
            if (o == null) continue;
            int w = o.optInt("width");
            if ("16_9".equals(o.optString("ratio")) && w >= 500 && w < bestW) { best = o.optString("url", null); bestW = w; }
        }
        if (best == null && imgs.length() > 0) {
            JSONObject o = imgs.optJSONObject(0);
            if (o != null) best = o.optString("url", null);
        }
        return best;
    }

    // ------------------------------------------------------------ Bandsintown

    private static List<Concert> fromBandsintown(String appId, String artist, String cc) throws Exception {
        // the path wants spaces as %20 and a slash in the name double-encoded
        String name = enc(artist).replace("%2F", "%252F").replace("+", "%20");
        String body = get("https://rest.bandsintown.com/artists/" + name + "/events?app_id=" + enc(appId) + "&date=upcoming");
        if (body == null) throw new Exception("no answer");
        List<Concert> out = new ArrayList<Concert>();
        String t = body.trim();
        if (!t.startsWith("[")) return out;                       // "not found" and the like come back as an object
        JSONArray arr = new JSONArray(t);
        String want = ArtistPhotos.matchKey(artist);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            boolean match = false;
            JSONArray lineup = e.optJSONArray("lineup");
            for (int k = 0; lineup != null && k < lineup.length(); k++) {
                if (ArtistPhotos.matchKey(lineup.optString(k)).equals(want)) { match = true; break; }
            }
            JSONObject who = e.optJSONObject("artist");
            if (!match && who != null && ArtistPhotos.matchKey(who.optString("name")).equals(want)) match = true;
            if (!match) continue;
            String dt = e.optString("datetime");
            if (dt.length() < 10) continue;
            Concert c = new Concert();
            c.artist = artist;
            c.source = "Bandsintown";
            c.localDate = dt.substring(0, 10);
            c.localTime = dt.length() >= 16 && !dt.substring(11, 16).equals("00:00") ? dt.substring(11, 16) : "";
            JSONObject v = e.optJSONObject("venue");
            if (v != null) {
                c.venue = v.optString("name");
                c.city = v.optString("city");
                c.region = v.optString("region");
                c.country = v.optString("country");
            }
            if (cc.length() > 0 && !inCountry(c, cc)) continue;
            c.url = e.optString("url", null);
            if (who != null) c.image = who.optString("image_url", null);
            c.sort = sortOf(c.localDate, c.localTime);
            if (c.sort > 0) out.add(c);
        }
        return out;
    }

    /** Bandsintown names countries in full, Ticketmaster by code: either spelling counts. */
    public static boolean inCountry(Concert c, String code) {
        if (code == null || code.length() == 0) return true;
        if (c.countryCode.length() > 0) return c.countryCode.equalsIgnoreCase(code);
        String n = countryName(code);
        return c.country.equalsIgnoreCase(code) || (n.length() > 0 && c.country.equalsIgnoreCase(n));
    }

    // ------------------------------------------------------------ dates

    private static long sortOf(String date, String time) {
        try {
            String[] d = date.split("-");
            if (d.length < 3) return 0L;
            int h = 20, m = 0;
            if (time != null && time.length() >= 5) { h = Integer.parseInt(time.substring(0, 2)); m = Integer.parseInt(time.substring(3, 5)); }
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
            c.clear();
            c.set(Integer.parseInt(d[0]), Integer.parseInt(d[1]) - 1, Integer.parseInt(d[2]), time == null || time.length() < 5 ? 0 : h, time == null || time.length() < 5 ? 0 : m, 0);
            return c.getTimeInMillis();
        } catch (Throwable e) {
            return 0L;
        }
    }

    /** Start of today by the device's own clock, read as UTC like [Concert.sort]: shows of today are still upcoming. */
    private static long todayWall() {
        Calendar l = Calendar.getInstance();
        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        u.clear();
        u.set(l.get(Calendar.YEAR), l.get(Calendar.MONTH), l.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
        return u.getTimeInMillis();
    }

    public static int month(Concert c) { return field(c, Calendar.MONTH); }

    public static int year(Concert c) { return field(c, Calendar.YEAR); }

    public static int day(Concert c) { return field(c, Calendar.DAY_OF_MONTH); }

    /** 0 = Monday ... 6 = Sunday. */
    public static int weekday(Concert c) { return (field(c, Calendar.DAY_OF_WEEK) + 5) % 7; }

    private static int field(Concert c, int f) {
        Calendar u = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        u.setTimeInMillis(c.sort);
        return u.get(f);
    }

    // ------------------------------------------------------------ plumbing

    /** Sorted by date, the same show listed by both sources once, shows already past dropped. */
    static List<Concert> mergeSorted(List<Concert> in) {
        long today = todayWall();
        Map<String, Concert> uniq = new LinkedHashMap<String, Concert>();
        for (int i = 0; i < in.size(); i++) {
            Concert c = in.get(i);
            if (c.sort < today) continue;
            Concert old = uniq.get(c.key());
            // Ticketmaster's entry carries the better picture and the ticket link; keep it
            if (old == null || (old.image == null && c.image != null)) uniq.put(c.key(), c);
        }
        List<Concert> out = new ArrayList<Concert>(uniq.values());
        Collections.sort(out, new Comparator<Concert>() {
            @Override public int compare(Concert a, Concert b) { return a.sort < b.sort ? -1 : a.sort > b.sort ? 1 : 0; }
        });
        return out;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(7000);
            c.setReadTimeout(10000);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            if (code == 404) return "{}";                 // an artist the source does not know: no shows, not an error
            if (code != 200) return null;
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
