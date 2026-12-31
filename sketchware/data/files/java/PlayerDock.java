package com.my.dial;

import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

/**
 * The player docking into the mini player, as the original's PlayerDock does it: opening and closing are one
 * movement. The player is a panel that is the mini player's pill at the bottom of its travel and the whole screen at
 * the top; the album art flies between the pill's cover and its place in the player while the rest of the player
 * fades, and the bar under the pill slides out of the way. [apply] puts every part where it belongs for a given
 * [held]: how far below fully open the player is, in pixels, from 0 (open) to [travel] (on the pill).
 */
final class PlayerDock {
    private static final float PILL_HOLD = 0.06f, FILL_UNTIL = 0.5f;
    private static final float WIDE_AT = 0.8f, DEEP_AT = 0.4f;
    private static final float FADE_GONE = 0.15f, FADE_WHOLE = 0.72f;

    private final View layer, under, over, mini;
    private final HeroArtView hero;
    private final float d;
    private final Rect pill = new Rect();
    private final RectF art = new RectF();
    private final RectF panel = new RectF();
    private float corner;
    private boolean frozen, pillOk, clipping;
    /** The black behind the player: 0.32 x how far it is open (the original sheet's scrim). */
    private View veil;
    private int windowW, windowH;

    PlayerDock(View layer, View under, View over, HeroArtView hero, View mini) {
        this.layer = layer;
        this.under = under;
        this.over = over;
        this.hero = hero;
        this.mini = mini;
        d = layer.getResources().getDisplayMetrics().density;
        layer.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(Math.round(panel.left), Math.round(panel.top), Math.round(panel.right), Math.round(panel.bottom), corner);
            }
        });
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }
    private static float smooth(float x) { x = clamp(x); return x * x * (3f - 2f * x); }

    /** Holds the pill and its cover where they are now, as the two ends of the movement about to start. */
    void freeze() {
        if (frozen) return;
        measureWindow();
        capturePill();
        frozen = true;
    }

    /**
     * The player fills its parent, so the parent's size is the window's. The player's own is still 0 before it has
     * ever been shown, and the display metrics leave out the navigation bar: with that the panel was cut short at the
     * foot, and the page behind showed through as soon as it was dragged.
     */
    private void measureWindow() {
        View root = (View) layer.getParent();
        if (root != null && root.getWidth() > 0 && root.getHeight() > 0) {
            windowW = root.getWidth();
            windowH = root.getHeight();
        } else {
            windowW = layer.getResources().getDisplayMetrics().widthPixels;
            windowH = layer.getResources().getDisplayMetrics().heightPixels;
        }
    }

    /**
     * The pill and its cover may have moved since [freeze] (the bar unfolds when the player opens, so the pill sits higher
     * when the player comes back down): reads where they are now. Returns new travel / old travel, so a caller holding
     * a position in px can carry it over.
     */
    float refresh() {
        if (!frozen) return 1f;
        measureWindow();
        float before = pillOk ? pill.top : windowH;
        capturePill();
        float after = pillOk ? pill.top : windowH;
        return before > 0f ? after / before : 1f;
    }

    private void capturePill() {
        pillOk = false;
        View root = (View) layer.getParent();
        if (mini.getVisibility() == View.VISIBLE && mini.getWidth() > 0 && mini.getHeight() > 0 && root != null) {
            int[] a = new int[2], b = new int[2];
            root.getLocationInWindow(b);
            mini.getLocationInWindow(a);
            pill.set(a[0] - b[0], a[1] - b[1], a[0] - b[0] + mini.getWidth(), a[1] - b[1] + mini.getHeight());
            View cover = miniCover();
            if (cover != null) {
                cover.getLocationInWindow(a);
                art.set(a[0] - b[0], a[1] - b[1], a[0] - b[0] + cover.getWidth(), a[1] - b[1] + cover.getHeight());
            } else {
                art.set(pill.left + 8 * d, pill.top + 8 * d, pill.left + 48 * d, pill.top + 48 * d);
            }
            pillOk = pill.top > 1;
        }
    }

    private View miniCover() { return layer.getRootView().findViewById(R.id.mini_art); }

    boolean isFrozen() { return frozen; }

    /** How far the player travels between fully open and docked on the pill; the window's height with no pill. */
    float travel() {
        freeze();
        return pillOk ? pill.top : windowH;
    }

    void apply(float held) {
        float t = travel();
        held = Math.max(0f, Math.min(t, held));
        layer.setTranslationY(held);
        veil(t > 0f ? 1f - held / t : 1f);
        if (!pillOk) {
            if (clipping) { layer.setClipToOutline(false); clipping = false; }
            layer.setBackgroundColor(0xFF000000);
            under.setAlpha(1f);
            over.setAlpha(1f);
            hero.setDock(1f, 0f, null);
            return;
        }
        float f = t > 0f ? 1f - held / t : 1f;
        float x = clamp(f / WIDE_AT);
        float wide = 1f - (1f - x) * (1f - x);
        float left = pill.left * (1f - wide);
        float right = windowW - (windowW - pill.right) * (1f - wide);
        float deep = smooth(f / DEEP_AT);
        float bottomScreen = pill.bottom + (windowH - pill.bottom) * deep;
        panel.set(left, 0f, Math.max(left + 1f, right), Math.max(1f, bottomScreen - held));
        float pillCorner = 24f * d * (1f - f);
        float sheetCorner = 38f * d * clamp(f / WIDE_AT) * (1f - clamp((f - 0.9f) / 0.1f));
        corner = Math.max(pillCorner, sheetCorner);
        boolean clip = f < 0.999f;
        if (clip != clipping) { layer.setClipToOutline(clip); clipping = clip; }
        if (clip) layer.invalidateOutline();

        float fill = clamp((f - PILL_HOLD) / FILL_UNTIL);
        layer.setBackgroundColor(Color.argb(Math.round(fill * 255f), 0, 0, 0));
        float fade = smooth((f - FADE_GONE) / (FADE_WHOLE - FADE_GONE));
        under.setAlpha(fade);
        over.setAlpha(fade);
        hero.setDock(f, pill.top, art);

        View cover = miniCover();
        if (cover != null) cover.setAlpha(f > 0.0005f ? 0f : 1f);
        float row = 1f - clamp(f / 0.12f);
        if (mini instanceof ViewGroup) {
            ViewGroup m = (ViewGroup) mini;
            if (m.getChildCount() > 1) m.getChildAt(1).setAlpha(row);
            if (m.getChildCount() > 2) m.getChildAt(2).setAlpha(row);
        }
        View bar = barUnder();
        if (bar != null) {
            bar.setTranslationY(f * (bar.getHeight() + 24f * d));
            bar.setAlpha(1f - clamp(f * 1.6f));
        }
    }

    private void veil(float f) {
        if (veil == null) veil = layer.getRootView().findViewById(R.id.player_veil);
        if (veil == null) return;
        veil.setVisibility(View.VISIBLE);
        veil.setAlpha(0.32f * clamp(f));
    }

    private View barUnder() {
        ViewGroup p = mini.getParent() instanceof ViewGroup ? (ViewGroup) mini.getParent() : null;
        return p != null && p.getChildCount() > 1 ? p.getChildAt(1) : null;
    }

    /** The player is gone: the pill and the bar come back as they were. */
    void finish() {
        if (veil != null) veil.setVisibility(View.GONE);
        layer.setTranslationY(0f);
        layer.setClipToOutline(false);
        clipping = false;
        layer.setBackgroundColor(0xFF000000);
        under.setAlpha(1f);
        over.setAlpha(1f);
        hero.setDock(1f, 0f, null);
        View cover = miniCover();
        if (cover != null) cover.setAlpha(1f);
        if (mini instanceof ViewGroup) {
            ViewGroup m = (ViewGroup) mini;
            if (m.getChildCount() > 1) m.getChildAt(1).setAlpha(1f);
            if (m.getChildCount() > 2) m.getChildAt(2).setAlpha(1f);
        }
        View bar = barUnder();
        if (bar != null) { bar.setTranslationY(0f); bar.setAlpha(1f); }
        frozen = false;
    }
}
