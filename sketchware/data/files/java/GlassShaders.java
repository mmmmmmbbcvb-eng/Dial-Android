package com.my.dial;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RuntimeShader;
import android.os.Build;

/** AGSL sources ported from Dial's backdrop library (Lens.kt / Shaders.kt), plus the glass rim painter. */
final class GlassShaders {
    private GlassShaders() {}

    /** Lens refraction with optional depth effect and chromatic aberration. */
    static final String LENS =
        "uniform shader content; uniform float2 size; uniform float4 cornerRadii;"+
        "uniform float refractionHeight; uniform float refractionAmount; uniform float depthEffect; uniform float chromaticAberration;"+
        "float radiusAt(float2 p,float4 r){if(p.x>=0.0){if(p.y<=0.0)return r.y;else return r.z;}else{if(p.y<=0.0)return r.x;else return r.w;}}"+
        "float sd(float2 p,float2 h,float r){float2 q=abs(p)-(h-float2(r));float outside=length(max(q,0.0))-r;float inside=min(max(q.x,q.y),0.0);return outside+inside;}"+
        "float2 gradSd(float2 p,float2 h,float r){float2 q=abs(p)-(h-float2(r));if(q.x>=0.0||q.y>=0.0)return sign(p)*normalize(max(q,0.0));float gx=step(q.y,q.x);return sign(p)*float2(gx,1.0-gx);}"+
        "float circleMap(float x){return 1.0-sqrt(1.0-x*x);}"+
        "half4 main(float2 coord){float2 h=size*0.5;float2 q=coord-h;float radius=radiusAt(q,cornerRadii);"+
        "float d0=sd(q,h,radius);if(-d0>=refractionHeight)return content.eval(coord);d0=min(d0,0.0);"+
        "float d=circleMap(1.0-(-d0)/refractionHeight)*refractionAmount;float gr=min(radius*1.5,min(h.x,h.y));"+
        "float2 g=normalize(gradSd(q,h,gr)+depthEffect*normalize(q+float2(0.0001)));float2 refracted=coord+d*g;"+
        "float dispersion=chromaticAberration*((q.x*q.y)/(h.x*h.y));float2 ab=d*g*dispersion;half4 color=half4(0.0);"+
        "half4 red=content.eval(refracted+ab);color.r+=red.r/3.5;color.a+=red.a/7.0;"+
        "half4 orange=content.eval(refracted+ab*(2.0/3.0));color.r+=orange.r/3.5;color.g+=orange.g/7.0;color.a+=orange.a/7.0;"+
        "half4 yellow=content.eval(refracted+ab*(1.0/3.0));color.r+=yellow.r/3.5;color.g+=yellow.g/3.5;color.a+=yellow.a/7.0;"+
        "half4 green=content.eval(refracted);color.g+=green.g/3.5;color.a+=green.a/7.0;"+
        "half4 cyan=content.eval(refracted-ab*(1.0/3.0));color.g+=cyan.g/3.5;color.b+=cyan.b/3.0;color.a+=cyan.a/7.0;"+
        "half4 blue=content.eval(refracted-ab*(2.0/3.0));color.b+=blue.b/3.0;color.a+=blue.a/7.0;"+
        "half4 purple=content.eval(refracted-ab);color.r+=purple.r/7.0;color.b+=purple.b/3.0;color.a+=purple.a/7.0;return color;}";

    /**
     * The same lens with the chromatic-aberration fan cut away. Both glass panes and the pill pass
     * aberration 0, which made the full shader read the backdrop seven times at the same point for
     * every pixel. One read gives the identical picture.
     */
    static final String LENS_FAST = LENS.substring(0, LENS.indexOf("float dispersion")) + "return content.eval(refracted);}";

    /** The full lens with its chromatic-aberration fan: the selection pill's and the segmented thumb's (lens(chromaticAberration = true)). */
    static RuntimeShader newLensAberration() {
        try { return new RuntimeShader(LENS); }
        catch (Throwable t) { return null; }
    }

    /** The lens shader: the one-read version, or the full one if the device's compiler refuses it. */
    static RuntimeShader newLens() {
        try { return new RuntimeShader(LENS_FAST); }
        catch (Throwable t) { return new RuntimeShader(LENS); }
    }

