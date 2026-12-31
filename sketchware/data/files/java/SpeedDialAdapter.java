package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

public class SpeedDialAdapter extends RecyclerView.Adapter<SpeedDialAdapter.VH> {

    public static final int LIKED = 0;
    public static final int PIN = 1;
    public static final int DICE = 2;
    public static final int EMPTY = 3;
    public static final int AUTO = 4;
    public static final int HISTORY = 5;
    /** A grey shimmering tile while the dial's tiles are still on the wire. */
    public static final int LOADING = 6;

    // The original's numbers (SpeedDial.kt).
    private static final float PRESS_SCALE = 0.96f;
    private static final int PRESS_IN_MS = 110;
    private static final int INTRO_STEP_MS = 45;
    private static final float INTRO_START_SCALE = 0.35f;
    private static final int SWEEP_STEP_MS = 70;
    private static final int SWEEP_FADE_MS = 380;
    private static final float SWEEP_START_SCALE = 0.94f;
    private static final float WIGGLE_SHRINK = 0.08f;
    private static final float WIGGLE_DEGREES = 1.8f;
    private static final float WIGGLE_SPEED = 22f;
    private static final float WIGGLE_TAU = 6.2831855f;
    private static final int WIGGLE_FADE_MS = 220;
    /** An art tile's ground while its cover is on the way: the original's surfaceVariant, plain, no icon. */
    private static final int TILE_GROUND = 0xFF1C1C1E;
    /** The history tile's ground: the die's grey at half strength, so what is behind shows through. */
    private static final int HISTORY_GROUND = 0x80141414;
    /** A cover that missed is asked for again, three times, 1.5s then further apart (ART_RETRIES, ART_RETRY_MS). */
    private static final int ART_RETRIES = 3;
    private static final long ART_RETRY_MS = 1500L;
    /** Perspective for the swipe tilt (tune if the lean looks too flat or too strong). */
    private static final float CAMERA_DISTANCE_DP = 4000f;

    /** The launch entrance plays once per launch, on the first dial that has tiles. */
    public static boolean introPlayed;

    public static class Cell {
        public int kind;
        public Item item;
        boolean enter;
        boolean sweep;

        public static Cell of(int kind, Item item) {
            Cell c = new Cell();
            c.kind = kind;
            c.item = item;
            return c;
        }

        String id(int index) {
            if (kind == EMPTY) return "e" + index;
            if (kind == LOADING) return "l" + index;
            if (item == null) return "k" + kind;
            return item.type + ":" + item.key;
        }
    }

    public interface Host {
        void onTile(Cell cell, View tile);

        void onTileMenu(Cell cell, View tile);

        void onRemove(Cell cell);

        void onStartDrag(RecyclerView.ViewHolder vh);
    }

    private final Context ctx;
    private final Host host;
    private final float density;
    private final List<Cell> cells = new ArrayList<Cell>();
    private final HashSet<String> shown = new HashSet<String>();
    private boolean editing;
    private Typeface tileFont;
    private RecyclerView rv;
    private boolean introEnabled;
    private boolean showLabels = true;
    private boolean showPin = true;
    /** The Mixes dial's tiles carry the source tag in their top left corner. */
    private boolean mixTags;
    /** Covers' dominant colours already read, by art key: the tag's ground. */
    private final java.util.HashMap<String, Integer> coverColors = new java.util.HashMap<String, Integer>();
    private long nowId = -1;
    private boolean nowPlaying;
    private boolean sweepNext;
    private float tilt;
    private int side;
    private int margin;

