package com.my.dial;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Network layer NewPipe Extractor needs. Plain HttpURLConnection, no OkHttp. */
public class NpDownloader extends Downloader {

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        byte[] sent = request.dataToSend();
        String key = PageCache.key(request.url(), sent == null ? null : new String(sent, "UTF-8"));
        try {
            Response live = fetch(request);
            if (live.responseCode() == 200) PageCache.put(key, live.responseBody());
            return live;
        } catch (IOException e) {
            String saved = PageCache.get(key);
            if (saved == null) throw e;
            return new Response(200, "OK", new HashMap<String, List<String>>(), saved, request.url());
        }
    }

    private Response fetch(Request request) throws IOException, ReCaptchaException {
        HttpURLConnection c = (HttpURLConnection) new URL(request.url()).openConnection();
        c.setRequestMethod(request.httpMethod());
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", YtMusic.UA);

        Map<String, List<String>> headers = request.headers();
        if (headers != null) {
            for (Map.Entry<String, List<String>> h : headers.entrySet()) {
                List<String> values = h.getValue();
                if (values == null || values.isEmpty()) continue;
                c.setRequestProperty(h.getKey(), values.get(0));
                for (int i = 1; i < values.size(); i++) c.addRequestProperty(h.getKey(), values.get(i));
            }
        }

        byte[] data = request.dataToSend();
        if (data != null) {
            c.setDoOutput(true);
            c.getOutputStream().write(data);
        }

        int code = c.getResponseCode();
        if (code == 429) {
            c.disconnect();
            throw new ReCaptchaException("reCaptcha challenge requested", request.url());
        }

        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : new String(readAll(in), "UTF-8");

        Map<String, List<String>> out = new HashMap<String, List<String>>();
        for (Map.Entry<String, List<String>> e : c.getHeaderFields().entrySet()) {
            if (e.getKey() != null) out.put(e.getKey(), e.getValue());
        }
        String last = c.getURL().toString();
        String msg = c.getResponseMessage();
        c.disconnect();
        return new Response(code, msg, out, body, last);
    }

    private static byte[] readAll(InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }
}