    /**
     * The default (clear) glass of the original app: Dial's ClearLiquidGlass AGSL shader, ported 1:1.
     * It does the lens lip, the fold brightening, the caustic (light theme) and the edge light itself,
     * so no extra rim / highlight is drawn on top of it.
     */
    static final String CLEAR =
        "uniform shader content;\n"+
        "\n"+
        "uniform float2 size;\n"+
        "uniform float2 offset;\n"+
        "uniform float4 cornerRadii;\n"+
        "uniform float unit;\n"+
        "uniform float dark;\n"+
        "uniform float caustic;\n"+
        "uniform float tilt;\n"+
        "uniform float2 arcScale;\n"+
        "uniform float lens;\n"+
        "\n"+
        "float radiusAt(float2 p, float4 radii) {\n"+
        "    if (p.x >= 0.0) {\n"+
        "        if (p.y <= 0.0) return radii.y;\n"+
        "        return radii.z;\n"+
        "    }\n"+
        "    if (p.y <= 0.0) return radii.x;\n"+
        "    return radii.w;\n"+
        "}\n"+
        "\n"+
        "float sdRoundedRect(float2 p, float2 hs, float r) {\n"+
        "    float2 c = abs(p) - (hs - float2(r));\n"+
        "    return length(max(c, 0.0)) - r + min(max(c.x, c.y), 0.0);\n"+
        "}\n"+
        "\n"+
        "// Outward normal of the rounded rectangle at p.\n"+
        "float2 normalAt(float2 p, float2 hs, float r) {\n"+
        "    float2 c = abs(p) - (hs - float2(r));\n"+
        "    float2 sg = float2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);\n"+
        "    if (c.x >= 0.0 && c.y >= 0.0) return sg * normalize(c + float2(1e-4));\n"+
        "    if (c.x >= c.y) return float2(sg.x, 0.0);\n"+
        "    return float2(0.0, sg.y);\n"+
        "}\n"+
        "\n"+
        "// How far inwards the glass samples, in corner radii, at q = 1 - depth / R.\n"+
        "// Centre 1:1 up to q = 0.61, a soft S-step to 0.49 R, then a steep lip that\n"+
        "// pulls content from deep inside out to the rim, softly capped.\n"+
        "float refrProfile(float q) {\n"+
        "    float u = clamp((q - 0.61) / 0.39, 0.0, 1.0);\n"+
        "    float v = clamp((q - 0.7) / 0.3, 0.0, 1.0);\n"+
        "    float v2 = v * v;\n"+
        "    float d = 0.49 * u * u * (3.0 - 2.0 * u) + 10.0 * v2 * v2 * v;\n"+
        "    if (q <= 1e-6 || d <= 0.0) return 0.0;\n"+
        "    float cap = q * 1.5;\n"+
        "    float x = d / cap;\n"+
        "    float x2 = x * x;\n"+
        "    return cap * x / sqrt(sqrt(1.0 + x2 * x2));\n"+
        "}\n"+
        "\n"+
        "float3 saturateRgb(float3 c, float k) {\n"+
        "    float l = dot(c, float3(0.2126, 0.7152, 0.0722));\n"+
        "    return float3(l) + (c - float3(l)) * k;\n"+
        "}\n"+
        "\n"+
        "float radialStop(float t) {\n"+
        "    // 0.58 at 0, 0.42 at 35%, 0.18 at 62%, 0 at 85%.\n"+
        "    if (t < 0.35) return mix(0.58, 0.42, t / 0.35);\n"+
        "    if (t < 0.62) return mix(0.42, 0.18, (t - 0.35) / 0.27);\n"+
        "    if (t < 0.85) return mix(0.18, 0.0, (t - 0.62) / 0.23);\n"+
        "    return 0.0;\n"+
        "}\n"+
        "\n"+
        "half4 main(float2 coord) {\n"+
        "    float2 hs = size * 0.5;\n"+
        "    float2 p = coord + offset - hs;\n"+
        "    float r = min(radiusAt(p, cornerRadii), min(hs.x, hs.y));\n"+
        "    // The lens is as thick all the way round: from the largest corner, not the\n"+
        "    // corner of the quadrant (a sheet's round top and square bottom share one lens).\n"+
        "    float rBig = max(max(cornerRadii.x, cornerRadii.y), max(cornerRadii.z, cornerRadii.w));\n"+
        "    float rs = max(min(rBig, min(hs.x, hs.y)), 1.0);\n"+
        "    float depth = max(-sdRoundedRect(p, hs, r), 0.0);\n"+
        "\n"+
        "    // Refraction.\n"+
        "    float2 samplePos = coord;\n"+
        "    float q = 1.0 - depth / rs;\n"+
        "    if (q > 0.0) {\n"+
        "        float pr = refrProfile(q) * rs * lens;\n"+
        "        samplePos -= normalAt(p, hs, r) * pr;\n"+
        "        if (size.x >= size.y) {\n"+
        "            float run = max(hs.x - r, 1.0);\n"+
        "            samplePos.x -= tilt * pr * clamp(p.x / run, -1.0, 1.0);\n"+
        "        } else {\n"+
        "            float run = max(hs.y - r, 1.0);\n"+
        "            samplePos.y -= tilt * pr * clamp(p.y / run, -1.0, 1.0);\n"+
        "        }\n"+
        "    }\n"+
        "    half4 c4 = content.eval(samplePos);\n"+
        "    float3 c = float3(c4.rgb);\n"+
        "    float a = float(c4.a);\n"+
        "\n"+
        "    // Caustic: light bundled under the lens, a soft ring of the outline\n"+
        "    // shrunk to 86% and dropped 12 units, strongest top right and bottom left.\n"+
        "    // It sits behind the glass, so it is looked up where the glass samples.\n"+
        "    float light = (1.0 - dark) * caustic;\n"+
        "    if (light > 0.0) {\n"+
        "        float2 sp = samplePos + offset - hs;\n"+
        "        float2 pc = (sp - float2(0.0, 12.0 * unit)) / 0.86;\n"+
        "        float rc = min(radiusAt(pc, cornerRadii), min(hs.x, hs.y));\n"+
        "        float sdc = sdRoundedRect(pc, hs, rc) * 0.86;\n"+
        "        float x = (sdc + 4.5 * unit) / (11.0 * unit);\n"+
        "        float ring = 0.36 * exp(-0.5 * x * x);\n"+
        "        float2 uv = (sp + hs) / size;\n"+
        "        float t1 = length((uv - float2(0.78, 0.0)) / float2(0.7, 1.2));\n"+
        "        float t2 = length((uv - float2(0.22, 1.0)) / float2(0.7, 1.2));\n"+
        "        float mask = min(1.0, 0.4 + radialStop(t1) + radialStop(t2));\n"+
        "        c = mix(c, float3(a), clamp(0.7 * light * mask * ring, 0.0, 1.0));\n"+
        "    }\n"+
        "\n"+
        "    // The fold: brighten and saturate the whole folding band.\n"+
        "    float fold = clamp(1.0 - depth / (0.39 * rs), 0.0, 1.0);\n"+
        "    c = mix(c, saturateRgb(c * 1.08, 1.3), fold);\n"+
        "\n"+
        "    // Edge light: a thin ring, lit at the caps (top right, bottom left) and\n"+
        "    // darker elsewhere, then an additive reflection on the lit caps.\n"+
        "    float rimW = 0.7 * 1.3 * unit;\n"+
        "    float rimFade = 2.0 * 1.3 * unit;\n"+
        "    float edge = clamp((rimFade - depth) / max(rimFade - rimW, 1e-3), 0.0, 1.0);\n"+
        "    if (edge > 0.0) {\n"+
        "        float n = atan(p.x * arcScale.x, -p.y * arcScale.y);\n"+
        "        float glint = 0.5 + 0.5 * cos(2.0 * (n - 0.7853982));\n"+
        "        float glintExp = 1.35 + 0.1 * dark;\n"+
        "        float glintSat = 3.1 - 1.1 * dark;\n"+
        "        float rimExp = 0.84 + 0.41 * dark;\n"+
        "        float rimSat = 2.2 - 0.9 * dark;\n"+
        "        c = mix(c, saturateRgb(c * glintExp, glintSat), edge * glint);\n"+
        "        c = mix(c, saturateRgb(c * rimExp, rimSat), edge * (1.0 - glint));\n"+
        "        float spec = 0.13 + 0.25 * dark;\n"+
        "        c = mix(c, float3(a), spec * edge * glint);\n"+
        "    }\n"+
        "\n"+
        "    c = clamp(c, 0.0, a);\n"+
        "    return half4(half3(c), half(a));\n"+
        "}\n";

