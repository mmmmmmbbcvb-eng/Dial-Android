package com.my.dial;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/**
 * Library > Spotify (SpotifyLibraryScreen): the Spotify mark and name as a large title, then either the way in
 * (Sign in with Spotify, or paste an sp_dc token) or the account's playlists, Liked Songs first. A playlist
 * opens as a Dial list whose songs are found on YouTube Music as they load; Spotify only supplies the list.
 */
public class SpotifyPage {

    public interface Host {
        void onOpenPlaylist(SpotifyApi.Playlist p);
        void onSignIn();
        void onToken();
        void onImport();
        void onSignOut();
        boolean inSpeedDial(SpotifyApi.Playlist p);
        void toggleSpeedDial(SpotifyApi.Playlist p);
    }

    /** A Spotify playlist pinned to the speed dial, as the dial's tile (name and cover are kept when it is pinned). */
    public static Item pinnedItem(String id) {
        if (appCtx == null) return null;
        String meta = Prefs.getRaw(appCtx, "spdial_" + id, null);
        if (meta == null) return null;
        int cut = meta.indexOf('\u0001');
        String name = cut < 0 ? meta : meta.substring(0, cut);
        String image = cut < 0 ? "" : meta.substring(cut + 1);
        Item it = new Item();
        it.type = Item.SPOTIFY;
        it.key = id;
        it.title = name;
        it.sub = "Playlist";
        if (image.length() > 0) {
            Song pic = new Song();
            pic.remote = true;
            pic.videoId = "spcover:" + Integer.toHexString(image.hashCode());
            pic.id = Song.idFor(pic.videoId);
            pic.thumbUrl = image;
            it.art = pic;
        }
        return it;
    }

    /** The playlist a pinned tile stands for. */
    public static SpotifyApi.Playlist pinnedPlaylist(Item it) {
        SpotifyApi.Playlist p = new SpotifyApi.Playlist();
        p.id = it.key;
        p.name = it.title;
        p.image = it.art == null ? null : it.art.thumbUrl;
        return p;
    }

    /** Keeps what a pinned tile needs to be drawn, or forgets it. */
    public static void notePin(String id, String name, String image, boolean pinned) {
        if (pinned) Prefs.putRaw(appCtx, "spdial_" + id, (name == null ? "" : name) + "\u0001" + (image == null ? "" : image));
    }

    private static android.content.Context appCtx;

    private static final int T_TITLE = 0, T_CONNECT = 1, T_ROW = 2, T_LOADING = 3, T_MESSAGE = 4;

    private final Activity act;
    private final ViewGroup parent;
    private final int insertIndex;
    private final Host host;
    private final float d;
    private boolean open;
    private int insetTop, insetBottom;
    private int accent = 0xFF0A84FF;

    private FrameLayout layer;
    private RecyclerView list;
    private LinearLayout bar;

    private final List<Integer> rows = new ArrayList<Integer>();
    private List<SpotifyApi.Playlist> playlists = new ArrayList<SpotifyApi.Playlist>();
    private boolean loading;
    private String error;
    private int gen;
    /** Kept between visits so the list shows at once; the fresh one replaces it. */
    private static List<SpotifyApi.Playlist> remembered = new ArrayList<SpotifyApi.Playlist>();

    public SpotifyPage(Activity a, ViewGroup parent, int insertIndex, Host host) {
        this.act = a;
        this.parent = parent;
        this.insertIndex = insertIndex;
        this.host = host;
        appCtx = act.getApplicationContext();
        this.d = a.getResources().getDisplayMetrics().density;
        this.motion = new OverlayMotion(a, OverlayMotion.SLIDE);
    }

    private int dp(int v) { return Math.round(v * d); }

    public boolean isOpen() { return open; }

    private final OverlayMotion motion;

    private final OverlayMotion.BackSwipe swipeCb = new OverlayMotion.BackSwipe() {
        @Override public void swipeMove(float p) { if (layer != null) motion.swipe(layer, p); }
        @Override public void swipeCommit() { close(true); }
        @Override public void swipeCancel() { if (layer != null) motion.cancel(layer); }
    };

    /** The swipe that closes this page: it slides off to the right and the page under comes in from the left. */
    public OverlayMotion.BackSwipe backSwipe() { return open && layer != null ? swipeCb : null; }

    public void setAccent(int c) { accent = c; }

