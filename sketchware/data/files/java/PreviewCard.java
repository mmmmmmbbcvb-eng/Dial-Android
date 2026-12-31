package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The card on Home that opens Preview: the last song's cover behind its name and a play disc. */
public class PreviewCard extends FrameLayout {
    private final ImageView cover;
    private final float d;
    private Song shown;

    public PreviewCard(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(22));
            }
        });
        setContentDescription("Preview");
        setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

        View base = new View(c);
        base.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF4B3590, 0xFF1C1430}));
        addView(base, new LayoutParams(-1, -1));
        cover = new ImageView(c);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(cover, new LayoutParams(-1, -1));
        View shade = new View(c);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x22000000, 0xCC000000}));
        addView(shade, new LayoutParams(-1, -1));

        LinearLayout words = new LinearLayout(c);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(label("Preview", 24, 700, Color.WHITE));
        words.addView(label("Previews picked from your listening", 13, 400, 0xCCFFFFFF));
        LayoutParams wl = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        wl.setMargins(dp(18), 0, dp(78), dp(16));
        addView(words, wl);

        ImageView play = new ImageView(c);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(0xFFFFFFFF);
        play.setBackground(disc);
        play.setImageResource(R.drawable.ic_play);
        play.setColorFilter(0xFF000000);
        play.setPadding(dp(12), dp(12), dp(12), dp(12));
        LayoutParams pl = new LayoutParams(dp(46), dp(46), Gravity.BOTTOM | Gravity.RIGHT);
        pl.setMargins(0, 0, dp(16), dp(16));
        addView(play, pl);
    }

    private int dp(float v) { return Math.round(v * d); }

    private TextView label(String s, float sp, int weight, int color) {
        TextView t = new TextView(getContext());
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(getContext(), weight));
        return t;
    }

    /** The cover behind the words: that of the song last played. */
    public void setSong(final Song s) {
        if (s == shown) return;
        shown = s;
        cover.setImageDrawable(null);
        if (s == null) return;
        ArtLoader.load(getContext(), s, 720, new ArtLoader.Callback() {
            @Override public void onArt(Bitmap b) {
                if (shown == s && b != null) cover.setImageBitmap(b);
            }
        });
    }
}
