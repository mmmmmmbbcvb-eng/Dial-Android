package com.my.dial;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * What the account photo opens (the original's AccountProfileSelector): a card as wide as the page, kept the
 * pill's own distance from the edge on both sides, that grows out of the photo on the same glass as the menus.
 *
 * Top to bottom: "Switch account", the account's handle, its profile row (38dp photo, name, handle, a tick on
 * the one in use), then Add account, Manage accounts, Stats and Settings. Manage accounts swaps the tick for a
 * red "Sign out" on each profile. The layout is left to right whatever the language of a name, as the original's.
 */
public final class AccountPanel {
    private AccountPanel() { }

    public interface Host {
        void addAccount();
        void signOut();
        void openStats();
        void openConcerts();
        void openSettings();
    }

    private static final int MUTED = 0x99FFFFFF, DESTRUCTIVE = 0xFFFF453A;

    public static void show(final Context ctx, View anchor, final int accent, final Host host) {
        GlassMenu.showPanel(ctx, anchor, GlassMenu.FULL_WIDTH, new GlassMenu.PanelContent() {
            @Override public void build(final Context c, final LinearLayout box, final GlassMenu.PanelHost ph) {
                fill(c, box, ph, host);
            }
        });
    }

    /** The panel's rows, put into [box]: the profile menu's Profile tab holds the same rows. */
    public static void fill(final Context c, final LinearLayout box, final GlassMenu.PanelHost ph, final Host host) {
                final float d = c.getResources().getDisplayMetrics().density;
                box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);

                // titleLarge, 20 / 18 / 20 / 8
                TextView title = text(c, "Switch account", 22, Color.WHITE, 700);
                title.setPadding(dp(d, 20), dp(d, 18), dp(d, 20), dp(d, 8));
                box.addView(title, new LinearLayout.LayoutParams(-1, -2));

                final boolean signed = YtAuth.signedIn();
                final boolean hide = AppSettings.hideUser(c);
                final boolean[] managing = {false};
                final LinearLayout accounts = new LinearLayout(c);
                accounts.setOrientation(LinearLayout.VERTICAL);
                box.addView(accounts, new LinearLayout.LayoutParams(-1, -2));

