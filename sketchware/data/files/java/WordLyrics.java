package com.my.dial;

import org.json.JSONArray;
import org.json.JSONObject;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * Lyrics with a real time for every word, from two of the original Dial's sources: BetterLyrics (Apple Music's TTML),
 * then LyricsPlus (community mirrors). The answering vocal, translations and romanisations are left out.
 */
final class WordLyrics {
    private WordLyrics() { }

    private static final String[] MIRRORS = {
        "https://lyricsplus.prjktla.my.id", "https://lyricsplus.atomix.one", "https://lyricsplus.binimum.org"
    };

    /** One line being put together: the words glued from syllables, and where each sits in the text. */
    private static final class Line {
        long begin = -1, start, end;
        final StringBuilder text = new StringBuilder();
        final List<long[]> words = new ArrayList<long[]>();      // {from, to, startMs, endMs}
        private final StringBuilder word = new StringBuilder();
        private long from, to;

        /** A syllable; space before or after it is what ends a word. */
        void add(String piece, long s, long e) {
            String t = piece.trim();
            if (t.length() == 0) { flush(); return; }
            if (Character.isWhitespace(piece.charAt(0))) flush();
            if (word.length() == 0) from = s;
            word.append(t);
            to = Math.max(s, e);
            if (Character.isWhitespace(piece.charAt(piece.length() - 1))) flush();
        }

        /** Untimed text: a space ends the word, punctuation joins it. */
        void untimed(String piece) {
            if (piece.trim().length() == 0) flush();
            else if (word.length() > 0) word.append(piece.trim());
        }

        void flush() {
            if (word.length() == 0) return;
            if (text.length() > 0) text.append(' ');
            int at = text.length();
            text.append(word);
            words.add(new long[]{at, text.length(), from, to});
            word.setLength(0);
        }
    }

    static Lyrics fetch(String title, String artist, long durationMs) {
        String q = "&d=" + (durationMs / 1000);
        try {
            String body = get("https://lyrics-api.boidu.dev/getLyrics?s=" + enc(title) + "&a=" + enc(artist)
                    + (durationMs >= 1000 ? q : ""));
            JSONObject o = new JSONObject(body);
            Lyrics l = build(ttml(o.optString("ttml", o.optString("lyrics", ""))));
            if (l != null) return l;
        } catch (Throwable ignored) { }
        for (String host : MIRRORS) {
            try {
                String url = host + "/v2/lyrics/get?title=" + enc(title) + "&artist=" + enc(artist)
                        + (durationMs >= 1000 ? "&duration=" + (durationMs / 1000) : "");
                Lyrics l = build(plus(get(url)));
                if (l != null) return l;
            } catch (Throwable ignored) { }
        }
        return null;
    }

    static List<Line> plus(String body) throws Exception {
        JSONArray arr = new JSONObject(body).getJSONArray("lyrics");
        List<Line> out = new ArrayList<Line>();
        for (int i = 0; i < arr.length(); i++) {
            JSONArray syl = arr.getJSONObject(i).optJSONArray("syllabus");
            if (syl == null) continue;
            Line line = new Line();
            for (int k = 0; k < syl.length(); k++) {
                JSONObject s = syl.getJSONObject(k);
                if (s.optBoolean("isBackground", false) || !s.has("time")) continue;
                long t = s.getLong("time");
                line.add(s.optString("text", ""), t, t + s.optLong("duration", 0));
            }
            line.flush();
            if (!line.words.isEmpty()) out.add(line);
        }
        return out;
    }

    static List<Line> ttml(String xml) throws Exception {
        List<Line> out = new ArrayList<Line>();
        if (xml == null || xml.indexOf("<tt") < 0 || xml.indexOf("<!DOCTYPE") >= 0) return out;
        NodeList ps = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(xml))).getElementsByTagName("p");
        for (int i = 0; i < ps.getLength(); i++) {
            Element p = (Element) ps.item(i);
            Line line = new Line();
            line.begin = time(p.getAttribute("begin"));
            collect(p, line);
            line.flush();
            if (!line.words.isEmpty()) out.add(line);
        }
        return out;
    }

    private static void collect(Node node, Line line) {
        NodeList kids = node.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node n = kids.item(i);
            if (n.getNodeType() == Node.TEXT_NODE) { line.untimed(n.getTextContent()); continue; }
            if (!(n instanceof Element)) continue;
            Element e = (Element) n;
            String role = role(e);
            if (role.equals("x-bg") || role.equals("x-translation") || role.equals("x-roman")) continue;
            long s = time(e.getAttribute("begin")), end = time(e.getAttribute("end"));
            if (s >= 0 && end >= 0 && e.getElementsByTagName("span").getLength() == 0) line.add(e.getTextContent(), s, end);
            else collect(e, line);
        }
    }

    /** ttm:role, by whichever name this phone's parser files it under. */
    private static String role(Element e) {
        NamedNodeMap a = e.getAttributes();
        for (int i = 0; a != null && i < a.getLength(); i++) {
            String name = a.item(i).getNodeName();
            if (name.equals("ttm:role") || name.equals("role")) return a.item(i).getNodeValue();
        }
        return "";
    }

    /** "27.395", "1:05.20", "1:02:03.4" or "12s" / "300ms", in milliseconds; -1 if it is none of these. */
    static long time(String v) {
        if (v == null) return -1;
        v = v.trim();
        try {
            if (v.endsWith("ms")) return (long) Double.parseDouble(v.substring(0, v.length() - 2));
            if (v.endsWith("s")) v = v.substring(0, v.length() - 1);
            double sec = 0;
            for (String part : v.split(":")) sec = sec * 60 + Double.parseDouble(part);
            return Math.round(sec * 1000);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static Lyrics build(List<Line> lines) {
        if (lines.isEmpty()) return null;
        for (Line l : lines) {
            l.start = l.words.get(0)[2];
            if (l.begin >= 0) l.start = Math.min(l.begin, l.start);
            for (long[] w : l.words) l.end = Math.max(l.end, w[3]);
        }
        java.util.Collections.sort(lines, new java.util.Comparator<Line>() {
            @Override public int compare(Line a, Line b) { return Long.valueOf(a.start).compareTo(b.start); }
        });
        Lyrics out = new Lyrics();
        int n = lines.size();
        out.times = new long[n];
        out.ends = new long[n];
        out.lines = new String[n];
        out.words = new long[n][][];
        for (int i = 0; i < n; i++) {
            Line l = lines.get(i);
            out.times[i] = l.start;
            out.ends[i] = l.end;
            out.lines[i] = l.text.toString();
            out.words[i] = l.words.toArray(new long[0][]);
        }
        return out;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8"); }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(3000);
        c.setReadTimeout(4000);
        c.setRequestProperty("User-Agent", "Dial/1.0");
        BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
        try {
            StringBuilder b = new StringBuilder();
            String ln;
            while ((ln = r.readLine()) != null) b.append(ln).append('\n');
            return b.toString();
        } finally {
            r.close();
        }
    }
}
