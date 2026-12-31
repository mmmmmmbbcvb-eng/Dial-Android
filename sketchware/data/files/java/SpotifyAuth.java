package com.my.dial;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The Spotify session (SpotifyToken + AppSettings.spotifySpdcToken in the original).
 *
 * The one thing kept is the listener's sp_dc cookie. The bearer token behind Spotify's own web player is minted
 * from it by loading open.spotify.com in an offscreen web view and reading the token the page asks for itself
 * (hooking fetch/XHR before its bundle runs); a token signed any other way is turned away downstream.
 * Tokens are cached until shortly before they expire.
 */
public final class SpotifyAuth {

    private SpotifyAuth() {}

    private static final String K = "spotify_sp_dc";
    private static final String BRIDGE = "DialSpotifyTokenBridge";
    static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/122.0.0.0 Safari/537.36";

    public static final class Tokens {
        public final String bearer;
        public final String client;
        Tokens(String b, String c) { bearer = b; client = c; }
    }

    private static final Object LOCK = new Object();
    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static String bearer;
    private static long bearerExp;
    private static String clientId;
    private static String clientTok;
    private static long clientExp;
    private static String clientVersion;
    private static String deviceId;

    public static String cookie(Context c) { return Prefs.getRaw(c, K, ""); }

    public static boolean signedIn(Context c) { return cookie(c).length() > 0; }

    public static void save(Context c, String sp) {
        Prefs.putRaw(c, K, sp == null ? "" : sp.trim());
        invalidate();
    }

    /** Forgets the cookie and signs the web view out of Spotify (only Spotify's cookies: YouTube Music shares the jar). */
    public static void signOut(Context c) {
        Prefs.remove(c, K);
        invalidate();
        clearWebSession();
    }

    public static synchronized void invalidate() {
        bearer = null;
        bearerExp = 0;
        clientTok = null;
        clientExp = 0;
    }

    public static void clearWebSession() {
        try {
            CookieManager cm = CookieManager.getInstance();
            String[] urls = {"https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com"};
            for (int u = 0; u < urls.length; u++) {
                String raw = cm.getCookie(urls[u]);
                if (raw == null) continue;
                String[] parts = raw.split(";");
                for (int i = 0; i < parts.length; i++) {
                    int eq = parts[i].indexOf('=');
                    String name = (eq < 0 ? parts[i] : parts[i].substring(0, eq)).trim();
                    if (name.length() == 0) continue;
                    String dead = name + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/";
                    cm.setCookie(urls[u], dead);
                    cm.setCookie(urls[u], dead + "; Domain=.spotify.com");
                }
            }
            cm.flush();
        } catch (Throwable ignored) { }
    }

