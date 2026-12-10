package com.daniel.musicpipe;

import org.json.JSONException;
import org.json.JSONObject;

public class Song {
    public String title;
    public String artist;
    public String url;
    public String thumb;
    public long duration; // segundos, -1 desconocido

    public Song(String title, String artist, String url, String thumb, long duration) {
        this.title = title == null ? "" : title;
        this.artist = artist == null ? "" : artist;
        this.url = url == null ? "" : url;
        this.thumb = thumb == null ? "" : thumb;
        this.duration = duration;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("title", title);
            o.put("artist", artist);
            o.put("url", url);
            o.put("thumb", thumb);
            o.put("duration", duration);
        } catch (JSONException ignored) {}
        return o;
    }

    public static Song fromJson(JSONObject o) {
        return new Song(o.optString("title"), o.optString("artist"),
                o.optString("url"), o.optString("thumb"), o.optLong("duration", -1));
    }

    public String durationText() {
        if (duration <= 0) return "";
        long h = duration / 3600, m = (duration % 3600) / 60, s = duration % 60;
        if (h > 0) return h + ":" + String.format("%02d:%02d", m, s);
        return m + ":" + String.format("%02d", s);
    }
}
