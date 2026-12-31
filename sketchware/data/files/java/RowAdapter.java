package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class RowAdapter extends RecyclerView.Adapter<RowAdapter.VH> {

    public interface Host {
        void onRow(Item item, int position);

        void onMore(Item item, View anchor, int position);
    }

    private static final ViewOutlineProvider OVAL = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            outline.setOval(0, 0, view.getWidth(), view.getHeight());
        }
    };

    private final Context ctx;
    private final Host host;
    private final boolean queueMode;
    private final List<Item> items = new ArrayList<Item>();
    private long playingId = -1;
    private int playingPos = -1;
    private int accent = 0xFFFFFFFF;
    private Typeface rowRegular, rowMedium;

    public RowAdapter(Context ctx, boolean queueMode, Host host) {
        this.ctx = ctx;
        this.queueMode = queueMode;
        this.host = host;
        rowRegular = Fonts.of(ctx, 400);
        rowMedium = Fonts.of(ctx, 600);      // titleMedium
    }

    public void setItems(List<Item> list) {
        items.clear();
        items.addAll(list);
        notifyDataSetChanged();
    }

    public int size() {
        return items.size();
    }

    public List<Item> items() {
        return items;
    }

    public void setPlaying(long id, int pos) {
        if (id == playingId && pos == playingPos) return;
        playingId = id;
        playingPos = pos;
        notifyDataSetChanged();
    }

    public void setAccent(int color) {
        accent = color;
        notifyDataSetChanged();
    }

    @Override
    public VH onCreateViewHolder(ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(ctx).inflate(R.drawable.item_row, parent, false));
    }

    @Override
    public void onBindViewHolder(final VH h, int position) {
        final Item it = items.get(position);
        h.title.setText(it.title);
        String subText = it.sub;
        if (it.type == Item.SONG && it.art != null && it.art.remote && DownloadStore.isDone(it.art.videoId)) {
            // Small marker for a song saved on the device.
            subText = "\u2193 " + (subText == null ? "" : subText);
        }
        h.sub.setText(subText);
        boolean current = it.type == Item.SONG
                && (queueMode ? position == playingPos : it.art != null && it.art.id == playingId);
        h.title.setTextColor(current ? accent : 0xFFFFFFFF);
        h.itemView.setAlpha(it.type == Item.SONG && SpotifyApi.isUnresolved(it.art) ? 0.5f : 1f);
        h.more.setImageResource(queueMode ? R.drawable.ic_close : R.drawable.ic_more);
        h.more.setVisibility(it.type == Item.FAVS ? View.GONE : View.VISIBLE);
        h.art.setImageDrawable(null);
        h.art.setOutlineProvider(it.type == Item.ARTIST ? OVAL : ViewOutlineProvider.BACKGROUND);
        h.art.setTag(it);
        ArtLoader.shape(h.art, it.type == Item.SONG && it.art != null ? it.art.thumbUrl : null);
        if (it.art != null) {
            ArtLoader.load(ctx, it.art, ArtLoader.S_ROW, new ArtLoader.Callback() {
                @Override
                public void onArt(Bitmap b) {
                    if (b != null && h.art.getTag() == it) h.art.setImageBitmap(b);
                }
            });
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public class VH extends RecyclerView.ViewHolder {
        final ImageView art;
        final ImageView more;
        final TextView title;
        final TextView sub;

        VH(View v) {
            super(v);
            art = (ImageView) v.findViewById(R.id.row_art);
            more = (ImageView) v.findViewById(R.id.row_more);
            title = (TextView) v.findViewById(R.id.row_title);
            sub = (TextView) v.findViewById(R.id.row_sub);
            if (rowMedium != null) title.setTypeface(rowMedium);
            if (rowRegular != null) sub.setTypeface(rowRegular);
            v.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    int p = getAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) host.onRow(items.get(p), p);
                }
            });
            v.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View view) {
                    int p = getAdapterPosition();
                    if (p == RecyclerView.NO_POSITION) return false;
                    Haptics.play(view, Haptics.Haptic.BUMP);
                    GlassMenu.holdNext = true;
                    try { host.onMore(items.get(p), view, p); } finally { GlassMenu.holdNext = false; }
                    return true;
                }
            });
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    int p = getAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) { Haptics.play(view, Haptics.Haptic.TAP); host.onMore(items.get(p), more, p); }
                }
            });
        }
    }
}
