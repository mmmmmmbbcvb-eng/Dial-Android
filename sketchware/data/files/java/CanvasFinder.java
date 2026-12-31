package com.my.dial;

import java.util.List;
import java.util.Locale;

/**
 * Finds the music video that can stand behind a song as its Canvas, the way the original's VideoCanvases.findFor
 * does: a search for the song, then only a video that calls itself a music video, a lyric video or a visualizer
 * (or the artist's own upload that is as long as the song) is taken. Blocking: call from a worker thread.
 */
public final class CanvasFinder {
    private CanvasFinder() { }

    private static final String[] TERMS = {
        "music video", "official video", "official mv", "(mv)", "[mv]", " m/v", "lyric video", "lyrics video",
        "visualizer", "visualiser", "official clip", "video clip", "videoclip", "clip officiel", "official lyric",
        "official visual"
    };
    private static final String[] REJECT = {
        "live", "cover", "remix", "reaction", "karaoke", "slowed", "sped up", "speed up", "8d", "nightcore",
        "instrumental", "reverb", "tutorial", "lesson", "behind the scenes", "making of", "teaser", "trailer",
        "interview", "bass boosted", "mashup"
    };

    private static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("\\([^)]*\\)|\\[[^\\]]*\\]", " ").replaceAll("[^\\p{L}\\p{N} ]", " ")
                .replaceAll("\\s+", " ").trim();
    }

    private static boolean saysVideo(String title) {
        String t = " " + (title == null ? "" : title.toLowerCase(Locale.ROOT)) + " ";
        for (int i = 0; i < TERMS.length; i++) if (t.contains(TERMS[i])) return true;
        return false;
    }

    private static boolean has(String text, String word) {
        return (" " + text + " ").contains(" " + word + " ");
    }

    /** The video id of the best candidate for [song], or null when nothing fits. Throws when the search itself failed. */
    public static String find(Song song) throws Exception {
        if (song == null || song.title == null || song.title.length() == 0) return null;
        String name = norm(song.title);
        String artist = norm(song.artist);
        if (name.length() == 0) return null;
        final Object[] out = new Object[2];
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        YtMusic.filteredAsync((song.title + " " + (song.artist == null ? "" : song.artist) + " music video").trim(), YtMusic.F_VIDEOS,
                new YtMusic.Cb<Object[]>() {
                    @Override public void onResult(Object[] v) { out[0] = v; done.countDown(); }
                    @Override public void onError(Exception e) { out[1] = e; done.countDown(); }
                });
        if (!done.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new java.io.IOException("search timed out");
        if (out[1] != null) throw (Exception) out[1];
        Object[] value = (Object[]) out[0];
        if (value == null || value.length < 2) return null;
        List<Song> videos = ((YtMusic.AllResult) value[1]).videos;
        String best = null;
        float bestScore = 0f;
        for (int i = 0; i < videos.size() && i < 12; i++) {
            Song v = videos.get(i);
            if (v == null || v.videoId == null || v.videoId.equals(song.videoId)) continue;
            String vt = norm(v.title);
            String raw = v.title == null ? "" : v.title.toLowerCase(Locale.ROOT);
            if (!vt.contains(name)) continue;                       // it has to be this song
            boolean bad = false;
            for (int k = 0; k < REJECT.length; k++) {
                String w = REJECT[k];
                if (has(raw.replaceAll("[^\\p{L}\\p{N} ]", " "), w) && !has(norm(song.title), w) && !raw.contains("official live")) { bad = true; break; }
            }
            if (bad) continue;
            boolean says = saysVideo(v.title);
            boolean byArtist = artist.length() > 0 && (norm(v.artist).contains(artist) || vt.contains(artist) || artist.contains(norm(v.artist)) && norm(v.artist).length() > 2);
            boolean sameLength = song.duration > 0 && v.duration > 0 && Math.abs(song.duration - v.duration) <= 4000L + song.duration / 25L;
            // a video that does not call itself one is only the song's picture when it is the artist's own upload of exactly this length
            if (!says && !(byArtist && sameLength)) continue;
            float score = 1f;
            if (says) score += 1.0f;
            if (byArtist) score += 1.0f;
            if (raw.contains("official")) score += 0.6f;
            if (sameLength) score += 0.8f;
            else if (song.duration > 0 && v.duration > 0 && Math.abs(song.duration - v.duration) > 60000L) score -= 1.2f;
            if (vt.equals(name) || vt.equals(artist + " " + name) || vt.equals(name + " " + artist)) score += 0.4f;
            score -= i * 0.05f;                                     // the search's own order breaks ties
            if (score > bestScore) { bestScore = score; best = v.videoId; }
        }
        return bestScore >= 2.0f ? best : null;
    }
}
