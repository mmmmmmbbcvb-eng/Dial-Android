package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** The A-Z strip down the right edge of the Songs, Artists and Albums lists: drag along it to jump. */
public class AlphaIndexView extends View {

    public interface OnLetter { void onLetter(char letter); }

    private static final String LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private OnLetter listener;
    private int last = -1;

    public AlphaIndexView(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        paint.setColor(0xFF8E8E93);
        paint.setTextSize(10 * density);
        paint.setTypeface(Fonts.of(c, 600));
        paint.setTextAlign(Paint.Align.CENTER);
    }

    public void setOnLetter(OnLetter l) { listener = l; }

    @Override protected void onDraw(Canvas canvas) {
        float h = getHeight() / (float) LETTERS.length();
        for (int i = 0; i < LETTERS.length(); i++) {
            float cy = h * i + h / 2f - (paint.ascent() + paint.descent()) / 2f;
            canvas.drawText(String.valueOf(LETTERS.charAt(i)), getWidth() / 2f, cy, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            getParent().requestDisallowInterceptTouchEvent(true);
            last = -1;
        }
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            int i = (int) (e.getY() / getHeight() * LETTERS.length());
            i = Math.max(0, Math.min(LETTERS.length() - 1, i));
            if (i != last) {
                last = i;
                Haptics.play(this, Haptics.Haptic.TICK);
                if (listener != null) listener.onLetter(LETTERS.charAt(i));
            }
        }
        return true;
    }
}
