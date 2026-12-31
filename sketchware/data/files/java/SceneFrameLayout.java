package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/**
 * The page root. It draws exactly like a FrameLayout, except while the glass is recording the page scene:
 * then the bottom bar (the nav pill, the mini player and the search button, which are glass themselves) is
 * left out. The original samples only the pages behind its bars; with the bar in the scene, every tab icon
 * and label was blurred into a ghost behind the glass that carries it, and that was the glow.
 */
public class SceneFrameLayout extends FrameLayout {
    public SceneFrameLayout(Context c) { super(c); }
    public SceneFrameLayout(Context c, AttributeSet a) { super(c, a); }
    public SceneFrameLayout(Context c, AttributeSet a, int s) { super(c, a, s); }

    @Override protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
        if (LiquidGlassSurface.isRecordingScene()) {
            if (child.getId() == R.id.bottom_bar) return false;
            // The player on its way up or down is left out too, or the mini player and the nav bar keep a picture of
            // its bright sleeve and flash white when it closes. Standing fully open it stays in, for the menus over it.
            if (child.getId() == R.id.player_layer && child.getTranslationY() > 0.5f) return false;
        }
        return super.drawChild(canvas, child, drawingTime);
    }
}