                final Runnable paint = new Runnable() {
                    @Override public void run() {
                        accounts.removeAllViews();
                        if (!signed) return;
                        String name = hide || YtAuth.name() == null || YtAuth.name().length() == 0 ? "YouTube Music" : YtAuth.name();
                        String handle = hide || YtAuth.handle() == null ? "" : YtAuth.handle();
                        // labelLarge over the profile, 20 / 12 / 20 / 4
                        TextView email = text(c, handle.length() > 0 ? handle : "Accounts", 14, MUTED, 500);
                        email.setPadding(dp(d, 20), dp(d, 12), dp(d, 20), dp(d, 4));
                        accounts.addView(email, new LinearLayout.LayoutParams(-1, -2));
                        accounts.addView(profileRow(c, d, name, handle, hide ? null : YtAuth.avatar(), !hide && YtAuth.premium(), managing[0], new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                if (managing[0]) { ph.close(); host.signOut(); }
                                else ph.close();
                            }
                        }));
                    }
                };
                paint.run();

                box.addView(action(c, d, R.drawable.ic_plus, "Add account", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.addAccount(); }
                }));
                box.addView(action(c, d, R.drawable.ic_manage_accounts, "Manage accounts", new View.OnClickListener() {
                    @Override public void onClick(View v) { managing[0] = !managing[0]; paint.run(); }
                }));
                box.addView(action(c, d, R.drawable.ic_bar_chart_filled, "Stats", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.openStats(); }
                }));
                box.addView(action(c, d, R.drawable.ic_ticket, "Upcoming concerts", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.openConcerts(); }
                }));
                box.addView(action(c, d, R.drawable.ic_settings_gear, "Settings", new View.OnClickListener() {
                    @Override public void onClick(View v) { ph.close(); host.openSettings(); }
                }));
    }

    private static int dp(float d, int v) { return Math.round(v * d); }

    private static TextView text(Context c, String s, float sp, int color, int weight) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Fonts.of(c, weight));
        t.setIncludeFontPadding(false);
        t.setTextDirection(View.TEXT_DIRECTION_LTR);
        return t;
    }

    /** The profile's row: a 38dp photo, name over handle, and the tick (or Sign out while managing). */
    private static View profileRow(final Context c, final float d, String name, String handle, String avatar, boolean premium, boolean managing, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(d, 56));
        row.setPadding(dp(d, 20), dp(d, 8), dp(d, 20), dp(d, 8));

        final ImageView pic = new ImageView(c);
        pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pic.setImageResource(R.drawable.ic_person_grey);
        pic.setPadding(dp(d, 7), dp(d, 7), dp(d, 7), dp(d, 7));
        pic.setBackgroundColor(0x22FFFFFF);
        pic.setClipToOutline(true);
        pic.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        row.addView(pic, new LinearLayout.LayoutParams(dp(d, 38), dp(d, 38)));
        if (avatar != null && avatar.length() > 0) {
            Song s = new Song();
            s.remote = true;
            s.videoId = "avatar:" + Integer.toHexString(avatar.hashCode());
            s.id = Song.idFor(s.videoId);
            s.thumbUrl = avatar;
            ArtLoader.load(c, s, ArtLoader.S_ROW, new ArtLoader.Callback() {
                @Override public void onArt(Bitmap b) {
                    if (b == null) return;
                    pic.setPadding(0, 0, 0, 0);
                    pic.setBackgroundColor(Color.TRANSPARENT);
                    pic.setImageBitmap(b);
                }
            });
        }

        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.LEFT);
        LinearLayout nameRow = new LinearLayout(c);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = text(c, name, 17, Color.WHITE, 400);
        n.setSingleLine(true);
        n.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameRow.addView(n, new LinearLayout.LayoutParams(-2, -2));
        if (premium) {
            // A gold pill after the name, for an account that pays for YouTube Premium.
            TextView badge = text(c, "Premium", 17, 0xFF2B1D00, 600);
            badge.setPadding(dp(d, 14), dp(d, 5), dp(d, 14), dp(d, 5));
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFFE9C65A, 0xFFC9A02E, 0xFFE2BC4B});
            g.setCornerRadius(dp(d, 40));
            badge.setBackground(g);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.leftMargin = dp(d, 12);
            nameRow.addView(badge, bp);
        }
        col.addView(nameRow, new LinearLayout.LayoutParams(-2, -2));
        TextView h = text(c, handle.length() > 0 ? handle : "Personal", 13, MUTED, 400);
        h.setSingleLine(true);
        col.addView(h, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
        cp.leftMargin = dp(d, 12);
        row.addView(col, cp);

        if (managing) {
            row.addView(text(c, "Sign out", 17, DESTRUCTIVE, 400), new LinearLayout.LayoutParams(-2, -2));
        } else {
            ImageView tick = new ImageView(c);
            tick.setImageResource(R.drawable.ic_check);
            row.addView(tick, new LinearLayout.LayoutParams(dp(d, 24), dp(d, 24)));
        }
        row.setOnClickListener(click);
        wash(row);
        return row;
    }

    /** An action: 24dp glyph, 16dp, label; 52dp at least, 20dp in from the edge. */
    static View action(Context c, float d, int icon, String label, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(d, 52));
        row.setPadding(dp(d, 20), 0, dp(d, 20), 0);
        ImageView iv = new ImageView(c);
        iv.setImageResource(icon);
        row.addView(iv, new LinearLayout.LayoutParams(dp(d, 24), dp(d, 24)));
        TextView t = text(c, label, 17, Color.WHITE, 400);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.leftMargin = dp(d, 16);
        row.addView(t, tp);
        row.setOnClickListener(click);
        wash(row);
        return row;
    }

    private static void wash(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) view.setBackgroundColor(0x17FFFFFF);
                else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) view.setBackgroundColor(Color.TRANSPARENT);
                return false;
            }
        });
    }
}
