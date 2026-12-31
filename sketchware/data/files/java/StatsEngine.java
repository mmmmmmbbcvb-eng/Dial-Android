package com.my.dial;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Turns the play log into numbers. Pure Java: nothing here touches Android, so it can be tested on a desktop.
 *
 * A "play" counts as a play when it was listened to for 30 seconds or for half the song (Spotify's rule);
 * minutes count everything that was listened to. Days, hours and weekdays are in the phone's own time zone.
 */
public final class StatsEngine {
    private StatsEngine() { }

    public static final int WEEK = 0, MONTH = 1, YEAR = 2, ALL = 3;
    public static final long DAY = 86400000L;
    public static final long MIN_PLAY_MS = 30000L;

    public static final String[] DOW = {"Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};
    public static final String[] MONTHS = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    public static final String[] MONTHS_LONG = {"January", "February", "March", "April", "May", "June", "July", "August",
            "September", "October", "November", "December"};

    /** One stretch of listening to one song. */
    public static final class Play {
        public long t;          // when it started
        public long ms;         // how long it was listened to
        public long dur;        // the song's length, 0 if unknown
        public long id;
        public long albumId;
        public String title = "", artist = "", album = "";
        public String videoId, thumb, web, uri;
        public boolean remote;
        /** The second half of a song that was split when the app went to the background: minutes, not a new play. */
        public boolean cont;

        public boolean counted() {
            return !cont && (ms >= MIN_PLAY_MS || (dur > 0 && ms * 2 >= dur));
        }
    }

    public static final class SongAgg {
        public Play sample;
        public int plays;
        public long ms;
    }

    public static final class ArtistAgg {
        public String name;
        public int plays;
        public long ms;
        public int songs;
        public Play sample;        // a song of theirs, for the picture
        int samplePlays;
    }

    public static final class AlbumAgg {
        public String name = "", artist = "";
        public int plays;
        public long ms;
        public Play sample;        // a song of the album, for the picture
    }

    /** Everything about one song inside one window: used by the Stats page and the recap. */
    public static final class SongDetail {
        public int plays, activeDays, bestDayPlays, skips;
        public long ms, firstT, lastT, bestDayStart;
        public int peakHour = -1;
        public long[] byHour = new long[24];
        public double share;                        // 0..1 of the window's listening time
    }

    public static final class Result {
        public int mode;
        public long from, to;                       // the window, to is exclusive
        public long totalMs;
        public int plays, songs, artists, activeDays;
        public int longestStreak, currentStreak;
        public long prevTotalMs = -1;               // the same span before this one; -1 when there is none to compare
        public long[] byHour = new long[24];
        public long[] byWeekday = new long[7];      // Monday first
        public long[] bucketMs = new long[0];
        public String[] bucketLabel = new String[0];
        public String[] bucketTip = new String[0];
        public int bestBucket = -1;
        public int peakHour = -1, peakWeekday = -1;
        public long bestDayStart, bestDayMs;
        public long[] dayMs = new long[0];          // MONTH only: minutes of each day of the month, day 1 first
        public int firstDow;                        // MONTH only: Monday = 0, the weekday of the 1st
        public List<SongAgg> topSongs = new ArrayList<SongAgg>();
        public List<ArtistAgg> topArtists = new ArrayList<ArtistAgg>();
        public List<AlbumAgg> topAlbums = new ArrayList<AlbumAgg>();
        public int skips;                           // plays cut short: under 30 seconds and under half the song
        public int newSongs, newArtists;            // heard in this window and never before it
        public boolean hasHistory;                  // there is listening before this window to compare with

        public boolean isEmpty() { return totalMs <= 0 && plays == 0; }
        public long minutes() { return Math.round(totalMs / 60000.0); }
    }

    // ------------------------------------------------------------ windows

    private static Calendar cal(TimeZone tz, long t) {
        Calendar c = Calendar.getInstance(tz, Locale.US);
        c.setTimeInMillis(t);
        return c;
    }

    private static void startOfDay(Calendar c) {
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
    }

    /** Start of the local day [t] falls in. */
    public static long dayStart(TimeZone tz, long t) {
        Calendar c = cal(tz, t);
        startOfDay(c);
        return c.getTimeInMillis();
    }

    /** Whole local days since 1970, for streaks. */
    public static long dayIndex(TimeZone tz, long t) {
        long local = t + tz.getOffset(t);
        return Math.floorDiv(local, DAY);
    }

    public static long monthStart(TimeZone tz, long inMonth) {
        Calendar c = cal(tz, inMonth);
        c.set(Calendar.DAY_OF_MONTH, 1);
        startOfDay(c);
        return c.getTimeInMillis();
    }

    public static long addMonths(TimeZone tz, long monthStart, int n) {
        Calendar c = cal(tz, monthStart);
        c.add(Calendar.MONTH, n);
        return c.getTimeInMillis();
    }

    private static long yearStart(TimeZone tz, long inYear) {
        Calendar c = cal(tz, inYear);
        c.set(Calendar.DAY_OF_YEAR, 1);
        startOfDay(c);
        return c.getTimeInMillis();
    }

    private static long addYears(TimeZone tz, long yearStart, int n) {
        Calendar c = cal(tz, yearStart);
        c.add(Calendar.YEAR, n);
        return c.getTimeInMillis();
    }

    /** {from, to} of a window. [anchor] picks the month or year; the week is always the last seven days up to [now]. */
    public static long[] window(TimeZone tz, int mode, long anchor, long now, long firstPlay) {
        if (mode == WEEK) {
            Calendar c = cal(tz, dayStart(tz, now));
            c.add(Calendar.DAY_OF_YEAR, -6);
            long from = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_YEAR, 7);
            return new long[]{from, c.getTimeInMillis()};
        }
        if (mode == MONTH) {
            long s = monthStart(tz, anchor);
            return new long[]{s, addMonths(tz, s, 1)};
        }
        if (mode == YEAR) {
            long s = yearStart(tz, anchor);
            return new long[]{s, addYears(tz, s, 1)};
        }
        return new long[]{firstPlay > 0 ? firstPlay : now, now + 1};
    }

    private static long[] previousWindow(TimeZone tz, int mode, long[] w) {
        if (mode == WEEK) {
            Calendar c = cal(tz, w[0]);
            c.add(Calendar.DAY_OF_YEAR, -7);
            return new long[]{c.getTimeInMillis(), w[0]};
        }
        if (mode == MONTH) return new long[]{addMonths(tz, w[0], -1), w[0]};
        if (mode == YEAR) return new long[]{addYears(tz, w[0], -1), w[0]};
        return null;
    }

    public static long firstPlay(List<Play> all) {
        long m = 0;
        for (int i = 0; i < all.size(); i++) {
            long t = all.get(i).t;
            if (m == 0 || t < m) m = t;
        }
        return m;
    }

    public static long lastPlay(List<Play> all) {
        long m = 0;
        for (int i = 0; i < all.size(); i++) if (all.get(i).t > m) m = all.get(i).t;
        return m;
    }

    // ------------------------------------------------------------ names

    /** "A, B" / "A & B" / "A • B" / "A feat. B": the first name is the artist the song is filed under. */
    public static String primaryArtist(String artist) {
        if (artist == null) return "Unknown artist";
        String a = artist.trim();
        String[] seps = {", ", " & ", " • ", " feat. ", " feat ", " ft. ", " x ", " X ", " / ", " · "};
        int cut = a.length();
        for (int i = 0; i < seps.length; i++) {
            int k = a.indexOf(seps[i]);
            if (k > 0 && k < cut) cut = k;
        }
        a = a.substring(0, cut).trim();
        return a.length() == 0 ? "Unknown artist" : a;
    }

    // ------------------------------------------------------------ the numbers

    public static Result compute(List<Play> all, int mode, long anchor, long now, TimeZone tz) {
        Result r = new Result();
        r.mode = mode;
        long[] w = window(tz, mode, anchor, now, firstPlay(all));
        r.from = w[0];
        r.to = w[1];
        long[] pw = previousWindow(tz, mode, w);

        // buckets
        int nb;
        long allBase = 0;       // ALL: month number (year * 12 + month) of the first bucket
        if (mode == WEEK) nb = 7;
        else if (mode == MONTH) nb = daysIn(tz, w[0]);
        else if (mode == YEAR) nb = 12;
        else {
            Calendar nowC = cal(tz, now);
            long nowM = nowC.get(Calendar.YEAR) * 12L + nowC.get(Calendar.MONTH);
            Calendar fc = cal(tz, r.from);
            long firstM = fc.get(Calendar.YEAR) * 12L + fc.get(Calendar.MONTH);
            allBase = Math.max(firstM, nowM - 23);
            nb = (int) Math.max(1, nowM - allBase + 1);
        }
        r.bucketMs = new long[nb];
        r.bucketLabel = new String[nb];
        r.bucketTip = new String[nb];
        buildLabels(r, tz, nb, allBase);
        if (mode == MONTH) {
            r.dayMs = new long[nb];
            Calendar c = cal(tz, r.from);
            int dow = c.get(Calendar.DAY_OF_WEEK);       // Sunday = 1
            r.firstDow = (dow + 5) % 7;                  // Monday = 0
        }

        Map<Long, SongAgg> songs = new HashMap<Long, SongAgg>();
        Map<Long, Long> days = new HashMap<Long, Long>();
        java.util.HashSet<Long> beforeSongs = new java.util.HashSet<Long>();
        java.util.HashSet<String> beforeArtists = new java.util.HashSet<String>();
        Calendar c = Calendar.getInstance(tz, Locale.US);
        long prevTotal = 0;
        boolean anyPrev = false;
        for (int i = 0; i < all.size(); i++) {
            Play p = all.get(i);
            if (p.t < w[0] && p.counted()) {
                beforeSongs.add(Long.valueOf(p.id));
                beforeArtists.add(primaryArtist(p.artist).toLowerCase(Locale.US));
            }
            if (pw != null && p.t >= pw[0] && p.t < pw[1]) {
                prevTotal += p.ms;
                anyPrev = true;
                continue;
            }
            if (p.t < w[0] || p.t >= w[1]) continue;
            c.setTimeInMillis(p.t);
            r.totalMs += p.ms;
            if (!p.cont && !p.counted()) r.skips++;
            r.byHour[c.get(Calendar.HOUR_OF_DAY)] += p.ms;
            r.byWeekday[(c.get(Calendar.DAY_OF_WEEK) + 5) % 7] += p.ms;
            Long di = Long.valueOf(dayIndex(tz, p.t));
            Long prevDay = days.get(di);
            days.put(di, Long.valueOf((prevDay == null ? 0L : prevDay.longValue()) + p.ms));

            int b = -1;
            if (mode == WEEK) b = (int) (dayIndex(tz, p.t) - dayIndex(tz, w[0]));
            else if (mode == MONTH) b = c.get(Calendar.DAY_OF_MONTH) - 1;
            else if (mode == YEAR) b = c.get(Calendar.MONTH);
            else b = (int) (c.get(Calendar.YEAR) * 12L + c.get(Calendar.MONTH) - allBase);
            if (b >= 0 && b < nb) {
                r.bucketMs[b] += p.ms;
                if (mode == MONTH) r.dayMs[b] += p.ms;
            }

            SongAgg sa = songs.get(Long.valueOf(p.id));
            if (sa == null) {
                sa = new SongAgg();
                sa.sample = p;
                songs.put(Long.valueOf(p.id), sa);
            }
            sa.ms += p.ms;
            if (p.counted()) {
                sa.plays++;
                r.plays++;
            }
        }
        if (anyPrev) r.prevTotalMs = prevTotal;
        else if (pw != null) r.prevTotalMs = 0;

        // songs and artists
        Map<String, ArtistAgg> artists = new HashMap<String, ArtistAgg>();
        Map<String, AlbumAgg> albums = new HashMap<String, AlbumAgg>();
        r.hasHistory = !beforeSongs.isEmpty();
        for (SongAgg sa : songs.values()) {
            if (sa.plays <= 0) continue;
            r.songs++;
            r.topSongs.add(sa);
            if (!beforeSongs.contains(Long.valueOf(sa.sample.id))) r.newSongs++;
            String name = primaryArtist(sa.sample.artist);
            String key = name.toLowerCase(Locale.US);
            if (!beforeArtists.contains(key) && !artists.containsKey(key)) r.newArtists++;
            String alb = sa.sample.album == null ? "" : sa.sample.album.trim();
            if (alb.length() > 0) {
                String ak = alb.toLowerCase(Locale.US) + "|" + key;
                AlbumAgg ab = albums.get(ak);
                if (ab == null) {
                    ab = new AlbumAgg();
                    ab.name = alb;
                    ab.artist = name;
                    ab.sample = sa.sample;
                    albums.put(ak, ab);
                }
                ab.plays += sa.plays;
                ab.ms += sa.ms;
            }
            ArtistAgg aa = artists.get(key);
            if (aa == null) {
                aa = new ArtistAgg();
                aa.name = name;
                aa.sample = sa.sample;
                artists.put(key, aa);
            }
            aa.plays += sa.plays;
            aa.ms += sa.ms;
            aa.songs++;
            if (sa.plays > aa.samplePlays) {
                aa.samplePlays = sa.plays;
                aa.sample = sa.sample;
            }
        }
        r.artists = artists.size();
        r.topArtists.addAll(artists.values());
        r.topAlbums.addAll(albums.values());
        Collections.sort(r.topAlbums, new Comparator<AlbumAgg>() {
            @Override public int compare(AlbumAgg a, AlbumAgg b) {
                if (a.plays != b.plays) return b.plays - a.plays;
                return a.ms < b.ms ? 1 : a.ms > b.ms ? -1 : 0;
            }
        });
        Collections.sort(r.topSongs, new Comparator<SongAgg>() {
            @Override public int compare(SongAgg a, SongAgg b) {
                if (a.plays != b.plays) return b.plays - a.plays;
                return a.ms < b.ms ? 1 : a.ms > b.ms ? -1 : 0;
            }
        });
        Collections.sort(r.topArtists, new Comparator<ArtistAgg>() {
            @Override public int compare(ArtistAgg a, ArtistAgg b) {
                if (a.ms != b.ms) return a.ms < b.ms ? 1 : -1;
                return b.plays - a.plays;
            }
        });

        // peaks
        long best = 0;
        for (int h = 0; h < 24; h++) if (r.byHour[h] > best) { best = r.byHour[h]; r.peakHour = h; }
        best = 0;
        for (int d = 0; d < 7; d++) if (r.byWeekday[d] > best) { best = r.byWeekday[d]; r.peakWeekday = d; }
        best = 0;
        for (int b = 0; b < nb; b++) if (r.bucketMs[b] > best) { best = r.bucketMs[b]; r.bestBucket = b; }

        // days, streaks
        List<Long> idx = new ArrayList<Long>();
        for (Map.Entry<Long, Long> e : days.entrySet()) {
            if (e.getValue().longValue() >= 1000L) idx.add(e.getKey());
            if (e.getValue().longValue() > r.bestDayMs) {
                r.bestDayMs = e.getValue().longValue();
                r.bestDayStart = e.getKey().longValue();       // day index for now; turned into a time below
            }
        }
        r.activeDays = idx.size();
        Collections.sort(idx);
        int run = 0, longest = 0;
        long prev = Long.MIN_VALUE;
        for (int i = 0; i < idx.size(); i++) {
            long d = idx.get(i).longValue();
            run = (d == prev + 1) ? run + 1 : 1;
            if (run > longest) longest = run;
            prev = d;
        }
        r.longestStreak = longest;
        if (r.bestDayMs > 0) r.bestDayStart = r.bestDayStart * DAY + 12L * 3600000L - tz.getOffset(r.bestDayStart * DAY);
        r.currentStreak = currentStreak(all, now, tz);
        return r;
    }

    /** One song's numbers inside [from, to): plays, time, the days it was played on, when in the day, first and last time. */
    public static SongDetail songDetail(List<Play> all, long from, long to, long id, long totalMs, TimeZone tz) {
        SongDetail d = new SongDetail();
        Map<Long, Integer> perDay = new HashMap<Long, Integer>();
        Calendar c = Calendar.getInstance(tz, Locale.US);
        for (int i = 0; i < all.size(); i++) {
            Play p = all.get(i);
            if (p.id != id || p.t < from || p.t >= to) continue;
            d.ms += p.ms;
            c.setTimeInMillis(p.t);
            d.byHour[c.get(Calendar.HOUR_OF_DAY)] += p.ms;
            if (d.firstT == 0 || p.t < d.firstT) d.firstT = p.t;
            if (p.t > d.lastT) d.lastT = p.t;
            if (!p.cont && !p.counted()) d.skips++;
            if (p.counted()) {
                d.plays++;
                Long di = Long.valueOf(dayIndex(tz, p.t));
                Integer n = perDay.get(di);
                perDay.put(di, Integer.valueOf(n == null ? 1 : n.intValue() + 1));
            }
        }
        d.activeDays = perDay.size();
        long bestDay = Long.MIN_VALUE;
        for (Map.Entry<Long, Integer> e : perDay.entrySet()) {
            if (e.getValue().intValue() > d.bestDayPlays) {
                d.bestDayPlays = e.getValue().intValue();
                bestDay = e.getKey().longValue();
            }
        }
        if (bestDay != Long.MIN_VALUE) d.bestDayStart = bestDay * DAY + 12L * 3600000L - tz.getOffset(bestDay * DAY);
        long best = 0;
        for (int h = 0; h < 24; h++) if (d.byHour[h] > best) { best = d.byHour[h]; d.peakHour = h; }
        d.share = totalMs > 0 ? Math.min(1.0, d.ms / (double) totalMs) : 0.0;
        return d;
    }

    /** "Dec 3". */
    public static String dateShort(TimeZone tz, long t) {
        Calendar c = cal(tz, t);
        return MONTHS[c.get(Calendar.MONTH)] + " " + c.get(Calendar.DAY_OF_MONTH);
    }

    /** "12%", or "<1%" when it rounds to nothing. */
    public static String percent(double share) {
        long p = Math.round(share * 100.0);
        if (p <= 0 && share > 0) return "<1%";
        return p + "%";
    }

    /** Days in a row, up to today (or yesterday, if nothing has played yet today), with something listened to. */
    public static int currentStreak(List<Play> all, long now, TimeZone tz) {
        java.util.HashSet<Long> set = new java.util.HashSet<Long>();
        for (int i = 0; i < all.size(); i++) set.add(Long.valueOf(dayIndex(tz, all.get(i).t)));
        long today = dayIndex(tz, now);
        long d = set.contains(Long.valueOf(today)) ? today : today - 1;
        int n = 0;
        while (set.contains(Long.valueOf(d))) {
            n++;
            d--;
        }
        return n;
    }

    private static int daysIn(TimeZone tz, long monthStart) {
        return cal(tz, monthStart).getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    private static void buildLabels(Result r, TimeZone tz, int nb, long allBase) {
        if (r.mode == WEEK) {
            Calendar c = cal(tz, r.from);
            for (int i = 0; i < nb; i++) {
                int dow = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7;
                r.bucketLabel[i] = DOW[dow].substring(0, 1);
                r.bucketTip[i] = DOW[dow] + " " + c.get(Calendar.DAY_OF_MONTH) + " " + MONTHS[c.get(Calendar.MONTH)];
                c.add(Calendar.DAY_OF_YEAR, 1);
            }
        } else if (r.mode == MONTH) {
            Calendar c = cal(tz, r.from);
            String m = MONTHS[c.get(Calendar.MONTH)];
            for (int i = 0; i < nb; i++) {
                r.bucketLabel[i] = String.valueOf(i + 1);
                r.bucketTip[i] = m + " " + (i + 1);
            }
        } else if (r.mode == YEAR) {
            for (int i = 0; i < nb; i++) {
                r.bucketLabel[i] = MONTHS[i].substring(0, 1);
                r.bucketTip[i] = MONTHS_LONG[i];
            }
        } else {
            for (int i = 0; i < nb; i++) {
                long m = allBase + i;
                int y = (int) (m / 12), mo = (int) (m % 12);
                r.bucketLabel[i] = MONTHS[mo].substring(0, 1);
                r.bucketTip[i] = MONTHS[mo] + " " + y;
            }
        }
    }

    // ------------------------------------------------------------ words

    /** "Night Owl", "Early Bird" ... from the hour listening peaks at. */
    public static String persona(int peakHour) {
        if (peakHour < 0) return "Listener";
        if (peakHour >= 5 && peakHour <= 8) return "Early Bird";
        if (peakHour >= 9 && peakHour <= 11) return "Morning Muser";
        if (peakHour >= 12 && peakHour <= 16) return "Afternoon Cruiser";
        if (peakHour >= 17 && peakHour <= 20) return "Golden Hour Regular";
        return "Night Owl";
    }

    public static String hourName(int h) {
        int x = h % 12 == 0 ? 12 : h % 12;
        return x + (h < 12 ? " AM" : " PM");
    }

    /** "1h 24m", "45m", "0m". */
    public static String duration(long ms) {
        long m = Math.round(ms / 60000.0);
        if (m < 60) return m + "m";
        long h = m / 60;
        long rest = m % 60;
        return rest == 0 ? h + "h" : h + "h " + rest + "m";
    }

    public static String number(long n) {
        String s = String.valueOf(Math.abs(n));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) b.append(',');
            b.append(s.charAt(i));
        }
        return (n < 0 ? "-" : "") + b.toString();
    }

    /** "+18%" / "-6%"; null when there is nothing to compare with. */
    public static String change(long now, long before) {
        if (before <= 0) return null;
        long pct = Math.round((now - before) * 100.0 / before);
        return (pct >= 0 ? "+" : "") + pct + "%";
    }
}
