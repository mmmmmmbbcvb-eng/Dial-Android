package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The main pages' one menu (the original's ProfileMenu): the account photo opens one glass window that grows out
 * of it. Across the top a row of icons: the page's own tab (Dials on Home, Library's options on Library), the
 * profile, Settings and an X. A tab opens its panel under the row, the card following the panel's height; the
 * menu opens on the page's own tab (the old "..." page), and on the row alone where the page has none.
 */
public final class ProfileMenu {
    private ProfileMenu() { }

    public static final int HOME = 0, LIBRARY = 1, OTHER = 2;

    private static final int PANEL_OWN = 0, PANEL_PROFILE = 1;
    private static final int MUTED = 0x99FFFFFF;
    private static final int ROW_DP = 60;

    public interface Host extends AccountPanel.Host {
        /** Home: the Dials switches changed, Home reads them again. */
        void dialsChanged();
        /** Library: the History row. */
        void openHistory();
        /** Library: the Refresh row. */
        void refreshLibrary();
    }

    public static void show(final Context ctx, View anchor, final int accent, final int page, final Host host) {
        GlassMenu.showPanel(ctx, anchor, GlassMenu.FULL_WIDTH, new GlassMenu.PanelContent() {
            @Override public void build(final Context c, final LinearLayout box, final GlassMenu.PanelHost ph) {
                new Menu(c, box, ph, accent, page, host).build();
            }
        });
    }

    /** The card's height is the panel's plus all that sits around it: a panel that folds its own rows reports only its own height. */
    private static final class Sub implements GlassMenu.PanelHost {
        final GlassMenu.PanelHost ph;
        final int top;
        Sub(GlassMenu.PanelHost ph, int top) { this.ph = ph; this.top = top; }
        @Override public void close() { ph.close(); }
        @Override public int fullHeight() { return ph.fullHeight() - top; }
        @Override public void setHeight(int px) { ph.setHeight(px + top); }
    }

    private static final class Menu {
        final Context c;
        final LinearLayout box;
        final GlassMenu.PanelHost ph;
        final int accent, page;
        final Host host;
        final float d;
        final int rowH;
        final FrameLayout holder;
        final LinearLayout tabs;
        final View[] panels = new View[2];
        final View[] tabViews = new View[2];
        final ImageView[] tabIcons = new ImageView[2];
        int shown = -1;
        /** Everything in the card that is not the panel: its own padding, the tab row and the line under it. */
        int topH;
        final TextView[] tabLabels = new TextView[2];
        boolean busy;

        Menu(Context c, LinearLayout box, GlassMenu.PanelHost ph, int accent, int page, Host host) {
            this.c = c; this.box = box; this.ph = ph; this.accent = accent; this.page = page; this.host = host;
            d = c.getResources().getDisplayMetrics().density;
            rowH = Math.round(ROW_DP * d);
            holder = new FrameLayout(c);
            holder.setClipChildren(true);
            tabs = new LinearLayout(c);
        }

        boolean hasOwn() { return page == HOME || page == LIBRARY; }

