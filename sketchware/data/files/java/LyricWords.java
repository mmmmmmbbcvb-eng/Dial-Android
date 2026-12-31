package com.my.dial;

import android.text.TextPaint;

import java.util.ArrayList;
import java.util.List;

/**
 * Words with a time of their own for a line that LRCLIB only gives one time for, and the held-note treatment the
 * original gives them (LyricLine.kt's GrowingWord): a word carried long enough swells, lifts and lights letter by
 * letter, each letter a beat behind the one before.
 *
 * A line's words are spread over the time it is sung (by their length); when the line is followed by a pause longer
 * than the words need, the pause is the last word being carried, which is where a held note is in a song. Real word
 * times (a provider that has them) would replace [build]'s estimate and leave everything else as it is.
 */
final class LyricWords {

    static final class Word {
        int from, to;                 // the word's letters in the line's text, [from, to), without its punctuation
        int tokenStart;               // where the token (with its punctuation) starts
        int tokenEnd;                 // the token's end, with its trailing space, for measuring
        long startMs, endMs;
        float x0, x1;                 // where the word starts and ends along the line, in pixels, laid end to end
        Grow grow;                    // null unless the word is held long enough
    }

    final Word[] words;
    final float totalWidth;
    final List<Grow> growing = new ArrayList<Grow>();

    private LyricWords(Word[] w, float total) {
        words = w;
        totalWidth = total;
        for (int i = 0; i < w.length; i++) if (w[i].grow != null) growing.add(w[i].grow);
    }

    /** How far through the line's width the sweep is at [nowMs], 0..1. */
    float progress(long nowMs) {
        if (words.length == 0) return 0f;
        if (nowMs <= words[0].startMs) return 0f;
        Word last = words[words.length - 1];
        if (nowMs >= last.endMs) return 1f;
        for (int i = 0; i < words.length; i++) {
            Word w = words[i];
            if (nowMs < w.endMs) {
                float f = (nowMs - w.startMs) / (float) Math.max(1L, w.endMs - w.startMs);
                f = Math.max(0f, Math.min(1f, f));
                return Math.min(1f, (w.x0 + (w.x1 - w.x0) * f) / Math.max(1f, totalWidth));
            }
        }
        return 1f;
    }

    /** From a source's own word times: {from, to, startMs, endMs} for each word of [text]. */
    static LyricWords timed(String text, long[][] times, TextPaint paint) {
        Word[] out = new Word[times.length];
        List<Word> list = new ArrayList<Word>();
        float cum = 0f;
        for (int k = 0; k < times.length; k++) {
            Word w = new Word();
            w.from = w.tokenStart = (int) times[k][0];
            w.to = (int) times[k][1];
            w.tokenEnd = k + 1 < times.length ? (int) times[k + 1][0] : text.length();
            w.startMs = times[k][2];
            w.endMs = Math.max(w.startMs + 1, times[k][3]);
            w.x0 = cum;
            cum += paint.measureText(text, w.tokenStart, w.tokenEnd);
            w.x1 = cum;
            if (canGrow(text.substring(w.from, w.to), w.endMs - w.startMs)) w.grow = new Grow(w.from, w.to, w.startMs, w.endMs);
            out[k] = w;
        }
        return new LyricWords(out, cum);
    }

    static LyricWords build(String text, long timeMs, long endMs, TextPaint paint) {
        List<Word> out = new ArrayList<Word>();
        int n = text.length(), i = 0, totalChars = 0, weights = 0;
        List<int[]> tokens = new ArrayList<int[]>();
        while (i < n) {
            while (i < n && Character.isWhitespace(text.charAt(i))) i++;
            if (i >= n) break;
            int s = i;
            while (i < n && !Character.isWhitespace(text.charAt(i))) i++;
            tokens.add(new int[]{s, i});
            totalChars += i - s;
            weights += (i - s) + 1;
        }
        if (tokens.isEmpty()) return new LyricWords(new Word[0], 1f);
        long dur = Math.max(1L, endMs - timeMs);
        // the time the words need; what is left over, less a breath before the next line, is the last word being carried
        long speech = Math.max(800L, Math.min(dur, totalChars * 85L));
        long extra = dur - speech - 250L;
        if (extra < 600L) { extra = 0L; speech = dur; }
        float cumPx = 0f;
        int cumW = 0;
        for (int k = 0; k < tokens.size(); k++) {
            int[] t = tokens.get(k);
            Word w = new Word();
            int from = t[0], to = t[1];
            while (from < to && !Character.isLetterOrDigit(text.charAt(from))) from++;
            while (to > from && !Character.isLetterOrDigit(text.charAt(to - 1))) to--;
            if (to <= from) { from = t[0]; to = t[1]; }
            w.from = from;
            w.to = to;
            int wt = (t[1] - t[0]) + 1;
            w.startMs = timeMs + speech * cumW / weights;
            cumW += wt;
            w.endMs = timeMs + speech * cumW / weights;
            if (k == tokens.size() - 1) w.endMs += extra;
            int endMeasure = k == tokens.size() - 1 ? t[1] : Math.min(n, t[1] + 1);
            float px = paint.measureText(text, t[0], endMeasure);
            w.x0 = cumPx;
            cumPx += px;
            w.x1 = cumPx;
            w.tokenStart = t[0];
            w.tokenEnd = endMeasure;
            if (canGrow(text.substring(w.from, w.to), w.endMs - w.startMs)) w.grow = new Grow(w.from, w.to, w.startMs, w.endMs);
            out.add(w);
        }
        return new LyricWords(out.toArray(new Word[out.size()]), cumPx);
    }

