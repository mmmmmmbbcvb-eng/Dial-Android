package com.my.dial;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** The songs the Preview page offers: well known non-Arabic songs, never one that was already shown. */
public final class PreviewPicks {
    private PreviewPicks() { }

    private static final int MAX = 30;
    private static final int PER_ARTIST = 8;
    private static final int KEEP_SEEN = 1500;

    private static final String[] ARTISTS = {
            "Taylor Swift", "The Weeknd", "Billie Eilish", "Ed Sheeran", "Ariana Grande", "Drake", "Dua Lipa",
            "Bruno Mars", "Lady Gaga", "Justin Bieber", "Rihanna", "Eminem", "Coldplay", "Imagine Dragons",
            "Harry Styles", "Olivia Rodrigo", "Post Malone", "SZA", "Sabrina Carpenter", "Adele", "Shakira",
            "Bad Bunny", "Maroon 5", "Selena Gomez", "Katy Perry", "Sia", "Sam Smith", "Shawn Mendes",
            "Charlie Puth", "OneRepublic", "Linkin Park", "Arctic Monkeys", "The Neighbourhood", "Lana Del Rey",
            "Doja Cat", "Travis Scott", "Kendrick Lamar", "Chase Atlantic", "Michael Jackson", "Queen",
            "Beyonce", "Miley Cyrus", "Halsey", "Zayn", "Camila Cabello", "David Guetta", "Calvin Harris",
            "Alan Walker", "The Chainsmokers", "Twenty One Pilots", "Hozier", "Benson Boone", "Teddy Swims",
            "Tate McRae", "Chappell Roan", "Gracie Abrams", "Lewis Capaldi", "Conan Gray", "Evanescence", "HIM"
    };

    /** An Apple song has no YouTube id: its videoId is this and the store's track number. */
    static final String APPLE = "apple:";

    /** Videos of Apple songs, by the Song's videoId. Kept in memory only: Apple does not allow saving previews. */
    static final Map<String, String> CLIPS = new ConcurrentHashMap<String, String>();

    static boolean isApple(Song s) {
        return s != null && s.videoId != null && s.videoId.startsWith(APPLE);
    }