    /** The bearer (and client token when one can be had). Blocks, so never on the main thread. */
    public static Tokens tokens(final Context c) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Spotify tokens on the main thread");
        final String sp = cookie(c);
        if (sp.length() == 0) throw new IllegalStateException("Spotify sign-in expired");
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (bearer != null && now < bearerExp - 30000) return new Tokens(bearer, clientToken());
            final String[] out = new String[3];
            final CountDownLatch latch = new CountDownLatch(1);
            UI.post(new Runnable() {
                @Override public void run() { harvest(c.getApplicationContext(), sp, out, latch); }
            });
            boolean ok = latch.await(25, TimeUnit.SECONDS);
            if (!ok || out[0] == null) throw new IllegalStateException("Spotify sign-in expired");
            bearer = out[0];
            long exp = 0;
            try { exp = Long.parseLong(out[1]); } catch (Exception ignored) { }
            bearerExp = exp > now ? exp : now + 3600000L;
            clientId = out[2];
            return new Tokens(bearer, clientToken());
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void harvest(Context app, String sp, final String[] out, final CountDownLatch latch) {
        final WebView[] holder = new WebView[1];
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setCookie("https://open.spotify.com/", "sp_dc=" + sp + "; Domain=.spotify.com; Path=/; Secure");
            cm.setCookie("https://accounts.spotify.com/", "sp_dc=" + sp + "; Domain=.spotify.com; Path=/; Secure");
            cm.flush();
            // The player skips minting when a live token sits in web storage, which would leave the hook nothing to see.
            try { WebStorage.getInstance().deleteAllData(); } catch (Throwable ignored) { }

            WebView w = new WebView(app);
            holder[0] = w;
            w.getSettings().setJavaScriptEnabled(true);
            w.getSettings().setDomStorageEnabled(true);
            w.getSettings().setUserAgentString(UA);
            cm.setAcceptThirdPartyCookies(w, true);
            w.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void onTokenPayload(String payload) {
                    if (payload == null || payload.length() == 0 || latch.getCount() == 0) return;
                    try {
                        JSONObject o = new JSONObject(payload);
                        String t = o.optString("accessToken", "");
                        // The player also mints an anonymous token before the cookie takes effect: keep waiting for the real one.
                        if (t.length() == 0 || o.optBoolean("isAnonymous", false)) return;
                        out[0] = t;
                        out[1] = String.valueOf(o.optLong("accessTokenExpirationTimestampMs", 0));
                        out[2] = o.optString("clientId", null);
                        latch.countDown();
                    } catch (Exception ignored) { }
                }
            }, BRIDGE);
            w.setWebViewClient(new WebViewClient() {
                @Override public void onPageStarted(WebView v, String url, Bitmap icon) { v.evaluateJavascript(HOOK, null); }
                @Override public void onPageFinished(WebView v, String url) { v.evaluateJavascript(HOOK, null); }
            });
            w.loadUrl("https://open.spotify.com/");
        } catch (Throwable t) {
            latch.countDown();
        }
        // Whatever happens, the web view goes away shortly after the wait ends.
        UI.postDelayed(new Runnable() {
            @Override public void run() {
                if (latch.getCount() > 0) { UI.postDelayed(this, 1000); return; }
                try {
                    if (holder[0] != null) {
                        holder[0].removeJavascriptInterface(BRIDGE);
                        holder[0].stopLoading();
                        holder[0].destroy();
                    }
                } catch (Throwable ignored) { }
            }
        }, 300);
        UI.postDelayed(new Runnable() {
            @Override public void run() { latch.countDown(); }
        }, 25000);
    }

    private static final String HOOK = "(function(){if(window.__dialTokenHook)return;window.__dialTokenHook=true;"
            + "var report=function(b){try{" + BRIDGE + ".onTokenPayload(b);}catch(e){}};"
            + "var isTok=function(u){try{return String(u).indexOf('/api/token')!==-1;}catch(e){return false;}};"
            + "var of=window.fetch;if(of){window.fetch=function(i,n){var u=(i&&i.url)?i.url:i;var r=of.apply(this,arguments);"
            + "if(isTok(u)){try{r.then(function(x){x.clone().text().then(report).catch(function(){});}).catch(function(){});}catch(e){}}return r;};}"
            + "var oo=XMLHttpRequest.prototype.open;XMLHttpRequest.prototype.open=function(m,u){this.__dialUrl=u;return oo.apply(this,arguments);};"
            + "var os=XMLHttpRequest.prototype.send;XMLHttpRequest.prototype.send=function(){var x=this;"
            + "try{x.addEventListener('load',function(){if(isTok(x.__dialUrl)){try{report(x.responseText);}catch(e){}}});}catch(e){}"
            + "return os.apply(this,arguments);};})();";

    // ------------------------------------------------------------ client token (best effort)

    /** The second header the endpoints demand beside the bearer. Null when it can't be had: the bearer then goes alone. */
    private static String clientToken() {
        long now = System.currentTimeMillis();
        if (clientTok != null && now < clientExp - 30000) return clientTok;
        if (clientId == null) return null;
        try {
            if (clientVersion == null && !loadSession()) return null;
            JSONObject js = new JSONObject();
            js.put("device_brand", "unknown");
            js.put("device_model", "unknown");
            js.put("os", "android");
            js.put("os_version", android.os.Build.VERSION.RELEASE);
            js.put("device_id", deviceId);
            js.put("device_type", "smartphone");
            JSONObject cd = new JSONObject();
            cd.put("client_version", clientVersion);
            cd.put("client_id", clientId);
            cd.put("js_sdk_data", js);
            JSONObject body = new JSONObject();
            body.put("client_data", cd);

            HttpURLConnection c = (HttpURLConnection) new URL("https://clienttoken.spotify.com/v1/clienttoken").openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setDoOutput(true);
            c.setRequestProperty("Accept", "application/json");
            // Bare "application/json": the endpoint answers 400 to one with a charset.
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", UA);
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            if (c.getResponseCode() / 100 != 2) return null;
            JSONObject r = new JSONObject(read(c.getInputStream()));
            if (!"RESPONSE_GRANTED_TOKEN_RESPONSE".equals(r.optString("response_type"))) return null;
            JSONObject g = r.optJSONObject("granted_token");
            if (g == null) return null;
            String t = g.optString("token", "");
            if (t.length() == 0) return null;
            clientTok = t;
            clientExp = now + g.optLong("expires_after_seconds", 3600L) * 1000L;
            return t;
        } catch (Exception e) {
            return null;
        }
    }

    /** Client version (from the page's own config blob) and device id (the sp_t cookie every visitor is handed). */
    private static boolean loadSession() {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("https://open.spotify.com").openConnection();
            c.setConnectTimeout(12000);
            c.setReadTimeout(15000);
            c.setRequestProperty("User-Agent", UA);
            String html = read(c.getInputStream());
            String sp = null;
            java.util.List<String> cookies = c.getHeaderFields().get("Set-Cookie");
            if (cookies != null) {
                for (int i = 0; i < cookies.size() && sp == null; i++) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("sp_t=([^;]+)").matcher(cookies.get(i));
                    if (m.find()) sp = m.group(1);
                }
            }
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("<script id=\"appServerConfig\" type=\"text/plain\">([^<]+)</script>").matcher(html);
            if (!m.find()) return false;
            String json = new String(Base64.decode(m.group(1), Base64.DEFAULT), "UTF-8");
            String v = new JSONObject(json).optString("clientVersion", "");
            if (v.length() == 0) return false;
            clientVersion = v;
            deviceId = sp != null ? sp : UUID.randomUUID().toString();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static String read(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }
}
