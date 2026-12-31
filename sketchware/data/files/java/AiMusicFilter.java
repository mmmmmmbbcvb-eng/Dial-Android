package com.my.dial;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Hide AI music": takes songs, artists and releases of known AI music acts out of what YouTube Music
 * suggests (search and the Home shelves). What you saved yourself (your library, your playlists, your
 * history) is not filtered, and neither are files on the phone.
 *
 * Neither service marks AI songs in the data Dial reads, so the test is the artist: a row is AI music
 * when its artist's YouTube Music channel is on a community list of AI acts. It goes by channel id,
 * never by name, as two acts can share a name. An act that no list has yet gets through, which is why
 * the setting says the filter is not 100% effective.
 *
 * The lists, each fetched at most once a day and only while the setting is on (plain GETs of public
 * files, nothing about you is sent; the last copy is kept, so the filter works offline):
 *  - Flow AI music list (ailist.flow-tube.org): Soul Over AI (souloverai.com, CC BY 4.0) and Spotify AI Blocker (MIT),
 *    each artist matched to its YouTube Music channel.
 *  - aimusic-blocklist (github.com/mankidev/aimusic-blocklist, MIT): channels a crawler scored as AI.
 */
public class AiMusicFilter {
    public static final String KEY = "hide_ai_music";

    private static final String FLOW_BASE = "https://ailist.flow-tube.org/v1/aimusic/";
    private static final String CRAWLER_URL = "https://raw.githubusercontent.com/mankidev/aimusic-blocklist/main/data/blocklist.json";
    private static final long REFRESH_MS = 24L * 60 * 60 * 1000;
    private static final Pattern CHANNEL = Pattern.compile("UC[A-Za-z0-9_-]{22}");

    private static volatile boolean enabled;
    private static volatile Set<String> channels = new HashSet<String>();
    private static Thread job;

    /** Reads the setting and, when it is on, the lists. Call once at start. */
    public static void init(Context c) {
        apply(c, AppSettings.flag(c, KEY, false));
    }

    public static boolean enabled() { return enabled; }

    /** Follows the switch: on, reads the kept lists and fetches any that is a day old; off, takes them out of use. */
    public static synchronized void apply(Context c, boolean on) {
        enabled = on;
        if (!on) {
            channels = new HashSet<String>();
            return;
        }
        if (job != null && job.isAlive()) return;
        final File dir = new File(c.getApplicationContext().getFilesDir(), "ai-music");
        job = new Thread(new Runnable() {
            @Override public void run() { refresh(dir); }
        }, "ai-music-lists");
        job.setDaemon(true);
        job.start();
    }

    private static void refresh(File dir) {
        try {
            dir.mkdirs();
            File flow = new File(dir, "flow-aimusic.json");
            File crawler = new File(dir, "aimusic-blocklist.json");
            if (stale(flow)) { String s = fetchFlow(); if (s != null) write(flow, s); }
            if (stale(crawler)) {
                String s = get(CRAWLER_URL);
                if (s != null && !crawlerChannels(s).isEmpty()) write(crawler, s);
            }
            Set<String> all = new HashSet<String>();
            String f = read(flow);
            if (f != null) all.addAll(flowChannels(f));
            String cr = read(crawler);
            if (cr != null) all.addAll(crawlerChannels(cr));
            if (enabled) channels = all;
        } catch (Throwable ignored) { }
    }

    private static String fetchFlow() {
        try {
            String manifest = get(FLOW_BASE + "manifest.json");
            if (manifest == null) return null;
            JSONObject env = new JSONObject(manifest);
            String payload = new String(android.util.Base64.decode(env.getString("payload"), android.util.Base64.DEFAULT), "UTF-8");
            JSONObject root = new JSONObject(payload);
            if (!"aimusic".equals(root.optString("list"))) return null;
            JSONObject snap = root.getJSONObject("snapshot");
            String path = snap.optString("path", "");
            if (path.length() == 0 || path.contains("..") || path.contains("://")) return null;
            String body = get(FLOW_BASE + path);
            if (body == null) return null;
            String want = snap.optString("sha256", "");
            if (want.length() > 0 && !sha256(body).equalsIgnoreCase(want)) return null;
            return flowChannels(body).isEmpty() ? null : body;
        } catch (Throwable t) { return null; }
    }

