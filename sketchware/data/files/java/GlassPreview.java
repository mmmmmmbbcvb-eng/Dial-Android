package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** The sample pane of "Adjust Glass Effect": a glass pill over shapes with hard edges, so every change can be seen. */
public class GlassPreview extends FrameLayout {
    public GlassPreview(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        View art = new Art(c);
        addView(art, new LayoutParams(-1, -1));
        LiquidGlassSurface glass = new LiquidGlassSurface(c);
        glass.setGlass(32f, 0f);
        glass.setBackdropRoot(art);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(Math.round(220 * d), Math.round(64 * d), Gravity.CENTER);
        addView(glass, gp);
        TextView label = new TextView(c);
        label.setText("Preview");
        label.setTextColor(Color.WHITE);
        label.setTextSize(16);
        label.setTypeface(Fonts.of(c, 600));
        label.setGravity(Gravity.CENTER);
        addView(label, new FrameLayout.LayoutParams(gp));
    }

    private static final class Art extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;

        Art(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            paint.setShader(new LinearGradient(0, 0, w, h, 0xFF5B2A86, 0xFF0F4C75, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);
            paint.setColor(0xFFFF3D7F);
            canvas.drawCircle(w * 0.24f, h * 0.34f, 34 * d, paint);
            paint.setColor(0xFFFFC53D);
            canvas.drawCircle(w * 0.72f, h * 0.72f, 30 * d, paint);
            paint.setColor(0xFF2EE6A6);
            canvas.drawCircle(w * 0.62f, h * 0.18f, 16 * d, paint);
            paint.setColor(0xD9FFFFFF);
            for (int i = 0; i < 7; i++) {
                float x = w * (0.08f + i * 0.14f);
                canvas.drawRoundRect(x, h * 0.46f, x + 6 * d, h * 0.94f, 3 * d, 3 * d, paint);
            }
        }
    }
}
