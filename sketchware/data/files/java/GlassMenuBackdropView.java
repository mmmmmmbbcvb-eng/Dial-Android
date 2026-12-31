package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;

/** Live, dimmed glass-menu backdrop sampled from the same recorded page scene. */
public class GlassMenuBackdropView extends View {
    private GlassBackdropRegistry registry;
    private RenderNode menuNode;
    private static final float SAMPLE_SCALE = .33f;
    private boolean effectSet;
    private float blurDp = 10f;
    public GlassMenuBackdropView(Context c, View sourceRoot) {
        super(c);
        registry = GlassBackdropRegistry.obtain(sourceRoot);
        if (Build.VERSION.SDK_INT >= 29) menuNode = new RenderNode("DialGlassMenuBackdrop");
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
    }
    /** How far the page behind is blurred (the held menu: 14dp). */
    public void setBlurDp(float v) { if (v != blurDp) { blurDp = v; effectSet = false; invalidate(); } }
    private float dp(float x) { return x * getResources().getDisplayMetrics().density; }
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (registry != null) registry.setSurfaceActive(this,true);
    }
    @Override protected void onDetachedFromWindow() {
        if (registry != null) registry.setSurfaceActive(this,false);
        super.onDetachedFromWindow();
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (Build.VERSION.SDK_INT < 31 || registry == null || menuNode == null) {
            canvas.drawColor(0xCC000000); return;
        }
        if (!registry.hasScene()) { canvas.drawColor(0xCC000000); return; }
        int[] a = new int[2], b = new int[2];
        registry.getRootView().getLocationInWindow(a); getLocationInWindow(b);
        int sw=Math.max(2,(int)(getWidth()*SAMPLE_SCALE));
        int sh=Math.max(2,(int)(getHeight()*SAMPLE_SCALE));
        menuNode.setPosition(0,0,sw,sh);
        Canvas c = menuNode.beginRecording(sw,sh);
        c.save(); c.scale(SAMPLE_SCALE,SAMPLE_SCALE);
        c.translate(a[0]-b[0],a[1]-b[1]); registry.drawScene(c, 0f, 0f); c.restore();
        c.drawColor(0x52000000); // black 0.32 veil over the scene, then blurred
        menuNode.endRecording();
        if (!effectSet) {   // the effect doesn't depend on the size: build it once
            ColorMatrix cm=new ColorMatrix(); cm.setSaturation(.9f);
            RenderEffect sat=RenderEffect.createColorFilterEffect(new ColorMatrixColorFilter(cm));
            menuNode.setRenderEffect(RenderEffect.createBlurEffect(dp(blurDp)*SAMPLE_SCALE,dp(blurDp)*SAMPLE_SCALE,sat,Shader.TileMode.CLAMP));
            effectSet = true;
        }
        canvas.save(); canvas.scale(1f/SAMPLE_SCALE,1f/SAMPLE_SCALE);
        canvas.drawRenderNode(menuNode); canvas.restore();
    }
}
