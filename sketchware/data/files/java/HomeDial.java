package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.PagerSnapHelper;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Home's dial as the original draws it: pages of 3x4 square tiles you swipe between (Speed dial,
 * then Albums and Artists), the page dots under them, and the faint chevron that says there is
 * more below. Tiles are squares with an 8dp gap; when the screen is too short for full-width
 * squares they shrink (never below 80%) and the grid centres, so it sits above the mini player.
 * Tiles lean with the swipe (rotationY, up to 12 degrees) and settle back on a spring.
 */
public class HomeDial {
    public static final int PAGE_DIAL = 0;
    public static final int PAGE_ALBUMS = 1;
    public static final int PAGE_ARTISTS = 2;
    /** The Mixes Dial: to the left of the speed dial. */
    public static final int PAGE_MIXES = 3;

    public interface Listener {
        /** The page in view changed; [title] is its heading (empty for the speed dial). */
        void onPage(int pageId, String title);
    }

    private static final String[] TITLES = {"", "Albums", "Artists", "Mixes"};
    private static final float TILT_PER_PAGE_SPEED = 5f;
    private static final float TILT_MAX_DEGREES = 0f;

    private final Context ctx;
    private final float density;
    private final SpeedDialAdapter[] adapters;
    private final RecyclerView[] grids = new RecyclerView[4];
    private final Listener listener;
    private final LinearLayout root;
    private final RecyclerView pager;
    private final DotsView dots;
    private final ImageView chevron;
    private int[] pageIds = {PAGE_DIAL};
    private boolean pagingEnabled = true;
    private int currentPage = -1;
    private float tilt;
    private ValueAnimator settle;
    private int side;
    private int rows = 4;
    /** The original's pager: a page is the screen less a 16dp gutter either side, 12dp apart, so the next page peeks in. */
    private int pageW;
    private int gapPx;
    private int pageStep;

