package com.my.dial;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lyrics from LRCLIB: timed lines when it has them, plain text otherwise. */
public class Lyrics {
    public interface Callback { void onLyrics(Lyrics l); }

    public long[] times;          // ms per line, null when the lyrics are not timed
    public String[] lines;

    public long[] ends;           // when each line's singing stops; only with real word times
    public long[][][] words;      // per line, per word {from, to, startMs, endMs}; null without real word times

    public boolean timed() { return times != null && times.length > 0; }

    /** Index of the line being sung at [posMs], or -1 before the first. */
    public int indexAt(int posMs) {
        if (!timed()) return -1;
        int idx = -1;
        for (int i = 0; i < times.length; i++) { if (times[i] <= posMs + 150) idx = i; else break; }
        return idx;
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Pattern LRC = Pattern.compile("^\\[(\\d+):(\\d+(?:\\.\\d+)?)\\](.*)$");

    public static void load(final Song s, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Lyrics out = null;
                // both are asked at once: word-timed lyrics win, LRCLIB stands in when there are none
                final Lyrics[] byWord = new Lyrics[1];
                Thread w = new Thread(new Runnable() {
                    @Override public void run() { byWord[0] = WordLyrics.fetch(clean(s.title), clean(s.artist), s.duration); }
                });
                w.start();
                try { out = fetch(s); } catch (Throwable ignored) { }
                try { w.join(9000); } catch (InterruptedException ignored) { }
                if (!w.isAlive() && byWord[0] != null) out = byWord[0];
                LyricSearch.remember(s, out);
                final Lyrics res = out;
                MAIN.post(new Runnable() { @Override public void run() { cb.onLyrics(res); } });
            }
        }).start();
    }

    private static String clean(String t) {
        if (t == null) return "";
        t = t.replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ");
        t = t.replaceAll("(?i)official|video|lyrics|audio|\\(480P\\)|- topic", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    private static Lyrics fetch(Song s) throws Exception {
        String title = clean(s.title), artist = clean(s.artist);
        String[] urls = {
            "https://lrclib.net/api/search?track_name=" + enc(title) + "&artist_name=" + enc(artist),
            "https://lrclib.net/api/search?q=" + enc((title + " " + artist).trim()),
            "https://lrclib.net/api/search?q=" + enc(title)
        };
        for (int u = 0; u < urls.length; u++) {
            JSONArray arr = new JSONArray(get(urls[u]));
            JSONObject best = null; long bestDiff = Long.MAX_VALUE;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                boolean has = !o.isNull("syncedLyrics") || !o.isNull("plainLyrics");
                if (!has) continue;
                long d = s.duration > 0 ? Math.abs((long) (o.optDouble("duration", 0) * 1000) - s.duration) : 0;
                if (o.isNull("syncedLyrics")) d += 4000;     // prefer timed lyrics
                if (d < bestDiff) { bestDiff = d; best = o; }
            }
            if (best == null) continue;
            Lyrics l = new Lyrics();
            if (!best.isNull("syncedLyrics")) {
                List<Long> t = new ArrayList<Long>(); List<String> x = new ArrayList<String>();
                for (String line : best.getString("syncedLyrics").split("\n")) {
                    Matcher m = LRC.matcher(line.trim());
                    if (!m.matches()) continue;
                    t.add((long) ((Integer.parseInt(m.group(1)) * 60 + Double.parseDouble(m.group(2))) * 1000));
                    x.add(m.group(3).trim());
                }
                if (!x.isEmpty()) {
                    l.times = new long[t.size()];
                    for (int i = 0; i < l.times.length; i++) l.times[i] = t.get(i).longValue();
                    l.lines = x.toArray(new String[x.size()]);
                    return l;
                }
            }
            if (!best.isNull("plainLyrics")) {
                l.lines = best.getString("plainLyrics").split("\n");
                return l;
            }
        }
        return null;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000); c.setReadTimeout(8000);
        c.setRequestProperty("User-Agent", "Dial/1.0");
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        StringBuilder b = new StringBuilder(); String ln;
        while ((ln = r.readLine()) != null) b.append(ln).append('\n');
        r.close();
        return b.toString();
    }
}
