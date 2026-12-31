package com.my.dial;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The Library tab's home, laid out the way the original's is (after Apple Music's): a 3x2 grid of things to go
 * back to, the menu (Playlists, Artists, Albums, Songs, Spotify) with its hairlines, then shelves of songs and
 * cards. The grid mixes what was played lately, what is loved, a playlist and a mix; it is dealt once and kept
 * until the library changes or the tab is tapped again.
 */
public class LibraryHome {

    public interface Host {
        int accent();
        Song current();
        /** An album, artist or playlist card was tapped: its page opens. */
        void open(Item it, View from);
        /** A song, or a mix, plays. */
        void play(List<Song> songs, int index);
        void songMenu(Song s, View anchor);
        void itemMenu(Item it, View anchor);
        Item playlistItem(String id, String name);
        void openPlaylists();
        void openArtists();
        void openAlbums();
        void openSongs();
        void openSpotify();
    }

    private static final int GUTTER = 16, GRID_SPACING = 12, GRID_COLUMNS = 3, GRID_SIZE = 6;
    private static final int ROW_LENGTH = 20, MAX_ROWS = 5, MIX_LENGTH = 40, FEED_CARD = 140;
    private static final int OUTLINE = 0xFF2C2C2E, VARIANT = 0xFF8E8E93, BORDER = 0x29FFFFFF;

    /** One card of the grid or of a shelf. */
    private static final class Card {
        Item item;
        String title = "", sub = "";
        Song art;
        boolean round, radio;
        List<Song> mix;
        String key;
    }

    private static final class Shelf {
        String title;
        List<Song> songs;
        List<Card> cards;
    }

    private final Activity act;
    private final Host host;
    private final LinearLayout root;
    private final Random random = new Random();
    private final List<TextView> songTitles = new ArrayList<TextView>();
    private final List<Song> songTitleSongs = new ArrayList<Song>();
    private String signature = "";

    public LibraryHome(Activity act, LinearLayout root, Host host) {
        this.act = act;
        this.root = root;
        this.host = host;
    }

    private int dp(float v) { return Math.round(v * act.getResources().getDisplayMetrics().density); }

    /** Deals again when the library changed (or when [force]d, which the tab's second tap does). */
    public void refresh(boolean force) {
        MusicRepo repo = MusicRepo.I;
        // Dealt once and kept, as the original keeps it until a pull: only a changed library or playlists redeal.
        String sig = repo.songs.size() + "|" + LocalPlaylists.signature(act) + "|" + HideStore.count(act);
        if (!force && sig.equals(signature)) return;
        signature = sig;
        build();
    }

    /** The song that is playing wears the accent, as it does in the original's shelves. */
    public void refreshCurrent() {
        Song cur = host.current();
        for (int i = 0; i < songTitles.size(); i++) {
            Song s = songTitleSongs.get(i);
            boolean on = cur != null && s != null && cur.id == s.id;
            songTitles.get(i).setTextColor(on ? (host.accent() | 0xFF000000) : Color.WHITE);
        }
    }

    // ------------------------------------------------------------ build

    private void build() {
        root.removeAllViews();
        songTitles.clear();
        songTitleSongs.clear();
        List<Card> grid = dealGrid();
        if (!grid.isEmpty()) root.addView(gridView(grid));
        root.addView(menuView());
        List<Shelf> shelves = dealShelves();
        for (int i = 0; i < shelves.size(); i++) root.addView(shelfView(shelves.get(i)));
        refreshCurrent();
    }

    // ------------------------------------------------------------ dealing

    private static String keyOf(Item it) { return it.type + ":" + it.key; }

    private Card cardOf(Item it, boolean round) {
        Card c = new Card();
        c.item = it;
        c.title = it.title == null ? "" : it.title;
        c.sub = it.sub == null ? "" : it.sub;
        c.art = it.art;
        c.round = round || it.type == Item.ARTIST;
        c.key = keyOf(it);
        return c;
    }

    private List<Song> songsFromIds(List<Long> ids, int limit) {
        List<Song> out = new ArrayList<Song>();
        for (int i = 0; i < ids.size() && out.size() < limit; i++) {
            Song s = MusicRepo.I.byId(ids.get(i).longValue());
            if (s != null && !HideStore.hidden(s)) out.add(s);
        }
        return out;
    }

    private void add(Map<String, Card> pool, Card c) {
        if (c != null && !pool.containsKey(c.key)) pool.put(c.key, c);
    }

    private List<Card> dealGrid() {
        MusicRepo repo = MusicRepo.I;
        Map<String, Card> recent = new LinkedHashMap<String, Card>();
        Map<String, Card> often = new LinkedHashMap<String, Card>();
        Map<String, Card> playlists = new LinkedHashMap<String, Card>();
        Map<String, Card> radios = new LinkedHashMap<String, Card>();
        Map<String, Card> rest = new LinkedHashMap<String, Card>();

        List<Song> played = songsFromIds(Prefs.recents(act), 24);
        for (int i = 0; i < played.size(); i++) {
            Song s = played.get(i);
            Item album = repo.find(Item.ALBUM, String.valueOf(s.albumId));
            if (album != null && repo.songsOf(album).size() >= 2) add(recent, cardOf(album, false));
            Item artist = s.artist == null ? null : repo.find(Item.ARTIST, s.artist);
            if (artist != null && repo.songsOf(artist).size() >= 2) add(recent, cardOf(artist, true));
        }
        List<Item> ytAlbums = YtStore.albumItems(act, 8);
        for (int i = 0; i < ytAlbums.size(); i++) add(recent, cardOf(ytAlbums.get(i), false));

        List<Song> loved = songsFromIds(Prefs.favs(act), 24);
        for (int i = 0; i < loved.size(); i++) {
            Song s = loved.get(i);
            Item album = repo.find(Item.ALBUM, String.valueOf(s.albumId));
            if (album != null && repo.songsOf(album).size() >= 2) add(often, cardOf(album, false));
            Item artist = s.artist == null ? null : repo.find(Item.ARTIST, s.artist);
            if (artist != null && repo.songsOf(artist).size() >= 2) add(often, cardOf(artist, true));
        }

        List<LocalPlaylists.Playlist> mine = LocalPlaylists.all(act, repo);
        for (int i = 0; i < mine.size(); i++) {
            LocalPlaylists.Playlist p = mine.get(i);
            if (p.songs.isEmpty()) continue;
            Card c = cardOf(host.playlistItem(p.id, p.name), false);
            c.art = p.songs.get(0);
            c.sub = p.songs.size() + (p.songs.size() == 1 ? " song" : " songs");
            add(playlists, c);
        }
        List<Item> ytMixes = YtStore.mixItems(act, 6);
        for (int i = 0; i < ytMixes.size(); i++) add(playlists, cardOf(ytMixes.get(i), false));

        // Mixes: the device's answer to a station, played from what is on it.
        for (int i = 0; i < repo.artists.size(); i++) {
            Item a = repo.artists.get(i);
            if (HideStore.artistHidden(a.title)) continue;
            List<Song> tracks = repo.songsOf(a);
            if (tracks.size() < 3) continue;
            Card c = new Card();
            c.item = a;
            c.title = a.title + " Mix";
            c.art = a.art;
            c.round = true;
            c.radio = true;
            c.key = "mix:artist:" + a.key;
            c.mix = mixFrom(tracks, repo.songs);
            add(radios, c);
        }
        for (int i = 0; i < played.size() && i < 8; i++) {
            Song seed = played.get(i);
            if (seed.remote) continue;
            Card c = new Card();
            c.title = (seed.title == null ? "Song" : seed.title) + " Mix";
            c.sub = seed.artist == null ? "" : seed.artist;
            c.art = seed;
            c.radio = true;
            c.key = "mix:song:" + seed.id;
            List<Song> kin = new ArrayList<Song>();
            for (int k = 0; k < repo.songs.size(); k++) {
                Song o = repo.songs.get(k);
                if (o.id != seed.id && o.artist != null && o.artist.equals(seed.artist)) kin.add(o);
            }
            List<Song> list = new ArrayList<Song>();
            list.add(seed);
            list.addAll(mixFrom(kin, repo.songs));
            c.mix = list.size() > MIX_LENGTH ? new ArrayList<Song>(list.subList(0, MIX_LENGTH)) : list;
            add(radios, c);
        }

        for (int i = 0; i < repo.albums.size(); i++) {
            Item a = repo.albums.get(i);
            if (repo.songsOf(a).size() >= 2) add(rest, cardOf(a, false));
        }
        for (int i = 0; i < repo.artists.size(); i++) {
            Item a = repo.artists.get(i);
            if (HideStore.artistHidden(a.title)) continue;
            if (repo.songsOf(a).size() >= 2) add(rest, cardOf(a, true));
        }

        LinkedHashMap<String, Card> picked = new LinkedHashMap<String, Card>();
        take(picked, recent, 2);
        take(picked, often, 2);
        take(picked, playlists, 1);
        take(picked, radios, 1);
        Map<String, Card> all = new LinkedHashMap<String, Card>();
        all.putAll(recent);
        all.putAll(often);
        all.putAll(playlists);
        all.putAll(radios);
        all.putAll(rest);
        take(picked, all, GRID_SIZE);
        List<Card> out = new ArrayList<Card>(picked.values());
        Collections.shuffle(out, random);
        return out;
    }

    private void take(Map<String, Card> picked, Map<String, Card> pool, int count) {
        List<Card> cards = new ArrayList<Card>(pool.values());
        Collections.shuffle(cards, random);
        int added = 0;
        for (int i = 0; i < cards.size(); i++) {
            Card c = cards.get(i);
            if (added >= count || picked.size() >= GRID_SIZE) return;
            if (picked.containsKey(c.key)) continue;
            picked.put(c.key, c);
            added++;
        }
    }

    /** [lead] first, in a shuffle, then what else is on the device, to MIX_LENGTH. */
    private List<Song> mixFrom(List<Song> lead, List<Song> all) {
        List<Song> a = new ArrayList<Song>(lead);
        Collections.shuffle(a, random);
        List<Song> rest = new ArrayList<Song>();
        for (int i = 0; i < all.size(); i++) if (!a.contains(all.get(i)) && !HideStore.hidden(all.get(i))) rest.add(all.get(i));
        Collections.shuffle(rest, random);
        a.addAll(rest);
        return a.size() > MIX_LENGTH ? new ArrayList<Song>(a.subList(0, MIX_LENGTH)) : a;
    }

    private List<Shelf> dealShelves() {
        MusicRepo repo = MusicRepo.I;
        List<Shelf> out = new ArrayList<Shelf>();
        // Lists that fill themselves from rules: most played, added this month, not played in a year, on this day.
        List<Item> smart = SmartLists.items(act);
        if (!smart.isEmpty()) {
            Shelf sm = new Shelf();
            sm.title = "Smart playlists";
            sm.cards = new ArrayList<Card>();
            for (int i = 0; i < smart.size(); i++) sm.cards.add(cardOf(smart.get(i), false));
            out.add(sm);
        }
        if (repo.songs.isEmpty()) return out;

        List<Song> device = new ArrayList<Song>();
        for (int i = 0; i < repo.songs.size(); i++) if (!repo.songs.get(i).remote && repo.songs.get(i).id > 0 && !HideStore.hidden(repo.songs.get(i))) device.add(repo.songs.get(i));
        // MediaStore ids climb as files are added, so the highest are the newest.
        List<Song> newest = new ArrayList<Song>(device);
        Collections.sort(newest, new java.util.Comparator<Song>() {
            @Override public int compare(Song a, Song b) { return a.id == b.id ? 0 : (a.id > b.id ? -1 : 1); }
        });
        Shelf added = new Shelf();
        added.title = "Recently added";
        added.songs = newest.size() > ROW_LENGTH ? new ArrayList<Song>(newest.subList(0, ROW_LENGTH)) : newest;
        if (!added.songs.isEmpty()) out.add(added);

        List<Shelf> more = new ArrayList<Shelf>();
        List<Song> played = songsFromIds(Prefs.recents(act), ROW_LENGTH);
        if (!played.isEmpty()) {
            Shelf s = new Shelf();
            s.title = "Recently played";
            s.songs = played;
            more.add(s);
        }
        if (!repo.albums.isEmpty()) {
            Shelf s = new Shelf();
            s.title = "Albums";
            s.cards = cardsOf(repo.albums, false);
            more.add(s);
        }
        if (!repo.artists.isEmpty()) {
            Shelf s = new Shelf();
            s.title = "Artists";
            s.cards = cardsOf(repo.artists, true);
            more.add(s);
        }
        // What has not been played in a while, or ever.
        List<Song> forgotten = new ArrayList<Song>();
        List<Long> heard = Prefs.recents(act);
        for (int i = 0; i < device.size(); i++) if (!heard.contains(Long.valueOf(device.get(i).id))) forgotten.add(device.get(i));
        Collections.shuffle(forgotten, random);
        if (!forgotten.isEmpty()) {
            Shelf s = new Shelf();
            s.title = "Rediscover";
            s.songs = forgotten.size() > ROW_LENGTH ? new ArrayList<Song>(forgotten.subList(0, ROW_LENGTH)) : forgotten;
            more.add(s);
        }
        for (int i = 0; i < more.size() && i < MAX_ROWS; i++) out.add(more.get(i));
        return out;
    }

    private List<Card> cardsOf(List<Item> items, boolean round) {
        List<Item> shuffled = new ArrayList<Item>(items);
        Collections.shuffle(shuffled, random);
        List<Card> out = new ArrayList<Card>();
        for (int i = 0; i < shuffled.size() && out.size() < ROW_LENGTH; i++) out.add(cardOf(shuffled.get(i), round));
        return out;
    }

    // ------------------------------------------------------------ the grid

    private View gridView(List<Card> cards) {
        int screen = act.getResources().getDisplayMetrics().widthPixels;
        final int cell = (screen - dp(GUTTER) * 2 - dp(GRID_SPACING) * (GRID_COLUMNS - 1)) / GRID_COLUMNS;
        LinearLayout column = new LinearLayout(act);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(GUTTER), dp(4), dp(GUTTER), dp(10));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < GRID_COLUMNS; c++) {
                int index = r * GRID_COLUMNS + c;
                View v;
                if (index < cards.size()) v = cardView(cards.get(index), cell, true);
                else v = new View(act);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, -2);
                if (c > 0) lp.leftMargin = dp(GRID_SPACING);
                row.addView(v, lp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            if (r > 0) rp.topMargin = dp(16);
            column.addView(row, rp);
        }
        return column;
    }

    private ImageView artView(final boolean round, final float radiusDp) {
        ImageView art = new ImageView(act);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1C1C1E);
        bg.setShape(round ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        if (!round) bg.setCornerRadius(dp(radiusDp));
        art.setBackground(bg);
        GradientDrawable ring = new GradientDrawable();
        ring.setColor(Color.TRANSPARENT);
        ring.setShape(round ? GradientDrawable.OVAL : GradientDrawable.RECTANGLE);
        if (!round) ring.setCornerRadius(dp(radiusDp));
        ring.setStroke(Math.max(1, dp(0.5f)), BORDER);
        art.setForeground(ring);
        art.setClipToOutline(true);
        art.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                if (round) o.setOval(0, 0, v.getWidth(), v.getHeight());
                else o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(radiusDp));
            }
        });
        return art;
    }

    private void loadArt(final ImageView art, Song s) {
        if (s == null) return;
        ArtLoader.load(act, s, ArtLoader.S_TILE, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) { if (b != null) art.setImageBitmap(b); }
        });
    }

    private TextView text(String s, float sp, int color, int weight) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** A grid cell ([centered]: name under it, centred) or a shelf card (name and sub, at the start). */
    private View cardView(final Card c, int width, boolean centered) {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(centered ? Gravity.CENTER_HORIZONTAL : Gravity.START);
        FrameLayout box = new FrameLayout(act);
        ImageView art = artView(c.round, 10);
        box.addView(art, new FrameLayout.LayoutParams(-1, -1));
        if (c.radio) {
            // The mark on a station's card, in its bottom corner: it plays, it does not open.
            FrameLayout badge = new FrameLayout(act);
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(0x8C000000);
            badge.setBackground(dot);
            ImageView mark = new ImageView(act);
            mark.setImageResource(R.drawable.ic_radio);
            mark.setColorFilter(Color.WHITE);
            FrameLayout.LayoutParams mp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER);
            badge.addView(mark, mp);
            FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.BOTTOM | Gravity.END);
            bp.setMargins(0, 0, dp(5), dp(5));
            box.addView(badge, bp);
        }
        col.addView(box, new LinearLayout.LayoutParams(width, width));
        loadArt(art, c.art);
        TextView name = text(c.title, 14, Color.WHITE, 400);
        if (centered) name.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(width, -2);
        np.topMargin = dp(6);
        col.addView(name, np);
        if (!centered && c.sub.length() > 0) {
            TextView sub = text(c.sub, 12, VARIANT, 400);
            col.addView(sub, new LinearLayout.LayoutParams(width, -2));
        }
        col.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                if (c.radio && c.mix != null) host.play(c.mix, 0);
                else if (c.item != null) host.open(c.item, v);
            }
        });
        col.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (c.item == null || c.radio || c.item.type == Item.SMART) return false;
                host.itemMenu(c.item, v);
                return true;
            }
        });
        return col;
    }

    // ------------------------------------------------------------ the menu

    private View menuView() {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, dp(4), 0, dp(18));
        int[] icons = {R.drawable.ic_queue_music, R.drawable.ic_mic, R.drawable.ic_album, R.drawable.ic_music_note, R.drawable.ic_spotify};
        String[] names = {"Playlists", "Artists", "Albums", "Songs", "Spotify"};
        for (int i = 0; i < names.length; i++) {
            final int which = i;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(GUTTER), 0, dp(GUTTER), 0);
            row.setMinimumHeight(dp(54));
            // The plain Material ripple the original's rows press with, over the whole row.
            row.setForeground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x33FFFFFF),
                    null, new android.graphics.drawable.ColorDrawable(Color.WHITE)));
            ImageView icon = new ImageView(act);
            icon.setImageResource(icons[i]);
            icon.setColorFilter(host.accent() | 0xFF000000);
            row.addView(icon, new LinearLayout.LayoutParams(dp(26), dp(26)));
            TextView label = text(names[i], 16, Color.WHITE, 400);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.leftMargin = dp(16);
            row.addView(label, tp);
            ImageView chevron = new ImageView(act);
            chevron.setImageResource(R.drawable.ic_chevron_right);
            chevron.setColorFilter(0x998E8E93);
            row.addView(chevron, new LinearLayout.LayoutParams(dp(20), dp(20)));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    if (which == 0) host.openPlaylists();
                    else if (which == 1) host.openArtists();
                    else if (which == 2) host.openAlbums();
                    else if (which == 3) host.openSongs();
                    else host.openSpotify();
                }
            });
            col.addView(row, new LinearLayout.LayoutParams(-1, dp(54)));
            if (i < names.length - 1) {
                View line = new View(act);
                line.setBackgroundColor(OUTLINE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(0.5f)));
                lp.leftMargin = dp(GUTTER + 26 + 16);
                col.addView(line, lp);
            }
        }
        return col;
    }

    // ------------------------------------------------------------ the shelves

    private View shelfView(final Shelf shelf) {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(22));
        TextView title = text(shelf.title, 20, Color.WHITE, 700);
        title.setLetterSpacing(-0.3f / 20f);
        title.setPadding(dp(GUTTER), 0, dp(GUTTER), dp(10));
        col.addView(title, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView hs = new IosHScrollView(act);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipToPadding(false);
        hs.setPadding(dp(GUTTER), 0, dp(GUTTER), 0);
        LinearLayout strip = new LinearLayout(act);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        int width = dp(FEED_CARD);
        if (shelf.songs != null) {
            for (int i = 0; i < shelf.songs.size(); i++) {
                final int index = i;
                final Song song = shelf.songs.get(i);
                LinearLayout card = new LinearLayout(act);
                card.setOrientation(LinearLayout.VERTICAL);
                ImageView art = artView(false, 10);
                card.addView(art, new LinearLayout.LayoutParams(width, width));
                loadArt(art, song);
                TextView name = text(song.title == null ? "Unknown title" : song.title, 14, Color.WHITE, 400);
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(width, -2);
                np.topMargin = dp(6);
                card.addView(name, np);
                card.addView(text(song.artist == null ? "Unknown artist" : song.artist, 12, VARIANT, 400),
                        new LinearLayout.LayoutParams(width, -2));
                songTitles.add(name);
                songTitleSongs.add(song);
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Haptics.play(v, Haptics.Haptic.TAP);
                        host.play(new ArrayList<Song>(shelf.songs), index);
                    }
                });
                card.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) { host.songMenu(song, v); return true; }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, -2);
                if (i > 0) lp.leftMargin = dp(GRID_SPACING);
                strip.addView(card, lp);
            }
        } else if (shelf.cards != null) {
            for (int i = 0; i < shelf.cards.size(); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, -2);
                if (i > 0) lp.leftMargin = dp(GRID_SPACING);
                strip.addView(cardView(shelf.cards.get(i), width, false), lp);
            }
        }
        hs.addView(strip);
        col.addView(hs, new LinearLayout.LayoutParams(-1, -2));
        return col;
    }
}
