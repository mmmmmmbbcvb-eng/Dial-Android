package com.my.dial;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns one of Apple Music's short HLS loops (artist covers, album covers) into a single local file that a plain
 * ExoPlayer can play. Apple's loops are CMAF: an init segment plus media segments cut out of one .mp4 by byte
 * ranges, and such segments laid end to end are an ordinary fragmented MP4. So the media3-exoplayer-hls module is not
 * needed: the playlist is read here, the pieces are fetched (neighbouring byte ranges of one file in a single
 * request), written one after the other, and the file is played from disk. MPEG-TS playlists are joined the same way.
 *
 * Nothing here touches Android, so it can be tried on any JVM. Encrypted playlists, live playlists and anything over
 * [MAX_BYTES] are refused with an IOException; the caller then simply keeps the still picture.
 */
public final class HlsClip {
    private HlsClip() { }

    /** A clip bigger than this is not a header loop. */
    static final long MAX_BYTES = 48L * 1024 * 1024;
    /** The folder is trimmed to this after every new clip, oldest first. */
    static final long CACHE_BYTES = 120L * 1024 * 1024;
    /** The largest picture and the highest bitrate taken when the playlist offers several. */
    static final int MAX_HEIGHT = 1080;
    static final long MAX_BANDWIDTH = 8_000_000L;

    private static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0 Safari/537.36";

    /** One stretch of one resource: the whole of it when [length] is -1. */
    private static final class Part {
        final String url;
        final long offset, length;
        Part(String u, long o, long l) { url = u; offset = o; length = l; }
    }

    private static final class Variant {
        String url;
        long bandwidth;
        int height;
        boolean avc;
    }

    /**
     * The local file for [playlistUrl], downloading it first when it is not already in [dir]. Blocking: call it off
     * the main thread.
     */
    public static File fetch(File dir, String playlistUrl) throws IOException {
        return fetch(dir, playlistUrl, 1080);
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Object> BUSY =
            new java.util.concurrent.ConcurrentHashMap<String, Object>();

    /** Two pages asking for the same clip share one download instead of writing over each other. */
    public static File fetch(File dir, String playlistUrl, int maxHeight) throws IOException {
        Object fresh = new Object();
        Object lock = BUSY.putIfAbsent(playlistUrl, fresh);
        if (lock == null) lock = fresh;
        synchronized (lock) { return load(dir, playlistUrl, maxHeight); }
    }

    private static File load(File dir, String playlistUrl, int maxHeight) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("no cache folder");
        String stem = sha1(playlistUrl);
        File[] have = dir.listFiles();
        if (have != null) {
            for (int i = 0; i < have.length; i++) {
                String n = have[i].getName();
                if ((n.equals(stem + ".flat.mp4") || n.equals(stem + ".ts")) && have[i].length() > 0) {
                    have[i].setLastModified(System.currentTimeMillis());
                    return have[i];
                }
            }
        }
        String base = playlistUrl;
        String text = getText(base);
        if (text.contains("#EXT-X-STREAM-INF")) {
            base = pick(base, text, maxHeight);
            text = getText(base);
        }
        if (text.contains("#EXT-X-KEY:") && !text.contains("METHOD=NONE")) throw new IOException("encrypted");
        if (!text.contains("#EXT-X-ENDLIST")) throw new IOException("not a finished clip");

        List<Part> parts = new ArrayList<Part>();
        boolean fmp4 = readParts(base, text, parts);
        if (parts.isEmpty()) throw new IOException("empty playlist");
        parts = merge(parts);

        File out = new File(dir, stem + (fmp4 ? ".flat.mp4" : ".ts"));
        File tmp = new File(dir, stem + ".part");
        long total = 0;
        OutputStream os = new FileOutputStream(tmp);
        try {
            for (int i = 0; i < parts.size(); i++) {
                total += copy(parts.get(i), os, MAX_BYTES - total);
            }
        } catch (IOException e) {
            try { os.close(); } catch (IOException ignored) { }
            tmp.delete();
            throw e;
        }
        os.close();
        if (fmp4 && total > 0) {
            // Android's MediaPlayer stops on the fragmented file (-1007), so it is rewritten as a plain MP4
            File flat = new File(dir, stem + ".flat.part");
            try { flatten(tmp, flat); }
            catch (Throwable e) {
                tmp.delete();
                flat.delete();
                throw new IOException("could not rewrite the clip: " + e);
            }
            tmp.delete();
            tmp = flat;
        }
        if (total <= 0 || !tmp.renameTo(out)) {
            tmp.delete();
            throw new IOException("could not store the clip");
        }
        trim(dir, out);
        return out;
    }

