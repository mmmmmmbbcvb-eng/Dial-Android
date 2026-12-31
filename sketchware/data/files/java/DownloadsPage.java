package com.my.dial;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * The Downloads page: how much space songs take, what is downloading now, and everything saved,
 * with the download settings (Wi-Fi only, data saver, storage limit) one tap away.
 * Built in code and laid over the app like DetailPage. Opened from the Downloads card in Playlists.
 */
public class DownloadsPage implements Downloads.Listener {

    private static final int T_STORAGE = 0, T_SECTION = 1, T_ACTIVE = 2, T_DONE = 3, T_EMPTY = 4;
    private static final int PROGRESS = 1;

    private static final long[] LIMITS_MB = {0, 500, 1024, 2048, 5120, 10240};
    private static final String[] LIMIT_LABELS = {"No limit", "500 MB", "1 GB", "2 GB", "5 GB", "10 GB"};
    private static final String[] SORT_LABELS = {"Recent", "A\u2013Z", "Size"};

    private static class Row {
        int type;
        DownloadStore.Entry e;
        String title;
        String action;
        int count;
    }

    private final Activity act;
    private final ViewGroup parent;
    private final View sceneRoot;
    private final int insertIndex;
    private final float d;
    private final PlayerHub hub;
    private final List<Row> rows = new ArrayList<Row>();
    private final Adapter adapter = new Adapter();

    private FrameLayout layer;
    private RecyclerView list;
    private LinearLayout bar;
    private boolean open;
    private String sig = "";
    private int insetTop, insetBottom;
    private int accent = 0xFF0A84FF;

    public DownloadsPage(Activity a, ViewGroup parent, View sceneRoot, int insertIndex) {
        this.act = a;
        this.parent = parent;
        this.sceneRoot = sceneRoot;
        this.insertIndex = insertIndex;
        this.d = a.getResources().getDisplayMetrics().density;
        this.hub = PlayerHub.get(a);
        this.motion = new OverlayMotion(a, OverlayMotion.SLIDE);
    }

    private final OverlayMotion motion;

    private final OverlayMotion.BackSwipe swipeCb = new OverlayMotion.BackSwipe() {
        @Override public void swipeMove(float p) { if (layer != null) motion.swipe(layer, p); }
        @Override public void swipeCommit() { close(true); }
        @Override public void swipeCancel() { if (layer != null) motion.cancel(layer); }
    };

    /** The swipe that closes this page: it slides off to the right and the page under comes in from the left. */
    public OverlayMotion.BackSwipe backSwipe() { return open && layer != null ? swipeCb : null; }

    public boolean isOpen() {
        return open;
    }

