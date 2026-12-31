package com.my.dial;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The Explore tab: every mood and genre as a two-column grid of tinted sleeves. */
public class ExplorePage {

    public interface Host {
        void openCategory(String title, String browseId, String params);
        /** A card of Apple's New row was tapped. */
        void openApple(AppleNew.Card card);
        /** The arrow beside the title. */
        void back();
    }

    /** {chip label, search query} */
    public static final String[][] MOODS = {
            {"Happy", "feel good happy songs"},
            {"Relax", "relaxing chill songs"},
            {"Workout", "workout gym songs"},
            {"Focus", "focus study music"},
            {"Energize", "energetic upbeat songs"},
            {"Party", "party dance hits"},
            {"Sleep", "calm sleep music"},
            {"Commute", "road trip driving songs"},
            {"Romance", "romantic love songs"},
            {"Sad", "sad songs"}
    };

    private static final String BROWSE = "FEmusic_moods_and_genres";
    private static final ExecutorService POOL = Executors.newFixedThreadPool(4);
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private final Activity act;
    private final Host host;
    private final ScrollView scroll;
    private final LinearLayout content;
    private final LinearLayout grid;
    private final boolean rtl;
    private final SharedPreferences covers;   // category -> cover address, so a second visit is instant
    private final List<InnerTube.Card> cats = new ArrayList<InnerTube.Card>();
    private boolean loading;
    private final LinearLayout apple;          // Apple Music's New cards, over the moods
    private List<AppleNew.Card> appleCards;
    private long appleAsked;

