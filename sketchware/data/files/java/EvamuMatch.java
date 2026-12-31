package com.my.dial;

import java.util.*;
import java.util.regex.*;

/** Matches a song as Dial names it (often a YouTube upload) with the same song as Evamu names it (iTunes). */
final class EvamuMatch {
    /** Words that describe an upload, not a different recording: "live" and "remix" are kept on purpose. */
    private static final Pattern NOISE = Pattern.compile(
            "[\\(\\[\\{【][^\\)\\]\\}】]*(official|video|audio|lyric|visuali[sz]er|remaster|feat\\.?|ft\\.|prod\\.|clip|\\bmv\\b|\\bhd\\b|\\b4k\\b|كليب|حصري|رسمي|كلمات)[^\\)\\]\\}】]*[\\)\\]\\}】]",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern FEAT = Pattern.compile("\\s(feat\\.?|ft\\.)\\s.*$", Pattern.CASE_INSENSITIVE);

    /** Lower case, one spelling for the Arabic letters people swap, no marks or punctuation. */
    static String norm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(Locale.ROOT)
                .replaceAll("[\\u064B-\\u065F\\u0670\\u0640]", "")
                .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي').replace('ة', 'ه');
        return t.replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
    }

    static String artist(String a) {
        if (a == null) return "";
        return a.replaceAll("(?i)\\s*-\\s*topic$|\\s*vevo$|\\s*official$", "").trim();
    }

    /** The bare song name, without "Artist - " in front or upload notes behind. */
    static String title(String title, String artist) {
        if (title == null) return "";
        String t = NOISE.matcher(title).replaceAll(" ");
        int bar = t.indexOf(" | ");
        if (bar > 0) t = t.substring(0, bar);
        t = FEAT.matcher(t).replaceAll("");
        String[] parts = t.split("\\s+[-–—]\\s+");
        if (parts.length > 1) {
            if (sameArtist(parts[0], artist)) t = t.substring(t.indexOf(parts[1], parts[0].length()));
            else if (sameArtist(parts[parts.length - 1], artist)) t = t.substring(0, t.lastIndexOf(parts[parts.length - 1]))
                    .replaceAll("\\s+[-–—]\\s*$", "");
        }
        return norm(t);
    }

    private static List<String> names(String a) {
        List<String> out = new ArrayList<String>();
        for (String one : artist(a).split("(?i)\\s*(,|&|;|/|\\s+x\\s+|\\s+feat\\.?\\s+|\\s+ft\\.\\s+|\\s+and\\s+|\\s+و\\s+)\\s*")) {
            String n = norm(one);
            if (n.length() > 0) out.add(n);
        }
        return out;
    }

    /** True when the two credits share a whole name. */
    static boolean sameArtist(String a, String b) {
        List<String> x = names(a), y = names(b);
        String p = norm(artist(a)).replace(" ", ""), q = norm(artist(b)).replace(" ", "");
        if (p.length() > 0 && p.equals(q)) return true;
        for (String one : x) if (y.contains(one)) return true;
        return false;
    }
}
