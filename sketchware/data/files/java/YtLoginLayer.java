package com.my.dial;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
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

import org.json.JSONObject;

/**
 * In-app Google sign-in for YouTube Music (YtMusicLoginScreen).
 *
 * The person signs in on Google's own page, so two-step checks and passkeys work as they do in a browser, and
 * the password never passes through this app. When Google sends them back to music.youtube.com the "Continue"
 * button comes up; it is the person who confirms, because an account with more than one channel may still be
 * choosing which one to use on that very page. On Continue the cookies and what the page itself says about the
 * signed-in identity (its ytcfg) are kept, never a guess made later.
 *
 * Once the Music page is reached signed in, Continue confirms by itself after a moment (a thin bar fills over it);
 * a touch on the page stops that, so an account that is still choosing a channel is never captured early.
 *
 * The browser's Google cookies are cleared on the way in, so adding an account is not waved through as the
 * one that was just left.
 */
public final class YtLoginLayer {

    public interface Done { void onSignedIn(); }

    private static final String LOGIN_URL = "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube"
            + "&prompt=select_account&continue=https%3A%2F%2Fmusic.youtube.com%2F";
    // A phone browser: Google refuses its sign-in page inside a bare "wv" web view.
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final String PROBE = "(function(){try{if(!window.ytcfg||!window.ytcfg.get)return null;"
            + "var g=function(k){var v=window.ytcfg.get(k);return(v===undefined||v===null||v==='')?null:String(v);};"
            + "return JSON.stringify({loggedIn:String(!!window.ytcfg.get('LOGGED_IN')),pageId:g('DELEGATED_SESSION_ID'),"
            + "dataSyncId:g('DATASYNC_ID'),authUser:g('SESSION_INDEX'),visitorData:g('VISITOR_DATA'),"
            + "clientVersion:g('INNERTUBE_CLIENT_VERSION')});}catch(e){return null;}})()";

    private final Activity act;
    private final FrameLayout root;
    private final int top;
    private final Done done;
    private FrameLayout layer;
    private WebView web;
    private TextView cont;
    private View autoBar;
    private ValueAnimator auto;
    private boolean ready;
    /** The person has touched the page since it loaded (to pick a channel, say): then only their own Continue confirms. */
    private boolean touched;

    public YtLoginLayer(Activity a, FrameLayout root, int insetTop, Done done) {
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
        CookieManager cm = CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();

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
        title.setText("Sign in to YouTube Music");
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
        web.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && ready) { touched = true; stopAuto(); }
                return false;
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView v, String url) {
                // Reaching the Music page only allows confirming; a multi-channel login may still be choosing.
                String c = CookieManager.getInstance().getCookie(YtAuth.ORIGIN);
                setReady(url != null && url.startsWith(YtAuth.ORIGIN) && c != null && YtAuth.hasApiSid(c));
            }
        });
        col.addView(web, new LinearLayout.LayoutParams(-1, 0, 1f));

        cont = new TextView(act);
        cont.setText("Continue");
        cont.setGravity(Gravity.CENTER);
        cont.setTextSize(16);
        cont.setTypeface(Fonts.of(act, 600));
        cont.setVisibility(View.GONE);
        cont.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { Haptics.play(v, Haptics.Haptic.TAP); stopAuto(); capture(false); }
        });
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM);
        cp.setMargins(dp(20), 0, dp(20), dp(24));
        layer.addView(cont, cp);
        paintButton(false);
        autoBar = new View(act);
        autoBar.setBackgroundColor(0xFF000000);
        autoBar.setAlpha(0.28f);
        autoBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams ap = new FrameLayout.LayoutParams(-1, dp(52), Gravity.BOTTOM);
        ap.setMargins(dp(20), 0, dp(20), dp(24));
        layer.addView(autoBar, ap);
        autoBar.setClickable(false);

        root.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        layer.setAlpha(0f);
        layer.animate().alpha(1f).setDuration(180).start();
        web.loadUrl(LOGIN_URL);
    }

    private void paintButton(boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(26));
        g.setColor(on ? 0xFFFFFFFF : 0x33FFFFFF);
        cont.setBackground(g);
        cont.setTextColor(on ? 0xFF000000 : 0x66FFFFFF);
    }

    private void setReady(boolean on) {
        ready = on;
        if (cont == null) return;
        cont.setVisibility(on ? View.VISIBLE : View.GONE);
        paintButton(on);
        if (on && !touched) startAuto();
        else { if (!on) touched = false; stopAuto(); }
    }

    /** A bar sweeps across Continue for 2 s; then it is pressed for the person, unless they touched the page. */
    private void startAuto() {
        if (autoBar == null || cont == null) return;
        stopAuto();
        autoBar.setVisibility(View.VISIBLE);
        autoBar.setPivotX(0f);
        autoBar.setScaleX(0f);
        final ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
        auto = va;
        va.setDuration(2000);
        va.setInterpolator(new android.view.animation.LinearInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                if (autoBar != null) autoBar.setScaleX((Float) a.getAnimatedValue());
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (auto == va) auto = null;
                if (!cancelled) capture(true);
            }
        });
        va.start();
    }

    private void stopAuto() {
        if (auto != null) {
            ValueAnimator a = auto;
            auto = null;
            a.cancel();
        }
        if (autoBar != null) autoBar.setVisibility(View.GONE);
    }

    private void capture(final boolean byItself) {
        if (!ready || web == null) return;
        final String cookies = CookieManager.getInstance().getCookie(YtAuth.ORIGIN);
        if (cookies == null || !YtAuth.hasApiSid(cookies)) {
            if (!byItself) Notice.show(act, "Finish signing in first");
            return;
        }
        CookieManager.getInstance().flush();
        web.evaluateJavascript(PROBE, new android.webkit.ValueCallback<String>() {
            @Override public void onReceiveValue(String raw) {
                JSONObject o = parse(raw);
                if (o == null || !"true".equals(o.optString("loggedIn"))) {
                    if (!byItself) Notice.show(act, "Finish signing in first");
                    return;
                }
                String pageId = nullIfEmpty(o.optString("pageId", null));
                String sync = nullIfEmpty(o.optString("dataSyncId", null));
                YtAuth.save(cookies, pageId, sync, nullIfEmpty(o.optString("authUser", null)),
                        nullIfEmpty(o.optString("visitorData", null)), nullIfEmpty(o.optString("clientVersion", null)));
                close();
                if (done != null) done.onSignedIn();
            }
        });
    }

    /** The probe returns a JSON string, so the web view hands it back quoted and escaped. */
    private static JSONObject parse(String raw) {
        if (raw == null || raw.equals("null") || raw.length() < 2) return null;
        try {
            String s = raw;
            if (s.startsWith("\"") && s.endsWith("\"")) {
                s = s.substring(1, s.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
            }
            return new JSONObject(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static String nullIfEmpty(String s) {
        return s == null || s.length() == 0 || "null".equals(s) ? null : s;
    }

    public void close() {
        if (layer == null) return;
        final View l = layer;
        final WebView w = web;
        stopAuto();
        layer = null;
        web = null;
        cont = null;
        autoBar = null;
        ready = false;
        touched = false;
        l.animate().alpha(0f).setDuration(160).withEndAction(new Runnable() {
            @Override public void run() {
                try { ((ViewGroup) l.getParent()).removeView(l); } catch (Throwable ignored) { }
                try { if (w != null) { w.stopLoading(); w.destroy(); } } catch (Throwable ignored) { }
            }
        }).start();
    }
}