    // ------------------------------------------------------------ which words are held (LyricLine.kt)

    private static boolean blockOrJoined(char c) {
        return (c >= '\u4e00' && c <= '\u9fff') || (c >= '\u3040' && c <= '\u309f') || (c >= '\u30a0' && c <= '\u30ff')
                || (c >= '\uac00' && c <= '\ud7af') || (c >= '\u0590' && c <= '\u08ff');
    }

    private static boolean canGrow(String word, long held) {
        int len = word.length();
        if (len == 0 || len > 7) return false;
        if (word.indexOf('-') >= 0) return false;
        for (int i = 0; i < len; i++) if (blockOrJoined(word.charAt(i))) return false;
        if (len == 1) return held >= 1100L;
        if (len <= 3) return held >= 1360L + (len - 2) * 140L;
        if (len == 4) return held >= 1050L;
        return held >= 900L && held >= len * 200L;
    }

    private static float smooth(float f) { return f * f * (3f - 2f * f); }

    private static float decayRate(int length, float held) {
        boolean lng = length > 5, quick = held < 1200f;
        if (!lng && !quick) return 0f;
        float strength = 0f;
        if (lng) strength += Math.min((length - 5) / 5f, 1f) * 0.4f;
        if (quick) {
            float shortF = Math.max(0f, 1f - (held - 800f) / 400f);
            strength += shortF * (length > 3 ? 0.3f : 0.1f);
        }
        return Math.min(strength, 0.7f);
    }

    /** One held word, animated a letter at a time. Peaks are worked out once; a frame only asks where each letter has got to. */
    static final class Grow {
        static final float STAGGER = 0.09f, SPAN = 1.5f, IN = 0.25f, HOLD = 0.30f, OUT = 0.75f;
        final int from, to, chars;
        final long startMs, endMs, restsAtMs;
        private final float[] scalePeak, shiftPeak, risePeak, bloomPeak;

        Grow(int from, int to, long startMs, long endMs) {
            this.from = from;
            this.to = to;
            this.startMs = startMs;
            this.endMs = endMs;
            chars = to - from;
            scalePeak = new float[chars];
            shiftPeak = new float[chars];
            risePeak = new float[chars];
            bloomPeak = new float[chars];
            float held = Math.max(1L, endMs - startMs);
            float earned = Math.max(0f, Math.min(1f, (held - 400f) / (3000f - 400f)));
            earned = earned * earned * earned;
            float decay = decayRate(chars, held);
            float bloomPace = Math.min(1.1f, held / 1500f);
            float bloomSpread = chars <= 3 ? 0.85f : chars >= 6 ? 1.1f : 1f;
            float base = chars <= 3 ? 0.05f : 0.04f;
            float liftPace = Math.max(0.3f, Math.min(1f, held / 2000f));
            for (int i = 0; i < chars; i++) {
                float place = chars > 1 ? i / (float) (chars - 1) : 0f;
                float reach = earned * (1f - place * decay);
                float scale = 1f + base + reach * 0.08f;
                scalePeak[i] = scale * 0.98f;
                bloomPeak[i] = (0.35f + reach * 0.45f) * bloomPace * bloomSpread;
                risePeak[i] = ((scale - 1f) / 0.1f) * liftPace;
                float centre = (i + 0.5f) / chars;
                shiftPeak[i] = (centre - 0.5f) * 2f * (scale - 1f) * (25f / 34f) * 0.98f;
            }
            float last = Math.max(0, chars - 1) * STAGGER + SPAN;
            restsAtMs = startMs + (long) (held * last);
        }

        boolean active(long pos) { return pos >= startMs && pos <= restsAtMs; }

        /** out = {scale, shift (ems), rise (multiples of the sung-word lift), bloom 0..1} for letter [ci] at [pos]. */
        void sample(int ci, long pos, float[] out) {
            float span = Math.max(1L, endMs - startMs);
            float elapsed = pos - startMs - ci * span * STAGGER;
            float phase = Math.max(0f, Math.min(1f, elapsed / (span * SPAN)));
            float peak = scalePeak[ci];
            if (phase < IN) {
                float t = smooth(phase / IN);
                out[0] = 1f + (peak - 1f) * t; out[1] = shiftPeak[ci] * t; out[2] = risePeak[ci] * t; out[3] = bloomPeak[ci] * t;
            } else if (phase < HOLD) {
                out[0] = peak; out[1] = shiftPeak[ci]; out[2] = risePeak[ci]; out[3] = bloomPeak[ci];
            } else if (phase < OUT) {
                float t = smooth((phase - HOLD) / (OUT - HOLD));
                out[0] = peak + (1f - peak) * t; out[1] = shiftPeak[ci] * (1f - t);
                out[2] = risePeak[ci] + (1f - risePeak[ci]) * t; out[3] = bloomPeak[ci] * (1f - t);
            } else {
                out[0] = 1f; out[1] = 0f; out[2] = 1f; out[3] = 0f;
            }
        }
    }
}