    // ------------------------------------------------------------------ fragmented MP4 to plain MP4

    private static final class Sample {
        long pos;
        int size, dur, cts;
        boolean sync;
    }

    /** Rewrites the video track of a fragmented MP4 as ftyp + mdat + moov. Sound is dropped: the loop is muted. */
    static void flatten(File in, File out) throws IOException {
        java.io.RandomAccessFile r = new java.io.RandomAccessFile(in, "r");
        try {
            byte[] tkhd = null, hdlr = null, vmhd = null, dinf = null, stsd = null;
            int track = -1, scale = 0, defDur = 0, defSize = 0, defFlags = 0;
            List<Sample> all = new ArrayList<Sample>();
            long at = 0, end = r.length();
            while (at + 8 <= end) {
                r.seek(at);
                long size = r.readInt() & 0xffffffffL;
                int type = r.readInt();
                int head = 8;
                if (size == 1) { size = r.readLong(); head = 16; }
                else if (size == 0) size = end - at;
                if (size < head || at + size > end) throw new IOException("bad box");
                boolean moov = type == id("moov") && stsd == null, moof = type == id("moof");
                if (moov || moof) {
                    byte[] box = new byte[(int) (size - head)];
                    r.readFully(box);
                    java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(box);
                    if (moov) {
                        List<java.nio.ByteBuffer> traks = children(b, "trak");
                        for (int i = 0; i < traks.size() && stsd == null; i++) {
                            java.nio.ByteBuffer mdia = child(traks.get(i), "mdia");
                            byte[] h = whole(mdia, "hdlr");
                            if (java.nio.ByteBuffer.wrap(h).getInt(16) != id("vide")) continue;
                            hdlr = h;
                            tkhd = whole(traks.get(i), "tkhd");
                            track = java.nio.ByteBuffer.wrap(tkhd).getInt(tkhd[8] == 1 ? 28 : 20);
                            byte[] mdhd = whole(mdia, "mdhd");
                            scale = java.nio.ByteBuffer.wrap(mdhd).getInt(mdhd[8] == 1 ? 28 : 20);
                            java.nio.ByteBuffer minf = child(mdia, "minf");
                            vmhd = whole(minf, "vmhd");
                            dinf = whole(minf, "dinf");
                            stsd = whole(child(minf, "stbl"), "stsd");
                        }
                        List<java.nio.ByteBuffer> mvex = children(b, "mvex");
                        if (!mvex.isEmpty()) {
                            List<java.nio.ByteBuffer> trex = children(mvex.get(0), "trex");
                            for (int i = 0; i < trex.size(); i++) {
                                java.nio.ByteBuffer t = trex.get(i);
                                if (t.getInt(t.position() + 4) != track) continue;
                                defDur = t.getInt(t.position() + 12);
                                defSize = t.getInt(t.position() + 16);
                                defFlags = t.getInt(t.position() + 20);
                            }
                        }
                    } else {
                        List<java.nio.ByteBuffer> trafs = children(b, "traf");
                        for (int i = 0; i < trafs.size(); i++) {
                            java.nio.ByteBuffer h = child(trafs.get(i), "tfhd");
                            int flags = h.getInt() & 0xffffff;
                            if (h.getInt() != track) continue;
                            long base = at;
                            if ((flags & 0x1) != 0) base = h.getLong();
                            if ((flags & 0x2) != 0) h.getInt();
                            int dur = (flags & 0x8) != 0 ? h.getInt() : defDur;
                            int len = (flags & 0x10) != 0 ? h.getInt() : defSize;
                            int fl = (flags & 0x20) != 0 ? h.getInt() : defFlags;
                            long pos = base;
                            List<java.nio.ByteBuffer> runs = children(trafs.get(i), "trun");
                            for (int k = 0; k < runs.size(); k++) {
                                java.nio.ByteBuffer t = runs.get(k);
                                int f = t.getInt() & 0xffffff;
                                int count = t.getInt();
                                if ((f & 0x1) != 0) pos = base + t.getInt();
                                boolean hasFirst = (f & 0x4) != 0;
                                int first = hasFirst ? t.getInt() : 0;
                                for (int n = 0; n < count; n++) {
                                    Sample x = new Sample();
                                    x.dur = (f & 0x100) != 0 ? t.getInt() : dur;
                                    x.size = (f & 0x200) != 0 ? t.getInt() : len;
                                    int sf = (f & 0x400) != 0 ? t.getInt() : (n == 0 && hasFirst ? first : fl);
                                    x.cts = (f & 0x800) != 0 ? t.getInt() : 0;
                                    x.sync = (sf & 0x10000) == 0;
                                    x.pos = pos;
                                    if (x.size <= 0 || pos < 0 || pos + x.size > end) throw new IOException("bad sample");
                                    pos += x.size;
                                    all.add(x);
                                }
                            }
                        }
                    }
                }
                at += size;
            }
            if (stsd == null || all.isEmpty() || scale <= 0) throw new IOException("no video");
            write(r, out, all, scale, tkhd, hdlr, vmhd, dinf, stsd);
        } finally {
            r.close();
        }
    }

