package com.my.dial;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ImageView;

/** The Dial tile's own artwork with a 3dp edge frost that fades across 6dp. */
public class DialTileEdgeView extends View {
    private static final String EDGE =
        "uniform shader content; uniform float2 size; uniform float radius; uniform float blurBand; uniform float blur;"+
        "float sd(float2 p,float2 h,float r){float2 q=abs(p)-(h-float2(r));return length(max(q,0.0))+min(max(q.x,q.y),0.0)-r;}"+
        "half4 sampleIn(float2 p){return content.eval(clamp(p,float2(.5),size-float2(.5)));}"+
        "half4 main(float2 p){float2 h=size*.5;float inward=max(-sd(p-h,h,radius),0.0);if(inward>=blurBand)return sampleIn(p);"+
        "float t=1.0-clamp(inward/blurBand,0.0,1.0);float r=blur*t*t;if(r<.5)return sampleIn(p);"+
        "half4 s=sampleIn(p)*.2;for(int i=0;i<8;i++){float a=float(i)*.785398;float2 v=float2(cos(a),sin(a));"+
        "s+=sampleIn(p+v*r*.5)*.06;float2 w=float2(cos(a+.392699),sin(a+.392699));s+=sampleIn(p+w*r)*.04;}return s;}";
    /** How the dials' tiles are edged: a plain hairline, a bevelled rim that catches the light, or glass. */
    public static final int STYLE_NONE = 0, STYLE_EDGE = 1, STYLE_GLASS = 2;
    public static int style = STYLE_GLASS;
    private LinearGradient rimShader, sheenShader;
    private static int accent;
    private static final java.util.WeakHashMap<DialTileEdgeView,Boolean> TILES=new java.util.WeakHashMap<DialTileEdgeView,Boolean>();
    /** The app's colour, laid faintly into the Edge and Glass rims (0 for none). */
    static int accentColor(){return accent;}
    public static void setAccent(int c){if(c==accent)return;accent=c;for(DialTileEdgeView v:TILES.keySet())if(v!=null)v.invalidate();}
    private int shaderH;
    private ImageView art;
    private RenderNode node;
    private RuntimeShader shader;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassShaders.Rim rim=new GlassShaders.Rim();
    private final Path tagPath=new Path();
    private final Path playPath=new Path();
    /** The mix tag in the tile's top left corner (the Mixes dial): off, or the ground it is drawn on. */
    private boolean tagOn;
    /** Spotify's mark on the tag, rather than YouTube Music's. */
    private boolean tagSpotify;
    private int tagGround;
    private ValueAnimator tagAnim;
    private static final int TAG_UNREAD=0xFF26262B;
    public DialTileEdgeView(Context c){super(c);init();}
    public DialTileEdgeView(Context c,AttributeSet a){super(c,a);init();}
    private void init(){TILES.put(this,Boolean.TRUE);setWillNotDraw(false);if(Build.VERSION.SDK_INT>=29)node=new RenderNode("DialTileArtwork");setLayerType(View.LAYER_TYPE_HARDWARE,null);}
    public void setArtView(ImageView v){art=v;invalidate();}
    private float dp(float x){return x*getResources().getDisplayMetrics().density;}
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(LiquidGlassSurface.isRecordingScene())return;
        int w=getWidth(),h=getHeight();
        if(w<=0||h<=0)return;
        if(style!=STYLE_GLASS){drawTag(canvas);drawRim(canvas);if(style==STYLE_EDGE)drawGlow(canvas,w,h);return;}   // the page-scene copy is software: a RenderNode can't be drawn there, and recording one per tile was wasted work
        if(Build.VERSION.SDK_INT>=33&&art!=null&&node!=null){
            try{
                node.setPosition(0,0,w,h);
                Canvas c=node.beginRecording(w,h);art.draw(c);node.endRecording();
                if(shader==null)shader=new RuntimeShader(EDGE);
                shader.setFloatUniform("size",w,h);
                shader.setFloatUniform("radius",dp(10));
                shader.setFloatUniform("blurBand",dp(6));
                shader.setFloatUniform("blur",dp(3));
                node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"content"));
                canvas.drawRenderNode(node);
            }catch(Throwable ignored){}
        }
        drawGlow(canvas,w,h);
        drawTag(canvas);
        // The original's glass tile: the art frosted at the rim, then the angled light (1dp, white at half) and a
        // 0.5dp hairline (white at 10%) on top, so they stay crisp.
        rim.draw(canvas,0f,0f,w,h,dp(10),getResources().getDisplayMetrics().density,1f,128);
        paint.setShader(null);paint.setBlendMode(null);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(.5f));paint.setColor(0x1AFFFFFF);
        canvas.drawRoundRect(dp(.25f),dp(.25f),w-dp(.25f),h-dp(.25f),dp(10),dp(10),paint);
    }

    /** 14 thin rings reaching 10dp in from the edge, strongest at the edge (alpha .16) and eased out to nothing. */
    private void drawGlow(Canvas canvas,int w,int h){
        if(accent==0)return;
        float step=dp(10)/14f;
        paint.setShader(null);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(step);
        for(int i=0;i<14;i++){
            float in=step*(i+.5f),t=i/13f;
            paint.setColor((accent&0x00FFFFFF)|(Math.round(255f*.16f*(1f-t)*(1f-t))<<24));
            canvas.drawRoundRect(in,in,w-in,h-in,dp(10),dp(10),paint);
        }
    }

    // ---- the mix tag ----------------------------------------------------------------------------------------

    /**
     * Turns the Mixes dial's tag on or off. [cover] is the tile's own cover as an ARGB (0 while it is still being
     * read): the tag's ground is a dark colour of it, settling into it over 260ms when it was not known yet.
     */
    public void setMixTag(boolean on,int cover){setMixTag(on,cover,false);}

    public void setMixTag(boolean on,int cover,boolean spotify){
        if(tagAnim!=null){tagAnim.cancel();tagAnim=null;}
        tagOn=on;
        tagSpotify=spotify;
        if(!on){tagGround=0;invalidate();return;}
        final int to=cover==0?TAG_UNREAD:mixTagGround(cover);
        if(tagGround==0){tagGround=to;invalidate();return;}
        if(tagGround==to){invalidate();return;}
        final int from=tagGround;
        tagAnim=ValueAnimator.ofFloat(0f,1f);
        tagAnim.setDuration(260);
        tagAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener(){
            @Override public void onAnimationUpdate(ValueAnimator a){
                tagGround=(Integer)new ArgbEvaluator().evaluate((Float)a.getAnimatedValue(),from,to);
                invalidate();
            }
        });
        tagAnim.start();
    }

    /** The tag's ground: the cover's hue held dark (lightness .18 to .32), no more than 60% saturated, darkened until white reads on it. */
    static int mixTagGround(int cover){
        float[] hsl=new float[3];
        toHsl(cover,hsl);
        hsl[1]=Math.max(0f,Math.min(.6f,hsl[1]));
        hsl[2]=Math.max(.18f,Math.min(.32f,hsl[2]));
        int g=fromHsl(hsl);
        while(whiteContrast(g)<4.5&&hsl[2]>.18f){
            hsl[2]=Math.max(.18f,hsl[2]-.02f);
            g=fromHsl(hsl);
        }
        return g|0xFF000000;
    }

    private static double lin(int v){double s=v/255.0;return s<=0.03928?s/12.92:Math.pow((s+0.055)/1.055,2.4);}
    private static double whiteContrast(int c){
        double l=0.2126*lin(Color.red(c))+0.7152*lin(Color.green(c))+0.0722*lin(Color.blue(c));
        return 1.05/(l+0.05);
    }
    private static void toHsl(int c,float[] o){
        float r=Color.red(c)/255f,g=Color.green(c)/255f,b=Color.blue(c)/255f;
        float max=Math.max(r,Math.max(g,b)),min=Math.min(r,Math.min(g,b));
        float l=(max+min)/2f,d=max-min,h,s;
        if(d==0f){h=0f;s=0f;}
        else{
            s=d/(1f-Math.abs(2f*l-1f));
            if(max==r)h=((g-b)/d)%6f;else if(max==g)h=(b-r)/d+2f;else h=(r-g)/d+4f;
            h*=60f;if(h<0f)h+=360f;
        }
        o[0]=h;o[1]=s;o[2]=l;
    }
    private static int fromHsl(float[] hsl){
        float h=hsl[0],s=hsl[1],l=hsl[2];
        float c=(1f-Math.abs(2f*l-1f))*s,x=c*(1f-Math.abs((h/60f)%2f-1f)),m=l-c/2f;
        float r,g,b;
        switch((int)(h/60f)%6){
            case 0:r=c;g=x;b=0;break;
            case 1:r=x;g=c;b=0;break;
            case 2:r=0;g=c;b=x;break;
            case 3:r=0;g=x;b=c;break;
            case 4:r=x;g=0;b=c;break;
            default:r=c;g=0;b=x;break;
        }
        return Color.rgb(Math.round((r+m)*255f),Math.round((g+m)*255f),Math.round((b+m)*255f));
    }

    /** 24dp, flush in the top left corner (the tile's own clip rounds it), its inner corner rounded 10dp: YouTube Music's ring with the play triangle, white. */
    private void drawTag(Canvas canvas){
        if(!tagOn)return;
        float s=dp(24),u=s/24f,rad=dp(10);
        tagPath.reset();
        tagPath.addRoundRect(0f,0f,s,s,new float[]{0,0,0,0,rad,rad,0,0},Path.Direction.CW);
        paint.setShader(null);paint.setBlendMode(null);
        paint.setStyle(Paint.Style.FILL);paint.setColor(tagGround==0?TAG_UNREAD:tagGround);
        canvas.drawPath(tagPath,paint);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        if(tagSpotify){
            // Spotify's three bowed lines, widest and heaviest on top.
            paint.setStrokeCap(Paint.Cap.ROUND);
            wave(canvas,u,5.4f,9.0f,5.6f,18.6f,10.2f,2.3f);
            wave(canvas,u,6.3f,12.7f,9.9f,17.4f,13.7f,2.0f);
            wave(canvas,u,7.2f,16.1f,13.9f,16.2f,16.9f,1.7f);
            paint.setStrokeCap(Paint.Cap.BUTT);
            return;
        }
        paint.setStrokeWidth(1.5f*u);
        canvas.drawCircle(s/2f,s/2f,6.6f*u,paint);
        playPath.reset();
        playPath.moveTo(10.1f*u,8.6f*u);playPath.lineTo(15.4f*u,12f*u);playPath.lineTo(10.1f*u,15.4f*u);playPath.close();
        paint.setStyle(Paint.Style.FILL);
        canvas.drawPath(playPath,paint);
    }

    private void wave(Canvas canvas,float u,float fromX,float fromY,float bowY,float toX,float toY,float width){
        playPath.reset();
        playPath.moveTo(fromX*u,fromY*u);
        playPath.quadTo(12f*u,bowY*u,toX*u,toY*u);
        paint.setStrokeWidth(width*u);
        canvas.drawPath(playPath,paint);
    }

    /** The two plainer edges: the thumbnail hairline, or a 1.5dp rim bright along the top, fading down, with a soft sheen inside it. */
    private void drawRim(Canvas canvas){
        int w=getWidth(),h=getHeight();
        if(w<=0||h<=0)return;
        float r=dp(10);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        if(style==STYLE_EDGE){
            if(rimShader==null||shaderH!=h){
                rimShader=new LinearGradient(0,0,0,h,new int[]{0x8CFFFFFF,0x38FFFFFF,0x12FFFFFF,0x0DFFFFFF,0x29FFFFFF},new float[]{0f,.18f,.5f,.85f,1f},Shader.TileMode.CLAMP);
                sheenShader=new LinearGradient(0,0,0,h*.12f,0x1AFFFFFF,0x00FFFFFF,Shader.TileMode.CLAMP);
                shaderH=h;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(sheenShader);
            canvas.drawRect(0,0,w,h*.12f,paint);
            float rw=dp(1.5f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(rw);
            paint.setShader(rimShader);
            canvas.drawRoundRect(rw/2f,rw/2f,w-rw/2f,h-rw/2f,r,r,paint);
            paint.setShader(null);
        }else{
            paint.setStrokeWidth(dp(1));
            paint.setColor(0x1FFFFFFF);
            canvas.drawRoundRect(dp(.5f),dp(.5f),w-dp(.5f),h-dp(.5f),r,r,paint);
        }
    }
    @Override protected void onDetachedFromWindow(){shader=null;rim.release();if(tagAnim!=null){tagAnim.cancel();tagAnim=null;}super.onDetachedFromWindow();}
}