    public void setInsets(int top, int bottom) {
        insetTop = top;
        insetBottom = bottom;
        applyInsets();
    }

    private void applyInsets() {
        if (list == null) return;
        View mini = act.findViewById(R.id.mini);
        boolean miniVisible = mini != null && mini.getVisibility() == View.VISIBLE;
        list.setPadding(0, insetTop + dp(64), 0, insetBottom + dp(miniVisible ? 154 : 90));
        if (bar != null) bar.setPadding(dp(14), insetTop + dp(8), dp(14), dp(8));
    }

    // ------------------------------------------------------------ open / close

    public void open() {
        if (open) return;
        open = true;
        layer = new FrameLayout(act);
        layer.setBackgroundColor(0xFF0B0B0B);
        layer.setClickable(true);

        list = new IosRecyclerView(act);
        list.setLayoutManager(new LinearLayoutManager(act));
        list.setAdapter(adapter);
        list.setItemAnimator(null);
        list.setClipToPadding(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        layer.addView(list, new FrameLayout.LayoutParams(-1, -1));

        bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xF20B0B0B);
        bar.addView(circleButton(R.drawable.ic_back, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); back(); }
        }));
        View spacer = new View(act);
        bar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        bar.addView(circleButton(R.drawable.ic_more_horiz, new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); menu(v); }
        }));
        layer.addView(bar, new FrameLayout.LayoutParams(-1, -2));

        applyInsets();
        rebuild();

        parent.addView(layer, Math.min(parent.getChildCount(), insertIndex), new FrameLayout.LayoutParams(-1, -1));
        motion.in(layer);

        if (SpotifyAuth.signedIn(act)) load();
    }

    public boolean back() { return close(false); }

    private boolean close(boolean swiped) {
        if (!open) return false;
        open = false;
        gen++;
        final FrameLayout gone = layer;
        layer = null;
        list = null;
        bar = null;
        Runnable remove = new Runnable() {
            @Override public void run() { parent.removeView(gone); }
        };
        if (swiped) motion.commit(gone, remove); else motion.out(gone, remove);
        return true;
    }

    /** The session changed (signed in, token pasted, signed out): show the right state and load the playlists. */
    public void refresh() {
        gen++;
        error = null;
        if (!SpotifyAuth.signedIn(act)) {
            playlists = new ArrayList<SpotifyApi.Playlist>();
            remembered = new ArrayList<SpotifyApi.Playlist>();
            loading = false;
            rebuild();
            return;
        }
        if (open) load();
    }

    private void load() {
        final int my = ++gen;
        playlists = remembered;
        loading = remembered.isEmpty();
        error = null;
        rebuild();
        SpotifyApi.playlistsAsync(act, new SpotifyApi.Cb<List<SpotifyApi.Playlist>>() {
            @Override public void onResult(List<SpotifyApi.Playlist> v) {
                if (my != gen) return;
                remembered = v;
                playlists = v;
                loading = false;
                rebuild();
            }
            @Override public void onError(Exception e) {
                if (my != gen) return;
                loading = false;
                String m = e.getMessage() == null ? "" : e.getMessage();
                if (m.contains("expired")) {
                    SpotifyAuth.signOut(act);
                    playlists = new ArrayList<SpotifyApi.Playlist>();
                    remembered = playlists;
                    error = null;
                    Notice.show(act, "Your Spotify session ended. Sign in again.");
                } else if (playlists.isEmpty()) {
                    error = "Couldn't load your Spotify playlists. Pull the menu and tap Refresh to try again.";
                } else {
                    Notice.show(act, "Couldn't refresh your Spotify playlists");
                }
                rebuild();
            }
        });
    }

    private void rebuild() {
        rows.clear();
        rows.add(Integer.valueOf(T_TITLE));
        if (!SpotifyAuth.signedIn(act)) {
            rows.add(Integer.valueOf(T_CONNECT));
        } else if (loading) {
            rows.add(Integer.valueOf(T_LOADING));
        } else if (error != null) {
            rows.add(Integer.valueOf(T_MESSAGE));
        } else {
            for (int i = 0; i < playlists.size(); i++) rows.add(Integer.valueOf(T_ROW));
        }
        adapter.notifyDataSetChanged();
    }

    /** The ⋮ of a playlist row: the original's glass menu with its one choice, the speed dial. */
    private void rowMenu(View anchor, final SpotifyApi.Playlist p) {
        final boolean pinned = host.inSpeedDial(p);
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.labels = new String[]{pinned ? "Remove from speed dial" : "Add to speed dial"};
        sp.icons = new int[]{pinned ? R.drawable.ic_unpin : R.drawable.ic_pin};
        GlassMenu.show(act, anchor, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) { host.toggleSpeedDial(p); }
        });
    }

    private void menu(View anchor) {
        final boolean signed = SpotifyAuth.signedIn(act);
        GlassMenu.Spec sp = new GlassMenu.Spec();
        sp.title = "Spotify";
        sp.sub = signed ? "Connected" : "Not connected";
        if (signed) {
            sp.labels = new String[]{"Refresh", "Import from link", "Disconnect"};
            sp.icons = new int[]{R.drawable.ic_retry, R.drawable.ic_plus, R.drawable.ic_close};
            sp.gapBefore = new boolean[]{false, false, true};
        } else {
            sp.labels = new String[]{"Sign in", "Use sp_dc token", "Import from link"};
            sp.icons = new int[]{R.drawable.ic_person, R.drawable.ic_spotify, R.drawable.ic_plus};
            sp.gapBefore = new boolean[]{false, false, true};
        }
        GlassMenu.show(act, anchor, sp, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                if (signed) {
                    if (i == 0) load(); else if (i == 1) host.onImport(); else host.onSignOut();
                } else {
                    if (i == 0) host.onSignIn(); else if (i == 1) host.onToken(); else host.onImport();
                }
            }
        });
    }

    // ------------------------------------------------------------ views

    private View circleButton(int icon, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(act);
        View scene = act.findViewById(R.id.dial_root);
        if (scene != null) {
            // liquid glass over the page, like the back / more buttons of the artist page
            LiquidGlassSurface g = new LiquidGlassSurface(act);
            g.setGlass(22f, 10f);
            g.setBackdropRoot(scene);
            f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        } else {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0x26FFFFFF);
            f.setBackground(bg);
        }
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setColorFilter(Color.WHITE);
        f.addView(iv, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        f.setOnClickListener(click);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return f;
    }

    private TextView text(String s, int sp, int color, int weight) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(act, weight));
        return t;
    }

    private View pill(String label, boolean filled, View.OnClickListener click) {
        TextView t = text(label, 16, filled ? 0xFF000000 : 0xFFFFFFFF, 600);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(26));
        if (filled) g.setColor(0xFFFFFFFF); else g.setStroke(dp(1), 0x66FFFFFF);
        t.setBackground(new RippleDrawable(ColorStateList.valueOf(filled ? 0x22000000 : 0x33FFFFFF), g, null));
        t.setOnClickListener(click);
        return t;
    }

    private final RecyclerView.Adapter<VH> adapter = new RecyclerView.Adapter<VH>() {
        @Override public int getItemViewType(int position) { return rows.get(position).intValue(); }

        @Override public int getItemCount() { return rows.size(); }

        @Override public VH onCreateViewHolder(ViewGroup p, int type) {
            LinearLayout v = new LinearLayout(act);
            v.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            if (type == T_TITLE) {
                v.setOrientation(LinearLayout.HORIZONTAL);
                v.setGravity(Gravity.CENTER_VERTICAL);
                v.setPadding(dp(20), dp(8), dp(20), dp(12));
                ImageView logo = new ImageView(act);
                logo.setImageResource(R.drawable.ic_spotify);
                logo.setColorFilter(Color.WHITE);
                v.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
                TextView t = text("Spotify", 34, Color.WHITE, 700);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
                tp.leftMargin = dp(12);
                v.addView(t, tp);
            } else if (type == T_CONNECT) {
                v.setOrientation(LinearLayout.VERTICAL);
                v.setPadding(dp(20), dp(4), dp(20), dp(16));
                TextView sub = text("Sign in to load your playlists. Playback uses YouTube Music.", 16, 0xA6FFFFFF, 400);
                v.addView(sub, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(-1, dp(52));
                a.topMargin = dp(20);
                v.addView(pill("Sign in with Spotify", true, new View.OnClickListener() {
                    @Override public void onClick(View x) { Haptics.play(x, Haptics.Haptic.TAP); host.onSignIn(); }
                }), a);
                LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(-1, dp(52));
                b.topMargin = dp(10);
                v.addView(pill("Use sp_dc token", false, new View.OnClickListener() {
                    @Override public void onClick(View x) { Haptics.play(x, Haptics.Haptic.TAP); host.onToken(); }
                }), b);
            } else if (type == T_LOADING) {
                v.setGravity(Gravity.CENTER);
                v.setPadding(0, dp(48), 0, dp(48));
                ProgressBar pb = new ProgressBar(act);
                pb.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
                v.addView(pb, new LinearLayout.LayoutParams(dp(32), dp(32)));
            } else if (type == T_MESSAGE) {
                v.setOrientation(LinearLayout.VERTICAL);
                v.setPadding(dp(20), dp(24), dp(20), dp(24));
                v.addView(text("", 15, 0xA6FFFFFF, 400), new LinearLayout.LayoutParams(-1, -2));
            } else {
                v.setOrientation(LinearLayout.HORIZONTAL);
                v.setGravity(Gravity.CENTER_VERTICAL);
                v.setPadding(dp(20), dp(8), dp(20), dp(8));
                v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), null, new ColorDrawable(Color.WHITE)));
                ImageView art = new ImageView(act);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                GradientDrawable ph = new GradientDrawable();
                ph.setColor(0x26FFFFFF);
                art.setBackground(ph);
                art.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(8)); }
                });
                art.setClipToOutline(true);
                v.addView(art, new LinearLayout.LayoutParams(dp(52), dp(52)));
                LinearLayout col = new LinearLayout(act);
                col.setOrientation(LinearLayout.VERTICAL);
                col.addView(text("", 16, Color.WHITE, 500), new LinearLayout.LayoutParams(-1, -2));
                col.addView(text("", 14, 0xA6FFFFFF, 400), new LinearLayout.LayoutParams(-1, -2));
                for (int i = 0; i < 2; i++) {
                    TextView t = (TextView) col.getChildAt(i);
                    t.setSingleLine(true);
                    t.setEllipsize(android.text.TextUtils.TruncateAt.END);
                }
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
                cp.leftMargin = dp(14);
                v.addView(col, cp);
                ImageView more = new ImageView(act);
                more.setImageResource(R.drawable.ic_more_vert);
                more.setColorFilter(0x998E8E93);
                more.setPadding(dp(10), dp(10), dp(10), dp(10));
                more.setContentDescription("More");
                LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(44), dp(44));
                mp.rightMargin = dp(-12);
                v.addView(more, mp);
            }
            return new VH(v);
        }

        @Override public void onBindViewHolder(final VH h, int position) {
            int type = rows.get(position).intValue();
            if (type == T_MESSAGE) {
                ((TextView) ((LinearLayout) h.itemView).getChildAt(0)).setText(error == null ? "" : error);
                return;
            }
            if (type != T_ROW) return;
            int at = position - 1;
            if (at < 0 || at >= playlists.size()) return;
            final SpotifyApi.Playlist p = playlists.get(at);
            LinearLayout v = (LinearLayout) h.itemView;
            final ImageView art = (ImageView) v.getChildAt(0);
            LinearLayout col = (LinearLayout) v.getChildAt(1);
            ((TextView) col.getChildAt(0)).setText(p.name);
            String sub = SpotifyApi.LIKED_ID.equals(p.id) ? "Playlist" : (p.owner == null ? "Playlist" : "Playlist · " + p.owner);
            ((TextView) col.getChildAt(1)).setText(sub);
            art.setImageDrawable(null);
            final Object token = new Object();
            art.setTag(token);
            if (p.image != null) {
                Song pic = new Song();
                pic.remote = true;
                pic.videoId = "spcover:" + Integer.toHexString(p.image.hashCode());
                pic.id = Song.idFor(pic.videoId);
                pic.thumbUrl = p.image;
                ArtLoader.load(act, pic, ArtLoader.S_ROW, new ArtLoader.Callback() {
                    @Override public void onArt(android.graphics.Bitmap b) {
                        if (b == null || art.getTag() != token) return;
                        art.setImageBitmap(b);
                        art.setAlpha(0f);
                        art.animate().alpha(1f).setDuration(160).start();
                    }
                });
            }
            v.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { Haptics.play(x, Haptics.Haptic.TAP); host.onOpenPlaylist(p); }
            });
            v.getChildAt(2).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View x) { Haptics.play(x, Haptics.Haptic.TAP); rowMenu(x, p); }
            });
        }
    };

    private static final class VH extends RecyclerView.ViewHolder {
        VH(View v) { super(v); }
    }
}
