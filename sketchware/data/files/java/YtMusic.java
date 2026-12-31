package com.my.dial;

import android.os.Handler;
import android.os.Looper;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.ChannelInfoItem;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.soundcloud.linkHandler.SoundcloudSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * YouTube Music through NewPipe Extractor.
 * Every call runs on a background thread and answers on the main thread.
 * Written against NewPipeExtractor v0.24.x (see README).
 */
public class YtMusic {

    public static final String UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";

    public interface SearchCb {
        void onResult(List<Song> list);

        void onError(Exception e);
    }

    public interface ResolveCb {
        void onResult(String url, long durationMs);

        void onError(Exception e);
    }

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2);
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static boolean ready;

    private static synchronized void init() {
        if (ready) return;
        NewPipe.init(new NpDownloader(), new Localization("en", "US"), new ContentCountry("US"));
        ready = true;
    }

    // ------------------------------------------------------------ search

    public static void searchAsync(final String query, final SearchCb cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<Song> out = AiMusicFilter.songs(search(query));
                    UI.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(out);
                        }
                    });
                } catch (final Exception e) {
                    UI.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onError(e);
                        }
                    });
                }
            }
        });
    }

    /** The same search for a worker thread of the caller's own (Spotify matching). */
    public static List<Song> searchBlocking(String query) throws Exception {
        List<Song> out = search(query);
        // not in YouTube Music's catalogue: it may still be on YouTube as an ordinary video
        return out.isEmpty() ? web(query) : out;
    }

    // ------------------------------------------------------------ outside YouTube Music's catalogue

    static boolean isCloud(String url) { return url != null && url.contains("soundcloud.com"); }

    private static StreamingService serviceOf(String url) {
        return isCloud(url) ? ServiceList.SoundCloud : ServiceList.YouTube;
    }

    /** All of YouTube: uploads, remixes and local songs the music catalogue does not list. */
    static List<Song> web(String query) throws Exception {
        init();
        return rows(ServiceList.YouTube, query, YoutubeSearchQueryHandlerFactory.VIDEOS, "YouTube");
    }

    static List<Song> cloud(String query) throws Exception {
        init();
        return rows(ServiceList.SoundCloud, query, SoundcloudSearchQueryHandlerFactory.TRACKS, "SoundCloud");
    }

    private static List<Song> rows(StreamingService service, String query, String filter, String album) throws Exception {
        SearchQueryHandler q = service.getSearchQHFactory().fromQuery(query, Collections.singletonList(filter), "");
        return streamRows(SearchInfo.getInfo(service, q).getRelatedItems(), album);
    }

    private static List<Song> streamRows(List<InfoItem> l, String album) {
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof StreamInfoItem)) continue;
            StreamInfoItem si = (StreamInfoItem) l.get(i);
            if (si.getStreamType() == StreamType.LIVE_STREAM) continue;
            out.add(songOf(si, album, null));
        }
        return out;
    }

    private static List<Song> search(String query) throws Exception {
        init();
        StreamingService yt = ServiceList.YouTube;
        SearchQueryHandler q = yt.getSearchQHFactory().fromQuery(query,
                Collections.singletonList(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "");
        SearchInfo info = SearchInfo.getInfo(yt, q);
        List<Song> out = new ArrayList<Song>();
        List<InfoItem> items = info.getRelatedItems();
        for (int i = 0; i < items.size(); i++) {
            InfoItem it = items.get(i);
            if (!(it instanceof StreamInfoItem)) continue;
            StreamInfoItem si = (StreamInfoItem) it;
            if (si.getStreamType() == StreamType.LIVE_STREAM) continue;
            Song s = new Song();
            s.remote = true;
            s.webUrl = si.getUrl();
            s.videoId = videoId(s.webUrl);
            s.id = Song.idFor(s.videoId);
            s.title = ColorUtil.clean(si.getName());
            s.artist = artistFor(si, s.title);
            s.album = "YouTube Music";
            s.duration = si.getDuration() > 0 ? si.getDuration() * 1000L : 0L;
            s.thumbUrl = bestThumb(si.getThumbnails());
            s.channelId = si.getUploaderUrl();
            s.views = Math.max(0L, si.getViewCount());
            out.add(s);
        }
        return out;
    }

    /** The artist of a stream item: its uploader, else the "Artist - Title" part of the title. */
    private static String artistFor(StreamInfoItem si, String title) {
        String a = artistOf(si.getUploaderName());
        if (!"Unknown artist".equals(a)) return a;
        if (title != null) {
            int k = title.indexOf(" - ");
            if (k > 0 && k < title.length() - 3) return title.substring(0, k).trim();
        }
        return a;
    }

    /** Its own threads: fixArtists runs on POOL, and waiting there on more POOL work could never finish. */
    private static final ExecutorService LOOKUPS = Executors.newFixedThreadPool(4);

    private static final java.util.Map<String, String> ARTIST_CACHE = new java.util.concurrent.ConcurrentHashMap<String, String>();

    /**
     * Blocking (worker thread): names the songs the search left without an artist from their own page. The lookups run
     * side by side and are given 4 seconds in all, so a search never waits on them one after another.
     */
    static void fixArtists(List<Song> list) {
        final List<Song> need = new ArrayList<Song>();
        for (int i = 0; i < list.size() && need.size() < 8; i++) {
            Song s = list.get(i);
            if (s.artist != null && !"Unknown artist".equals(s.artist)) continue;
            if (s.webUrl == null || s.videoId == null) continue;
            String known = ARTIST_CACHE.get(s.videoId);
            if (known != null) { s.artist = known; continue; }
            need.add(s);
        }
        if (need.isEmpty()) return;
        List<java.util.concurrent.Future<String>> jobs = new ArrayList<java.util.concurrent.Future<String>>();
        for (int i = 0; i < need.size(); i++) {
            final Song s = need.get(i);
            jobs.add(LOOKUPS.submit(new java.util.concurrent.Callable<String>() {
                @Override public String call() throws Exception {
                    String n = artistOf(StreamInfo.getInfo(ServiceList.YouTube, s.webUrl).getUploaderName());
                    return "Unknown artist".equals(n) ? null : n;
                }
            }));
        }
        long deadline = System.currentTimeMillis() + 4000L;
        for (int i = 0; i < jobs.size(); i++) {
            try {
                String n = jobs.get(i).get(Math.max(1L, deadline - System.currentTimeMillis()), java.util.concurrent.TimeUnit.MILLISECONDS);
                if (n != null) { need.get(i).artist = n; ARTIST_CACHE.put(need.get(i).videoId, n); }
            } catch (Exception ignored) { jobs.get(i).cancel(true); }
        }
    }

    private static String artistOf(String name) {
        if (name == null || name.length() == 0) return "Unknown artist";
        if (name.endsWith(" - Topic")) return name.substring(0, name.length() - 8);
        return name;
    }

    private static String bestThumb(List<Image> list) {
        if (list == null || list.isEmpty()) return null;
        Image best = list.get(0);
        for (int i = 1; i < list.size(); i++) {
            Image c = list.get(i);
            if (c.getHeight() * c.getWidth() > best.getHeight() * best.getWidth()) best = c;
        }
        return best.getUrl();
    }

    private static String videoId(String url) {
        // a SoundCloud link has no video id: one is made from the whole link, safe to use as a file name
        if (isCloud(url)) return "sc_" + Long.toHexString(-Song.idFor(url));
        int i = url.indexOf("v=");
        if (i >= 0) {
            int e = url.indexOf('&', i);
            return url.substring(i + 2, e < 0 ? url.length() : e);
        }
        return url.substring(url.lastIndexOf('/') + 1);
    }

    // ------------------------------------------------------------ stream

    /** Direct audio URL for a watch page. URLs expire, so call this right before playing. */
    private static final class Link { String url, format; long dur, at; }

    /** "Opus · 48.0 kHz · 157 kbps · Stereo" for a track already resolved, else null. */
    public static String formatOf(String webUrl) {
        Link l = webUrl == null ? null : LINKS.get(webUrl);
        return l == null ? null : l.format;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, Link> LINKS = new java.util.concurrent.ConcurrentHashMap<String, Link>();
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> LINK_LOCKS = new java.util.concurrent.ConcurrentHashMap<String, Object>();
    private static final long LINK_LIFE_MS = 3 * 60 * 60 * 1000L;   // the links themselves last longer
    private static final java.util.concurrent.ExecutorService AHEAD = java.util.concurrent.Executors.newSingleThreadExecutor();

    private static Link link(String webUrl) throws Exception {
        Object fresh = new Object();
        Object lock = LINK_LOCKS.putIfAbsent(webUrl, fresh);
        synchronized (lock == null ? fresh : lock) {
            Link l = LINKS.get(webUrl);
            if (l != null && System.currentTimeMillis() - l.at < LINK_LIFE_MS
                    && (!l.url.startsWith("file:") || new java.io.File(java.net.URI.create(l.url)).isFile())) return l;
            init();
            StreamInfo info = StreamInfo.getInfo(serviceOf(webUrl), webUrl);
            if (isCloud(webUrl)) {
                l = cloudLink(webUrl, info);
                LINKS.put(webUrl, l);
                return l;
            }
            AudioStream best = null;
            List<AudioStream> all = info.getAudioStreams();
            for (int i = 0; i < all.size(); i++) {
                AudioStream a = all.get(i);
                if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) continue;
                if (best == null || score(a) > score(best)) best = a;
            }
            if (best == null) throw new IOException("No playable audio stream");
            l = new Link();
            l.url = best.getContent();
            l.dur = info.getDuration() > 0 ? info.getDuration() * 1000L : 0L;
            l.at = System.currentTimeMillis();
            // YouTube's Opus is 48 kHz and its AAC 44.1 kHz, both stereo
            boolean opus = best.getFormat() != MediaFormat.M4A;
            int kbps = best.getAverageBitrate();
            l.format = (opus ? "Opus \u00B7 48.0 kHz" : "AAC \u00B7 44.1 kHz")
                    + (kbps > 0 ? " \u00B7 " + kbps + " kbps" : "") + " \u00B7 Stereo";
            LINKS.put(webUrl, l);
            return l;
        }
    }

    /**
     * SoundCloud mostly serves a song as a list of small pieces (HLS). The pieces are fetched and joined into one
     * file in the cache, which plays and seeks like any other song.
     */
    private static Link cloudLink(String webUrl, StreamInfo info) throws Exception {
        AudioStream direct = null, pieces = null;
        List<AudioStream> all = info.getAudioStreams();
        for (int i = 0; i < all.size(); i++) {
            AudioStream a = all.get(i);
            if (!a.isUrl()) continue;
            if (a.getDeliveryMethod() == DeliveryMethod.PROGRESSIVE_HTTP) {
                if (direct == null || score(a) > score(direct)) direct = a;
            } else if (a.getDeliveryMethod() == DeliveryMethod.HLS) {
                if (pieces == null || cloudScore(a) > cloudScore(pieces)) pieces = a;
            }
        }
        AudioStream best = direct != null ? direct : pieces;
        if (best == null) throw new IOException("No playable audio stream");
        Link l = new Link();
        l.url = direct != null ? direct.getContent() : joined(webUrl, pieces.getContent());
        l.dur = info.getDuration() > 0 ? info.getDuration() * 1000L : 0L;
        l.at = System.currentTimeMillis();
        l.format = "SoundCloud";
        return l;
    }

    private static int cloudScore(AudioStream a) {
        if (a.getFormat() == MediaFormat.M4A) return 2;
        return a.getFormat() == MediaFormat.MP3 ? 1 : 0;
    }

    private static String joined(String webUrl, String listUrl) throws Exception {
        java.io.File dir = new java.io.File(System.getProperty("java.io.tmpdir"));   // the app's cache folder
        java.io.File[] old = dir.listFiles();
        for (int i = 0; old != null && i < old.length; i++) {
            if (old[i].getName().startsWith("sc_") && System.currentTimeMillis() - old[i].lastModified() > 24 * 60 * 60 * 1000L) old[i].delete();
        }
        String list = new String(download(listUrl), "UTF-8");
        String[] lines = list.split("\n");
        if (list.contains("#EXT-X-STREAM-INF")) {
            for (int i = 0; i < lines.length; i++) {
                String t = lines[i].trim();
                if (t.length() == 0 || t.startsWith("#")) continue;
                listUrl = new java.net.URL(new java.net.URL(listUrl), t).toString();
                lines = new String(download(listUrl), "UTF-8").split("\n");
                break;
            }
        }
        java.net.URL base = new java.net.URL(listUrl);
        List<String> parts = new ArrayList<String>();
        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();
            if (t.startsWith("#EXT-X-KEY") && !t.contains("METHOD=NONE")) throw new IOException("This track is protected");
            if (t.startsWith("#EXT-X-MAP")) {
                int a = t.indexOf("URI=\"");
                int b = a < 0 ? -1 : t.indexOf('"', a + 5);
                if (b > 0) parts.add(new java.net.URL(base, t.substring(a + 5, b)).toString());
            } else if (t.length() > 0 && !t.startsWith("#")) {
                parts.add(new java.net.URL(base, t).toString());
            }
        }
        if (parts.isEmpty()) throw new IOException("Empty track");
        String name = videoId(webUrl);
        java.io.File raw = new java.io.File(dir, name + ".part");
        java.io.FileOutputStream out = new java.io.FileOutputStream(raw);
        try {
            for (int i = 0; i < parts.size(); i++) out.write(download(parts.get(i)));
        } finally {
            out.close();
        }
        java.io.File done = new java.io.File(dir, name + ".aud");
        done.delete();
        if (remux(raw, done)) raw.delete();
        else if (!raw.renameTo(done)) throw new IOException("Couldn't save the track");
        return android.net.Uri.fromFile(done).toString();
    }

    /** Joined AAC pieces cannot be sought through; rewritten as an ordinary M4A they can. False for MP3 and Opus. */
    private static boolean remux(java.io.File from, java.io.File to) {
        android.media.MediaExtractor in = new android.media.MediaExtractor();
        android.media.MediaMuxer mux = null;
        try {
            in.setDataSource(from.getAbsolutePath());
            android.media.MediaFormat f = in.getTrackFormat(0);
            if (!"audio/mp4a-latm".equals(f.getString(android.media.MediaFormat.KEY_MIME))) return false;
            in.selectTrack(0);
            mux = new android.media.MediaMuxer(to.getAbsolutePath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int track = mux.addTrack(f);
            mux.start();
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(256 * 1024);
            android.media.MediaCodec.BufferInfo bi = new android.media.MediaCodec.BufferInfo();
            int n;
            while ((n = in.readSampleData(buf, 0)) >= 0) {
                bi.set(0, n, Math.max(0L, in.getSampleTime()), android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME);
                mux.writeSampleData(track, buf, bi);
                in.advance();
            }
            mux.stop();
            return true;
        } catch (Throwable t) {
            to.delete();
            return false;
        } finally {
            if (mux != null) try { mux.release(); } catch (Throwable ignored) { }
            in.release();
        }
    }

    private static byte[] download(String url) throws IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            java.io.InputStream in = c.getInputStream();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** A stream carrying picture and sound together (usually 360p), so the two can never drift apart. */
    public static void videoAsync(final String webUrl, final ResolveCb cb) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    init();
                    StreamInfo info = StreamInfo.getInfo(serviceOf(webUrl), webUrl);
                    org.schabi.newpipe.extractor.stream.VideoStream best = null;
                    int top = -1;
                    for (org.schabi.newpipe.extractor.stream.VideoStream v : info.getVideoStreams()) {
                        if (v.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !v.isUrl()) continue;
                        int lines = 0;
                        try { lines = Integer.parseInt(v.getResolution().split("p")[0]); } catch (Exception ignored) { }
                        if (lines > top) { top = lines; best = v; }
                    }
                    if (best == null) throw new IOException("No video stream");
                    final String url = best.getContent();
                    final long dur = info.getDuration() > 0 ? info.getDuration() * 1000L : 0L;
                    UI.post(new Runnable() { @Override public void run() { cb.onResult(url, dur); } });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { cb.onError(e); } });
                }
            }
        });
    }

    /** Gets the next track's link ready before it is asked for. */
    public static void prefetch(final String webUrl) {
        AHEAD.execute(new Runnable() {
            @Override public void run() {
                try { link(webUrl); } catch (Throwable ignored) { }
            }
        });
    }

    /** A link that failed to play is not served again. */
    public static void forget(String webUrl) { if (webUrl != null) LINKS.remove(webUrl); }

    public static void resolveAsync(final String webUrl, final ResolveCb cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Link l = link(webUrl);
                    final String url = l.url;
                    final long dur = l.dur;
                    UI.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onResult(url, dur);
                        }
                    });
                } catch (final Exception e) {
                    UI.post(new Runnable() {
                        @Override
                        public void run() {
                            cb.onError(e);
                        }
                    });
                }
            }
        });
    }

    /** A picture-only stream for the video player: where it is and how big it is. */
    public static class VideoPick {
        public String url;
        public int width, height;
    }

    /**
     * Blocking: call from a worker thread. The picture of [webUrl] as an H.264 MP4 no taller than [maxHeight]
     * (the sound comes from the audio engine, so the picture-only stream is the one wanted; a stream that carries
     * its own sound is taken only when no picture-only one exists, and is played muted). Throws when there is none.
     */
    public static VideoPick pickVideo(String webUrl, int maxHeight) throws Exception {
        init();
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, webUrl);
        VideoStream best = bestPicture(info.getVideoOnlyStreams(), maxHeight);
        if (best == null) best = bestPicture(info.getVideoStreams(), maxHeight);
        if (best == null) throw new IOException("No picture for this video");
        VideoPick p = new VideoPick();
        p.url = best.getContent();
        p.width = best.getWidth();
        p.height = best.getHeight();
        return p;
    }

    /**
     * The Preview page's pair of links: {picture, sound}. The sound link is null when the picture already
     * carries its own. Blocking.
     */
    public static String[] pickPreview(String webUrl, int maxHeight) throws Exception {
        init();
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, webUrl);
        AudioStream sound = null;
        List<AudioStream> all = info.getAudioStreams();
        for (int i = 0; i < all.size(); i++) {
            AudioStream a = all.get(i);
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) continue;
            if (sound == null || score(a) > score(sound)) sound = a;
        }
        VideoStream picture = bestPicture(info.getVideoOnlyStreams(), maxHeight);
        if (picture != null && sound != null) return new String[]{picture.getContent(), sound.getContent()};
        VideoStream both = bestPicture(info.getVideoStreams(), maxHeight);
        if (both == null) throw new IOException("No picture for this video");
        return new String[]{both.getContent(), null};
    }

    private static VideoStream bestPicture(List<VideoStream> all, int maxHeight) {
        VideoStream under = null, over = null;
        if (all == null) return null;
        for (int i = 0; i < all.size(); i++) {
            VideoStream v = all.get(i);
            if (v.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !v.isUrl()) continue;
            if (v.getFormat() != MediaFormat.MPEG_4) continue;
            String codec = v.getCodec();
            if (codec != null && !codec.toLowerCase(java.util.Locale.ROOT).startsWith("avc")) continue;
            if (v.getHeight() <= maxHeight) {
                if (under == null || v.getHeight() > under.getHeight()) under = v;
            } else if (over == null || v.getHeight() < over.getHeight()) {
                over = v;
            }
        }
        return under != null ? under : over;
    }

    /** M4A first (seeks cleanly with ExoPlayer), then highest bitrate. */
    private static int score(AudioStream a) {
        int s = a.getAverageBitrate();
        if (a.getFormat() == MediaFormat.M4A) s += 1000;
        return s;
    }

    /** A stream picked for saving to disk (see Downloads). */
    public static class Src {
        public String url;
        /** File extension of the container: "m4a" or "webm". */
        public String ext = "m4a";
        public long durationMs;
        public int bitrate;
    }

    /**
     * Blocking version of resolveAsync for the download threads (never call on the main thread).
     * saver = true picks the smallest M4A/WebM that is still listenable instead of the best one.
     */
    public static Src resolveSync(String webUrl, boolean saver) throws Exception {
        init();
        StreamInfo info = StreamInfo.getInfo(serviceOf(webUrl), webUrl);
        AudioStream best = null;
        List<AudioStream> all = info.getAudioStreams();
        for (int i = 0; i < all.size(); i++) {
            AudioStream a = all.get(i);
            if (a.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !a.isUrl()) continue;
            if (best == null) { best = a; continue; }
            if (saver) {
                int ba = best.getAverageBitrate(), ca = a.getAverageBitrate();
                boolean bestOk = ba >= 40, candOk = ca >= 40;
                if ((candOk && !bestOk) || (candOk && bestOk && (ca < ba || (ca == ba && a.getFormat() == MediaFormat.M4A && best.getFormat() != MediaFormat.M4A)))) best = a;
            } else if (score(a) > score(best)) {
                best = a;
            }
        }
        if (best == null) throw new IOException("No downloadable audio stream");
        Src r = new Src();
        r.url = best.getContent();
        r.bitrate = best.getAverageBitrate();
        r.durationMs = info.getDuration() > 0 ? info.getDuration() * 1000L : 0L;
        String suffix = null;
        try { suffix = best.getFormat() == null ? null : best.getFormat().getSuffix(); } catch (Throwable ignored) { }
        r.ext = suffix == null || suffix.length() == 0 ? "m4a" : suffix;
        return r;
    }

    // ------------------------------------------------------------ artists, albums, pages

    /** An artist or an album found on YouTube Music. */
    public static class Entity {
        public static final int ARTIST = 0, ALBUM = 1;
        public int kind;
        public String name, sub, url, thumb;
        /** The channel (link) behind a release, where the source gave one. */
        public String channel;
        public long count;
    }

    public static class AllResult {
        public final List<Entity> artists = new ArrayList<Entity>();
        public final List<Entity> albums = new ArrayList<Entity>();
        public final List<Entity> playlists = new ArrayList<Entity>();
        public final List<Song> songs = new ArrayList<Song>();
        public final List<Song> videos = new ArrayList<Song>();
        public final List<Song> web = new ArrayList<Song>();
        public final List<Song> cloud = new ArrayList<Song>();
        /** The kinds the unfiltered search could not load, and why the first of them failed. */
        public final List<String> missing = new ArrayList<String>();
        public String why;
    }

    public static class ArtistData {
        public String name, thumb, banner, description;
        public long subscribers;
        public final List<Song> songs = new ArrayList<Song>();
        public final List<Entity> albums = new ArrayList<Entity>();
    }

    public static class AlbumData {
        public String name, artist, thumb, description, year;
        public long totalMs;
        public final List<Song> tracks = new ArrayList<Song>();
    }

    public interface Cb<T> {
        void onResult(T value);

        void onError(Exception e);
    }

    private static <T> void async(final java.util.concurrent.Callable<T> job, final Cb<T> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final T v = job.call();
                    UI.post(new Runnable() { @Override public void run() { cb.onResult(v); } });
                } catch (final Exception e) {
                    UI.post(new Runnable() { @Override public void run() { cb.onError(e); } });
                }
            }
        });
    }

    private static List<InfoItem> items(String query, String filter) throws Exception {
        init();
        StreamingService yt = ServiceList.YouTube;
        SearchQueryHandler q = yt.getSearchQHFactory().fromQuery(query, Collections.singletonList(filter), "");
        return SearchInfo.getInfo(yt, q).getRelatedItems();
    }

    private static Song songOf(StreamInfoItem si, String album, String fallbackThumb) {
        Song s = new Song();
        s.remote = true;
        s.webUrl = si.getUrl();
        s.videoId = videoId(s.webUrl);
        s.id = Song.idFor(s.videoId);
        s.title = ColorUtil.clean(si.getName());
        s.artist = artistFor(si, s.title);
        s.album = album;
        s.duration = si.getDuration() > 0 ? si.getDuration() * 1000L : 0L;
        s.thumbUrl = bestThumb(si.getThumbnails());
        s.channelId = si.getUploaderUrl();
        s.views = Math.max(0L, si.getViewCount());
        if (s.thumbUrl == null) s.thumbUrl = fallbackThumb;
        return s;
    }

    static List<Song> songs(String query) throws Exception {
        List<Song> out = new ArrayList<Song>();
        List<InfoItem> l = items(query, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS);
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof StreamInfoItem)) continue;
            StreamInfoItem si = (StreamInfoItem) l.get(i);
            if (si.getStreamType() == StreamType.LIVE_STREAM) continue;
            out.add(songOf(si, "YouTube Music", null));
        }
        fixArtists(out);
        return out;
    }

    static List<Entity> artists(String query) throws Exception {
        List<Entity> out = new ArrayList<Entity>();
        List<InfoItem> l = items(query, YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS);
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof ChannelInfoItem)) continue;
            ChannelInfoItem c = (ChannelInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ARTIST;
            e.name = ColorUtil.clean(c.getName());
            e.url = c.getUrl();
            e.thumb = bestThumb(c.getThumbnails());
            e.count = c.getSubscriberCount();
            e.sub = "Artist";
            out.add(e);
        }
        return out;
    }

    private static List<Entity> playlists(String query) throws Exception {
        List<Entity> out = new ArrayList<Entity>();
        List<InfoItem> l = items(query, YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS);
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof PlaylistInfoItem)) continue;
            PlaylistInfoItem p = (PlaylistInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ALBUM;
            e.name = ColorUtil.clean(p.getName());
            e.url = p.getUrl();
            e.thumb = bestThumb(p.getThumbnails());
            e.count = p.getStreamCount();
            e.channel = p.getUploaderUrl();
            String owner = artistOf(p.getUploaderName());
            e.sub = owner == null || owner.length() == 0 || owner.equals("Unknown artist")
                    ? "Playlist" : "Playlist \u2022 " + owner;
            out.add(e);
        }
        return out;
    }

    static List<Entity> albums(String query) throws Exception {
        List<Entity> out = new ArrayList<Entity>();
        List<InfoItem> l = items(query, YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS);
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof PlaylistInfoItem)) continue;
            PlaylistInfoItem p = (PlaylistInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ALBUM;
            e.name = ColorUtil.clean(p.getName());
            e.url = p.getUrl();
            e.thumb = bestThumb(p.getThumbnails());
            e.count = p.getStreamCount();
            e.sub = "Album \u2022 " + artistOf(p.getUploaderName());
            e.channel = p.getUploaderUrl();
            out.add(e);
        }
        return out;
    }

    /** Artists, songs and albums for one query (each part may fail on its own). */
    private static List<Song> videoRows(List<InfoItem> l) {
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof StreamInfoItem)) continue;
            StreamInfoItem si = (StreamInfoItem) l.get(i);
            if (si.getStreamType() == StreamType.LIVE_STREAM) continue;
            out.add(songOf(si, "YouTube Music", null));
        }
        fixArtists(out);
        return out;
    }

    private static List<Entity> playlistRows(List<InfoItem> l) {
        List<Entity> out = new ArrayList<Entity>();
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof PlaylistInfoItem)) continue;
            PlaylistInfoItem p = (PlaylistInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ALBUM;
            e.name = ColorUtil.clean(p.getName());
            e.url = p.getUrl();
            e.thumb = bestThumb(p.getThumbnails());
            e.count = p.getStreamCount();
            e.channel = p.getUploaderUrl();
            String owner = artistOf(p.getUploaderName());
            e.sub = owner == null || owner.length() == 0 || owner.equals("Unknown artist")
                    ? "Playlist" : "Playlist \u2022 " + owner;
            out.add(e);
        }
        return out;
    }

    private static List<Entity> albumRows(List<InfoItem> l) {
        List<Entity> out = new ArrayList<Entity>();
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof PlaylistInfoItem)) continue;
            PlaylistInfoItem p = (PlaylistInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ALBUM;
            e.name = ColorUtil.clean(p.getName());
            e.url = p.getUrl();
            e.thumb = bestThumb(p.getThumbnails());
            e.count = p.getStreamCount();
            e.sub = "Album \u2022 " + artistOf(p.getUploaderName());
            e.channel = p.getUploaderUrl();
            out.add(e);
        }
        return out;
    }

    private static List<Entity> artistRows(List<InfoItem> l) {
        List<Entity> out = new ArrayList<Entity>();
        for (int i = 0; i < l.size(); i++) {
            if (!(l.get(i) instanceof ChannelInfoItem)) continue;
            ChannelInfoItem c = (ChannelInfoItem) l.get(i);
            Entity e = new Entity();
            e.kind = Entity.ARTIST;
            e.name = ColorUtil.clean(c.getName());
            e.url = c.getUrl();
            e.thumb = bestThumb(c.getThumbnails());
            e.count = c.getSubscriberCount();
            e.sub = "Artist";
            out.add(e);
        }
        return out;
    }

    /** The filters of the search page's tabs, as the original names them. */
    public static final int F_SONGS = 1, F_VIDEOS = 2, F_ALBUMS = 3, F_ARTISTS = 4, F_PLAYLISTS = 5,
            F_WEB = 7, F_CLOUD = 8;   // 6 is the search page's Lyrics

    private static String filterId(int f) {
        switch (f) {
            case F_VIDEOS: return YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS;
            case F_ALBUMS: return YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS;
            case F_ARTISTS: return YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS;
            case F_PLAYLISTS: return YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS;
            case F_WEB: return YoutubeSearchQueryHandlerFactory.VIDEOS;
            case F_CLOUD: return SoundcloudSearchQueryHandlerFactory.TRACKS;
            default: return YoutubeSearchQueryHandlerFactory.MUSIC_SONGS;
        }
    }

    /**
     * One filtered search that can be asked for its next page, as the original's list loads more rows when
     * it nears the end. Blocking calls only: run from a worker thread, or through the async helpers.
     */
    public static final class Pager {
        private final int filter;
        private final StreamingService yt;
        private final SearchQueryHandler handler;
        private Page next;
        private boolean started;
        private boolean more = true;

        Pager(int filter, StreamingService yt, SearchQueryHandler handler) {
            this.filter = filter;
            this.yt = yt;
            this.handler = handler;
        }

        public boolean hasMore() { return !started || more; }

        private AllResult fill(List<InfoItem> items) {
            AllResult r = new AllResult();
            if (filter == F_VIDEOS) r.videos.addAll(AiMusicFilter.songs(videoRows(items)));
            else if (filter == F_ALBUMS) r.albums.addAll(AiMusicFilter.entities(albumRows(items)));
            else if (filter == F_ARTISTS) r.artists.addAll(AiMusicFilter.entities(artistRows(items)));
            else if (filter == F_PLAYLISTS) r.playlists.addAll(AiMusicFilter.entities(playlistRows(items)));
            else if (filter == F_WEB) r.songs.addAll(AiMusicFilter.songs(streamRows(items, "YouTube")));
            else if (filter == F_CLOUD) r.songs.addAll(AiMusicFilter.songs(streamRows(items, "SoundCloud")));
            else r.songs.addAll(AiMusicFilter.songs(videoRows(items)));
            return r;
        }

        synchronized AllResult page() throws Exception {
            init();
            if (!started) {
                started = true;
                SearchInfo info = SearchInfo.getInfo(yt, handler);
                // the extractor keeps a failure to itself and hands back an empty list: say it failed
                if (info.getRelatedItems().isEmpty()) {
                    for (Throwable t : info.getErrors()) {
                        if (t instanceof org.schabi.newpipe.extractor.search.SearchExtractor.NothingFoundException) continue;
                        throw new IOException(String.valueOf(t));
                    }
                }
                next = info.getNextPage();
                more = info.hasNextPage();
                return fill(info.getRelatedItems());
            }
            if (next == null || !more) { more = false; return new AllResult(); }
            ListExtractor.InfoItemsPage<InfoItem> p = SearchInfo.getMoreItems(yt, handler, next);
            next = p.getNextPage();
            more = p.hasNextPage();
            return fill(p.getItems());
        }
    }

    /** Starts a search of one kind; the first page of it comes from {@link #pageAsync}. */
    public static Pager pager(String query, int filter) throws Exception {
        init();
        StreamingService yt = filter == F_CLOUD ? ServiceList.SoundCloud : ServiceList.YouTube;
        SearchQueryHandler q = yt.getSearchQHFactory().fromQuery(query, Collections.singletonList(filterId(filter)), "");
        return new Pager(filter, yt, q);
    }

    /** The next page of [p] (the first, the first time). */
    public static void pageAsync(final Pager p, Cb<AllResult> cb) {
        async(new java.util.concurrent.Callable<AllResult>() {
            @Override public AllResult call() throws Exception { return p.page(); }
        }, cb);
    }

    /** Builds a pager off the main thread, then asks for its first page. */
    public static void filteredAsync(final String query, final int filter, final Cb<Object[]> cb) {
        async(new java.util.concurrent.Callable<Object[]>() {
            @Override public Object[] call() throws Exception {
                Pager p = pager(query, filter);
                AllResult first = p.page();
                return new Object[]{p, first};
            }
        }, cb);
    }

    /** Music videos for [query], asked of YouTube Music itself; answers in the shape of {@link #filteredAsync}. */
    public static void videosAsync(final String query, final Cb<Object[]> cb) {
        InnerTube.async(new java.util.concurrent.Callable<Object[]>() {
            @Override public Object[] call() throws Exception {
                AllResult r = new AllResult();
                r.videos.addAll(InnerTube.searchVideos(query));
                return new Object[]{null, r};
            }
        }, cb);
    }

    /**
     * The unfiltered search: the first page of every filter, fetched by the same code as the filter pills, so
     * whatever a pill can show is also under All. A kind that fails beside the others is asked once more on its
     * own; one that still fails is named in {@link AllResult#missing} instead of being dropped without a word.
     */
    public static void searchAllAsync(final String query, Cb<AllResult> cb) {
        async(new java.util.concurrent.Callable<AllResult>() {
            @Override public AllResult call() throws Exception {
                init();
                final int[] kinds = {F_SONGS, F_ARTISTS, F_ALBUMS, F_PLAYLISTS, F_VIDEOS, F_WEB, F_CLOUD};
                final String[] names = {"Songs", "Artists", "Albums", "Playlists", "Videos", "YouTube", "SoundCloud"};
                final AllResult[] got = new AllResult[kinds.length];
                final Exception[] errors = new Exception[kinds.length];
                Thread[] jobs = new Thread[kinds.length];
                for (int i = 0; i < kinds.length; i++) {
                    final int k = i;
                    jobs[i] = new Thread() { @Override public void run() {
                        try { got[k] = pager(query, kinds[k]).page(); } catch (Exception e) { errors[k] = e; }
                    } };
                    jobs[i].start();
                }
                for (int i = 0; i < jobs.length; i++) jobs[i].join();
                AllResult r = new AllResult();
                Exception first = null;
                for (int i = 0; i < kinds.length; i++) {
                    if (got[i] == null) {
                        try { got[i] = pager(query, kinds[i]).page(); } catch (Exception e) { errors[i] = e; }
                    }
                    if (got[i] == null) {
                        r.missing.add(names[i]);
                        if (first == null) { first = errors[i]; r.why = String.valueOf(errors[i]); }
                        continue;
                    }
                    if (kinds[i] == F_SONGS) r.songs.addAll(got[i].songs);
                    else if (kinds[i] == F_WEB) r.web.addAll(got[i].songs);
                    else if (kinds[i] == F_CLOUD) r.cloud.addAll(got[i].songs);
                    r.artists.addAll(got[i].artists);
                    r.albums.addAll(got[i].albums);
                    r.playlists.addAll(got[i].playlists);
                    r.videos.addAll(got[i].videos);
                }
                if (r.artists.isEmpty() && r.songs.isEmpty() && r.albums.isEmpty() && r.playlists.isEmpty()
                        && r.videos.isEmpty() && r.web.isEmpty() && r.cloud.isEmpty() && first != null) throw first;
                return r;
            }
        }, cb);
    }

    public static void artistAsync(final Entity artist, Cb<ArtistData> cb) {
        async(new java.util.concurrent.Callable<ArtistData>() {
            @Override public ArtistData call() throws Exception {
                init();
                ArtistData d = new ArtistData();
                d.name = artist.name;
                d.thumb = artist.thumb;
                final ArtistData out = d;
                final String key = artist.name.toLowerCase();
                Thread info = new Thread() { @Override public void run() {
                try {
                    ChannelInfo ci = ChannelInfo.getInfo(ServiceList.YouTube, artist.url);
                    out.subscribers = ci.getSubscriberCount();
                    out.description = ci.getDescription();
                    String b = bestThumb(ci.getBanners());
                    String a = bestThumb(ci.getAvatars());
                    out.banner = b != null ? b : a;
                    // The artist's / band's own photo (the channel avatar), never the wide banner.
                    if (a != null) out.thumb = a;
                } catch (Exception ignored) { }
                } };
                Thread songsJob = new Thread() { @Override public void run() {
                try {
                    List<Song> all = songs(artist.name);
                    List<Song> mine = new ArrayList<Song>();
                    for (int i = 0; i < all.size(); i++) if (all.get(i).artist != null && all.get(i).artist.toLowerCase().contains(key)) mine.add(all.get(i));
                    out.songs.addAll(mine.isEmpty() ? all : mine);
                } catch (Exception ignored) { }
                } };
                Thread albumsJob = new Thread() { @Override public void run() {
                try {
                    List<Entity> all = albums(artist.name);
                    List<Entity> mine = new ArrayList<Entity>();
                    for (int i = 0; i < all.size(); i++) if (all.get(i).sub != null && all.get(i).sub.toLowerCase().contains(key)) mine.add(all.get(i));
                    out.albums.addAll(mine.isEmpty() ? all : mine);
                } catch (Exception ignored) { }
                } };
                info.start(); songsJob.start(); albumsJob.start();
                info.join(); songsJob.join(); albumsJob.join();
                if (d.songs.isEmpty() && d.albums.isEmpty() && d.description == null) throw new IOException("empty artist");
                return d;
            }
        }, cb);
    }

    public static void albumAsync(final Entity album, Cb<AlbumData> cb) {
        async(new java.util.concurrent.Callable<AlbumData>() {
            @Override public AlbumData call() throws Exception {
                init();
                PlaylistInfo pi = PlaylistInfo.getInfo(ServiceList.YouTube, album.url);
                AlbumData d = new AlbumData();
                d.name = pi.getName() != null ? pi.getName() : album.name;
                d.artist = artistOf(pi.getUploaderName());
                d.thumb = bestThumb(pi.getThumbnails());
                if (d.thumb == null) d.thumb = album.thumb;
                if (pi.getDescription() != null) d.description = pi.getDescription().getContent();
                // YouTube Music's own album header: the artist, the year, the cover and the note.
                try {
                    String[] h = InnerTube.albumHeader(album.url);
                    if (h[0] != null && h[0].length() > 0) d.name = h[0];
                    if (h[1] != null && h[1].length() > 0) d.artist = h[1];
                    if (h[2] != null) d.year = h[2];
                    if (h[3] != null && (d.thumb == null || d.thumb.length() == 0 || h[3].length() > 0)) d.thumb = h[3];
                    if (h[4] != null && h[4].trim().length() > 0) d.description = h[4];
                } catch (Throwable ignored) { }
                if (d.name != null && d.name.matches("(?i)^(album|single|ep)\\s*[-\u2013\u2014]\\s*.+")) d.name = d.name.replaceFirst("(?i)^(album|single|ep)\\s*[-\u2013\u2014]\\s*", "");
                List<StreamInfoItem> l = pi.getRelatedItems();
                for (int i = 0; i < l.size(); i++) {
                    Song s = songOf(l.get(i), d.name, d.thumb);
                    if (s.artist == null || s.artist.length() == 0) s.artist = d.artist;
                    d.tracks.add(s);
                    d.totalMs += s.duration;
                }
                if (d.tracks.isEmpty()) throw new IOException("empty album");
                if ("Unknown artist".equals(d.artist)) {
                    for (int i = 0; i < d.tracks.size(); i++) {
                        String ta = d.tracks.get(i).artist;
                        if (ta != null && ta.length() > 0 && !"Unknown artist".equals(ta)) { d.artist = ta.split(",|&| x ")[0].trim(); break; }
                    }
                }
                return d;
            }
        }, cb);
    }

    private static String plain(String s) {
        return java.text.Normalizer.normalize(s == null ? "" : s, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "").toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** The YouTube Music release that matches an album named by another service: same name, the artist in its credit. */
    public static void findAlbumAsync(final String name, final String artist, Cb<Entity> cb) {
        async(new java.util.concurrent.Callable<Entity>() {
            @Override public Entity call() throws Exception {
                List<Entity> l = albums(artist + " " + name);
                if (l.isEmpty()) throw new IOException("no album");
                String wantName = plain(name), wantArtist = plain(artist);
                Entity exact = null, named = null, credited = null;
                for (int i = 0; i < l.size(); i++) {
                    Entity e = l.get(i);
                    String n = plain(e.name);
                    boolean byArtist = wantArtist.length() > 0 && plain(e.sub).contains(wantArtist);
                    boolean same = n.equals(wantName);
                    boolean near = same || n.contains(wantName) || wantName.contains(n);
                    if (same && byArtist && exact == null) exact = e;
                    else if (near && byArtist && named == null) named = e;
                    else if (byArtist && credited == null) credited = e;
                }
                if (exact != null) return exact;
                if (named != null) return named;
                if (credited != null) return credited;
                return l.get(0);
            }
        }, cb);
    }

    public static void findArtistAsync(final String name, Cb<Entity> cb) {
        async(new java.util.concurrent.Callable<Entity>() {
            @Override public Entity call() throws Exception {
                List<Entity> l = artists(name);
                if (l.isEmpty()) throw new IOException("no artist");
                return l.get(0);
            }
        }, cb);
    }
}