    public SpeedDialAdapter(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        this.density = ctx.getResources().getDisplayMetrics().density;
        tileFont = Fonts.of(ctx, 500);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    /** Lets this dial play the launch entrance (the speed dial does, the other pages don't). */
    public void enableIntro() {
        introEnabled = true;
    }

    /** The next cells set come in on the diagonals, top left to bottom right, in a fade. */
    public void requestSweep() {
        sweepNext = true;
    }

    /** Tile names and the pin badge, each on or off (the dial's menu). */
    public void setOptions(boolean labels, boolean pin) {
        if (labels == showLabels && pin == showPin) return;
        showLabels = labels;
        showPin = pin;
        notifyDataSetChanged();
    }

    /** On for the Mixes dial: each tile wears the YouTube Music tag, on a dark colour of its own cover. */
    public void setMixTags(boolean on) {
        if (mixTags == on) return;
        mixTags = on;
        notifyDataSetChanged();
    }

    /** The song sounding now, for the three moving bars on its tile. */
    public void setNowPlaying(long songId, boolean playing) {
        if (songId == nowId && playing == nowPlaying) return;
        nowId = songId;
        nowPlaying = playing;
        if (rv == null) return;
        for (int i = 0; i < rv.getChildCount(); i++) {
            RecyclerView.ViewHolder vh = rv.getChildViewHolder(rv.getChildAt(i));
            if (vh instanceof VH) {
                Cell c = cellAt(vh.getAdapterPosition());
                if (c != null) updateBars((VH) vh, c);
            }
        }
    }

    private void updateBars(VH h, Cell c) {
        boolean cur = nowPlaying && nowId >= 0 && !editing && c.item != null && c.item.type == Item.SONG
                && c.item.art != null && c.item.art.id == nowId && (c.kind == PIN || c.kind == AUTO);
        h.bars.setVisibility(cur ? View.VISIBLE : View.GONE);
    }

    /** A tile picked up to be moved: it grows 8% and casts a shadow, and stops jiggling. */
    public void lift(RecyclerView.ViewHolder vh) {
        if (!(vh instanceof VH)) return;
        VH h = (VH) vh;
        if (h.jiggle != null) {
            h.jiggle.cancel();
            h.jiggle = null;
        }
        h.root.animate().cancel();
        h.root.setRotation(0f);
        h.root.setTranslationZ(dp(14));
        h.root.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start();
    }

    /** Let go: the tile settles and, still being edited, starts jiggling again. */
    public void drop(RecyclerView.ViewHolder vh) {
        if (!(vh instanceof VH)) return;
        VH h = (VH) vh;
        h.root.animate().cancel();
        h.root.setTranslationZ(0f);
        Cell c = cellAt(h.getAdapterPosition());
        if (editing && c != null && c.kind == PIN) {
            if (h.jiggle == null) startJiggle(h, c, h.getAdapterPosition());
        } else {
            h.root.setScaleX(1f);
            h.root.setScaleY(1f);
        }
    }

    /** Square tiles of [sidePx], each with [marginPx] round it (so a gap of twice that between them). */
    public void setTile(int sidePx, int marginPx) {
        if (sidePx == side && marginPx == margin) return;
        side = sidePx;
        margin = marginPx;
        notifyDataSetChanged();
    }

    /** The swipe tilt: tiles lean with the page turning (rotationY, degrees). */
    public void setTilt(float degrees) {
        tilt = degrees;
        if (rv == null) return;
        for (int i = 0; i < rv.getChildCount(); i++) rv.getChildAt(i).setRotationY(degrees);
    }

    @Override
    public void onAttachedToRecyclerView(RecyclerView r) {
        rv = r;
    }

    @Override
    public void onDetachedFromRecyclerView(RecyclerView r) {
        if (rv == r) rv = null;
    }

    public void setCells(List<Cell> list) {
        boolean intro = introEnabled && !introPlayed && !list.isEmpty();
        boolean sweepNow = sweepNext;
        sweepNext = false;
        HashSet<String> now = new HashSet<String>();
        for (int i = 0; i < list.size(); i++) {
            Cell c = list.get(i);
            String id = c.id(i);
            now.add(id);
            if (editing) continue;
            if (sweepNow) {
                c.enter = true;
                c.sweep = true;
            } else if (intro) {
                c.enter = true;
            } else if (introEnabled && !shown.isEmpty() && !shown.contains(id)) {
                c.enter = true;
            }
        }
        if (intro) introPlayed = true;
        shown.clear();
        shown.addAll(now);
        cells.clear();
        cells.addAll(list);
        notifyDataSetChanged();
    }

    public List<Cell> cells() {
        return cells;
    }

    public Cell cellAt(int pos) {
        return pos >= 0 && pos < cells.size() ? cells.get(pos) : null;
    }

    public boolean isEditing() {
        return editing;
    }

    public void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        notifyDataSetChanged();
    }

