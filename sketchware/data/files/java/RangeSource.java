package com.my.dial;

import android.media.MediaDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Feeds MediaPlayer a YouTube stream in short range requests (Android 6 and up). One long request is slowed
 * down by the server, and a seek inside it can stall; short ranges arrive at line speed.
 */
public class RangeSource extends MediaDataSource {
    private static final int BLOCK = 256 * 1024;
    private static final int KEEP = 12;

    private final String url;
    private final long size;
    private volatile boolean closed;
    private final Map<Long, byte[]> blocks = new LinkedHashMap<Long, byte[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, byte[]> e) { return size() > KEEP; }
    };

    private RangeSource(String url, long size) {
        this.url = url;
        this.size = size;
    }

    /** Null when the link does not say how long the file is: it is then played the ordinary way. */
    static RangeSource of(String url) {
        int i = url.indexOf("clen=");
        if (i < 0) return null;
        int k = i + 5;
        while (k < url.length() && Character.isDigit(url.charAt(k))) k++;
        try {
            long n = Long.parseLong(url.substring(i + 5, k));
            return n > 0 ? new RangeSource(url, n) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override public synchronized int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (position >= size) return -1;
        long index = position / BLOCK;
        byte[] block = blocks.get(index);
        if (block == null) {
            block = fetch(index * BLOCK, (int) Math.min(BLOCK, size - index * BLOCK));
            blocks.put(index, block);
        }
        int from = (int) (position - index * BLOCK);
        int n = Math.min(length, block.length - from);
        System.arraycopy(block, from, buffer, offset, n);
        return n;
    }

    private byte[] fetch(long start, int length) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3 && !closed; attempt++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setRequestProperty("User-Agent", YtMusic.UA);
                c.setRequestProperty("Range", "bytes=" + start + "-" + (start + length - 1));
                if (c.getResponseCode() != 206) throw new IOException("HTTP " + c.getResponseCode());
                byte[] out = new byte[length];
                InputStream in = c.getInputStream();
                int have = 0;
                while (have < length && !closed) {
                    int n = in.read(out, have, length - have);
                    if (n < 0) throw new IOException("Stream ended early");
                    have += n;
                }
                in.close();
                if (have == length) return out;
            } catch (IOException e) {
                last = e;
                if (c != null) c.disconnect();
            }
        }
        throw last != null ? last : new IOException("Closed");
    }

    @Override public long getSize() { return size; }

    @Override public void close() { closed = true; }
}
