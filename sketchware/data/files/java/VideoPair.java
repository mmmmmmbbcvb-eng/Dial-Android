package com.my.dial;

import android.os.Handler;
import android.os.Looper;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

/** YouTube's own Song/Video pair for a track, as the original asks for it before it searches. */
public final class VideoPair {
    public interface Done { void onVideo(String videoId); }

    public static void find(final String id, final Done done) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                String found = null;
                try { if (id != null) found = lookUp(id); } catch (Exception ignored) { }
                final String out = found;
                main.post(new Runnable() { @Override public void run() { done.onVideo(out); } });
            }
        }).start();
    }

    static String lookUp(String id) throws Exception {
        JSONObject client = new JSONObject().put("clientName", "WEB_REMIX")
                .put("clientVersion", "1.20250101.01.00").put("hl", "en");
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client))
                .put("videoId", id).put("playlistId", "RDAMVM" + id).put("isAudioOnly", true);
        HttpURLConnection c = (HttpURLConnection) new URL("https://music.youtube.com/youtubei/v1/next?prettyPrint=false").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Origin", "https://music.youtube.com");
        try {
            OutputStream os = c.getOutputStream();
            os.write(body.toString().getBytes("UTF-8"));
            os.close();
            InputStream in = c.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            in.close();
            return walk(new JSONObject(all.toString("UTF-8")), id);
        } finally {
            c.disconnect();
        }
    }

    private static String walk(Object node, String id) {
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            JSONObject w = o.optJSONObject("playlistPanelVideoWrapperRenderer");
            if (w != null) {
                String hit = pair(w, id);
                if (hit != null) return hit;
            }
            for (java.util.Iterator<String> k = o.keys(); k.hasNext(); ) {
                String hit = walk(o.opt(k.next()), id);
                if (hit != null) return hit;
            }
        } else if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String hit = walk(a.opt(i), id);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** The video side of the wrapper that holds this track: itself or its counterpart. */
    private static String pair(JSONObject w, String id) {
        JSONObject first = renderer(w.optJSONObject("primaryRenderer"));
        JSONArray others = w.optJSONArray("counterpart");
        if (first == null || others == null || others.length() == 0) return null;
        JSONObject c = others.optJSONObject(0);
        JSONObject second = c == null ? null : renderer(c.optJSONObject("counterpartRenderer"));
        if (second == null) return null;
        boolean mine = id.equals(first.optString("videoId"));
        if (!mine && !id.equals(second.optString("videoId"))) return null;
        if (isVideo(second)) return second.optString("videoId", null);
        if (isVideo(first)) return first.optString("videoId", null);
        return null;
    }

    private static JSONObject renderer(JSONObject o) {
        return o == null ? null : o.optJSONObject("playlistPanelVideoRenderer");
    }

    private static boolean isVideo(JSONObject r) {
        String s = r.toString();
        return s.contains("MUSIC_VIDEO_TYPE_OMV") || s.contains("MUSIC_VIDEO_TYPE_UGC");
    }
}
