package com.my.dial;

import java.util.regex.Pattern;

/** The original's MusicVideoTerms: does a title call itself a video. */
public final class VideoTerms {
    private static final Pattern PHRASES = Pattern.compile(
            "\\b(?:music|lyrics?|animated|animation|performance|dance|concept)\\s+video\\b"
            + "|\\bofficial\\s+(?:\\w+\\s+){0,2}video\\b"
            + "|\\bv[i\u00ed]deo\\s+(?:oficial|officiel|ufficiale|musical|lyric)\\b"
            + "|\\bv[i\u00ed]deo\\s*clipe?\\b|\\bclipe?\\s+(?:officiel|oficial)\\b"
            + "|\\bvisuali[sz]er\\b|\\bofficial\\s+visuals?\\b|\\bvisual\\s+video\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TITLE_ONLY = Pattern.compile("\\blyrics?\\b|\\bM/V\\b|\\bMV\\b", Pattern.CASE_INSENSITIVE);

    public static boolean inTitle(String title) {
        return title != null && (PHRASES.matcher(title).find() || TITLE_ONLY.matcher(title).find());
    }
}