    /** Blocking; call from a worker thread. Apple Music first; YouTube when Apple gives nothing. */
    static List<Song> load(Context c, Set<String> seen) {
        // as Laya does it: lead with your own taste, and never offer what you've already heard
        Map<String, Integer> plays = new java.util.HashMap<String, Integer>();
        Set<String> heard = new HashSet<String>();
        for (StatsEngine.Play p : PlayLog.all(c)) {
            if (p.title == null || p.artist == null) continue;
            heard.add(plain(p.title + " " + p.artist));
            if (p.counted() && !arabic(p.artist)) {
                Integer n = plays.get(p.artist);
                plays.put(p.artist, n == null ? 1 : n + 1);
            }
        }
        // a weighted draw: artists played more come up more often, not every time
        final Map<String, Double> draw = new java.util.HashMap<String, Double>();
        for (Map.Entry<String, Integer> e : plays.entrySet()) draw.put(e.getKey(), Math.pow(Math.random(), 1.0 / e.getValue()));
        List<String> mine = new ArrayList<String>(draw.keySet());
        Collections.sort(mine, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) { return draw.get(b).compareTo(draw.get(a)); }
        });
        List<String> others = new ArrayList<String>(Arrays.asList(ARTISTS));
        Collections.shuffle(others);
        // five of yours, then a few you may not know, to keep discovering
        List<String> names = new ArrayList<String>(mine.subList(0, Math.min(5, mine.size())));
        for (String o : others) if (!names.contains(o)) names.add(o);
        List<Song> out = apple(names, seen, heard);
        return out.isEmpty() ? youtube(names, seen, heard) : out;
    }

    private static final java.util.regex.Pattern VARIANT = java.util.regex.Pattern.compile(
            "(?i)\\b(sped ?up|speed ?up|slowed|reverb|lo-?fi|nightcore|8d audio)\\b");

    /** Music video previews from the iTunes Search API, which allows about 20 searches a minute. */
    private static List<Song> apple(List<String> names, Set<String> seen, Set<String> heard) {
        List<Song> out = new ArrayList<Song>();
        Set<String> used = new HashSet<String>(seen);
        Set<String> titles = new HashSet<String>();
        for (int i = 0; i < names.size() && i < 8 && out.size() < 24; i++) {
            try {
                JSONArray all = search(names.get(i));
                List<JSONObject> list = new ArrayList<JSONObject>();
                for (int k = 0; k < all.length(); k++) list.add(all.getJSONObject(k));
                Collections.shuffle(list);
                int taken = 0;
                for (int k = 0; k < list.size() && taken < 4; k++) {
                    JSONObject o = list.get(k);
                    String url = o.optString("previewUrl", ""), title = o.optString("trackName", "");
                    String artist = o.optString("artistName", ""), id = APPLE + o.optLong("trackId");
                    if (url.length() == 0 || title.length() == 0 || arabic(title) || arabic(artist)) continue;
                    // only the artist asked for, not covers and tributes
                    if (!plain(artist).contains(plain(names.get(i)))) continue;
                    if (VARIANT.matcher(title).find() || heard.contains(plain(title + " " + artist))) continue;
                    if (!used.add(id) || !titles.add(plain(title + " " + artist))) continue;
                    Song s = new Song();
                    s.remote = true;
                    s.videoId = id;
                    s.id = Song.idFor(id);
                    s.webUrl = o.optString("trackViewUrl", "");
                    s.title = title;
                    s.artist = artist;
                    s.album = "Apple Music";
                    s.duration = o.optLong("trackTimeMillis");
                    s.thumbUrl = o.optString("artworkUrl100", "").replace("100x100", "600x600");
                    CLIPS.put(id, url);
                    out.add(s);
                    taken++;
                }
            } catch (Throwable ignored) { }
        }
        Collections.shuffle(out);
        return out;
    }

    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private static JSONArray search(String artist) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://itunes.apple.com/search?media=musicVideo&entity=musicVideo"
                + "&country=us&limit=50&term=" + URLEncoder.encode(artist, "UTF-8")).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(8000);
        try {
            InputStream in = c.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            in.close();
            return new JSONObject(all.toString("UTF-8")).getJSONArray("results");
        } finally {
            c.disconnect();
        }
    }

    private static List<Song> youtube(List<String> names, Set<String> seen, Set<String> heard) {
        List<Song> out = new ArrayList<Song>();
        Set<String> used = new HashSet<String>(seen);
        // a few artists at a time, until there is enough that has not been shown
        for (int i = 0; i < names.size() && i < 24 && out.size() < MAX; i++) {
            try {
                List<Song> got = YtMusic.searchBlocking(names.get(i));
                int taken = 0;
                for (int k = 0; k < got.size() && k < PER_ARTIST && taken < 3; k++) {
                    Song s = got.get(k);
                    if (s.videoId == null || arabic(s.title) || arabic(s.artist)) continue;
                    if (VARIANT.matcher(s.title).find() || heard.contains(plain(s.title + " " + s.artist))) continue;
                    if (used.add(s.videoId)) {
                        out.add(s);
                        taken++;
                    }
                }
            } catch (Throwable ignored) { }
        }
        Collections.shuffle(out);
        return out;
    }

    private static boolean arabic(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x0600 && c <= 0x06FF) || (c >= 0x0750 && c <= 0x077F)
                    || (c >= 0xFB50 && c <= 0xFDFF) || (c >= 0xFE70 && c <= 0xFEFF)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ what was already shown

    private static SharedPreferences store(Context c) {
        return c.getSharedPreferences("preview_seen", Context.MODE_PRIVATE);
    }

    /** Oldest first. */
    static Set<String> seen(Context c) {
        Set<String> out = new LinkedHashSet<String>();
        for (String id : store(c).getString("ids", "").split(",")) {
            if (id.length() > 0) out.add(id);
        }
        return out;
    }

    static void markSeen(Context c, String id) {
        if (id == null) return;
        Set<String> all = seen(c);
        if (!all.add(id)) return;
        StringBuilder b = new StringBuilder();
        int skip = all.size() - KEEP_SEEN;
        for (String one : all) {
            if (skip-- > 0) continue;
            b.append(one).append(',');
        }
        store(c).edit().putString("ids", b.toString()).apply();
    }
}