        void build() {
            box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            tabs.setGravity(Gravity.CENTER_VERTICAL);
            tabs.setPadding(Math.round(12 * d), Math.round(6 * d), Math.round(12 * d), Math.round(6 * d));
            if (hasOwn()) {
                tabViews[PANEL_OWN] = tab(page == HOME ? R.drawable.ic_grid_view : R.drawable.ic_library, new View.OnClickListener() {
                    @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); switchTo(PANEL_OWN); }
                }, PANEL_OWN);
            }
            tabViews[PANEL_PROFILE] = tab(R.drawable.ic_person, new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); switchTo(PANEL_PROFILE); }
            }, PANEL_PROFILE);
            tab(R.drawable.ic_settings_gear, new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); ph.close(); host.openSettings(); }
            }, -1);
            View close = tab(R.drawable.ic_close, new View.OnClickListener() {
                @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); ph.close(); }
            }, -1);
            GradientDrawable disc = new GradientDrawable();
            disc.setShape(GradientDrawable.OVAL);
            disc.setColor(0x14FFFFFF);
            close.setBackground(disc);
            close.setLayoutParams(new LinearLayout.LayoutParams(Math.round(40 * d), Math.round(40 * d)));
            box.addView(tabs, new LinearLayout.LayoutParams(-1, rowH));
            View line = new View(c);
            line.setBackgroundColor(0x1FFFFFFF);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
            llp.leftMargin = llp.rightMargin = Math.round(16 * d);
            box.addView(line, llp);
            topH = box.getPaddingTop() + rowH + llp.height + box.getPaddingBottom();
            box.addView(holder, new LinearLayout.LayoutParams(-1, -2));

            // opens on the page's own tab (the old "..." page); on the row alone where the page has none
            if (hasOwn()) {
                View p = panel(PANEL_OWN);
                holder.addView(p, new FrameLayout.LayoutParams(-1, -2));
                shown = PANEL_OWN;
                paintTabs();
            }
        }

        View tab(int icon, View.OnClickListener click, int panelIdx) {
            FrameLayout cell = new FrameLayout(c);
            ImageView iv = new ImageView(c);
            iv.setImageResource(icon);
            iv.setColorFilter(MUTED, PorterDuff.Mode.SRC_IN);
            LinearLayout inner = new LinearLayout(c);
            inner.setGravity(Gravity.CENTER_VERTICAL);
            inner.addView(iv, new LinearLayout.LayoutParams(Math.round(24 * d), Math.round(24 * d)));
            // The tab in use names itself in the song's colour: "Dials" on Home, "Account" on the profile.
            String name = panelIdx == PANEL_PROFILE ? "Account" : panelIdx == PANEL_OWN && page == HOME ? "Dials" : null;
            if (name != null) {
                TextView label = new TextView(c);
                label.setText(name);
                label.setTextSize(16);
                label.setTypeface(Fonts.of(c, 600));
                label.setSingleLine(true);
                label.setPadding(Math.round(8 * d), 0, 0, 0);
                label.setVisibility(View.GONE);
                inner.addView(label);
                tabLabels[panelIdx] = label;
            }
            cell.addView(inner, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            cell.setOnClickListener(click);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
            lp.leftMargin = lp.rightMargin = Math.round(3 * d);
            tabs.addView(cell, lp);
            if (panelIdx >= 0) tabIcons[panelIdx] = iv;
            return cell;
        }

        void paintTabs() {
            for (int i = 0; i < 2; i++) {
                if (tabViews[i] == null) continue;
                boolean on = i == shown;
                if (on) {
                    GradientDrawable g = new GradientDrawable();
                    g.setColor((accent & 0x00FFFFFF) | 0x38000000);
                    g.setCornerRadius(Math.round(22 * d));
                    tabViews[i].setBackground(g);
                } else {
                    tabViews[i].setBackground(null);
                }
                int ink = on ? accent | 0xFF000000 : MUTED;
                tabIcons[i].setColorFilter(ink, PorterDuff.Mode.SRC_IN);
                if (tabLabels[i] != null) {
                    tabLabels[i].setTextColor(ink);
                    tabLabels[i].setVisibility(on ? View.VISIBLE : View.GONE);
                    ((LinearLayout.LayoutParams) tabViews[i].getLayoutParams()).weight = on ? 2.4f : 1f;
                    tabViews[i].requestLayout();
                }
            }
        }

        View panel(int idx) {
            if (panels[idx] != null) return panels[idx];
            LinearLayout p = new LinearLayout(c);
            p.setOrientation(LinearLayout.VERTICAL);
            Sub sub = new Sub(ph, topH);
            if (idx == PANEL_PROFILE) {
                AccountPanel.fill(c, p, sub, host);
            } else if (page == HOME) {
                HomeDialPanel.fill(c, p, sub, accent, new Runnable() {
                    @Override public void run() { host.dialsChanged(); }
                });
            } else {
                p.addView(AccountPanel.action(c, d, R.drawable.ic_clock, "History", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.openHistory(); }
                }));
                p.addView(AccountPanel.action(c, d, R.drawable.ic_retry, "Refresh", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.refreshLibrary(); }
                }));
            }
            panels[idx] = p;
            return p;
        }

        /** The panel under the row changes: the old one fades out, the new one in, and the card follows their heights. */
        void switchTo(final int idx) {
            if (idx == shown || busy) return;
            final View from = shown >= 0 ? panels[shown] : null;
            final View to = panel(idx);
            shown = idx;
            paintTabs();
            int w = holder.getWidth() > 0 ? holder.getWidth() : box.getWidth();
            to.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, w), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int toH = to.getMeasuredHeight();
            final int fromH = from == null ? 0 : from.getHeight();
            to.setAlpha(0f);
            holder.addView(to, new FrameLayout.LayoutParams(-1, -2));
            busy = true;
            final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
            va.setDuration(AppSettings.reduceNow ? 0 : 280);
            va.setInterpolator(new DecelerateInterpolator(1.6f));
            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    float t = (Float) a.getAnimatedValue();
                    if (from != null) from.setAlpha(1f - Math.min(1f, t * 2.2f));
                    to.setAlpha(Math.max(0f, (t - 0.25f) / 0.75f));
                    ph.setHeight(topH + Math.round(fromH + (toH - fromH) * t));
                }
            });
            va.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    if (from != null) { holder.removeView(from); from.setAlpha(1f); }
                    to.setAlpha(1f);
                    ph.setHeight(topH + toH);
                    busy = false;
                }
            });
            va.start();
        }
    }
}
