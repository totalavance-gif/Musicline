package com.daniel.musicpipe;

import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/** Downloader propio para NewPipeExtractor usando HttpURLConnection. */
public class PipeDownloader extends Downloader {
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    @Override
    public Response execute(Request request) throws IOException, ReCaptchaException {
        // Un reintento solo en GET con fallo transitorio de red.
        int attempts = "GET".equalsIgnoreCase(request.httpMethod()) ? 2 : 1;
        IOException last = null;
        for (int attempt = 0; attempt < attempts; attempt++) {
            try {
                return executeOnce(request);
            } catch (IOException e) {
                last = e;
                if (attempt + 1 >= attempts) throw e;
                try { Thread.sleep(250); } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw last;
    }

    private Response executeOnce(Request request) throws IOException, ReCaptchaException {
        HttpURLConnection conn = (HttpURLConnection) new URL(request.url()).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(15000);
        conn.setUseCaches(false);
        conn.setRequestProperty("Connection", "keep-alive");
        conn.setInstanceFollowRedirects(true);
        conn.setRequestMethod(request.httpMethod());
        conn.setRequestProperty("User-Agent", USER_AGENT);
        conn.setRequestProperty("Accept-Encoding", "gzip");
        if (request.headers() != null) {
            for (Map.Entry<String, List<String>> e : request.headers().entrySet()) {
                StringBuilder sb = new StringBuilder();
                for (String v : e.getValue()) {
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(v);
                }
                conn.setRequestProperty(e.getKey(), sb.toString());
            }
        }
        byte[] data = request.dataToSend();
        if (data != null && data.length > 0) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Length", String.valueOf(data.length));
            try (OutputStream os = conn.getOutputStream()) {
                os.write(data);
            }
        }
        int code = conn.getResponseCode();
        String message = conn.getResponseMessage();
        Map<String, List<String>> headers = new HashMap<>();
        for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
            if (e.getKey() != null) headers.put(e.getKey(), new ArrayList<>(e.getValue()));
        }
        String body = "";
        InputStream in = null;
        try {
            in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        } catch (IOException ignored) {
            in = conn.getErrorStream();
        }
        if (in != null) {
            try {
                InputStream stream = in;
                String enc = conn.getContentEncoding();
                if (enc != null && enc.toLowerCase().contains("gzip")) {
                    stream = new GZIPInputStream(in);
                }
                int len = conn.getContentLength();
                ByteArrayOutputStream bos = new ByteArrayOutputStream(
                        len > 0 && len < 8 * 1024 * 1024 ? len : 32768);
                byte[] buf = new byte[32768];
                int n;
                while ((n = stream.read(buf)) != -1) bos.write(buf, 0, n);
                body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            } finally {
                try { in.close(); } catch (IOException ignored) {}
            }
        }
        String latestUrl = conn.getURL().toString();
        // Sin disconnect(): al cerrar el stream completo, HttpURLConnection
        // puede reutilizar la conexión (keep-alive) en la siguiente petición.
        if (code == 429) {
            throw new ReCaptchaException("YouTube respondió 429 (límite/captcha)", request.url());
        }
        return new Response(code, message, headers, body, latestUrl);
    }
}
