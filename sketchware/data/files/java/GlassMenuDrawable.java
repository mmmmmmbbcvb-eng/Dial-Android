package com.my.dial;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Transparent glass card finish; live blur is supplied by LiquidGlassSurface/GlassMenuBackdropView. */
public class GlassMenuDrawable extends Drawable {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private final float hairline;
    private final boolean dark;
    public GlassMenuDrawable(Context c,float radiusDp,boolean dark){
        float d=c.getResources().getDisplayMetrics().density;
        this.radius=radiusDp*d; this.hairline=.5f*d; this.dark=dark;
    }
    @Override public void draw(Canvas c){
        RectF r=new RectF(getBounds());
        p.setStyle(Paint.Style.FILL);p.setColor(GlassStyle.effective() == GlassStyle.SOLID ? (dark ? GlassStyle.DARK_SURFACE : GlassStyle.LIGHT_SURFACE) : GlassFill.menuFill(dark));c.drawRoundRect(r,radius,radius,p);
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(hairline);p.setColor(GlassStyle.edge(dark));
        c.drawRoundRect(new RectF(r.left+.25f,r.top+.25f,r.right-.25f,r.bottom-.25f),radius,radius,p);
    }
    @Override public void setAlpha(int a){}
    @Override public void setColorFilter(android.graphics.ColorFilter f){}
    @Override public int getOpacity(){return android.graphics.PixelFormat.TRANSLUCENT;}
}