    /** The clear-glass shader. Null when this device's AGSL compiler refuses it (the pane then draws plain blurred glass). */
    static RuntimeShader newClear() {
        try { return new RuntimeShader(CLEAR); }
        catch (Throwable t) { return null; }
    }

    /** Angled hairline light that runs round a glass edge. */
    static final String HIGHLIGHT =
        "uniform float2 size; uniform float4 cornerRadii; layout(color) uniform half4 color; uniform float angle; uniform float falloff;"+
        "float radiusAt(float2 p,float4 r){if(p.x>=0.0){if(p.y<=0.0)return r.y;return r.z;}if(p.y<=0.0)return r.x;return r.w;}"+
        "float2 grad(float2 p,float2 h,float r){float2 q=abs(p)-(h-float2(r));if(q.x>=0.0||q.y>=0.0)return sign(p)*normalize(max(q,0.0));float gx=step(q.y,q.x);return sign(p)*float2(gx,1.0-gx);}"+
        "half4 main(float2 p){float2 h=size*.5;float2 q=p-h;float r=radiusAt(p,cornerRadii);float2 n=grad(q,h,min(r*1.5,min(h.x,h.y)));float d=dot(n,float2(cos(angle),sin(angle)));return color*pow(abs(d),falloff);}";

    /**
     * The light round a glass edge, as the original draws it: a stroke clipped to the inside of the
     * shape, lit by the angled highlight shader and added onto the glass (blend Plus).
     */
    static final class Rim {
        private RuntimeShader shader;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private android.graphics.BlurMaskFilter blur;
        private float blurPx = -1f;

