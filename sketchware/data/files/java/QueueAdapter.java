package com.my.dial;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The queue's rows as the original draws them: a drag handle, the sleeve, title and artist, and a cross. */
public class QueueAdapter extends RecyclerView.Adapter<QueueAdapter.VH> {

    public interface Host {
        void onPlay(Song song);
        void onRemove(Song song);
        void onMove(Song song, int toPosition);
        void onDragStart(VH holder);
    }

    private final Context ctx;
    private final Host host;
    private final List<Song> songs = new ArrayList<Song>();
    private Typeface medium, regular;
    private int ink = 0xFFFFFFFF;

    public QueueAdapter(Context ctx, Host host) {
        this.ctx = ctx;
        this.host = host;
        medium = Fonts.of(ctx, 600);      // titleMedium
        regular = Fonts.of(ctx, 400);
    }

    public void setInk(int c) {
        if (c == ink) return;
        ink = c;
        notifyDataSetChanged();
    }

    public boolean sameAs(List<Song> other) {
        if (other.size() != songs.size()) return false;
        for (int i = 0; i < songs.size(); i++) if (songs.get(i) != other.get(i)) return false;
        return true;
    }

    public void setSongs(List<Song> list) {
        songs.clear();
        songs.addAll(list);
        notifyDataSetChanged();
    }

    public int size() { return songs.size(); }

    public Song at(int i) { return songs.get(i); }

    /** Local reorder while a row is being dragged; the hub is told once the finger lifts. */
    public void swap(int from, int to) {
        if (from < 0 || to < 0 || from >= songs.size() || to >= songs.size() || from == to) return;
        Song s = songs.remove(from);
        songs.add(to, s);
        notifyItemMoved(from, to);
    }

    public void removeLocal(int pos) {
        if (pos < 0 || pos >= songs.size()) return;
        songs.remove(pos);
        notifyItemRemoved(pos);
    }

    @Override public VH onCreateViewHolder(ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(ctx).inflate(R.drawable.queue_row, parent, false));
    }

    @Override public void onBindViewHolder(final VH h, int position) {
        final Song s = songs.get(position);
        h.title.setText(ColorUtil.clean(s.title));
        h.sub.setText(s.artist == null ? "" : s.artist);
        h.title.setTextColor(ink);
        h.sub.setTextColor((ink & 0x00FFFFFF) | 0xB3000000);
        h.handle.setColorFilter(ink);
        h.remove.setColorFilter(ink);
        h.art.setImageDrawable(null);
        h.art.setTag(s);
        ArtLoader.shape(h.art, s.thumbUrl);
        ArtLoader.load(ctx, s, ArtLoader.S_ROW, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (b != null && h.art.getTag() == s) h.art.setImageBitmap(b);
            }
        });
    }

    @Override public int getItemCount() { return songs.size(); }

    public class VH extends RecyclerView.ViewHolder {
        final ImageView art, handle, remove;
        final TextView title, sub;

        @SuppressLint("ClickableViewAccessibility")
        VH(View v) {
            super(v);
            art = (ImageView) v.findViewById(R.id.qrow_art);
            handle = (ImageView) v.findViewById(R.id.qrow_handle);
            remove = (ImageView) v.findViewById(R.id.qrow_remove);
            title = (TextView) v.findViewById(R.id.qrow_title);
            sub = (TextView) v.findViewById(R.id.qrow_sub);
            title.setTypeface(medium);
            sub.setTypeface(regular);
            handle.setAlpha(0.75f);
            remove.setAlpha(0.8f);
            v.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    int p = getAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) host.onPlay(songs.get(p));
                }
            });
            remove.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    int p = getAdapterPosition();
                    if (p != RecyclerView.NO_POSITION) { Haptics.play(view, Haptics.Haptic.TAP); host.onRemove(songs.get(p)); }
                }
            });
            handle.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View view, MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) host.onDragStart(VH.this);
                    return false;
                }
            });
        }
    }
}
