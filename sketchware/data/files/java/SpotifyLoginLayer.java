package com.my.dial;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * In-app Spotify sign-in (SpotifyLoginScreen): Spotify's own login page in a web view, so Google/Apple/Facebook
 * sign-in, codes and passkeys work as in a browser and the password never passes through the app.
 * The moment the player page at open.spotify.com carries the sp_dc cookie the session is kept and the page closes
 * itself. Only Spotify's cookies are cleared on the way in: YouTube Music's sit in the same jar.
 */
public final class SpotifyLoginLayer {

    public interface Done { void onSignedIn(); }

    private static final String LOGIN_URL = "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private final Activity act;
    private final FrameLayout root;
    private final int top;
    private final Done done;
    private FrameLayout layer;
    private WebView web;
    private boolean captured;

    public SpotifyLoginLayer(Activity a, FrameLayout root, int insetTop, Done done) {
        this.act = a;
        this.root = root;
        this.top = insetTop;
        this.done = done;
    }

    private int dp(int v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    public boolean isOpen() {
        return layer != null;
    }

    @SuppressLint("SetJavaScriptEnabled")
    public void open() {
        if (layer != null) return;
        captured = false;
        SpotifyAuth.clearWebSession();
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);

        layer = new FrameLayout(act);
        layer.setBackgroundColor(0xFF000000);
        layer.setClickable(true);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        layer.addView(col, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), top, dp(8), 0);
        ImageView close = new ImageView(act);
        close.setImageResource(R.drawable.ic_close);
        close.setColorFilter(Color.WHITE);
        close.setPadding(dp(12), dp(12), dp(12), dp(12));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); close(); }
        });
        bar.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = new TextView(act);
        title.setText("Sign in to Spotify");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(Fonts.of(act, 600));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
        tp.leftMargin = dp(4);
        bar.addView(title, tp);
        col.addView(bar, new LinearLayout.LayoutParams(-1, top + dp(48)));

        web = new WebView(act);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setUserAgentString(UA);
        cm.setAcceptThirdPartyCookies(web, true);
        web.clearCache(true);
        web.clearHistory();
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, android.webkit.WebResourceRequest r) {
                String sch = r.getUrl().getScheme();
                // "Open the app" and store links leave the page: only web pages load here.
                return sch == null || !(sch.equals("http") || sch.equals("https"));
            }
            @Override public void onPageStarted(WebView v, String url, Bitmap icon) { check(url); }
            @Override public void onPageFinished(WebView v, String url) { check(url); }
            @Override public void doUpdateVisitedHistory(WebView v, String url, boolean reload) { check(url); }
        });
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));

        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        layer.setAlpha(0f);
        layer.animate().alpha(1f).setDuration(180).start();
        web.loadUrl(LOGIN_URL);
    }

    /** The session is the sp_dc cookie: once the player page has it, sign-in is done. */
    private void check(String url) {
        if (captured || layer == null || url == null) return;
        if (!url.startsWith("https://open.spotify.com")) return;
        String raw = CookieManager.getInstance().getCookie("https://open.spotify.com");
        if (raw == null) return;
        String[] parts = raw.split(";");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i].trim();
            if (p.startsWith("sp_dc=") && p.length() > 6) {
                captured = true;
                SpotifyAuth.save(act, p.substring(6));
                CookieManager.getInstance().flush();
                close();
                if (done != null) done.onSignedIn();
                return;
            }
        }
    }

    public void close() {
        if (layer == null) return;
        final View l = layer;
        final WebView w = web;
        layer = null;
        web = null;
        l.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
            @Override public void run() {
                try { ((ViewGroup) l.getParent()).removeView(l); } catch (Throwable ignored) { }
                try { if (w != null) { w.stopLoading(); w.destroy(); } } catch (Throwable ignored) { }
            }
        }).start();
    }
}
