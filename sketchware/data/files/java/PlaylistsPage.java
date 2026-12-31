package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * The Playlists tab, as the original lays it out (LibraryGridPage + NewShelfCard + ShelfCard):
 * a grid of square covers with a title and a line under each, the "New playlist" card first.
 *
 * - Page gutter 16dp, 12dp between cards, 20dp between rows.
 * - Columns: as many 140dp cards as fit, never fewer than 2 or more than 5 (libraryGrid()).
 * - Cards: cover with 12dp corners, 10dp gap, 16sp title and 14sp subtitle, one line each.
 * - A press is cardPress(): the ripple runs 6dp past the card on every side, rounded 16dp.
 * - A cover has the 1dp hairline (thumbnailBorder) and the surfaceVariant colour behind it.
 * - Cards flow to their new places when the columns change (animateItem()).
 * - A hold opens the card's menu.
 */
public class PlaylistsPage {

    public static final int NEW = 0;
    public static final int FAVS = 1;
    public static final int HISTORY = 2;
    public static final int LOCAL = 3;
    /** Offline songs: opens the Downloads page instead of a song list. */
    public static final int DOWNLOADS = 4;
    /** The signed-in account's liked songs, and its library playlists. */
    public static final int LIKED = 5;
    public static final int YTLIST = 6;
    /** "Import Spotify": a playlist link turned into a playlist of this device. */
    public static final int IMPORT = 7;

    public static class Card {
        public int kind;
        public String id;
        public String title;
        public String sub;
        /** Shown as the small pin before the title, as the original's pinned playlists. */
        public boolean pinned;
        /** Up to four songs with different pictures: the cover is built from them. */
        public List<Song> covers = new ArrayList<Song>();
    }

    public interface Host {
        void onNew();
        void onImport();
        void onOpen(Card card, View tile);
        void onMenu(Card card, View tile);
    }

    private static final int MIN_CARD_DP = 140;
    private static final int GAP_DP = 12;
    private static final int ROW_GAP_DP = 20;
    private static final int GUTTER_DP = 16;
    private static final int CORNER_DP = 12;
    /** cardPress(): the press wash runs this far past the card, with these corners. */
    private static final int PRESS_BLEED_DP = 6;
    private static final int PRESS_CORNER_DP = 16;
    /** surfaceVariant / onSurfaceVariant of the original's dark theme. */
    private static final int SURFACE = 0xFF1C1C1E;
    private static final int MUTED = 0xFF8E8E93;
    /** thumbnailBorder(): white at 15%, 1dp. */
    private static final int BORDER = 0x26FFFFFF;

    /** The gradient covers of the original's service cards, handed out by playlist id. */
    private static final int[][] PALETTE = {
            {0xFF134E5E, 0xFF71B280},
            {0xFF42275A, 0xFF734B6D},
            {0xFF3A1C71, 0xFFD76D77},
            {0xFF0F2027, 0xFF2C5364},
            {0xFF1E3C72, 0xFF2A5298},
    };

    private final Activity act;
    private final RecyclerView list;
    private final GridLayoutManager lm;
    private final Adapter adapter = new Adapter();
    private final Host host;
    private final float d;
    private int accent = 0xFF0A84FF;
    /** The grid button in the top bar: false = the usual columns, true = one more column (smaller covers). */
    private boolean dense;
    private int baseCols = 2;
    private List<Card> cards = new ArrayList<Card>();

