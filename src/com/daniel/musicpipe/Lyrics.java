package com.daniel.musicpipe;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Letras desde LRCLIB (fuente pública sin llave): primero sincronizadas
 * (syncedLyrics con marcas [mm:ss.xx]) y si no, letra plana.
 * Nunca inventa texto: si la fuente no tiene la canción, devuelve vacío.
 */
public class Lyrics {
    public static class Line {
        public long timeMs; // -1 si no tiene marca
        public String text;
        public Line(long timeMs, String text) { this.timeMs = timeMs; this.text = text; }
    }

    public static class Result {
        public List<Line> lines = new ArrayList<>();
        public boolean synced = false;
        public String source = "LRCLIB";
    }

    /** Llamar fuera del hilo principal. */
    public static Result fetch(Song song) throws Exception {
        String title = cleanTitle(song.title);
        String artist = cleanArtist(song.artist);
        // 1) Coincidencia exacta con duración si se conoce.
        StringBuilder get = new StringBuilder("https://lrclib.net/api/get?track_name=")
                .append(enc(title)).append("&artist_name=").append(enc(artist));
        if (song.duration > 0) get.append("&duration=").append(song.duration);
        JSONObject exact = getJsonObject(get.toString());
        Result r = fromRecord(exact);
        if (r != null) return r;
        // 2) Búsqueda libre y mejor candidato.
        JSONArray arr = getJsonArray("https://lrclib.net/api/search?q=" +
                enc((artist + " " + title).trim()));
        if (arr != null) {
            JSONObject best = null;
            int bestScore = -1;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                int score = 0;
                if (o.optString("syncedLyrics").length() > 0) score += 4;
                if (o.optString("plainLyrics").length() > 0) score += 2;
                if (song.duration > 0 && Math.abs(o.optLong("duration", -999) - song.duration) <= 5) {
                    score += 3;
                }
                if (score > bestScore) { bestScore = score; best = o; }
            }
            r = fromRecord(best);
            if (r != null) return r;
        }
        return new Result();
    }

    private static Result fromRecord(JSONObject o) {
        if (o == null) return null;
        String synced = o.optString("syncedLyrics", "");
        String plain = o.optString("plainLyrics", "");
        Result r = new Result();
        if (synced != null && synced.trim().length() > 0) {
            r.synced = true;
            Pattern p = Pattern.compile("\\[(\\d+):(\\d+(?:\\.\\d+)?)\\]\\s*(.*)");
            for (String raw : synced.split("\n")) {
                Matcher m = p.matcher(raw.trim());
                if (m.matches()) {
                    long min = Long.parseLong(m.group(1));
                    double sec = Double.parseDouble(m.group(2));
                    r.lines.add(new Line(min * 60000 + (long) (sec * 1000), m.group(3)));
                } else if (!raw.trim().isEmpty()) {
                    r.lines.add(new Line(-1, raw.trim()));
                }
            }
            if (!r.lines.isEmpty()) return r;
        }
        if (plain != null && plain.trim().length() > 0) {
            r.synced = false;
            for (String raw : plain.split("\n")) r.lines.add(new Line(-1, raw));
            return r;
        }
        return null;
    }

    static String cleanTitle(String t) {
        if (t == null) return "";
        String s = t;
        s = s.replaceAll("(?i)\\((official|video|audio|lyric|letra|visualizer|hd|4k)[^)]*\\)", " ");
        s = s.replaceAll("(?i)\\[(official|video|audio|lyric|letra|visualizer|hd|4k)[^]]*\\]", " ");
        s = s.replaceAll("(?i)\\b(video oficial|audio oficial|official video|official audio)\\b", " ");
        return s.replaceAll("\\s+", " ").trim();
    }

    static String cleanArtist(String a) {
        if (a == null) return "";
        String s = a.replaceAll("(?i)\\s*-\\s*topic\\s*$", "")
                .replaceAll("(?i)\\s*vevo\\s*$", "");
        return s.trim();
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    private static String httpGet(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "musicLINE/2.0.0 (app personal)");
        int code = conn.getResponseCode();
        if (code == 404) return null;
        if (code != 200) throw new Exception("LRCLIB respondió HTTP " + code);
        StringBuilder sb = new StringBuilder();
        try (InputStream in = conn.getInputStream();
             BufferedReader br = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private static JSONObject getJsonObject(String url) throws Exception {
        String body = httpGet(url);
        return body == null ? null : new JSONObject(body);
    }

    private static JSONArray getJsonArray(String url) throws Exception {
        String body = httpGet(url);
        return body == null ? null : new JSONArray(body);
    }
}
