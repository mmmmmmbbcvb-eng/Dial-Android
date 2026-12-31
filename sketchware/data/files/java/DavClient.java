package com.my.dial;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** The little of WebDAV sync needs: read one file and write it back, without overwriting a newer one. */
final class DavClient {
    static final String FILE = "dial-sync.json";

    static final class Remote {
        String text;      // null: there is no file yet
        String etag;
    }

    static final class Changed extends Exception { Changed() { super("changed on the server"); } }

    private final String url, auth;

    DavClient(String folder, String user, String password) throws Exception {
        String f = folder.trim();
        if (!f.regionMatches(true, 0, "https://", 0, 8)) throw new Exception("The address must start with https://");
        if (!f.endsWith("/")) f += "/";
        url = f + FILE;
        auth = user.length() == 0 && password.length() == 0 ? null
                : "Basic " + base64((user + ":" + password).getBytes("UTF-8"));
    }

    private HttpURLConnection open(String method) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(false);    // the password goes only where it was typed for
        c.setRequestProperty("User-Agent", "Dial");
        c.setRequestProperty("Cache-Control", "no-cache");
        if (auth != null) c.setRequestProperty("Authorization", auth);
        return c;
    }

    Remote get() throws Exception {
        HttpURLConnection c = open("GET");
        try {
            int code = c.getResponseCode();
            Remote r = new Remote();
            if (code == 404) return r;
            check(code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > 48 * 1024 * 1024) throw new Exception("The sync file is too big");
            }
            in.close();
            r.text = out.toString("UTF-8");
            r.etag = c.getHeaderField("ETag");
            return r;
        } finally {
            c.disconnect();
        }
    }

    void put(String text, Remote was) throws Exception {
        byte[] data = text.getBytes("UTF-8");
        HttpURLConnection c = open("PUT");
        try {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(data.length);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (was.text == null) c.setRequestProperty("If-None-Match", "*");
            else if (was.etag != null && !was.etag.startsWith("W/")) c.setRequestProperty("If-Match", was.etag);
            OutputStream out = c.getOutputStream();
            out.write(data);
            out.close();
            int code = c.getResponseCode();
            if (code == 412) throw new Changed();
            if (code == 404 || code == 409) throw new Exception("That folder does not exist on the server");
            check(code);
        } finally {
            c.disconnect();
        }
    }

    private static void check(int code) throws Exception {
        if (code == 401 || code == 403) throw new Exception("Wrong user name or password");
        if (code >= 300 && code < 400) throw new Exception("The server redirects: use the folder's final address");
        if (code < 200 || code >= 300) throw new Exception("Server answered " + code);
    }

    private static String base64(byte[] in) {
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < in.length; i += 3) {
            int b = (in[i] & 0xFF) << 16 | (i + 1 < in.length ? (in[i + 1] & 0xFF) << 8 : 0) | (i + 2 < in.length ? in[i + 2] & 0xFF : 0);
            s.append(abc.charAt(b >> 18)).append(abc.charAt((b >> 12) & 63))
             .append(i + 1 < in.length ? abc.charAt((b >> 6) & 63) : '=')
             .append(i + 2 < in.length ? abc.charAt(b & 63) : '=');
        }
        return s.toString();
    }
}