    public void setAccent(int c) {
        accent = c;
        if (open) adapter.notifyDataSetChanged();
    }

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
        Downloads.init(act);
        Downloads.addListener(this);
        Downloads.pump();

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
        bar.addView(glassButton(R.drawable.ic_back, 44, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                back();
            }
        }));
        TextView title = text("Downloads", 26, 0xFFFFFFFF, true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(12);
        bar.addView(title, tp);
        bar.addView(glassButton(R.drawable.ic_more_horiz, 44, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                pageMenu(v);
            }
        }));
        layer.addView(bar, new FrameLayout.LayoutParams(-1, -2));

        applyInsets();
        build();
        sig = signature();
        adapter.notifyDataSetChanged();

        parent.addView(layer, Math.min(parent.getChildCount(), insertIndex), new FrameLayout.LayoutParams(-1, -1));
        motion.in(layer);
    }

    public boolean back() { return close(false); }

    private boolean close(boolean swiped) {
        if (!open) return false;
        open = false;
        Downloads.removeListener(this);
        final FrameLayout gone = layer;
        layer = null;
        list = null;
        bar = null;
        Runnable remove = new Runnable() {
            @Override public void run() {
                parent.removeView(gone);
            }
        };
        if (swiped) motion.commit(gone, remove); else motion.out(gone, remove);
        return true;
    }

    // ------------------------------------------------------------ data -> rows

    private void build() {
        rows.clear();
        Row s = new Row();
        s.type = T_STORAGE;
        rows.add(s);

        List<DownloadStore.Entry> going = DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED,
                DownloadStore.PAUSED, DownloadStore.FAILED);
        Collections.sort(going, new Comparator<DownloadStore.Entry>() {
            @Override public int compare(DownloadStore.Entry a, DownloadStore.Entry b) {
                if (a.state != b.state) return a.state == DownloadStore.ACTIVE ? -1 : b.state == DownloadStore.ACTIVE ? 1 : a.state - b.state;
                return a.added < b.added ? -1 : a.added > b.added ? 1 : 0;
            }
        });
        if (!going.isEmpty()) {
            boolean anyRunning = false;
            for (int i = 0; i < going.size(); i++) {
                if (going.get(i).state == DownloadStore.ACTIVE || going.get(i).state == DownloadStore.QUEUED) anyRunning = true;
            }
            Row h = new Row();
            h.type = T_SECTION;
            h.title = "Downloading";
            h.count = going.size();
            h.action = anyRunning ? "Pause all" : "Resume all";
            rows.add(h);
            for (int i = 0; i < going.size(); i++) {
                Row r = new Row();
                r.type = T_ACTIVE;
                r.e = going.get(i);
                rows.add(r);
            }
        }

        List<DownloadStore.Entry> done = DownloadStore.done();
        final int sort = DownloadStore.sort(act);
        Collections.sort(done, new Comparator<DownloadStore.Entry>() {
            @Override public int compare(DownloadStore.Entry a, DownloadStore.Entry b) {
                if (sort == 1) return String.valueOf(a.title).compareToIgnoreCase(String.valueOf(b.title));
                if (sort == 2) return a.bytes < b.bytes ? 1 : a.bytes > b.bytes ? -1 : 0;
                return a.added < b.added ? 1 : a.added > b.added ? -1 : 0;
            }
        });
        if (!done.isEmpty()) {
            Row h = new Row();
            h.type = T_SECTION;
            h.title = "Downloaded";
            h.count = done.size();
            h.action = SORT_LABELS[sort];
            rows.add(h);
            for (int i = 0; i < done.size(); i++) {
                Row r = new Row();
                r.type = T_DONE;
                r.e = done.get(i);
                rows.add(r);
            }
        }
        if (going.isEmpty() && done.isEmpty()) {
            Row e = new Row();
            e.type = T_EMPTY;
            rows.add(e);
        }
    }

    private String signature() {
        StringBuilder b = new StringBuilder();
        b.append(DownloadStore.sort(act)).append('|');
        List<DownloadStore.Entry> all = DownloadStore.all();
        for (int i = 0; i < all.size(); i++) {
            DownloadStore.Entry e = all.get(i);
            b.append(e.videoId).append(':').append(e.state).append(':').append(e.error == null ? 0 : e.error.length()).append(':')
                    .append(e.waiting == null ? 0 : e.waiting.length()).append(';');
        }
        b.append(DownloadStore.limitMb(act)).append(DownloadStore.wifiOnly(act)).append(DownloadStore.saver(act));
        return b.toString();
    }

    @Override
    public void onDownloadsChanged() {
        if (!open || list == null) return;
        String now = signature();
        if (!now.equals(sig)) {
            sig = now;
            build();
            adapter.notifyDataSetChanged();
            return;
        }
        // Same rows, only numbers moved: update progress in place.
        for (int i = 0; i < rows.size(); i++) {
            int t = rows.get(i).type;
            if (t == T_ACTIVE || t == T_STORAGE) adapter.notifyItemChanged(i, Integer.valueOf(PROGRESS));
        }
    }

    // ------------------------------------------------------------ adapter

    private class VH extends RecyclerView.ViewHolder {
        ImageView art;
        TextView title, sub, action, big, legend, stats;
        View barFill, barRest;
        LinearLayout meter, chips;
        ImageView btnA, btnB;
        Object token;

        VH(View v) {
            super(v);
        }
    }

    private class Adapter extends RecyclerView.Adapter<VH> {

        @Override public int getItemCount() {
            return rows.size();
        }

        @Override public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @Override public VH onCreateViewHolder(ViewGroup p, int type) {
            if (type == T_STORAGE) return storageHolder();
            if (type == T_SECTION) return sectionHolder();
            if (type == T_EMPTY) return emptyHolder();
            return songHolder(type == T_ACTIVE);
        }

        @Override public void onBindViewHolder(VH h, int position) {
            Row r = rows.get(position);
            if (r.type == T_STORAGE) bindStorage(h);
            else if (r.type == T_SECTION) bindSection(h, r);
            else if (r.type == T_ACTIVE) bindActive(h, r.e);
            else if (r.type == T_DONE) bindDone(h, r.e);
        }

        @Override public void onBindViewHolder(VH h, int position, List<Object> payloads) {
            if (payloads != null && !payloads.isEmpty()) {
                Row r = rows.get(position);
                if (r.type == T_ACTIVE) {
                    updateProgress(h, r.e);
                    return;
                }
                if (r.type == T_STORAGE) {
                    fillStorage(h);
                    return;
                }
            }
            onBindViewHolder(h, position);
        }
    }

    // ---- storage card

    private VH storageHolder() {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(18), dp(18), dp(16));
        card.setBackground(rounded(0x1FFFFFFF, 20));
        FrameLayout wrap = new FrameLayout(act);
        wrap.setPadding(dp(16), dp(6), dp(16), dp(8));
        wrap.addView(card, new FrameLayout.LayoutParams(-1, -2));
        VH h = new VH(wrap);

        h.big = text("0 KB", 34, 0xFFFFFFFF, true);
        card.addView(h.big);
        TextView cap = text("used by downloads", 14, 0xA6FFFFFF, false);
        card.addView(cap);

        h.meter = new LinearLayout(act);
        h.meter.setOrientation(LinearLayout.HORIZONTAL);
        h.meter.setBackground(rounded(0x26FFFFFF, 6));
        round(h.meter, dp(6));
        h.barFill = new View(act);
        h.barFill.setBackgroundColor(accent);
        h.barRest = new View(act);
        h.barRest.setBackgroundColor(0x59FFFFFF);
        h.meter.addView(h.barFill, new LinearLayout.LayoutParams(0, -1, 0f));
        h.meter.addView(h.barRest, new LinearLayout.LayoutParams(0, -1, 0f));
        h.meter.setWeightSum(1f);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, dp(10));
        mp.topMargin = dp(14);
        card.addView(h.meter, mp);

        h.legend = text("", 13, 0xA6FFFFFF, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(8);
        card.addView(h.legend, lp);

        h.stats = text("", 13, 0x80FFFFFF, false);
        card.addView(h.stats);

        h.chips = new LinearLayout(act);
        h.chips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.topMargin = dp(14);
        card.addView(h.chips, cp);
        return h;
    }

    private void bindStorage(VH h) {
        fillStorage(h);
        h.chips.removeAllViews();
        h.chips.addView(chip(DownloadStore.wifiOnly(act) ? "Wi-Fi only  \u2713" : "Wi-Fi only", DownloadStore.wifiOnly(act), new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.SELECT);
                DownloadStore.setWifiOnly(act, !DownloadStore.wifiOnly(act));
                Downloads.pump();
                refreshAll();
            }
        }));
        h.chips.addView(chip(DownloadStore.saver(act) ? "Data saver  \u2713" : "Data saver", DownloadStore.saver(act), new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.SELECT);
                boolean on = !DownloadStore.saver(act);
                DownloadStore.setSaver(act, on);
                Notice.show(act, on ? "New downloads use a smaller file" : "New downloads use the best quality");
                refreshAll();
            }
        }));
        long lim = DownloadStore.limitMb(act);
        h.chips.addView(chip("Limit: " + limitLabel(lim), lim > 0, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                limitMenu(v);
            }
        }));

        // Play all / Shuffle, only when there is something to play.
        // (added below the chips so they stay visible while scrolling past)
        View old = ((ViewGroup) h.chips.getParent()).findViewWithTag("playrow");
        if (old != null) ((ViewGroup) h.chips.getParent()).removeView(old);
        if (DownloadStore.doneCount() > 0) {
            LinearLayout pr = new LinearLayout(act);
            pr.setTag("playrow");
            pr.setOrientation(LinearLayout.HORIZONTAL);
            TextView play = pill("Play all", R.drawable.ic_play, true);
            play.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    playAll(false);
                }
            });
            TextView shuffle = pill("Shuffle", R.drawable.ic_shuffle, false);
            shuffle.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    playAll(true);
                }
            });
            LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, dp(44), 1f);
            LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, dp(44), 1f);
            b.leftMargin = dp(10);
            pr.addView(play, a);
            pr.addView(shuffle, b);
            LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, -2);
            pp.topMargin = dp(12);
            ((ViewGroup) h.chips.getParent()).addView(pr, pp);
        }
    }

    private void fillStorage(VH h) {
        long used = DownloadStore.diskBytes();
        long total = DownloadStore.deviceTotal(act);
        long free = DownloadStore.deviceFree(act);
        if (free == Long.MAX_VALUE) free = 0;
        long other = Math.max(0L, total - free - used);
        h.big.setText(DownloadStore.size(used));
        float tot = total > 0 ? total : 1f;
        ((LinearLayout.LayoutParams) h.barFill.getLayoutParams()).weight = Math.max(used > 0 ? 0.012f : 0f, used / tot);
        ((LinearLayout.LayoutParams) h.barRest.getLayoutParams()).weight = other / tot;
        h.barFill.setBackgroundColor(accent);
        h.meter.requestLayout();
        h.legend.setText("\u25CF Downloads " + DownloadStore.size(used) + "    \u25CF Other " + DownloadStore.size(other));
        int n = DownloadStore.doneCount();
        h.stats.setText(n + (n == 1 ? " song" : " songs") + "  \u00B7  " + (total > 0 ? DownloadStore.size(free) + " free on this device" : "storage unknown"));
    }

    private String limitLabel(long mb) {
        for (int i = 0; i < LIMITS_MB.length; i++) if (LIMITS_MB[i] == mb) return LIMIT_LABELS[i];
        return DownloadStore.size(mb * 1024L * 1024L);
    }

    private void limitMenu(View anchor) {
        int[] icons = new int[LIMITS_MB.length];
        long cur = DownloadStore.limitMb(act);
        for (int i = 0; i < icons.length; i++) icons[i] = LIMITS_MB[i] == cur ? R.drawable.ic_check : R.drawable.ic_library_lines;
        GlassMenu.show(act, anchor, LIMIT_LABELS, icons, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                DownloadStore.setLimitMb(act, LIMITS_MB[i]);
                Notice.show(act, LIMITS_MB[i] == 0 ? "No storage limit" : "Downloads limited to " + LIMIT_LABELS[i]);
                Downloads.pump();
                refreshAll();
            }
        });
    }

    private void refreshAll() {
        if (!open) return;
        sig = signature();
        build();
        adapter.notifyDataSetChanged();
    }

    // ---- section header

    private VH sectionHolder() {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(20), dp(14), dp(20), dp(4));
        VH h = new VH(row);
        h.title = text("", 20, 0xFFFFFFFF, true);
        row.addView(h.title);
        h.sub = text("", 15, 0x80FFFFFF, false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1f);
        sp.leftMargin = dp(8);
        row.addView(h.sub, sp);
        h.action = text("", 15, accent, true);
        h.action.setPadding(dp(10), dp(8), 0, dp(8));
        row.addView(h.action);
        return h;
    }

    private void bindSection(VH h, final Row r) {
        h.title.setText(r.title);
        h.sub.setText(String.valueOf(r.count));
        h.action.setText(r.action);
        h.action.setTextColor(accent);
        h.action.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.SELECT);
                if ("Downloading".equals(r.title)) {
                    if ("Pause all".equals(r.action)) Downloads.pauseAll();
                    else Downloads.resumeAll();
                } else {
                    DownloadStore.setSort(act, (DownloadStore.sort(act) + 1) % SORT_LABELS.length);
                    refreshAll();
                }
            }
        });
    }

    // ---- empty state

    private VH emptyHolder() {
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(40), dp(56), dp(40), dp(24));
        ImageView ic = new ImageView(act);
        ic.setImageResource(R.drawable.ic_download);
        ic.setColorFilter(0x66FFFFFF);
        col.addView(ic, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView t = text("Nothing downloaded yet", 20, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.topMargin = dp(14);
        col.addView(t, tp);
        TextView s = text("Tap \u22EF on any song, album or playlist and choose Download. Saved songs play without a connection.", 15, 0x99FFFFFF, false);
        s.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.topMargin = dp(8);
        col.addView(s, sp);
        return new VH(col);
    }

    // ---- song rows

    private VH songHolder(boolean active) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(7), dp(8), dp(7));
        VH h = new VH(row);
        h.art = new ImageView(act);
        h.art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.art.setBackgroundColor(0x22FFFFFF);
        round(h.art, dp(8));
        row.addView(h.art, new LinearLayout.LayoutParams(dp(54), dp(54)));

        LinearLayout mid = new LinearLayout(act);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, -2, 1f);
        mp.leftMargin = dp(12);
        mp.rightMargin = dp(6);
        row.addView(mid, mp);
        h.title = text("", 16, 0xFFFFFFFF, true);
        h.title.setSingleLine(true);
        h.title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(h.title);
        h.sub = text("", 13, 0xA6FFFFFF, false);
        h.sub.setSingleLine(true);
        h.sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(h.sub);
        if (active) {
            h.meter = new LinearLayout(act);
            h.meter.setOrientation(LinearLayout.HORIZONTAL);
            h.meter.setBackground(rounded(0x26FFFFFF, 2));
            round(h.meter, dp(2));
            h.barFill = new View(act);
            h.barFill.setBackgroundColor(accent);
            h.meter.addView(h.barFill, new LinearLayout.LayoutParams(0, -1, 0f));
            h.meter.addView(new View(act), new LinearLayout.LayoutParams(0, -1, 1f));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(3));
            bp.topMargin = dp(7);
            mid.addView(h.meter, bp);
        }
        h.btnA = new ImageView(act);
        h.btnA.setScaleType(ImageView.ScaleType.CENTER);
        h.btnA.setColorFilter(0xFFFFFFFF);
        row.addView(h.btnA, new LinearLayout.LayoutParams(dp(44), dp(44)));
        if (active) {
            h.btnB = new ImageView(act);
            h.btnB.setScaleType(ImageView.ScaleType.CENTER);
            h.btnB.setImageResource(R.drawable.ic_close);
            h.btnB.setColorFilter(0xA6FFFFFF);
            row.addView(h.btnB, new LinearLayout.LayoutParams(dp(44), dp(44)));
        }
        return h;
    }

    private void loadArt(final VH h, final DownloadStore.Entry e) {
        h.art.setImageDrawable(null);
        h.token = e.videoId;
        ArtLoader.shape(h.art, e.toSong().thumbUrl);
        ArtLoader.load(act, e.toSong(), ArtLoader.S_ROW, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b != null && e.videoId.equals(h.token)) h.art.setImageBitmap(b);
            }
        });
    }

    private void bindActive(final VH h, final DownloadStore.Entry e) {
        loadArt(h, e);
        h.title.setText(ColorUtil.clean(e.title));
        updateProgress(h, e);
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (e.state == DownloadStore.FAILED || e.state == DownloadStore.PAUSED) {
                    Haptics.play(v, Haptics.Haptic.TAP);
                    Downloads.resume(e.videoId);
                }
            }
        });
        h.btnA.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                if (e.state == DownloadStore.PAUSED || e.state == DownloadStore.FAILED) Downloads.resume(e.videoId);
                else Downloads.pause(e.videoId);
            }
        });
        h.btnB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                Downloads.cancel(e.videoId);
                Notice.show(act, "Download cancelled");
            }
        });
    }

    private void updateProgress(VH h, DownloadStore.Entry e) {
        h.sub.setText(e.state == DownloadStore.FAILED ? Downloads.status(e) : (e.artist == null || e.artist.length() == 0 ? "" : e.artist + "  \u00B7  ") + Downloads.status(e));
        h.sub.setTextColor(e.state == DownloadStore.FAILED ? 0xFFFF6B6B : 0xA6FFFFFF);
        if (h.meter != null) {
            float p = e.state == DownloadStore.QUEUED ? 0f : e.progress();
            ((LinearLayout.LayoutParams) h.barFill.getLayoutParams()).weight = p;
            ((LinearLayout.LayoutParams) h.meter.getChildAt(1).getLayoutParams()).weight = 1f - p;
            h.barFill.setBackgroundColor(e.state == DownloadStore.PAUSED ? 0x99FFFFFF : accent);
            h.meter.requestLayout();
        }
        boolean stopped = e.state == DownloadStore.PAUSED || e.state == DownloadStore.FAILED;
        h.btnA.setImageResource(stopped ? R.drawable.ic_play : R.drawable.ic_pause);
    }

    private void bindDone(final VH h, final DownloadStore.Entry e) {
        loadArt(h, e);
        h.title.setText(ColorUtil.clean(e.title));
        String dur = e.durationMs > 0 ? time(e.durationMs) + "  \u00B7  " : "";
        h.sub.setText((e.artist == null || e.artist.length() == 0 ? "" : e.artist + "  \u00B7  ") + dur + DownloadStore.size(e.bytes));
        h.sub.setTextColor(0xA6FFFFFF);
        h.btnA.setImageResource(R.drawable.ic_more_horiz);
        h.itemView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                List<Song> songs = new ArrayList<Song>();
                int at = 0;
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).type != T_DONE) continue;
                    if (rows.get(i).e == e) at = songs.size();
                    songs.add(rows.get(i).e.toSong());
                }
                hub.setShuffle(false);
                hub.playList(songs, at);
            }
        });
        View.OnClickListener more = new View.OnClickListener() {
            @Override public void onClick(View v) {
                Haptics.play(v, Haptics.Haptic.TAP);
                songMenu(v, e);
            }
        };
        h.btnA.setOnClickListener(more);
        h.itemView.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                Haptics.play(v, Haptics.Haptic.BUMP);
                songMenu(v, e);
                return true;
            }
        });
    }

    // ------------------------------------------------------------ actions

    private void playAll(boolean shuffle) {
        // Same order as the list on screen.
        List<Song> songs = new ArrayList<Song>();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).type == T_DONE) songs.add(rows.get(i).e.toSong());
        if (songs.isEmpty()) return;
        hub.setShuffle(shuffle);
        hub.playList(songs, shuffle ? (int) (Math.random() * songs.size()) : 0);
    }

    private void songMenu(View anchor, final DownloadStore.Entry e) {
        String[] labels = {"Play next", "Add to queue", "Delete download"};
        int[] icons = {R.drawable.ic_play_next, R.drawable.ic_add_queue, R.drawable.ic_trash};
        GlassMenu.show(act, anchor, labels, icons, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                if (i == 0) {
                    hub.addNext(e.toSong());
                    Notice.show(act, "Song will play next");
                } else if (i == 1) {
                    hub.addLast(e.toSong());
                    Notice.show(act, "Song added to queue");
                } else {
                    DialOriginalDialog.confirm(act, "Delete download?",
                            "\u201C" + e.title + "\u201D (" + DownloadStore.size(e.bytes) + ") will be removed from this device.",
                            "Delete", new Runnable() {
                                @Override public void run() {
                                    Downloads.delete(e.videoId);
                                    Notice.show(act, "Download deleted");
                                }
                            });
                }
            }
        });
    }

    private void pageMenu(View anchor) {
        final List<String> labels = new ArrayList<String>();
        final List<Integer> icons = new ArrayList<Integer>();
        final List<Integer> ids = new ArrayList<Integer>();
        boolean any = !DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED, DownloadStore.PAUSED, DownloadStore.FAILED).isEmpty();
        if (any) {
            boolean running = !DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED).isEmpty();
            labels.add(running ? "Pause all" : "Resume all");
            icons.add(Integer.valueOf(running ? R.drawable.ic_pause : R.drawable.ic_play));
            ids.add(Integer.valueOf(0));
        }
        labels.add("Clean up leftover files");
        icons.add(Integer.valueOf(R.drawable.ic_close));
        ids.add(Integer.valueOf(1));
        if (DownloadStore.doneCount() > 0) {
            labels.add("Delete all downloads");
            icons.add(Integer.valueOf(R.drawable.ic_trash));
            ids.add(Integer.valueOf(2));
        }
        int[] ic = new int[icons.size()];
        for (int i = 0; i < ic.length; i++) ic[i] = icons.get(i).intValue();
        GlassMenu.show(act, anchor, labels.toArray(new String[labels.size()]), ic, new GlassMenu.Pick() {
            @Override public void onPick(int i) {
                int id = ids.get(i).intValue();
                if (id == 0) {
                    if (!DownloadStore.inState(DownloadStore.ACTIVE, DownloadStore.QUEUED).isEmpty()) Downloads.pauseAll();
                    else Downloads.resumeAll();
                } else if (id == 1) {
                    long freed = DownloadStore.sweepOrphans(act);
                    Notice.show(act, freed > 0 ? "Freed " + DownloadStore.size(freed) : "Nothing to clean up");
                    refreshAll();
                } else {
                    confirmDeleteAll();
                }
            }
        });
    }

    private void confirmDeleteAll() {
        int n = DownloadStore.doneCount();
        DialOriginalDialog.confirm(act, "Delete all downloads?",
                n + (n == 1 ? " song" : " songs") + " (" + DownloadStore.size(DownloadStore.usedBytes()) + ") will be removed from this device.",
                "Delete all", new Runnable() {
                    @Override public void run() {
                        Downloads.deleteAll();
                        Notice.show(act, "Downloads deleted");
                    }
                });
    }

    // ------------------------------------------------------------ small views

    private int dp(float v) {
        return Math.round(v * d);
    }

    private static String time(long ms) {
        long s = ms / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    private TextView text(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        try {
            v.setTypeface(Fonts.of(act, bold ? 600 : 400));
        } catch (Throwable ignored) {
            v.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        return v;
    }

    private GradientDrawable rounded(int color, float rDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(rDp));
        return g;
    }

    private static void round(View v, final float rPx) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), rPx);
            }
        });
    }

    private TextView chip(String label, boolean on, View.OnClickListener click) {
        TextView t = text(label, 13, on ? 0xFFFFFFFF : 0xCCFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        t.setBackground(rounded(on ? ColorUtil.mix(accent, 0xFF000000, 0.35f) : 0x26FFFFFF, 16));
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView pill(String label, int icon, boolean filled) {
        TextView t = text(label, 16, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setCompoundDrawablePadding(dp(8));
        android.graphics.drawable.Drawable dr = act.getResources().getDrawable(icon).mutate();
        dr.setBounds(0, 0, dp(18), dp(18));
        dr.setColorFilter(0xFFFFFFFF, android.graphics.PorterDuff.Mode.SRC_IN);
        t.setCompoundDrawables(dr, null, null, null);
        t.setBackground(rounded(filled ? accent : 0x26FFFFFF, 22));
        return t;
    }

    private View glassButton(int icon, int sizeDp, View.OnClickListener click) {
        FrameLayout f = new FrameLayout(act);
        LiquidGlassSurface g = new LiquidGlassSurface(act);
        g.setGlass(sizeDp / 2f, 10f);
        g.setBackdropRoot(sceneRoot);
        f.addView(g, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(act);
        iv.setImageResource(icon);
        iv.setPadding(dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f), dp(sizeDp * 0.26f));
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        f.setOnClickListener(click);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return f;
    }
}