    private static void write(java.io.RandomAccessFile r, File out, List<Sample> all, int scale,
            byte[] tkhd, byte[] hdlr, byte[] vmhd, byte[] dinf, byte[] stsd) throws IOException {
        int n = all.size(), syncs = 0;
        long data = 0, dur = 0;
        boolean cts = false, negative = false;
        for (int i = 0; i < n; i++) {
            Sample x = all.get(i);
            data += x.size;
            dur += x.dur;
            if (x.sync) syncs++;
            if (x.cts != 0) cts = true;
            if (x.cts < 0) negative = true;
        }
        int ms = (int) (dur * 1000 / scale);
        byte[] ftyp = box("ftyp", ints(id("isom"), 512, id("isom"), id("mp41")));

        java.nio.ByteBuffer stts = java.nio.ByteBuffer.allocate(8 + n * 8);
        stts.putInt(0).putInt(n);
        java.nio.ByteBuffer ctts = java.nio.ByteBuffer.allocate(8 + n * 8);
        ctts.putInt(negative ? 0x01000000 : 0).putInt(n);
        java.nio.ByteBuffer stss = java.nio.ByteBuffer.allocate(8 + syncs * 4);
        stss.putInt(0).putInt(syncs);
        java.nio.ByteBuffer stsz = java.nio.ByteBuffer.allocate(12 + n * 4);
        stsz.putInt(0).putInt(0).putInt(n);
        for (int i = 0; i < n; i++) {
            Sample x = all.get(i);
            stts.putInt(1).putInt(x.dur);
            ctts.putInt(1).putInt(x.cts);
            if (x.sync) stss.putInt(i + 1);
            stsz.putInt(x.size);
        }
        byte[] stbl = box("stbl", stsd, box("stts", stts.array()),
                cts ? box("ctts", ctts.array()) : new byte[0],
                box("stss", stss.array()),
                box("stsc", ints(0, 1, 1, n, 1)),
                box("stsz", stsz.array()),
                box("stco", ints(0, 1, ftyp.length + 8)));

        // version 0 headers
        byte[] mdhd = box("mdhd", ints(0, 0, 0, scale, (int) dur, 0x55c40000));
        byte[] mvhd = box("mvhd", ints(0, 0, 0, 1000, ms, 0x00010000, 0x01000000, 0, 0,
                0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000, 0, 0, 0, 0, 0, 0, 2));
        java.nio.ByteBuffer th = java.nio.ByteBuffer.allocate(84);
        th.putInt(3).putInt(0).putInt(0).putInt(1).putInt(0).putInt(ms);
        th.position(40);
        th.put(tkhd, tkhd.length - 44, 44);      // the matrix, width and height
        byte[] moov = box("moov", mvhd, box("trak", box("tkhd", th.array()),
                box("mdia", mdhd, hdlr, box("minf", vmhd, dinf, stbl))));

        OutputStream os = new java.io.BufferedOutputStream(new FileOutputStream(out));
        try {
            os.write(ftyp);
            os.write(ints((int) (data + 8), id("mdat")));
            byte[] buf = new byte[65536];
            for (int i = 0; i < n; i++) {
                r.seek(all.get(i).pos);
                for (int left = all.get(i).size; left > 0; ) {
                    int got = Math.min(left, buf.length);
                    r.readFully(buf, 0, got);
                    os.write(buf, 0, got);
                    left -= got;
                }
            }
            os.write(moov);
        } finally {
            os.close();
        }
    }