    public PlaylistsPage(Activity a, RecyclerView list, Host host) {
        this.act = a;
        this.list = list;
        this.host = host;
        this.d = a.getResources().getDisplayMetrics().density;
        dense = "1".equals(Prefs.getRaw(a, "pl_dense", "0"));
        lm = new GridLayoutManager(a, 2);
        list.setLayoutManager(lm);
        adapter.setHasStableIds(true);
        list.setAdapter(adapter);
        // animateItem(): a new card fades in, a removed one fades out, the rest flow to their places.
        DefaultItemAnimator anim = new DefaultItemAnimator();
        anim.setSupportsChangeAnimations(false);
        list.setItemAnimator(anim);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setPadding(px(GUTTER_DP), px(8), px(GUTTER_DP), list.getPaddingBottom());
        list.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(Rect out, View view, RecyclerView parent, RecyclerView.State state) {
                int n = lm.getSpanCount();
                int col = parent.getChildAdapterPosition(view) % n;
                int gap = px(GAP_DP);
                out.left = col * gap / n;
                out.right = gap - (col + 1) * gap / n;
                out.bottom = px(ROW_GAP_DP);
            }
        });
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (r - l == or - ol) return;
                baseCols = columnsFor((r - l) / d - GUTTER_DP * 2);
                int n = baseCols + (dense ? 1 : 0);
                if (n != lm.getSpanCount()) {
                    lm.requestSimpleAnimationsInNextLayout();
                    lm.setSpanCount(n);
                    adapter.notifyDataSetChanged();
                }
            }
        });
    }

    /** libraryGrid(): as many 140dp cards as fit with 12dp between them, from 2 up to 5. */
    private static int columnsFor(float availableDp) {
        int raw = (int) ((availableDp + GAP_DP) / (MIN_CARD_DP + GAP_DP));
        return Math.max(2, Math.min(5, raw));
    }

    private int px(int dp) { return Math.round(dp * d); }

    /** The grid button: one more column (smaller covers) and back; the cards flow to their new places. */
    public void toggleDense() {
        dense = !dense;
        Prefs.putRaw(act, "pl_dense", dense ? "1" : "0");
        lm.requestSimpleAnimationsInNextLayout();
        lm.setSpanCount(baseCols + (dense ? 1 : 0));
        adapter.notifyDataSetChanged();
    }

    public void setAccent(int c) {
        if (accent == c) return;
        accent = c;
        adapter.notifyDataSetChanged();
    }

    public void setBottomPadding(int bottom) {
        list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), bottom);
    }

    public void setCards(List<Card> next) {
        cards = next;
        adapter.notifyDataSetChanged();
    }

    public void scrollToTop() { list.scrollToPosition(0); }

    // ------------------------------------------------------------ the cards

    /** A box that stays as tall as it is wide: the cover. */
    private static class Square extends FrameLayout {
        Square(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    private static class VH extends RecyclerView.ViewHolder {
        final FrameLayout root;
        final Square cover;
        final TextView title;
        final TextView sub;
        final ImageView pin;
        Object token;
        VH(FrameLayout root, Square cover, TextView title, TextView sub, ImageView pin) {
            super(root);
            this.root = root;
            this.cover = cover;
            this.title = title;
            this.sub = sub;
            this.pin = pin;
        }
    }

    private class Adapter extends RecyclerView.Adapter<VH> {
        @Override
        public long getItemId(int position) {
            Card c = cards.get(position);
            return ((long) c.kind << 32) ^ (c.id == null ? 0 : (c.id.hashCode() & 0xFFFFFFFFL));
        }

        @Override
        public VH onCreateViewHolder(ViewGroup parent, int type) {
            FrameLayout root = new FrameLayout(act);
            root.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            root.setClipChildren(false);
            root.setClipToPadding(false);
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);
            root.addView(col, new FrameLayout.LayoutParams(-1, -2));

            Square cover = new Square(act);
            cover.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), px(CORNER_DP)); }
            });
            cover.setClipToOutline(true);
            col.addView(cover, new LinearLayout.LayoutParams(-1, -2));

            // The title, with the small pin before it on a pinned card.
            LinearLayout titleRow = new LinearLayout(act);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.topMargin = px(10);
            col.addView(titleRow, rp);

            ImageView pin = new ImageView(act);
            pin.setImageResource(R.drawable.ic_pin);
            pin.setColorFilter(MUTED);
            pin.setVisibility(View.GONE);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(px(14), px(14));
            pp.rightMargin = px(4);
            titleRow.addView(pin, pp);

            TextView title = new TextView(act);
            title.setTextColor(Color.WHITE);
            title.setTextSize(16);
            title.setMaxLines(1);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setTypeface(Fonts.of(act, 600));
            titleRow.addView(title, new LinearLayout.LayoutParams(-2, -2));

            TextView sub = new TextView(act);
            sub.setTextColor(MUTED);
            sub.setTextSize(14);
            sub.setMaxLines(1);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(sub, new LinearLayout.LayoutParams(-1, -2));

            // cardPress(): the wash under a finger runs PRESS_BLEED_DP past the card on every
            // side and is rounded, not a sharp rectangle flush with the cover. The card keeps
            // its size and place; the wash is a layer over it that follows the card's state.
            View press = new View(act);
            GradientDrawable mask = new GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(px(PRESS_CORNER_DP));
            press.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1AFFFFFF), null, mask));
            press.setDuplicateParentStateEnabled(true);
            FrameLayout.LayoutParams wp = new FrameLayout.LayoutParams(-1, -1);
            int b = -px(PRESS_BLEED_DP);
            wp.setMargins(b, b, b, b);
            root.addView(press, wp);
            return new VH(root, cover, title, sub, pin);
        }

        @Override
        public void onBindViewHolder(final VH h, int position) {
            final Card c = cards.get(position);
            h.title.setText(c.title);
            h.sub.setText(c.sub == null ? "" : c.sub);
            h.cover.removeAllViews();
            h.cover.setBackground(null);
            h.cover.setForeground(null);
            h.pin.setVisibility(c.pinned ? View.VISIBLE : View.GONE);
            final Object token = new Object();
            h.token = token;
            fill(h, c, token);

            h.root.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    if (c.kind == NEW) host.onNew(); else if (c.kind == IMPORT) host.onImport(); else host.onOpen(c, h.cover);
                }
            });
            if (c.kind == NEW || c.kind == IMPORT) {
                h.root.setOnLongClickListener(null);
                h.root.setLongClickable(false);
            } else {
                h.root.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        Haptics.play(v, Haptics.Haptic.BUMP);
                        host.onMenu(c, h.cover);
                        return true;
                    }
                });
            }
        }

        @Override public int getItemCount() { return cards.size(); }
    }

    private void fill(VH h, Card c, Object token) {
        Square cover = h.cover;
        if (c.kind == NEW) {
            // The original's New playlist tile: surfaceVariant with the accent's plus, 34dp.
            cover.setBackgroundColor(SURFACE);
            cover.addView(glyph(R.drawable.ic_plus, 34, accent), centered(34));
        } else if (c.kind == IMPORT) {
            // The brand mark is drawn in the text colour, 44dp, not the accent (NewShelfCard with a logo).
            cover.setBackgroundColor(SURFACE);
            cover.addView(glyph(R.drawable.ic_spotify, 44, Color.WHITE), centered(44));
        } else if (c.kind == FAVS) {
            cover.setBackground(gradient(0xFF8E7BFF, 0xFFFF5FA8));
            cover.addView(glyph(R.drawable.ic_thumb_up, 40, Color.WHITE), centered(40));
        } else if (c.kind == HISTORY) {
            cover.setBackground(gradient(0xFF1E3C72, 0xFF2A5298));
            cover.addView(glyph(R.drawable.ic_clock, 40, Color.WHITE), centered(40));
        } else if (c.kind == LIKED) {
            cover.setBackground(gradient(0xFFFF5F6D, 0xFFFFA24C));
            cover.addView(glyph(R.drawable.ic_heart_filled, 40, Color.WHITE), centered(40));
        } else if (c.kind == DOWNLOADS) {
            cover.setBackground(gradient(0xFF11998E, 0xFF38EF7D));
            cover.addView(glyph(R.drawable.ic_download, 40, Color.WHITE), centered(40));
        } else if (c.covers.isEmpty()) {
            int[] p = PALETTE[Math.abs(c.id.hashCode()) % PALETTE.length];
            cover.setBackground(gradient(p[0], p[1]));
            cover.addView(glyph(R.drawable.ic_music_note, 40, Color.WHITE), centered(40));
        } else if (c.covers.size() < 4) {
            cover.setBackgroundColor(SURFACE);
            cover.setForeground(hairline());
            ImageView iv = picture();
            cover.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            load(iv, c.covers.get(0), ArtLoader.S_BIG / 2, h, token);
        } else {
            // Four different pictures: a 2 x 2 collage.
            cover.setBackgroundColor(SURFACE);
            cover.setForeground(hairline());
            LinearLayout rows = new LinearLayout(act);
            rows.setOrientation(LinearLayout.VERTICAL);
            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int k = 0; k < 2; k++) {
                    ImageView iv = picture();
                    row.addView(iv, new LinearLayout.LayoutParams(0, -1, 1f));
                    load(iv, c.covers.get(r * 2 + k), ArtLoader.S_TILE, h, token);
                }
                rows.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
            }
            cover.addView(rows, new FrameLayout.LayoutParams(-1, -1));
        }
    }

    /** thumbnailBorder(): the 1dp hairline round a cover, drawn over its picture. */
    private GradientDrawable hairline() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(px(CORNER_DP));
        g.setStroke(Math.max(1, px(1)), BORDER);
        return g;
    }

    private ImageView picture() {
        ImageView iv = new ImageView(act);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setAlpha(0f);
        return iv;
    }

    private void load(final ImageView iv, Song s, int size, final VH h, final Object token) {
        ArtLoader.load(act, s, size, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (h.token != token || b == null) return;
                iv.setImageBitmap(b);
                iv.animate().alpha(1f).setDuration(160).start();
            }
        });
    }

    private ImageView glyph(int res, int dp, int tint) {
        ImageView iv = new ImageView(act);
        iv.setImageResource(res);
        iv.setColorFilter(tint);
        return iv;
    }

    private FrameLayout.LayoutParams centered(int dp) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(dp), px(dp));
        lp.gravity = Gravity.CENTER;
        return lp;
    }

    private GradientDrawable gradient(int from, int to) {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{from, to});
    }

    /** Covers for a playlist: the first songs, each with its own picture (not the album's). */
    public static List<Song> distinctCovers(List<Song> songs, int max) {
        List<Song> out = new ArrayList<Song>();
        List<String> seen = new ArrayList<String>();
        for (int i = 0; i < songs.size() && out.size() < max; i++) {
            Song s = songs.get(i);
            String key = s.remote ? (s.thumbUrl == null ? null : s.thumbUrl.split("=")[0]) : ("s" + s.id);
            if (key == null || seen.contains(key)) continue;
            seen.add(key);
            out.add(s);
        }
        return out;
    }
}
