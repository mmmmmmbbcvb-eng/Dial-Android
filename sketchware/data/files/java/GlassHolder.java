package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.FrameLayout;

/**
 * A glass button or capsule: the pane first, its icon or label over it. While the glass records the page scene
 * the whole thing is left out, so a pane never finds its own icon behind it, which showed as a glow around it.
 */
public class GlassHolder extends FrameLayout {
    public GlassHolder(Context c) { super(c); }

    @Override protected void dispatchDraw(Canvas canvas) {
        if (LiquidGlassSurface.isRecordingScene()) return;
        super.dispatchDraw(canvas);
    }
}
