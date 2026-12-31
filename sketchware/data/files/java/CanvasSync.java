package com.my.dial;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Where a music video has to sit to match the song: the shift between the video's own sound and the song's, found
 * the way the original's VersionAudioAligner finds it. The first minute of both is decoded, each is turned into a
 * loudness curve (40 ms windows every 10 ms) and the two curves are slid over each other until they agree.
 *
 * Offsets read: song time = video time + offset, so the picture is shown at (song position - offset).
 * Blocking: call from a worker thread. Null means it could not be measured, which is not the same as 0.
 */
public final class CanvasSync {
    private CanvasSync() { }

    private static final double WINDOW_S = 60.0;
    private static final int HOP_MS = 10, WIN_MS = 40;
    private static final int MAX_LAG_MS = 30000, MIN_OVERLAP_MS = 8000;
    private static final double MIN_CONFIDENCE = 0.40;
    private static final int COARSE = 4;      // the search runs on every 4th frame first (40 ms), then settles on 10 ms

    /** The offset for this pair in ms, or null. */
    public static Long measure(String songVideoId, String pictureVideoId) {
        try {
            final float[][] env = new float[2][];
            final String[] ids = {pictureVideoId, songVideoId};
            Thread[] ts = new Thread[2];
            for (int i = 0; i < 2; i++) {
                final int k = i;
                ts[i] = new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            YtMusic.Src src = YtMusic.resolveSync("https://www.youtube.com/watch?v=" + ids[k], true);
                            env[k] = envelope(src.url);
                        } catch (Throwable ignored) { }
                    }
                });
                ts[i].start();
            }
            for (int i = 0; i < 2; i++) ts[i].join(45000L);
            if (env[0] == null || env[1] == null) return null;
            return correlate(env[0], env[1]);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------ decode and envelope

    /** RMS loudness every 10 ms over the first minute of [url]. */
    private static float[] envelope(String url) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            Map<String, String> headers = new HashMap<String, String>();
            headers.put("User-Agent", YtMusic.UA);
            ex.setDataSource(url, headers);
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; fmt = f; break; }
            }
            if (track < 0) return null;
            ex.selectTrack(track);
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            int rate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long limitUs = (long) (WINDOW_S * 1000000.0);
            int frames = (int) (WINDOW_S * 1000.0 / HOP_MS) + 8;
            float[] sumSq = new float[frames];
            int[] counts = new int[frames];
            // the window is 40 ms but the hop 10: every sample lands in four overlapping windows
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            long deadline = System.currentTimeMillis() + 30000L;
            long samplesSeen = 0;
            while (!outDone && System.currentTimeMillis() < deadline) {
                if (!inDone) {
                    int ib = codec.dequeueInputBuffer(10000);
                    if (ib >= 0) {
                        ByteBuffer in = codec.getInputBuffer(ib);
                        int n = ex.readSampleData(in, 0);
                        long t = ex.getSampleTime();
                        if (n < 0 || t > limitUs) {
                            codec.queueInputBuffer(ib, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(ib, 0, n, t, 0);
                            ex.advance();
                        }
                    }
                }
                int ob = codec.dequeueOutputBuffer(info, 10000);
                if (ob >= 0) {
                    if (info.size > 0) {
                        ByteBuffer out = codec.getOutputBuffer(ob);
                        out.position(info.offset);
                        out.limit(info.offset + info.size);
                        ShortBuffer sb = out.order(ByteOrder.nativeOrder()).asShortBuffer();
                        int total = sb.remaining() / Math.max(1, channels);
                        for (int s = 0; s < total; s++) {
                            float m = 0f;
                            for (int c = 0; c < channels; c++) m += sb.get() / 32768f;
                            m /= channels;
                            double tMs = (samplesSeen + s) * 1000.0 / rate;
                            int hopIdx = (int) (tMs / HOP_MS);
                            float sq = m * m;
                            // this sample belongs to the windows that start 0..30 ms before it
                            for (int w = 0; w < WIN_MS / HOP_MS; w++) {
                                int f = hopIdx - w;
                                if (f >= 0 && f < frames) { sumSq[f] += sq; counts[f]++; }
                            }
                        }
                        samplesSeen += total;
                    }
                    codec.releaseOutputBuffer(ob, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                } else if (ob == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                }
            }
            int usable = 0;
            for (int i = 0; i < frames; i++) if (counts[i] >= rate * WIN_MS / 1000 * 0.9) usable = i + 1;
            if (usable < MIN_OVERLAP_MS / HOP_MS) return null;
            float[] env = new float[usable];
            for (int i = 0; i < usable; i++) env[i] = counts[i] == 0 ? 0f : (float) Math.sqrt(sumSq[i] / counts[i]);
            return env;
        } finally {
            try { if (codec != null) { codec.stop(); } } catch (Throwable ignored) { }
            try { if (codec != null) { codec.release(); } } catch (Throwable ignored) { }
            try { ex.release(); } catch (Throwable ignored) { }
        }
    }

    // ------------------------------------------------------------ correlation

    /** [source] is the picture's curve, [target] the song's. Positive: the song's event comes later than the picture's. */
    private static Long correlate(float[] source, float[] target) {
        float[] cs = shrink(source), ct = shrink(target);
        int maxLag = MAX_LAG_MS / (HOP_MS * COARSE), minOverlap = MIN_OVERLAP_MS / (HOP_MS * COARSE);
        int[] best = search(cs, ct, -maxLag, maxLag, minOverlap);
        if (best == null) return null;
        double conf = best[1] / 10000.0;
        if (conf < MIN_CONFIDENCE) return null;
        int edgeLow = Math.max(-maxLag, -(cs.length - minOverlap)), edgeHigh = Math.min(maxLag, ct.length - minOverlap);
        if (best[0] == edgeLow || best[0] == edgeHigh) return null;       // pinned to the edge: the window was too short to trust
        // settle on 10 ms around the coarse answer
        int centre = best[0] * COARSE;
        int[] fine = search(source, target, centre - COARSE, centre + COARSE, MIN_OVERLAP_MS / HOP_MS);
        int lag = fine == null ? centre : fine[0];
        return Long.valueOf((long) lag * HOP_MS);
    }

    private static float[] shrink(float[] env) {
        int n = env.length / COARSE;
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            float s = 0f;
            for (int k = 0; k < COARSE; k++) s += env[i * COARSE + k];
            out[i] = s / COARSE;
        }
        return out;
    }

    /** Best normalised correlation over the lags; returns {lag, correlation * 10000} or null. target[i + lag] matches source[i]. */
    private static int[] search(float[] src, float[] tgt, int from, int to, int minOverlap) {
        double bestScore = -1e9;
        int bestLag = 0;
        double bestR = 0;
        int full = Math.max(1, Math.min(src.length, tgt.length));
        boolean any = false;
        for (int lag = from; lag <= to; lag++) {
            int s0 = Math.max(0, -lag), t0 = Math.max(0, lag);
            int n = Math.min(src.length - s0, tgt.length - t0);
            if (n < minOverlap) continue;
            double sx = 0, sy = 0, sxx = 0, syy = 0, sxy = 0;
            for (int i = 0; i < n; i++) {
                double x = src[s0 + i], y = tgt[t0 + i];
                sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y;
            }
            double num = sxy - sx * sy / n;
            double dx = sxx - sx * sx / n, dy = syy - sy * sy / n;
            double den = Math.sqrt(dx * dy);
            if (den <= 1e-9) continue;
            double r = num / den;
            // a correlation over a short overlap is easy to get by chance: weight by how much of the longest overlap it has
            double score = r * (0.6 + 0.4 * n / (double) full);
            if (score > bestScore) { bestScore = score; bestLag = lag; bestR = r; any = true; }
        }
        if (!any) return null;
        return new int[]{bestLag, (int) Math.round(Math.max(0, bestR) * 10000.0)};
    }
}