    private static int id(String s) {
        return s.charAt(0) << 24 | s.charAt(1) << 16 | s.charAt(2) << 8 | s.charAt(3);
    }

    private static byte[] ints(int... v) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(v.length * 4);
        for (int i = 0; i < v.length; i++) b.putInt(v[i]);
        return b.array();
    }

    private static byte[] box(String type, byte[]... body) {
        int len = 8;
        for (int i = 0; i < body.length; i++) len += body[i].length;
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(len);
        b.putInt(len).putInt(id(type));
        for (int i = 0; i < body.length; i++) b.put(body[i]);
        return b.array();
    }

    /** The bodies of the boxes of one type directly inside [in], which is left as it was. */
    private static List<java.nio.ByteBuffer> children(java.nio.ByteBuffer in, String type) throws IOException {
        List<java.nio.ByteBuffer> found = new ArrayList<java.nio.ByteBuffer>();
        int at = in.position();
        while (at + 8 <= in.limit()) {
            int size = in.getInt(at);
            if (size < 8 || size > in.limit() - at) throw new IOException("bad box");
            if (in.getInt(at + 4) == id(type)) {
                java.nio.ByteBuffer c = java.nio.ByteBuffer.wrap(in.array(), in.arrayOffset() + at + 8, size - 8);
                found.add(c.slice());
            }
            at += size;
        }
        return found;
    }

    private static java.nio.ByteBuffer child(java.nio.ByteBuffer in, String type) throws IOException {
        List<java.nio.ByteBuffer> c = children(in, type);
        if (c.isEmpty()) throw new IOException("no " + type);
        return c.get(0);
    }

    /** A child box with its header, ready to be copied. */
    private static byte[] whole(java.nio.ByteBuffer in, String type) throws IOException {
        java.nio.ByteBuffer c = child(in, type);
        byte[] body = new byte[c.remaining()];
        c.duplicate().get(body);
        return box(type, body);
    }

    // ------------------------------------------------------------------ playlists

    /** Chooses the rendition to take from a master playlist and returns its absolute URL. */
    static String pick(String base, String master, int maxHeight) throws IOException {
        List<Variant> all = new ArrayList<Variant>();
        String[] lines = master.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (!l.startsWith("#EXT-X-STREAM-INF:")) continue;
            String attrs = l.substring("#EXT-X-STREAM-INF:".length());
            String uri = null;
            for (int j = i + 1; j < lines.length; j++) {
                String n = lines[j].trim();
                if (n.length() == 0 || n.startsWith("#")) continue;
                uri = n;
                break;
            }
            if (uri == null) continue;
            Variant v = new Variant();
            v.url = resolve(base, uri);
            v.bandwidth = parseLong(attr(attrs, "AVERAGE-BANDWIDTH"), parseLong(attr(attrs, "BANDWIDTH"), 0L));
            String res = attr(attrs, "RESOLUTION");
            int x = res == null ? -1 : res.toLowerCase(Locale.ROOT).indexOf('x');
            v.height = x < 0 ? 0 : (int) parseLong(res.substring(x + 1), 0L);
            String codecs = attr(attrs, "CODECS");
            v.avc = codecs == null || codecs.toLowerCase(Locale.ROOT).contains("avc1");
            all.add(v);
        }
        if (all.isEmpty()) throw new IOException("no renditions");
        // H.264 plays everywhere; HEVC only where there is a decoder, so it is the second choice
        List<Variant> pool = new ArrayList<Variant>();
        for (int i = 0; i < all.size(); i++) if (all.get(i).avc) pool.add(all.get(i));
        if (pool.isEmpty()) pool = all;
        Variant best = null;
        for (int i = 0; i < pool.size(); i++) {
            Variant v = pool.get(i);
            long cap = maxHeight >= MAX_HEIGHT ? MAX_BANDWIDTH : MAX_BANDWIDTH / 2;
            if (v.height > maxHeight || (v.bandwidth > cap && v.bandwidth > 0)) continue;
            if (best == null || v.height > best.height || (v.height == best.height && v.bandwidth > best.bandwidth)) best = v;
        }
        if (best == null) {
            for (int i = 0; i < pool.size(); i++) {
                Variant v = pool.get(i);
                if (best == null || v.bandwidth < best.bandwidth) best = v;
            }
        }
        return best.url;
    }

    /** Fills [out] with the pieces in playing order; true when they are fragmented MP4 (there is an init segment). */
    static boolean readParts(String base, String text, List<Part> out) throws IOException {
        String[] lines = text.split("\\r?\\n");
        boolean fmp4 = false;
        long pendingLen = -1, pendingOff = -1;
        String lastUrl = null;
        long lastEnd = 0;
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.length() == 0) continue;
            if (l.startsWith("#EXT-X-MAP:")) {
                String attrs = l.substring("#EXT-X-MAP:".length());
                String uri = attr(attrs, "URI");
                if (uri == null) throw new IOException("bad map");
                String url = resolve(base, uri);
                String br = attr(attrs, "BYTERANGE");
                long len = -1, off = 0;
                if (br != null) {
                    int at = br.indexOf('@');
                    len = parseLong(at < 0 ? br : br.substring(0, at), -1L);
                    off = at < 0 ? 0 : parseLong(br.substring(at + 1), 0L);
                }
                out.add(new Part(url, off, len));
                fmp4 = true;
            } else if (l.startsWith("#EXT-X-BYTERANGE:")) {
                String br = l.substring("#EXT-X-BYTERANGE:".length());
                int at = br.indexOf('@');
                pendingLen = parseLong(at < 0 ? br : br.substring(0, at), -1L);
                pendingOff = at < 0 ? -1 : parseLong(br.substring(at + 1), -1L);
            } else if (!l.startsWith("#")) {
                String url = resolve(base, l);
                if (pendingLen >= 0) {
                    // a range without an offset starts where the previous range of the same file ended
                    long off = pendingOff >= 0 ? pendingOff : (url.equals(lastUrl) ? lastEnd : 0);
                    out.add(new Part(url, off, pendingLen));
                    lastUrl = url;
                    lastEnd = off + pendingLen;
                } else {
                    out.add(new Part(url, 0, -1));
                    lastUrl = null;
                }
                pendingLen = -1;
                pendingOff = -1;
            }
        }
        return fmp4;
    }

    /** Neighbouring byte ranges of one file become one request. */
    static List<Part> merge(List<Part> in) {
        List<Part> out = new ArrayList<Part>();
        for (int i = 0; i < in.size(); i++) {
            Part p = in.get(i);
            if (!out.isEmpty() && p.length >= 0) {
                Part q = out.get(out.size() - 1);
                if (q.length >= 0 && q.url.equals(p.url) && q.offset + q.length == p.offset) {
                    out.set(out.size() - 1, new Part(q.url, q.offset, q.length + p.length));
                    continue;
                }
            }
            out.add(p);
        }
        return out;
    }

    // ------------------------------------------------------------------ http

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", UA);
        return c;
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection c = open(url);
        try {
            if (c.getResponseCode() != 200) throw new IOException("playlist " + c.getResponseCode());
            InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bo.write(buf, 0, n);
                if (bo.size() > 2 * 1024 * 1024) throw new IOException("playlist too large");
            }
            in.close();
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    /** Appends one part to [os]; returns the bytes written, and fails when they would pass [room]. */
    private static long copy(Part p, OutputStream os, long room) throws IOException {
        if (p.length >= SPLIT_FROM && p.length <= room) {
            byte[][] got = parallel(p);
            if (got != null) {
                for (int i = 0; i < got.length; i++) os.write(got[i]);
                return p.length;
            }
        }
        HttpURLConnection c = open(p.url);
        try {
            boolean ranged = p.length >= 0;
            if (ranged) c.setRequestProperty("Range", "bytes=" + p.offset + "-" + (p.offset + p.length - 1));
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("segment " + code);
            InputStream in = c.getInputStream();
            // a server that ignores Range sends the whole file: skip to the stretch wanted
            long skip = ranged && code == 200 ? p.offset : 0;
            while (skip > 0) {
                long s = in.skip(skip);
                if (s <= 0) {
                    if (in.read() < 0) throw new IOException("short segment");
                    s = 1;
                }
                skip -= s;
            }
            long want = ranged ? p.length : Long.MAX_VALUE;
            long done = 0;
            byte[] buf = new byte[16384];
            while (done < want) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, want - done));
                if (n < 0) break;
                os.write(buf, 0, n);
                done += n;
                if (done > room) throw new IOException("too large");
            }
            in.close();
            if (ranged && done != want) throw new IOException("short segment");
            return done;
        } finally {
            c.disconnect();
        }
    }

    private static final long SPLIT_FROM = 512 * 1024;
    private static final int PIECES = 4;
    private static final java.util.concurrent.ExecutorService NET = java.util.concurrent.Executors.newCachedThreadPool();

    /** One long range as four requests side by side; null (take it in one go) if any of them does not come whole. */
    private static byte[][] parallel(final Part p) {
        List<java.util.concurrent.Future<byte[]>> jobs = new ArrayList<java.util.concurrent.Future<byte[]>>();
        long step = p.length / PIECES;
        for (int i = 0; i < PIECES; i++) {
            final long from = p.offset + i * step;
            final int size = (int) (i == PIECES - 1 ? p.length - i * step : step);
            jobs.add(NET.submit(new java.util.concurrent.Callable<byte[]>() {
                @Override public byte[] call() throws Exception {
                    HttpURLConnection c = open(p.url);
                    try {
                        c.setRequestProperty("Range", "bytes=" + from + "-" + (from + size - 1));
                        if (c.getResponseCode() != 206) throw new IOException("no ranges");
                        byte[] out = new byte[size];
                        java.io.DataInputStream in = new java.io.DataInputStream(c.getInputStream());
                        in.readFully(out);
                        in.close();
                        return out;
                    } finally {
                        c.disconnect();
                    }
                }
            }));
        }
        byte[][] all = new byte[PIECES][];
        try {
            for (int i = 0; i < PIECES; i++) all[i] = jobs.get(i).get();
        } catch (Exception e) {
            for (int i = 0; i < jobs.size(); i++) jobs.get(i).cancel(true);
            return null;
        }
        return all;
    }

    // ------------------------------------------------------------------ helpers

    /** The value of [name] in an attribute list such as A=1,B="x,y"; quotes removed. */
    static String attr(String list, String name) {
        int i = 0, n = list.length();
        while (i < n) {
            int eq = list.indexOf('=', i);
            if (eq < 0) return null;
            String key = list.substring(i, eq).trim();
            int j = eq + 1;
            String val;
            if (j < n && list.charAt(j) == '"') {
                int end = list.indexOf('"', j + 1);
                if (end < 0) end = n;
                val = list.substring(j + 1, end);
                i = end + 1;
                if (i < n && list.charAt(i) == ',') i++;
            } else {
                int end = list.indexOf(',', j);
                if (end < 0) end = n;
                val = list.substring(j, end).trim();
                i = end + 1;
            }
            if (key.equals(name)) return val;
        }
        return null;
    }

    private static long parseLong(String s, long def) {
        if (s == null) return def;
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return def; }
    }

    static String resolve(String base, String ref) throws IOException {
        return new URL(new URL(base), ref).toString();
    }

    private static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 10; i++) b.append(String.format(Locale.ROOT, "%02x", d[i] & 0xff));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /** Keeps the folder under [CACHE_BYTES], dropping the least recently used clips; [keep] is never dropped. */
    private static void trim(File dir, File keep) {
        File[] all = dir.listFiles();
        if (all == null) return;
        long total = 0;
        for (int i = 0; i < all.length; i++) total += all[i].length();
        if (total <= CACHE_BYTES) return;
        java.util.Arrays.sort(all, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (int i = 0; i < all.length && total > CACHE_BYTES; i++) {
            if (all[i].equals(keep)) continue;
            total -= all[i].length();
            all[i].delete();
        }
    }
}