    public ExplorePage(Activity a, Host h) {
        act = a;
        host = h;
        covers = a.getSharedPreferences("explore_covers", Context.MODE_PRIVATE);
        rtl = false;   // the page is English, so it reads left to right
        scroll = (ScrollView) a.findViewById(R.id.page_explore);
        content = (LinearLayout) a.findViewById(R.id.explore_content);
        content.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        TextView title = new TextView(a);
        title.setText("Explore");
        title.setTextSize(34);
        title.setTextColor(0xFFFFFFFF);
        title.setTypeface(Fonts.pageTitle(a));
        title.setGravity(rtl ? Gravity.RIGHT : Gravity.LEFT);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(a, 16), dp(a, 8), dp(a, 16), dp(a, 14));
        ImageView back = new ImageView(a);
        back.setImageResource(R.drawable.ic_chevron_back);
        back.setColorFilter(0xFFFFFFFF);
        back.setPadding(dp(a, 9), dp(a, 9), dp(a, 9), dp(a, 9));
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0x1FFFFFFF);
        back.setBackground(disc);
        back.setContentDescription("Back");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); host.back(); }
        });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40));
        bp.rightMargin = dp(a, 12);
        head.addView(back, bp);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        content.addView(head, new LinearLayout.LayoutParams(-1, -2));

        apple = new LinearLayout(a);
        apple.setOrientation(LinearLayout.VERTICAL);
        content.addView(apple, new LinearLayout.LayoutParams(-1, -2));

        grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(a, 16), 0, dp(a, 16), 0);
        content.addView(grid, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Shared chip look, used here and on Home. */
    public static TextView chip(Context c, String label, boolean selected) {
        TextView t = new TextView(c);
        t.setTypeface(Fonts.of(c, 500));
        t.setText(label);
        t.setTextSize(14);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(dp(c, 18), 0, dp(c, 18), 0);
        t.setTextColor(selected ? 0xFFFFFFFF : 0xE6FFFFFF);
        t.setBackgroundResource(selected ? R.drawable.bg_glass_selected : R.drawable.bg_glass);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 38));
        lp.rightMargin = dp(c, 8);
        t.setLayoutParams(lp);
        return t;
    }

    private static int dp(Context c, int v) {
        return (int) (v * c.getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------ api

    public void setInsets(int top, int bottom) {
        View mini = act.findViewById(R.id.mini);
        boolean miniVisible = mini != null && mini.getVisibility() == View.VISIBLE;
        scroll.setPadding(0, top, 0, dp(act, miniVisible ? 154 : 90) + bottom);
    }

    public void setAccent(int c) { }

    public void setPlaying(long id) { }

    public void onShown() {
        if (cats.isEmpty()) load();
        loadApple();
    }

    /** Asked when the page is shown, at most every few minutes; a failed read is tried again on the next visit. */
    private void loadApple() {
        long now = System.currentTimeMillis();
        if (appleCards != null && now - appleAsked < 15L * 60L * 1000L) return;
        if (now - appleAsked < 20000L) return;
        appleAsked = now;
        if (appleCards == null) {
            apple.removeAllViews();
            apple.addView(AppleNew.waiting(act));
        }
        AppleNew.load(act, new AppleNew.Cards() {
            @Override public void on(List<AppleNew.Card> list) {
                if (list.isEmpty()) {
                    if (appleCards == null) apple.removeAllViews();
                    return;
                }
                if (appleCards != null && same(appleCards, list)) return;
                appleCards = list;
                apple.removeAllViews();
                apple.addView(AppleNew.shelf(act, list, new AppleNew.Open() {
                    @Override public void open(AppleNew.Card c) { host.openApple(c); }
                }), new LinearLayout.LayoutParams(-1, -2));
            }
        });
    }

    private static boolean same(List<AppleNew.Card> a, List<AppleNew.Card> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).id.equals(b.get(i).id)) return false;
        return true;
    }

    /** A mood picked elsewhere (Home): opens its category. */
    public void openMood(final String label, String query) {
        final String key = label.toLowerCase(Locale.ROOT);
        POOL.execute(new Runnable() {
            @Override public void run() {
                InnerTube.Card found = null;
                try {
                    List<InnerTube.Card> en = categories(InnerTube.browse(BROWSE, null, "en"));
                    String[] want = key.equals("happy") ? new String[]{"happy", "feel good"}
                            : key.equals("relax") ? new String[]{"relax", "chill"}
                            : key.equals("energize") ? new String[]{"energ"}
                            : new String[]{key};
                    for (int w = 0; w < want.length && found == null; w++)
                        for (InnerTube.Card c : en)
                            if (c.title.toLowerCase(Locale.ROOT).contains(want[w])) { found = c; break; }
                } catch (Exception ignored) { }
                final InnerTube.Card hit = found;
                if (hit == null) return;
                UI.post(new Runnable() {
                    @Override public void run() {
                        String name = hit.title;
                        for (InnerTube.Card c : cats) if (id(c).equals(id(hit))) name = c.title;
                        host.openCategory(name, hit.browseId, hit.params);
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------ internals

    private static String id(InnerTube.Card c) {
        return c.browseId + "|" + c.params;
    }

    /** All category buttons in the server's order, without the personal "For you" shortcuts. */
    private static List<InnerTube.Card> categories(InnerTube.Page page) {
        List<InnerTube.Card> out = new ArrayList<InnerTube.Card>();
        HashSet<String> seen = new HashSet<String>();
        for (int i = 0; i < page.shelves.size(); i++) {
            HashSet<String> later = new HashSet<String>();
            for (int j = i + 1; j < page.shelves.size(); j++)
                for (InnerTube.Card c : page.shelves.get(j).cards) later.add(id(c));
            boolean shortcuts = "For you".equalsIgnoreCase(page.shelves.get(i).title);
            for (InnerTube.Card c : page.shelves.get(i).cards) if (later.contains(id(c))) shortcuts = true;
            if (shortcuts) continue;
            for (InnerTube.Card c : page.shelves.get(i).cards)
                if (c.kind == InnerTube.MOOD && seen.add(id(c))) out.add(c);
        }
        return out;
    }

    private void load() {
        if (loading) return;
        loading = true;
        fill(null);
        InnerTube.browseAsync(BROWSE, null, new YtMusic.Cb<InnerTube.Page>() {
            @Override public void onResult(InnerTube.Page page) {
                loading = false;
                cats.addAll(categories(page));
                if (cats.isEmpty()) retry(); else fill(cats);
            }
            @Override public void onError(Exception e) {
                loading = false;
                retry();
            }
        });
    }

    private void retry() {
        grid.removeAllViews();
        TextView t = new TextView(act);
        t.setText("Couldn't load. Check your connection, then tap to retry.");
        t.setTextColor(0x99FFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(act, 16), dp(act, 40), dp(act, 16), dp(act, 40));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { load(); }
        });
        grid.addView(t, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Lays out the cards; null draws grey placeholders. */
    private void fill(List<InnerTube.Card> list) {
        grid.removeAllViews();
        float d = act.getResources().getDisplayMetrics().density;
        float row = act.getResources().getDisplayMetrics().widthPixels / d - 32f;
        int cols = Math.max(2, Math.min(6, (int) ((row + 12f) / 232f)));
        int n = list == null ? cols * 6 : list.size();
        for (int start = 0; start < n; start += cols) {
            LinearLayout line = new LinearLayout(act);
            line.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            for (int k = 0; k < cols; k++) {
                int i = start + (rtl ? cols - 1 - k : k);
                View v;
                if (i < n) {
                    Sleeve s = new Sleeve(act, list == null ? null : list.get(i));
                    if (list != null) art(s, list.get(i));
                    v = s;
                } else {
                    v = new View(act);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (k > 0) lp.leftMargin = dp(act, 12);
                line.addView(v, lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(act, 12);
            grid.addView(line, lp);
        }
    }

    /** The first cover on the category's page, asked for in English so the lettering on it is English. */
    private void art(final Sleeve view, final InnerTube.Card c) {
        final String saved = covers.getString(id(c), null);
        if (saved != null) {
            picture(view, saved);
            return;
        }
        POOL.execute(new Runnable() {
            @Override public void run() {
                try {
                    for (InnerTube.Shelf s : InnerTube.browse(c.browseId, c.params, "en").shelves) {
                        for (InnerTube.Card item : s.cards) {
                            if (item.thumb == null) continue;
                            final String url = item.thumb;
                            covers.edit().putString(id(c), url).apply();
                            UI.post(new Runnable() { @Override public void run() { picture(view, url); } });
                            return;
                        }
                    }
                } catch (Exception ignored) { }
            }
        });
    }

    private void picture(final Sleeve view, String url) {
        Song s = new Song();
        s.remote = true;
        s.thumbUrl = url;
        s.videoId = url;
        s.id = Song.idFor(url);
        ArtLoader.load(act, s, ArtLoader.S_DIAL, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b != null) view.setArt(b);
            }
        });
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** A solid stripe at the start, the cover in a duotone of that colour filling the rest. */
    private class Sleeve extends View {
        private final InnerTube.Card card;
        private final Paint fill = new Paint();
        private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint shade = new Paint();
        private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private int stripe = 0xFF1C1C1E, placeholder = 0xFF242426;
        private Bitmap art;
        private StaticLayout label;

        Sleeve(Context c, InnerTube.Card item) {
            super(c);
            card = item;
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(v.getContext(), 18));
                }
            });
            setClipToOutline(true);
            if (card == null) return;
            int base = card.color != 0 ? card.color : 0xFF8090C8;
            stripe = mix(base, 0xFF000000, .08f);
            int lo = mix(base, 0xFF000000, .68f);
            int hi = mix(base, 0xFFFFFFFF, .32f);
            placeholder = mix(lo, hi, .45f);
            float[] m = new float[20];
            for (int ch = 0; ch < 3; ch++) {
                int shift = 16 - ch * 8;
                float from = (lo >> shift) & 255;
                float span = (((hi >> shift) & 255) - from) / 255f;
                m[ch * 5] = span * .299f;
                m[ch * 5 + 1] = span * .587f;
                m[ch * 5 + 2] = span * .114f;
                m[ch * 5 + 4] = from;
            }
            m[18] = 1f;
            pic.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(m)));
            text.setColor(0xFFFFFFFF);
            text.setTextSize(16 * c.getResources().getDisplayMetrics().scaledDensity);
            text.setTypeface(Fonts.of(c, 700));
            text.setShadowLayer(6f, 0f, 1f, 0x59000000);
            setContentDescription(card.title);
            DetailPage.pressable(this);
            setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    host.openCategory(card.title, card.browseId, card.params);
                }
            });
        }

        void setArt(Bitmap b) {
            art = b;
            invalidate();
        }

        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            setMeasuredDimension(width, Math.round(width / 1.72f));
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            shade.setShader(new LinearGradient(0, 0, 0, h * .62f, 0x3D000000, 0x00000000, Shader.TileMode.CLAMP));
            int room = w - 2 * dp(getContext(), 14);
            if (card == null || room <= 0) return;
            if (android.os.Build.VERSION.SDK_INT < 23) {
                label = new StaticLayout(card.title, text, room, Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false);
                return;
            }
            label = StaticLayout.Builder.obtain(card.title, 0, card.title.length(), text, room)
                    .setTextDirection(rtl ? TextDirectionHeuristics.RTL : TextDirectionHeuristics.LTR)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build();
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            fill.setColor(stripe);
            canvas.drawRect(0, 0, w, h, fill);
            float aw = w * .72f;
            float left = rtl ? 0 : w - aw;
            RectF to = new RectF(left, 0, left + aw, h);
            fill.setColor(placeholder);
            canvas.drawRect(to, fill);
            if (art != null) {
                float scale = Math.max(aw / art.getWidth(), (float) h / art.getHeight());
                int sw = Math.round(aw / scale), sh = Math.round(h / scale);
                int sx = (art.getWidth() - sw) / 2, sy = (art.getHeight() - sh) / 2;
                canvas.drawBitmap(art, new Rect(sx, sy, sx + sw, sy + sh), to, pic);
            }
            canvas.drawRect(0, 0, w, h, shade);
            if (label != null) {
                canvas.save();
                canvas.translate(dp(getContext(), 14), dp(getContext(), 12));
                label.draw(canvas);
                canvas.restore();
            }
        }
    }
}