    public void move(int from, int to) {
        Cell c = cells.remove(from);
        cells.add(to, c);
        notifyItemMoved(from, to);
    }

    @Override
    public VH onCreateViewHolder(ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(ctx).inflate(R.drawable.item_tile, parent, false);
        int full = parent.getWidth() > 0 ? parent.getWidth() : ctx.getResources().getDisplayMetrics().widthPixels;
        int inner = full - parent.getPaddingLeft() - parent.getPaddingRight();
        int tile = inner / 3 - dp(8);
        if (tile > 0) v.getLayoutParams().height = tile;
        v.setCameraDistance(CAMERA_DISTANCE_DP * density);
        return new VH(v);
    }

    private android.graphics.drawable.Drawable ground(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(10));
        return g;
    }

    private void cancelRetry(VH h) {
        if (h.retry != null) {
            h.root.removeCallbacks(h.retry);
            h.retry = null;
        }
    }

    /** Asks for a tile's cover; a miss on the network is asked for again after a wait, as the original does. */
    private void loadArt(final VH h, final Cell c, final int attempt) {
        ArtLoader.load(ctx, c.item.art, ArtLoader.S_DIAL, new ArtLoader.Callback() {
            @Override
            public void onArt(Bitmap b) {
                if (h.art.getTag() != c) return;
                if (b == null) {
                    Song song = c.item.art;
                    if (song != null && song.remote && song.thumbUrl != null && attempt < ART_RETRIES) {
                        cancelRetry(h);
                        h.retry = new Runnable() {
                            @Override public void run() {
                                h.retry = null;
                                if (h.art.getTag() == c) loadArt(h, c, attempt + 1);
                            }
                        };
                        h.root.postDelayed(h.retry, ART_RETRY_MS * (attempt + 1));
                    }
                    return;
                }
                h.art.showArt(b);
                if (mixTags && h.artKey != null && (c.kind == AUTO || c.kind == PIN)) {
                    Integer have = coverColors.get(h.artKey);
                    if (have == null) {
                        have = Integer.valueOf(ColorUtil.dominant(b));
                        coverColors.put(h.artKey, have);
                    }
                    h.edgeView.setMixTag(true, have.intValue(), c.item.type == Item.SPOTIFY);
                }
                h.root.findViewById(R.id.tile_edge_glass).invalidate();
                h.icon.setVisibility(View.GONE);
            }
        });
    }

    private void applyMetrics(VH h) {
        if (side <= 0) return;
        ViewGroup.LayoutParams raw = h.root.getLayoutParams();
        if (!(raw instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
        if (lp.height == side && lp.leftMargin == margin && lp.topMargin == margin
                && lp.rightMargin == margin && lp.bottomMargin == margin) return;
        lp.height = side;
        lp.setMargins(margin, margin, margin, margin);
        h.root.setLayoutParams(lp);
    }

    @Override
    public void onBindViewHolder(final VH h, int position) {
        final Cell c = cells.get(position);
        stopJiggle(h);
        cancelRetry(h);
        applyMetrics(h);
        h.removeBtn.setVisibility(editing && c.kind == PIN ? View.VISIBLE : View.GONE);
        h.art.setTag(c);
        h.icon.setAlpha(1f);
        h.icon.clearColorFilter();
        h.dice.setVisibility(c.kind == DICE ? View.VISIBLE : View.GONE);
        h.shimmer.setVisibility(c.kind == LOADING ? View.VISIBLE : View.GONE);
        h.pin.setVisibility(c.kind == PIN && showPin && !editing ? View.VISIBLE : View.GONE);
        updateBars(h, c);
        ViewGroup.LayoutParams ip = h.icon.getLayoutParams();
        int iconSize = c.kind == LIKED ? dp(56)
                : (c.kind == HISTORY ? (side > 0 ? Math.round(side * 0.36f) : dp(42)) : dp(38));
        if (ip.width != iconSize) {
            ip.width = iconSize;
            ip.height = iconSize;
            h.icon.setLayoutParams(ip);
        }
        boolean artKind = (c.kind == PIN || c.kind == AUTO) && c.item != null;
        String key = artKind && c.item.art != null ? c.item.type + ":" + c.item.key : null;
        boolean keepArt = key != null && h.art.hasArt();
        boolean unchanged = keepArt && key.equals(h.artKey);
        if (!keepArt) h.art.clearArt();
        h.artKey = key;
        if (c.kind == LIKED) {
            h.root.setBackgroundResource(R.drawable.bg_liked);
            h.icon.setVisibility(View.VISIBLE);
            h.icon.setImageResource(R.drawable.ic_thumb_up);
            h.shade.setVisibility(View.GONE);
            h.label.setVisibility(View.GONE);
        } else if (c.kind == DICE) {
            h.root.setBackgroundResource(R.drawable.bg_tile);
            h.icon.setVisibility(View.GONE);
            h.shade.setVisibility(View.GONE);
            h.label.setVisibility(View.GONE);
        } else if (c.kind == HISTORY) {
            h.root.setBackground(ground(HISTORY_GROUND));
            h.icon.setVisibility(View.VISIBLE);
            h.icon.setImageResource(R.drawable.ic_history);
            h.icon.setAlpha(0.85f);
            h.shade.setVisibility(showLabels ? View.VISIBLE : View.GONE);
            h.label.setVisibility(showLabels ? View.VISIBLE : View.GONE);
            h.label.setText("History");
        } else if (c.kind == LOADING) {
            h.root.setBackgroundResource(R.drawable.bg_tile);
            h.icon.setVisibility(View.GONE);
            h.shade.setVisibility(View.GONE);
            h.label.setVisibility(View.GONE);
        } else if (c.kind == EMPTY) {
            h.root.setBackgroundResource(R.drawable.bg_tile);
            h.icon.setVisibility(View.GONE);
            h.shade.setVisibility(View.GONE);
            h.label.setVisibility(View.GONE);
            h.root.setAlpha(0.16f);
        } else {
            // The original's tile while its cover is on the way: plain grey, no icon.
            h.root.setBackground(ground(TILE_GROUND));
            h.icon.setVisibility(View.GONE);
            // The Mixes dial names only the tiles from the community's shelves: a mix's art carries its own name.
            boolean labelOn = showLabels && (!mixTags || MixesDeal.isNamed(c.item));
            h.shade.setVisibility(labelOn ? View.VISIBLE : View.GONE);
            h.label.setVisibility(labelOn ? View.VISIBLE : View.GONE);
            h.label.setText(ColorUtil.clean(c.item.title));
            if (c.item.art != null && !unchanged) loadArt(h, c, 0);
        }
        // The Mixes dial's tag: off elsewhere; on a mix tile it takes a dark colour of the cover, once that is read.
        boolean tagged = mixTags && c.item != null && (c.kind == AUTO || c.kind == PIN);
        h.edgeView.setMixTag(false, 0, false);
        if (tagged) {
            Integer known = key == null ? null : coverColors.get(key);
            h.edgeView.setMixTag(true, known == null ? 0 : known.intValue(), c.item.type == Item.SPOTIFY);
        }
        h.root.setRotationY(tilt);
        if (editing) {
            if (c.kind == PIN) startJiggle(h, c, position);
            else h.root.setAlpha(0.45f);
        } else {
            h.root.setAlpha(c.kind == EMPTY ? 0.16f : 1f);
            if (c.enter) {
                c.enter = false;
                startEnter(h, position, c.sweep);
            }
        }
    }

    @Override
    public int getItemCount() {
        return cells.size();
    }

    @Override
    public void onViewRecycled(VH h) {
        stopJiggle(h);
        cancelRetry(h);
        super.onViewRecycled(h);
    }

    /**
     * The entrance. Launch and new tiles: grow from 0.35 on a bouncy spring, one tile after the
     * next (45ms apart, row by row), opaque well before they land. A sweep (the dial dealt again):
     * the diagonals fade in 70ms apart, 380ms each, from 0.94, with no bounce.
     */
    private void startEnter(final VH h, int position, final boolean sweep) {
        final View v = h.root;
        final float endAlpha = v.getAlpha();
        v.setAlpha(0f);
        v.setScaleX(sweep ? SWEEP_START_SCALE : INTRO_START_SCALE);
        v.setScaleY(sweep ? SWEEP_START_SCALE : INTRO_START_SCALE);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        if (sweep) {
            a.setStartDelay((position / 3 + position % 3) * SWEEP_STEP_MS);
            a.setDuration(SWEEP_FADE_MS);
            a.setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f));
        } else {
            a.setStartDelay(position * INTRO_STEP_MS);
            a.setDuration(800);
            a.setInterpolator(new PathInterpolator(0.32f, 0.72f, 0f, 1f));
        }
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                float p = (Float) x.getAnimatedValue();
                if (sweep) {
                    float s = SWEEP_START_SCALE + (1f - SWEEP_START_SCALE) * p;
                    v.setScaleX(s);
                    v.setScaleY(s);
                    v.setAlpha(endAlpha * Math.max(0f, Math.min(1f, p)));
                } else {
                    float s = INTRO_START_SCALE + (1f - INTRO_START_SCALE) * p;
                    v.setScaleX(s);
                    v.setScaleY(s);
                    v.setAlpha(endAlpha * Math.max(0f, Math.min(1f, p * 2.5f)));
                }
            }
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(Animator x) {
                if (cancelled) return;
                v.setScaleX(1f);
                v.setScaleY(1f);
                v.setAlpha(endAlpha);
                h.enter = null;
            }
        });
        h.enter = a;
        a.start();
    }

    /** Pinned tiles shrink 0.08 and rock 1.8 degrees at 22 rad/s, each on its own beat. */
    private void startJiggle(final VH h, Cell c, int position) {
        final float phase = (c.id(position).hashCode() & 0xFFFF) / 65535f * WIGGLE_TAU;
        final long t0 = SystemClock.uptimeMillis();
        ValueAnimator a = ValueAnimator.ofFloat(0f, WIGGLE_TAU);
        a.setDuration((long) (WIGGLE_TAU / WIGGLE_SPEED * 1000f));
        a.setInterpolator(new LinearInterpolator());
        a.setRepeatCount(ValueAnimator.INFINITE);
        a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                float level = Math.min(1f, (SystemClock.uptimeMillis() - t0) / (float) WIGGLE_FADE_MS);
                float clock = (SystemClock.uptimeMillis() - t0) / 1000f * WIGGLE_SPEED;
                float s = 1f - WIGGLE_SHRINK * level;
                h.root.setScaleX(s);
                h.root.setScaleY(s);
                h.root.setRotation((float) Math.sin(clock + phase) * WIGGLE_DEGREES * level);
            }
        });
        a.start();
        h.jiggle = a;
    }

    private void stopJiggle(VH h) {
        if (h.jiggle != null) {
            h.jiggle.cancel();
            h.jiggle = null;
        }
        if (h.enter != null) {
            h.enter.cancel();
            h.enter = null;
        }
        h.root.animate().cancel();
        h.root.setRotation(0f);
        h.root.setScaleX(1f);
        h.root.setScaleY(1f);
    }

    public class VH extends RecyclerView.ViewHolder {
        final View root;
        final DialArtView art;
        final ImageView icon;
        final ImageView removeBtn;
        final View shade;
        final TextView label;
        final LuckyDiceView dice;
        final ShimmerView shimmer;
        final ImageView pin;
        final DialTileEdgeView edgeView;
        final WaveBars bars;
        ValueAnimator jiggle;
        ValueAnimator enter;
        Runnable retry;
        String artKey;

        VH(View v) {
            super(v);
            root = v;
            art = (DialArtView) v.findViewById(R.id.tile_art);
            final View edge = v.findViewById(R.id.tile_edge_glass);
            edgeView = (DialTileEdgeView) edge;
            edgeView.setArtView(art);
            art.setOnWipeFrame(new Runnable() {
                @Override public void run() { edge.invalidate(); }
            });
            icon = (ImageView) v.findViewById(R.id.tile_icon);
            removeBtn = (ImageView) v.findViewById(R.id.tile_remove);
            shade = v.findViewById(R.id.tile_shade);
            label = (TextView) v.findViewById(R.id.tile_label);
            dice = (LuckyDiceView) v.findViewById(R.id.tile_dice);
            FrameLayout fl = (FrameLayout) v;
            shimmer = new ShimmerView(v.getContext());
            shimmer.setVisibility(View.GONE);
            fl.addView(shimmer, 1, new FrameLayout.LayoutParams(-1, -1));
            pin = new ImageView(v.getContext());
            pin.setImageResource(R.drawable.ic_pin);
            pin.setVisibility(View.GONE);
            FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP | Gravity.END);
            pl.setMargins(0, dp(6), dp(6), 0);
            fl.addView(pin, pl);
            bars = new WaveBars(v.getContext());
            bars.setVisibility(View.GONE);
            fl.addView(bars, new FrameLayout.LayoutParams(dp(50), dp(50), Gravity.CENTER));
            if (tileFont != null) label.setTypeface(tileFont);

            v.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View view, MotionEvent e) {
                    Cell c = cellAt(getAdapterPosition());
                    if (c == null) return false;
                    int a = e.getActionMasked();
                    if (editing) {
                        if (a == MotionEvent.ACTION_DOWN && c.kind == PIN) host.onStartDrag(VH.this);
                        return false;
                    }
                    if (a == MotionEvent.ACTION_DOWN) {
                        Haptics.play(view, Haptics.Haptic.PRESS_IN);
                        // In 110ms to 0.92, then back out on the spring (bounce 0.45).
                        view.animate().scaleX(PRESS_SCALE).scaleY(PRESS_SCALE).setDuration(PRESS_IN_MS)
                                .setInterpolator(new PathInterpolator(0.4f, 0f, 0.2f, 1f)).start();
                    } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        view.animate().scaleX(1f).scaleY(1f).setDuration(360)
                                .setInterpolator(new PathInterpolator(0.32f, 0.72f, 0f, 1f)).start();
                    }
                    return false;
                }
            });
            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Cell c = cellAt(getAdapterPosition());
                    if (c != null && c.kind != EMPTY && !editing) {
                        Haptics.play(view, Haptics.Haptic.PRESS_OUT);
                        host.onTile(c, view);
                    }
                }
            });
            v.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View view) {
                    Cell c = cellAt(getAdapterPosition());
                    if (c == null || editing || (c.kind != PIN && c.kind != AUTO)) return false;
                    GlassMenu.holdNext = true;
                    try { host.onTileMenu(c, view); } finally { GlassMenu.holdNext = false; }
                    return true;
                }
            });
            removeBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    Cell c = cellAt(getAdapterPosition());
                    if (c != null) host.onRemove(c);
                }
            });
        }
    }

}
