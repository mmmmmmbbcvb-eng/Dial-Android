package com.my.dial;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.util.AttributeSet;
import android.view.View;

/** One morphing Play/Pause glyph, using the original 960-unit control geometry. */
public class PlayPauseGlyphView extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path=new Path();
    private float progress=0f;
    private int tint=Color.WHITE;
    private ValueAnimator animator;
    private static final float[][][] PLAY={{{320,233},{522.5f,356.5f},{522.5f,603.5f},{320,727}},{{522.5f,356.5f},{705,467.8f},{705,492.2f},{522.5f,603.5f}}};
    private static final float[][][] PAUSE={{{285,240},{445,240},{445,720},{285,720}},{{515,240},{675,240},{675,720},{515,720}}};
    private static final float[][] PLAY_R={{40,0,0,40},{0,14,14,0}};
    public PlayPauseGlyphView(Context c){super(c);init();}
    public PlayPauseGlyphView(Context c,AttributeSet a){super(c,a);init();}
    private void init(){paint.setColor(tint);paint.setStyle(Paint.Style.FILL);setLayerType(View.LAYER_TYPE_HARDWARE,null);}
    public void setTint(int color){tint=color;paint.setColor(color);invalidate();}
    public void setPlaying(boolean playing){
        float target=playing?1f:0f;
        if(animator!=null) animator.cancel();
        animator=ValueAnimator.ofFloat(progress,target);
        animator.setDuration(260);
        animator.setInterpolator(new android.view.animation.PathInterpolator(.2f,0f,.2f,1f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
            @Override public void onAnimationUpdate(ValueAnimator a){progress=((Float)a.getAnimatedValue()).floatValue();invalidate();}
        });
        animator.start();
    }
    private static float lerp(float a,float b,float t){return a+(b-a)*t;}
    private void roundedPoly(Canvas c,float[][] pts,float[] radii,float scale,float dx,float dy){
        PointF[] p=new PointF[4];for(int i=0;i<4;i++)p[i]=new PointF(dx+pts[i][0]*scale,dy+pts[i][1]*scale);
        path.reset();
        for(int i=0;i<4;i++){
            PointF prev=p[(i+3)%4], here=p[i], next=p[(i+1)%4];
            float ax=prev.x-here.x,ay=prev.y-here.y,bx=next.x-here.x,by=next.y-here.y;
            float la=(float)Math.hypot(ax,ay),lb=(float)Math.hypot(bx,by);
            float r=Math.min(radii[i]*scale,Math.min(la*.5f,lb*.5f));
            if(r<=.01f){if(i==0)path.moveTo(here.x,here.y);else path.lineTo(here.x,here.y);continue;}
            float x1=here.x+ax*r/la,y1=here.y+ay*r/la,x2=here.x+bx*r/lb,y2=here.y+by*r/lb;
            if(i==0)path.moveTo(x1,y1);else path.lineTo(x1,y1);
            path.quadTo(here.x,here.y,x2,y2);
        }
        path.close();c.drawPath(path,paint);
    }
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        float aw=getWidth()-getPaddingLeft()-getPaddingRight();
        float ah=getHeight()-getPaddingTop()-getPaddingBottom();
        float s=Math.min(aw,ah)/960f;
        float dx=getPaddingLeft()+(aw-960*s)/2f,dy=getPaddingTop()+(ah-960*s)/2f;
        for(int h=0;h<2;h++){
            float[][] pts=new float[4][2];float[] r=new float[4];
            for(int i=0;i<4;i++){pts[i][0]=lerp(PLAY[h][i][0],PAUSE[h][i][0],progress);pts[i][1]=lerp(PLAY[h][i][1],PAUSE[h][i][1],progress);r[i]=lerp(PLAY_R[h][i],80,progress);}
            roundedPoly(c,pts,r,s,dx,dy);
        }
    }
}