    private static Set<String> flowChannels(String snapshot) {
        Set<String> out = new HashSet<String>();
        try {
            JSONArray ids = new JSONObject(snapshot).getJSONObject("block").getJSONArray("ids");
            for (int i = 0; i < ids.length(); i++) {
                String id = ids.optString(i, "");
                if (CHANNEL.matcher(id).matches()) out.add(id);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static Set<String> crawlerChannels(String body) {
        Set<String> out = new HashSet<String>();
        try {
            JSONArray a = new JSONObject(body).getJSONArray("artists");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                String id = o == null ? "" : o.optString("channelId", "");
                if (CHANNEL.matcher(id).matches()) out.add(id);
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static boolean stale(File f) { return !f.isFile() || System.currentTimeMillis() - f.lastModified() > REFRESH_MS; }

    private static String get(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() / 100 != 2) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static void write(File f, String text) {
        try {
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(text.getBytes("UTF-8"));
            o.close();
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Throwable ignored) { }
    }

    private static String read(File f) {
        try {
            if (!f.isFile()) return null;
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            in.close();
            return bo.toString("UTF-8");
        } catch (Throwable t) { return null; }
    }

    private static String sha256(String s) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < h.length; i++) sb.append(String.format("%02x", h[i] & 0xff));
        return sb.toString();
    }

    // ------------------------------------------------------------ the test

    /** The YouTube channel id in a channel link (or the id itself), else null. */
    public static String channelIdOf(String urlOrId) {
        if (urlOrId == null) return null;
        Matcher m = CHANNEL.matcher(urlOrId);
        return m.find() ? m.group() : null;
    }

    /** Whether this channel (a link or an id) is a listed AI act. */
    public static boolean isAi(String urlOrId) {
        if (!enabled) return false;
        Set<String> set = channels;
        if (set.isEmpty()) return false;
        String id = channelIdOf(urlOrId);
        return id != null && set.contains(id);
    }

    /** [songs] without AI music. A song picked on purpose never comes through here. */
    public static List<Song> songs(List<Song> songs) {
        songs = HideStore.songs(songs);        // "Don't recommend" first
        if (!enabled || channels.isEmpty()) return songs;
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < songs.size(); i++) if (!isAi(songs.get(i).channelId)) out.add(songs.get(i));
        return out;
    }

    /** [list] without artists and releases of AI acts. */
    public static List<YtMusic.Entity> entities(List<YtMusic.Entity> list) {
        list = hideArtists(list);
        if (!enabled || channels.isEmpty()) return list;
        List<YtMusic.Entity> out = new ArrayList<YtMusic.Entity>();
        for (int i = 0; i < list.size(); i++) {
            YtMusic.Entity e = list.get(i);
            if (!isAi(e.channel != null ? e.channel : e.url)) out.add(e);
        }
        return out;
    }

    /** [list] without the artists on the "Don't recommend" list (an album or playlist by one goes too, by its sub line). */
    private static List<YtMusic.Entity> hideArtists(List<YtMusic.Entity> list) {
        if (list == null || !HideStore.any()) return list;
        List<YtMusic.Entity> out = new ArrayList<YtMusic.Entity>(list.size());
        for (int i = 0; i < list.size(); i++) {
            YtMusic.Entity e = list.get(i);
            boolean hide = false;
            if (e.kind == YtMusic.Entity.ARTIST) hide = HideStore.artistHidden(e.name);
            else if (e.sub != null) {
                String sub = e.sub.toLowerCase(java.util.Locale.ROOT);
                for (HideStore.Entry a : hiddenArtistNames) { if (sub.contains(a.key)) { hide = true; break; } }
            }
            if (!hide) out.add(e);
        }
        return out;
    }

    /** The artists on the list, refreshed by HideStore's owner whenever the list changes. */
    private static volatile List<HideStore.Entry> hiddenArtistNames = new ArrayList<HideStore.Entry>();

    public static void hiddenChanged(Context c) {
        hiddenArtistNames = HideStore.listArtists(c);
    }

    /** Removes AI artist cards from a feed; a shelf left with no cards goes. */
    public static void page(InnerTube.Page page) {
        hidePage(page);
        if (!enabled || channels.isEmpty() || page == null) return;
        for (Iterator<InnerTube.Shelf> it = page.shelves.iterator(); it.hasNext();) {
            InnerTube.Shelf s = it.next();
            if (s.cards.isEmpty()) continue;
            int before = s.cards.size();
            for (Iterator<InnerTube.Card> ci = s.cards.iterator(); ci.hasNext();) {
                InnerTube.Card c = ci.next();
                if (c.kind == InnerTube.ARTIST && isAi(c.browseId)) ci.remove();
                else if (c.entity != null && isAi(c.entity.url)) ci.remove();
            }
            if (s.cards.isEmpty() && before > 0 && s.body == null) it.remove();
        }
    }

    /** Takes songs and artist cards of "Don't recommend" out of a feed; a shelf left empty goes. */
    private static void hidePage(InnerTube.Page page) {
        if (page == null || !HideStore.any()) return;
        for (Iterator<InnerTube.Shelf> it = page.shelves.iterator(); it.hasNext();) {
            InnerTube.Shelf s = it.next();
            if (s.cards.isEmpty()) continue;
            int before = s.cards.size();
            for (Iterator<InnerTube.Card> ci = s.cards.iterator(); ci.hasNext();) {
                InnerTube.Card c = ci.next();
                boolean hide = false;
                if (c.song != null && HideStore.hidden(c.song)) hide = true;
                else if (c.kind == InnerTube.ARTIST && HideStore.artistHidden(c.title)) hide = true;
                else if (c.kind == InnerTube.SONG && c.videoId != null && c.sub != null && HideStore.artistHidden(firstPart(c.sub))) hide = true;
                else if (c.kind == InnerTube.SONG && c.videoId != null && HideStore.songHidden(songOfCard(c))) hide = true;
                if (hide) ci.remove();
            }
            if (s.cards.isEmpty() && before > 0 && s.body == null) it.remove();
        }
    }

    private static String firstPart(String sub) {
        int k = sub.indexOf('\u00B7');
        return (k < 0 ? sub : sub.substring(0, k)).trim();
    }

    private static Song songOfCard(InnerTube.Card c) {
        Song s = new Song();
        s.remote = true;
        s.videoId = c.videoId;
        return s;
    }
}