    public HomeDial(Context ctx, SpeedDialAdapter[] adapters, Listener listener) {
        this.ctx = ctx;
        this.density = ctx.getResources().getDisplayMetrics().density;
        this.adapters = adapters;
        this.listener = listener;

        for (int i = 0; i < grids.length; i++) {
            RecyclerView g = new RecyclerView(ctx);
            g.setLayoutManager(new GridLayoutManager(ctx, 3));
            g.setNestedScrollingEnabled(false);
            g.setHasFixedSize(false);
            g.setOverScrollMode(View.OVER_SCROLL_NEVER);
            g.setClipToPadding(false);
            g.setClipChildren(false);
            g.setAdapter(adapters[i]);
            g.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            grids[i] = g;
        }

        root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipChildren(false);

        pager = new RecyclerView(ctx);
        LinearLayoutManager lm = new LinearLayoutManager(ctx, LinearLayoutManager.HORIZONTAL, false) {
            @Override public boolean canScrollHorizontally() {
                return pagingEnabled && super.canScrollHorizontally();
            }
        };
        pager.setLayoutManager(lm);
        pager.setNestedScrollingEnabled(false);
        pager.setOverScrollMode(View.OVER_SCROLL_NEVER);
        pager.setClipChildren(false);
        pager.setClipToPadding(false);
        // PAGE_GUTTER 16dp, pageSpacing 12dp: each page sits 6dp inside its own spacing, so the padding is 10dp.
        pager.setPadding(dp(10), 0, dp(10), 0);
        pager.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override public void getItemOffsets(android.graphics.Rect out, View v, RecyclerView parent, RecyclerView.State st) {
                out.left = dp(6);
                out.right = dp(6);
            }
        });
        pageW = ctx.getResources().getDisplayMetrics().widthPixels - dp(32);
        gapPx = dp(8);
        pageStep = pageW + dp(12);
        pager.setItemViewCacheSize(3);
        pager.setAdapter(new PageAdapter());
        new PagerSnapHelper().attachToRecyclerView(pager);
        pager.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(RecyclerView rv, int dx, int dy) {
                int w = Math.max(1, pageStep);
                float pos = rv.computeHorizontalScrollOffset() / (float) w;
                dots.setPosition(pos);
                // Leaning with the swipe: pages a second, times 5 degrees, the other way.
                float perSecond = dx / (float) w * 60f;
                float target = Math.max(-TILT_MAX_DEGREES, Math.min(TILT_MAX_DEGREES, -perSecond * TILT_PER_PAGE_SPEED));
                if (settle != null) {
                    settle.cancel();
                    settle = null;
                }
                applyTilt(tilt + (target - tilt) * 0.4f);
                int page = Math.round(pos);
                if (page != currentPage && page >= 0 && page < pageIds.length) pageChanged(page);
            }

            @Override public void onScrollStateChanged(RecyclerView rv, int state) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) settleTilt();
            }
        });
        root.addView(pager, new LinearLayout.LayoutParams(-1, -2));

        dots = new DotsView(ctx);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, dp(16));
        dl.gravity = Gravity.CENTER_HORIZONTAL;
        dl.topMargin = dp(10);
        root.addView(dots, dl);

        chevron = new ImageView(ctx);
        chevron.setImageResource(R.drawable.ic_down);
        chevron.setAlpha(0.35f);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(22), dp(22));
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        cp.topMargin = dp(4);
        root.addView(chevron, cp);
        dots.setCount(1);
        currentPage = 0;
    }

    private int dp(float v) {
        return Math.round(v * density);
    }

    public View view() {
        return root;
    }

    public RecyclerView grid(int pageId) {
        return grids[pageId];
    }

    public int currentPageId() {
        return currentPage >= 0 && currentPage < pageIds.length ? pageIds[currentPage] : PAGE_DIAL;
    }

    private int indexOfPage(int id) {
        for (int i = 0; i < pageIds.length; i++) if (pageIds[i] == id) return i;
        return 0;
    }

    /**
     * Which pages beside the speed dial exist: the Mixes Dial to its left (when the feed has mixes),
     * Albums and Artists to its right. The speed dial is the page Home opens on.
     */
    public void setPages(boolean mixes, boolean albums, boolean artists) {
        int n = 1 + (mixes ? 1 : 0) + (albums ? 1 : 0) + (artists ? 1 : 0);
        int[] ids = new int[n];
        int k = 0;
        if (mixes) ids[k++] = PAGE_MIXES;
        ids[k++] = PAGE_DIAL;
        if (albums) ids[k++] = PAGE_ALBUMS;
        if (artists) ids[k++] = PAGE_ARTISTS;
        boolean same = ids.length == pageIds.length;
        for (int i = 0; same && i < ids.length; i++) if (ids[i] != pageIds[i]) same = false;
        if (same) return;
        int keep = currentPage >= 0 && currentPage < pageIds.length ? pageIds[currentPage] : PAGE_DIAL;
        pageIds = ids;
        pager.getAdapter().notifyDataSetChanged();
        dots.setCount(pageIds.length);
        int at = indexOfPage(keep);
        pager.scrollToPosition(at);
        dots.setPosition(at);
        if (at != currentPage) pageChanged(at);
    }

    /** Rows of three tiles per page: 3 or 4. */
    public void setRows(int r) {
        rows = r == 3 ? 3 : 4;
    }

    /** Home tapped again on Home: back to the first page. */
    public void toFirstPage() {
        if (currentPage != indexOfPage(PAGE_DIAL)) pager.smoothScrollToPosition(indexOfPage(PAGE_DIAL));
    }

    /** While tiles are being moved the dial stays on its first page and does not turn. */
    public void setEditing(boolean on) {
        pagingEnabled = !on;
        if (on && currentPage != indexOfPage(PAGE_DIAL)) pager.smoothScrollToPosition(indexOfPage(PAGE_DIAL));
    }

    /**
     * Sizes the tiles. [rootH] is the screen's height, [dialTop] where the dial starts, [bottomPad]
     * the room the bottom bar and mini player take. Port of speedDialMetrics + the shelf's maxHeight.
     */
    public void layoutFor(int rootH, int dialTop, int bottomPad) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int screenW = dm.widthPixels;
        int gap = dp(8);
        int outset = dp(2);                      // DIAL_TILE_GLASS_OUTSET: tiles grow 2dp past their cell
        int contentW = screenW - dp(32);         // PAGE_GUTTER 16dp either side
        float full = (contentW - gap * 2f) / 3f;
        int maxShelf = rootH - dialTop - dp(12) - (Math.max(bottomPad, dp(210)) - dp(40));
        float fit = (maxShelf - dp(24) - dp(16) - gap * (rows - 1f)) / rows;
        side = Math.round(Math.min(full, Math.max(fit, full * 0.8f)));
        int inset = Math.max(0, Math.round((contentW - (side * 3f + gap * 2f)) / 2f));
        boolean changed = pageW != contentW || gapPx != gap;
        pageW = contentW;
        gapPx = gap;
        pageStep = contentW + dp(12);
        for (int i = 0; i < grids.length; i++) {
            grids[i].setPadding(inset, 0, inset, 0);
            adapters[i].setTile(side + 2 * outset, gap / 2 - outset);
        }
        root.setPadding(0, dp(20), 0, 0);
        if (changed) pager.getAdapter().notifyDataSetChanged();
    }

    private void pageChanged(int page) {
        currentPage = page;
        int id = pageIds[page];
        if (listener != null) listener.onPage(id, TITLES[id]);
    }

    private void applyTilt(float deg) {
        tilt = deg;
        for (int i = 0; i < adapters.length; i++) adapters[i].setTilt(deg);
    }

    /** Back to upright on a spring (bounce 0.45, stiffness Low). */
    private void settleTilt() {
        if (Math.abs(tilt) < 0.05f) {
            applyTilt(0f);
            return;
        }
        final float from = tilt;
        if (settle != null) settle.cancel();
        settle = ValueAnimator.ofFloat(0f, 1f);
        settle.setDuration(1100);
        settle.setInterpolator(new SpringInterpolator(0.45f, 200f, 1100));
        settle.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                applyTilt(from * (1f - (Float) a.getAnimatedValue()));
            }
        });
        settle.start();
    }

    private class PageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        @Override public int getItemCount() { return pageIds.length; }

        @Override public int getItemViewType(int position) { return pageIds[position]; }

        @Override public RecyclerView.ViewHolder onCreateViewHolder(ViewGroup parent, int viewType) {
            RecyclerView g = grids[viewType];
            ViewGroup old = (ViewGroup) g.getParent();
            if (old != null) old.removeView(g);
            android.widget.FrameLayout page = new android.widget.FrameLayout(ctx);
            page.setClipChildren(false);
            page.setClipToPadding(false);
            android.widget.FrameLayout.LayoutParams gl = new android.widget.FrameLayout.LayoutParams(pageW + gapPx, ViewGroup.LayoutParams.WRAP_CONTENT);
            gl.leftMargin = -gapPx / 2;
            page.addView(g, gl);
            page.setLayoutParams(new RecyclerView.LayoutParams(pageW, ViewGroup.LayoutParams.WRAP_CONTENT));
            return new RecyclerView.ViewHolder(page) { };
        }

        @Override public void onBindViewHolder(RecyclerView.ViewHolder holder, int position) { }
    }

    /** The page dots: 6dp, 6dp apart, the page in view at 0.9 and the rest at 0.3. */
    private class DotsView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int count = 1;
        private float position;

        DotsView(Context c) {
            super(c);
            paint.setColor(0xFFFFFFFF);
        }

        void setCount(int n) {
            count = Math.max(1, n);
            requestLayout();
            invalidate();
        }

        void setPosition(float p) {
            position = p;
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(count * dp(6) + (count - 1) * dp(6), dp(16));
        }

        @Override protected void onDraw(Canvas c) {
            if (count < 2) return;
            float r = dp(3);
            for (int i = 0; i < count; i++) {
                float near = Math.max(0f, 1f - Math.abs(position - i));
                paint.setAlpha(Math.round(255f * (0.3f + 0.6f * near)));
                c.drawCircle(r + i * dp(12), getHeight() / 2f, r, paint);
            }
        }
    }

    /**
     * The mark drawn as 3 x 4 squares (SquareLogo.kt): at rest the lit ones solid and the rest faint;
     * pulled down, the squares light row by row from the top; while refreshing, one light runs round
     * the edge; when the refresh ends it stops at A3 and the logo builds itself back up.
     */
    public static class SquareLogo extends View {
        private static final boolean[][] LIT = {{false, true, true}, {false, true, false}, {true, true, false}, {true, true, false}};
        private static final float DIM = 0.2f;
        private static final float[] LOOP = {0f, 1f, 2f, 9f, -1f, 3f, 8f, -1f, 4f, 7f, 6f, 5f};
        private static final float LOOP_LEN = 10f;
        private static final float STOP_AT = 8f;
        private static final float SPIN_SECONDS = 1.1f;
        private static final float TRAIL = 0.8f;
        private static final int[] BUILD_ORDER = {6, 9, 10, 7, 4, 1, 2};
        private static final int BUILD_MS = 7 * 110;
        private static final int REST = 0, SPIN = 1, BUILD = 2;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private int color = 0xFFFFFFFF;
        private float pull;
        private int mode = REST;
        private float head = STOP_AT;
        private float spinIn;
        private float built = 1f;
        private boolean refreshing;
        private long last, spinStart, buildStart;
        private int litSoFar;

        public SquareLogo(Context c) {
            super(c);
        }

        private ValueAnimator tint;
        private int target = 0xFFFFFFFF;

        public void setColor(int c) {
            int next = c | 0xFF000000;
            if (next == target) return;
            target = next;
            if (tint != null) tint.cancel();
            tint = ValueAnimator.ofArgb(color, next);
            tint.setDuration(600);
            tint.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    color = (Integer) a.getAnimatedValue();
                    invalidate();
                }
            });
            tint.start();
        }

        /** How far the page is pulled, 0 to 1: one haptic bump for each square that fills. */
        public void setPull(float f) {
            pull = Math.max(0f, Math.min(1f, f));
            int lit = (int) (pull * 12f);
            if (lit > litSoFar && !refreshing && mode == REST) Haptics.play(this, Haptics.Haptic.BUMP);
            litSoFar = lit;
            invalidate();
        }

        public void startRefresh() {
            if (refreshing) return;
            refreshing = true;
            mode = SPIN;
            spinIn = 0f;
            spinStart = SystemClock.uptimeMillis();
            last = spinStart;
            invalidate();
        }

        public void endRefresh() {
            refreshing = false;
            pull = 0f;
            litSoFar = 0;
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            int hh = MeasureSpec.getSize(h);
            int ww = MeasureSpec.getSize(w);
            if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) hh = ww * 4 / 3;
            setMeasuredDimension(Math.round(hh * 3f / 4f), hh);
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 0f : (now - last) / 1000f;
            last = now;
            if (mode == SPIN) {
                spinIn = Math.min(1f, (now - spinStart) / 180f);
                float step = dt / SPIN_SECONDS * LOOP_LEN;
                if (refreshing) {
                    head = (head + step) % LOOP_LEN;
                } else {
                    float left = ((STOP_AT - head) % LOOP_LEN + LOOP_LEN) % LOOP_LEN;
                    if (step >= left) {
                        head = STOP_AT;
                        mode = BUILD;
                        buildStart = now;
                        built = 0f;
                    } else {
                        head = (head + step) % LOOP_LEN;
                    }
                }
            }
            if (mode == BUILD) {
                built = Math.min(1f, (now - buildStart) / (float) BUILD_MS);
                if (built >= 1f) mode = REST;
            }
            // the Santa hat needs room above the grid: the grid steps down and shrinks so nothing is cut off
            boolean hat = Season.tall(Season.now(getContext()));
            float unit = hat ? Math.min(w / 220f, h / 275f) : Math.min(w / 180f, h / 240f);
            float cell = 40f * unit, pitch = 60f * unit;
            float ox = (w - (2 * pitch + cell)) / 2f, oy = (h - (3 * pitch + cell)) / 2f;
            if (hat) {
                ox -= 8f * unit;
                oy = (h - 275f * unit) / 2f + 50f * unit;
            }
            float corner = 8f * unit;
            float pullBlend = Math.max(0f, Math.min(1f, pull * 5f));
            float buildLit = 1f + built * (BUILD_ORDER.length - 1);
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 3; col++) {
                    int index = row * 3 + col;
                    float rest = LIT[row][col] ? 1f : DIM;
                    float pulled = DIM + (1f - DIM) * Math.max(0f, Math.min(1f, pull * 12f - index));
                    float before = rest + (pulled - rest) * pullBlend;
                    float alpha;
                    if (mode == SPIN) {
                        float at = LOOP[index];
                        float spinning;
                        if (at < 0f) {
                            spinning = DIM;
                        } else {
                            float behind = (head - at) % LOOP_LEN;
                            if (behind < 0f) behind += LOOP_LEN;
                            spinning = DIM + (1f - DIM) * (float) Math.exp(-behind / TRAIL);
                        }
                        alpha = before + (spinning - before) * spinIn;
                    } else if (mode == BUILD) {
                        int order = -1;
                        for (int k = 0; k < BUILD_ORDER.length; k++) if (BUILD_ORDER[k] == index) order = k;
                        alpha = order < 0 ? DIM : DIM + (1f - DIM) * Math.max(0f, Math.min(1f, buildLit - order));
                    } else {
                        alpha = before;
                    }
                    int season = Season.now(getContext());
                    paint.setColor(season == Season.WINTER ? 0xFF96D4FF : season == Season.NOWRUZ ? 0xFF6DD47E : color);
                    paint.setAlpha(Math.round(255f * Math.max(0f, Math.min(1f, alpha))));
                    rect.set(ox + col * pitch, oy + row * pitch, ox + col * pitch + cell, oy + row * pitch + cell);
                    canvas.drawRoundRect(rect, corner, corner, paint);
                }
            }
            Season.dress(this, canvas, ox, oy, unit);
            if (mode != REST) postInvalidateOnAnimation();
        }
    }
}
