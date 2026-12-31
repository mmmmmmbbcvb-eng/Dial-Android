package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Single playback engine for the whole app (Media3 ExoPlayer).
 * Local files play from their content:// uri; YouTube Music tracks resolve a stream
 * URL through NewPipe first. Everything here runs on the main thread.
 */
public class PlayerHub {

    public interface Listener {
        void onPlayerChanged();
    }

    private static PlayerHub instance;

    public static PlayerHub get(Context c) {
        if (instance == null) instance = new PlayerHub(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final MediaSession session;
    private final Random random = new Random();
    private final List<Listener> listeners = new ArrayList<Listener>();
    private final List<Song> queue = new ArrayList<Song>();
    private final ArrayList<Integer> history = new ArrayList<Integer>();

    private AudioEngine player;
    private int index = -1;
    private int repeat;
    private int errors;
    private int gen;
    private boolean wantPlay, loading, shuffle;
    /** True while the current track plays from a downloaded file (so a bad file can fall back to streaming). */
    private boolean localPlay;
    private Bitmap art;

    /** Where the last session stopped: applied once, when the restored song is first played. */
    private long resumeMs;
    private boolean keepResume;
    private static final String K_LAST = "last_session";
    private static final int SAVE_MAX = 200;
    private final Handler saver = new Handler(Looper.getMainLooper());
    private final Runnable saveTick = new Runnable() {
        @Override
        public void run() {
            save();
            if (wantPlay && !loading) saver.postDelayed(this, 10000L);
        }
    };

    private PlayerHub(Context c) {
        app = c;
        YtStore.init(c);
        Downloads.init(c);
        session = new MediaSession(c, "Dial");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                if (!wantPlay) toggle();
            }

            @Override
            public void onPause() {
                if (wantPlay) toggle();
            }

            @Override
            public void onSkipToNext() {
                next(true);
            }

            @Override
            public void onSkipToPrevious() {
                prev();
            }

            @Override
            public void onSeekTo(long pos) {
                seekTo((int) pos);
            }
        });
        restore();
    }

    // ---- remember the last session (song, queue, position) ----

    private static JSONObject songToJson(Song s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("i", s.id);
        o.put("r", s.remote ? 1 : 0);
        o.put("v", s.videoId == null ? "" : s.videoId);
        o.put("n", s.title == null ? "" : s.title);
        o.put("s", s.artist == null ? "" : s.artist);
        o.put("a", s.album == null ? "" : s.album);
        o.put("ai", s.albumId);
        o.put("d", s.duration);
        if (s.uri != null) o.put("u", s.uri.toString());
        if (s.thumbUrl != null) o.put("t", s.thumbUrl);
        if (s.webUrl != null) o.put("w", s.webUrl);
        if (s.channelId != null) o.put("c", s.channelId);
        if (s.episode) o.put("ep", 1);
        if (s.explicit) o.put("ex", 1);
        if (s.views > 0) o.put("vw", s.views);
        return o;
    }

    private static Song songFromJson(JSONObject o) {
        Song s = new Song();
        s.id = o.optLong("i");
        s.title = o.optString("n");
        s.artist = o.optString("s");
        s.album = o.optString("a");
        s.albumId = o.optLong("ai");
        s.duration = o.optLong("d");
        s.thumbUrl = o.optString("t", null);
        s.webUrl = o.optString("w", null);
        s.channelId = o.optString("c", null);
        s.episode = o.optInt("ep") == 1;
        s.explicit = o.optInt("ex") == 1;
        s.views = o.optLong("vw");
        if (o.optInt("r") == 1) {
            s.remote = true;
            s.videoId = o.optString("v");
            if (s.videoId.length() == 0) return null;
            s.id = Song.idFor(s.videoId);
            if (s.webUrl == null || s.webUrl.length() == 0) s.webUrl = "https://www.youtube.com/watch?v=" + s.videoId;
        } else {
            String u = o.optString("u", "");
            if (u.length() == 0) return null;
            s.uri = Uri.parse(u);
        }
        return s;
    }

    /** Saves the current song, the queue around it and the play position, so the next launch picks up here. */
    public void save() {
        try {
            Song cur = current();
            if (cur == null) {
                Prefs.putRaw(app, K_LAST, "");
                return;
            }
            int from = 0, to = queue.size();
            if (to > SAVE_MAX) {
                from = Math.max(0, Math.min(index - 20, to - SAVE_MAX));
                to = from + SAVE_MAX;
            }
            JSONArray a = new JSONArray();
            for (int i = from; i < to; i++) a.put(songToJson(queue.get(i)));
            JSONObject o = new JSONObject();
            o.put("q", a);
            o.put("i", index - from);
            o.put("p", player == null ? resumeMs : (long) position());
            o.put("sh", shuffle);
            o.put("rp", repeat);
            Prefs.putRaw(app, K_LAST, o.toString());
        } catch (Throwable ignored) {
        }
    }

    /** Brings the last session back, paused: the mini player shows the song, play resumes where it stopped. */
    private void restore() {
        try {
            String raw = Prefs.getRaw(app, K_LAST, "");
            if (raw == null || raw.length() == 0) return;
            JSONObject o = new JSONObject(raw);
            JSONArray a = o.optJSONArray("q");
            if (a == null) return;
            int want = o.optInt("i");
            int found = -1;
            List<Song> list = new ArrayList<Song>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject so = a.optJSONObject(i);
                Song s = so == null ? null : songFromJson(so);
                if (i == want) found = s == null ? -1 : list.size();
                if (s != null) list.add(s);
            }
            if (found < 0 || list.isEmpty()) return;
            queue.addAll(list);
            index = found;
            resumeMs = Math.max(0L, o.optLong("p"));
            shuffle = o.optBoolean("sh");
            repeat = o.optInt("rp") % 3;
            wantPlay = false;
        } catch (Throwable ignored) {
        }
    }

    public MediaSession.Token token() {
        return session.getSessionToken();
    }

    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ---- state ----

    public Song current() {
        return index >= 0 && index < queue.size() ? queue.get(index) : null;
    }

    public List<Song> queue() {
        return queue;
    }

    public int index() {
        return index;
    }

    public boolean isPlaying() {
        return wantPlay && current() != null;
    }

    /** True while a YouTube Music stream URL is being fetched. */
    public boolean isLoading() {
        return loading;
    }

    public boolean isShuffle() {
        return shuffle;
    }

    public int repeat() {
        return repeat;
    }

    public Bitmap art() {
        return art;
    }

    public int position() {
        if (player == null) return (int) resumeMs;
        if (loading) return 0;
        long p = player.position();
        return p < 0 ? 0 : (int) p;
    }

    public int duration() {
        if (player != null && !loading) {
            long d = player.duration();
            if (d > 0) return (int) d;
        }
        Song s = current();
        return s == null ? 0 : (int) s.duration;
    }

    // ---- control ----

    public void playList(List<Song> list, int start) {
        if (list.isEmpty()) return;
        // Spotify rows still waiting for (or without) a YouTube Music match have nothing to stream: play the rest.
        boolean any = false;
        for (int i = 0; i < list.size() && !any; i++) any = SpotifyApi.isUnresolved(list.get(i));
        if (any) {
            List<Song> ok = new ArrayList<Song>();
            int newStart = -1;
            for (int i = 0; i < list.size(); i++) {
                if (SpotifyApi.isUnresolved(list.get(i))) continue;
                if (newStart < 0 && i >= start) newStart = ok.size();
                ok.add(list.get(i));
            }
            if (ok.isEmpty()) {
                Notice.show(app, SpotifyApi.isMissing(list.get(Math.max(0, Math.min(start, list.size() - 1))))
                        ? "No YouTube Music version of this song" : "Still finding these songs on YouTube Music");
                return;
            }
            if (newStart < 0) newStart = ok.size() - 1;
            list = ok;
            start = newStart;
        }
        queue.clear();
        queue.addAll(list);
        history.clear();
        index = Math.max(0, Math.min(start, queue.size() - 1));
        startCurrent();
    }

    /** The playing song is swapped for [s] in the queue and [s] starts (the song a person picked in its place). */
    public void replaceCurrent(Song s) {
        if (s == null || index < 0 || index >= queue.size()) return;
        queue.set(index, s);
        startCurrent();
    }

    public void playIndex(int i) {
        if (i < 0 || i >= queue.size()) return;
        history.add(Integer.valueOf(index));
        index = i;
        startCurrent();
    }

    public void toggle() {
        if (current() == null) return;
        if (loading) {
            wantPlay = !wantPlay;
            notifyChanged();
            return;
        }
        if (player == null || player.isIdle()) {
            keepResume = true;
            startCurrent();
            return;
        }
        if (player.isEnded()) player.seekTo(0);
        boolean on = !player.getPlayWhenReady();
        wantPlay = on;
        player.setPlayWhenReady(on);
        notifyChanged();
    }

    public void next(boolean user) {
        if (queue.isEmpty()) return;
        int n = queue.size();
        int to;
        if (shuffle && n > 1) {
            do {
                to = random.nextInt(n);
            } while (to == index);
        } else {
            to = index + 1;
            if (to >= n) {
                if (repeat == 1 || user) {
                    to = 0;
                } else {
                    stopAtEnd();
                    return;
                }
            }
        }
        history.add(Integer.valueOf(index));
        index = to;
        startCurrent();
    }

    public void prev() {
        if (queue.isEmpty()) return;
        if (position() > 3000) {
            seekTo(0);
            return;
        }
        if (!history.isEmpty()) {
            index = history.remove(history.size() - 1).intValue();
        } else {
            index = (index - 1 + queue.size()) % queue.size();
        }
        startCurrent();
    }

    // ---- video ----

    private boolean video;
    private android.view.Surface surface;

    public boolean video() { return video; }

    public void setSurface(android.view.Surface s) {
        surface = s;
        if (player != null) player.setSurface(s);
    }

    public float videoAspect() { return player == null ? 0f : player.videoAspect(); }

    /** Swaps between picture and sound only, carrying on from the same second. */
    public void toggleVideo() {
        Song s = current();
        if (s == null || s.webUrl == null) return;
        video = !video;
        resumeMs = position();
        keepResume = true;
        boolean playing = wantPlay;
        startCurrent();
        wantPlay = playing;   // a paused episode stays paused
    }

    // ---- fade between songs ----

    private static final int FADE_MS = 4000;
    private boolean fade;
    private final android.os.Handler fader = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable fadeTick = new Runnable() {
        @Override public void run() {
            if (!fade || player == null) return;
            int d = duration(), p = position();
            float v = 1f;
            // songs only: an episode is speech, and fading it loses words
            if (d > FADE_MS * 3 && !isPodcast(current()))
                v = Math.max(0.05f, Math.min(1f, Math.min(p, d - p) / (float) FADE_MS));
            player.setVolume(v);
            fader.postDelayed(this, 150);
        }
    };

    public boolean fade() { return fade; }

    public void toggleFade() {
        fade = !fade;
        fader.removeCallbacks(fadeTick);
        if (fade) fader.post(fadeTick);
        else if (player != null) player.setVolume(1f);
        notifyChanged();
    }

    // ---- podcasts ----

    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 1.75f, 2f, 0.75f};
    private int speedAt;

    /** An episode by its source, by its name, or by being too long to be a song. */
    public static boolean isPodcast(Song s) {
        if (s == null) return false;
        if (s.episode || s.duration >= 15 * 60 * 1000L) return true;
        String t = s.title == null ? "" : s.title.toLowerCase(java.util.Locale.ROOT);
        return t.contains("podcast") || t.contains("بودكاست") || t.contains("الحلقة");
    }

    public float speed() {
        return SPEEDS[speedAt];
    }

    public void cycleSpeed() {
        speedAt = (speedAt + 1) % SPEEDS.length;
        if (player != null) player.setSpeed(speed());
        notifyChanged();
    }

    public void skipBy(int ms) {
        int d = duration();
        int to = Math.max(0, position() + ms);
        if (d > 0) to = Math.min(to, Math.max(0, d - 500));
        seekTo(to);
    }

    public void seekTo(int ms) {
        if (player != null && !loading) {
            player.seekTo(ms);
            notifyChanged();
        }
    }

    public void setShuffle(boolean on) {
        shuffle = on;
        notifyChanged();
    }

    public void toggleShuffle() {
        setShuffle(!shuffle);
    }

    public void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        notifyChanged();
    }

    public void addNext(Song s) {
        if (queue.isEmpty()) {
            List<Song> one = new ArrayList<Song>();
            one.add(s);
            playList(one, 0);
            return;
        }
        queue.add(index + 1, s);
        notifyChanged();
    }

    public void addLast(Song s) {
        if (queue.isEmpty()) {
            List<Song> one = new ArrayList<Song>();
            one.add(s);
            playList(one, 0);
            return;
        }
        queue.add(s);
        notifyChanged();
    }

    /** Reorders the queue (the drag handle in the queue panel); the playing song keeps playing. */
    public void move(int from, int to) {
        if (from == to || from < 0 || to < 0 || from >= queue.size() || to >= queue.size()) return;
        Song s = queue.remove(from);
        queue.add(to, s);
        if (index == from) index = to;
        else if (from < index && to >= index) index--;
        else if (from > index && to <= index) index++;
        history.clear();
        notifyChanged();
    }

    public void removeAt(int i) {
        if (i < 0 || i >= queue.size()) return;
        queue.remove(i);
        history.clear();
        if (queue.isEmpty()) {
            index = -1;
            gen++;
            loading = false;
            wantPlay = false;
            if (player != null) {
                player.stop();
            }
            art = null;
            notifyChanged();
        } else if (i < index) {
            index--;
            notifyChanged();
        } else if (i == index) {
            if (index >= queue.size()) index = 0;
            startCurrent();
        } else {
            notifyChanged();
        }
    }

    // ---- engine ----

    /** "Media3 ExoPlayer" or "MediaPlayer": which engine is really running. */
    public String engineName() {
        return engine().name();
    }

    private static boolean hasMedia3() {
        try {
            Class.forName("androidx.media3.exoplayer.ExoPlayer$Builder");
            Class.forName("androidx.media3.datasource.DefaultHttpDataSource$Factory");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private AudioEngine engine() {
        if (player == null) {
            AudioEngine e = null;
            if (hasMedia3()) {
                try {
                    e = new ExoEngine(app);
                } catch (Throwable t) {
                    e = null;
                }
            }
            if (e == null) e = new MpEngine(app);
            e.setCallback(new AudioEngine.Callback() {
                @Override
                public void onReady() {
                    errors = 0;
                }

                @Override
                public void onEnded() {
                    if (repeat == 2) {
                        player.seekTo(0);
                        player.setPlayWhenReady(true);
                    } else {
                        next(false);
                    }
                }

                @Override
                public void onChanged() {
                    notifyChanged();
                }

                @Override
                public void onPlayWhenReady(boolean on) {
                    if (loading) return;
                    // Focus loss, headset unplugged, or a notification action changed it.
                    wantPlay = on;
                    notifyChanged();
                }

                @Override
                public void onError() {
                    Song cur = current();
                    if (localPlay && cur != null && cur.remote && cur.videoId != null) {
                        // The saved file is damaged: drop it and stream the song instead.
                        localPlay = false;
                        DownloadStore.remove(app, cur.videoId);
                        Notice.show(app, "That download was damaged, streaming instead");
                        startCurrent();
                        return;
                    }
                    onBroken();
                }
            });
            player = e;
        }
        return player;
    }

    private void startCurrent() {
        final Song s = current();
        final int my = ++gen;
        if (!keepResume) resumeMs = 0;
        keepResume = false;
        if (s == null) {
            loading = false;
            wantPlay = false;
            if (player != null) player.stop();
            notifyChanged();
            return;
        }
        wantPlay = true;
        localPlay = false;
        if (player != null) player.stop();
        if (!s.remote) {
            loading = false;
            begin(s.uri.toString());
            Prefs.addRecent(app, s.id);
            PlayLog.begin(app, s);
        } else if (DownloadStore.fileFor(s.videoId) != null) {
            // Downloaded: play the file, no network involved.
            File local = DownloadStore.fileFor(s.videoId);
            loading = false;
            localPlay = true;
            if (s.duration <= 0) {
                DownloadStore.Entry de = DownloadStore.get(s.videoId);
                if (de != null) s.duration = de.durationMs;
            }
            Prefs.addRecent(app, s.id);
            PlayLog.begin(app, s);
            YtStore.addPlayed(app, s);
            begin(Uri.fromFile(local).toString());
        } else if (!Downloads.online(app)) {
            loading = false;
            onBroken("You're offline, download songs to play them without a connection");
            return;
        } else {
            loading = true;
            final YtMusic.ResolveCb ready = new YtMusic.ResolveCb() {
                @Override
                public void onResult(String url, long durationMs) {
                    if (my != gen) return;
                    loading = false;
                    if (s.duration <= 0) s.duration = durationMs;
                    Prefs.addRecent(app, s.id);
            PlayLog.begin(app, s);
                    YtStore.addPlayed(app, s);
                    begin(url);
                    // the next one is made ready while this one plays
                    if (!shuffle && index + 1 < queue.size() && queue.get(index + 1).webUrl != null)
                        YtMusic.prefetch(queue.get(index + 1).webUrl);
                    notifyChanged();
                }

                @Override
                public void onError(Exception e) {
                    if (my != gen) return;
                    loading = false;
                    if (video) {
                        // no picture for this one: say so and go back to the sound
                        video = false;
                        Notice.show(app, "No video for this one");
                        startCurrent();
                        return;
                    }
                    onBroken();
                }
            };
            if (video) YtMusic.videoAsync(s.webUrl, ready);
            else YtMusic.resolveAsync(s.webUrl, ready);
        }
        session.setActive(true);
        loadArt(s);
        notifyChanged();
    }

    private void begin(String uri) {
        // the chosen speed is for episodes only: a song always plays as it was made
        engine().setSpeed(1f);
        engine().setSurface(surface);
        engine().load(uri, wantPlay);
        if (resumeMs > 0) {
            engine().seekTo(resumeMs);
            resumeMs = 0;
        }
    }

    private void onBroken() {
        onBroken("Couldn't play that track");
    }

    private void onBroken(String message) {
        if (current() != null) YtMusic.forget(current().webUrl);
        loading = false;
        Notice.show(app, message);
        if (errors++ < queue.size() && queue.size() > 1) {
            next(true);
        } else {
            wantPlay = false;
            notifyChanged();
        }
    }

    private void stopAtEnd() {
        if (player != null) {
            player.seekTo(0);
            player.setPlayWhenReady(false);
        }
        wantPlay = false;
        notifyChanged();
    }

    private void loadArt(final Song s) {
        art = null;
        ArtLoader.load(app, s, ArtLoader.S_SESSION, new ArtLoader.Callback() {
            @Override
            public void onArt(Bitmap b) {
                Song c = current();
                if (c != null && c.id == s.id) {
                    art = b;
                    updateSession();
                    PlayerService.sync(app);
                }
            }
        });
    }

    private void updateSession() {
        Song s = current();
        if (s == null) return;
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, s.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration());
        if (art != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(mb.build());
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        int st = loading ? PlaybackState.STATE_BUFFERING
                : (wantPlay ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(st, position(), 1f)
                .build());
    }

    private void notifyChanged() {
        save();
        saver.removeCallbacks(saveTick);
        if (wantPlay && !loading) saver.postDelayed(saveTick, 10000L);
        PlayLog.onState(app, current(), wantPlay && !loading);
        updateSession();
        List<Listener> copy = new ArrayList<Listener>(listeners);
        for (int i = 0; i < copy.size(); i++) copy.get(i).onPlayerChanged();
        PlayerService.sync(app);
    }
}