        void draw(Canvas c, float l, float t, float r, float b, float radius, float density, float widthDp, int alpha255) {
            float w = r - l, h = b - t;
            if (w < 2f || h < 2f || alpha255 <= 0) return;
            // A software canvas (a ripple's mask, a picture of a page) cannot run the rim's shader: it throws.
            if (!c.isHardwareAccelerated()) return;
            float strokePx = (float) Math.ceil(widthDp * density) * 2f;
            c.save();
            c.translate(l, t);
            clip.reset();
            clip.addRoundRect(0f, 0f, w, h, radius, radius, Path.Direction.CW);
            c.clipPath(clip);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokePx);
            // Highlight.blurRadius = width / 2: the stroke is softened by a quarter dp, as the original's is.
            float wantBlur = widthDp * 0.5f * density;
            if (wantBlur > 0f) {
                if (blur == null || blurPx != wantBlur) { blur = new android.graphics.BlurMaskFilter(wantBlur, android.graphics.BlurMaskFilter.Blur.NORMAL); blurPx = wantBlur; }
                paint.setMaskFilter(blur);
            } else {
                paint.setMaskFilter(null);
            }
            boolean shaded = false;
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    if (shader == null) shader = new RuntimeShader(HIGHLIGHT);
                    shader.setFloatUniform("size", w, h);
                    shader.setFloatUniform("cornerRadii", radius, radius, radius, radius);
                    shader.setFloatUniform("angle", 0.7853982f);
                    shader.setFloatUniform("falloff", 1f);
                    shader.setColorUniform("color", Color.argb(255, 255, 255, 255));
                    paint.setShader(shader);
                    paint.setColor(Color.WHITE);
                    paint.setAlpha(alpha255);
                    paint.setBlendMode(BlendMode.PLUS);
                    shaded = true;
                } catch (Throwable ignored) { shader = null; }
            }
            if (!shaded) {
                paint.setShader(null);
                paint.setBlendMode(null);
                paint.setColor(Color.argb(Math.min(255, alpha255 / 2), 255, 255, 255));
            }
            c.drawRoundRect(0f, 0f, w, h, radius, radius, paint);
            paint.setShader(null);
            paint.setBlendMode(null);
            c.restore();
        }

        void release() { shader = null; }
    }
}
