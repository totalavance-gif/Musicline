package com.daniel.musicpipe;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Importa playlists de YouTube/YouTube Music y playlists compartidas de musicLINE. */
public final class PlaylistImporter {
    public interface Callback {
        void onImported(String name, List<Song> songs);
        void onError(String message);
    }

    private PlaylistImporter() {}

    public static boolean looksLikePlaylist(String text) {
        if (text == null) return false;
        return text.contains("list=") || text.contains("/playlist")
                || text.contains("musicline://playlist");
    }

    public static String extractUrl(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("https?://[^\\s]+").matcher(text);
        return m.find() ? m.group() : null;
    }

    /** Texto compartible que la misma app puede importar pegándolo. */
    public static String shareText(Store.Playlist playlist) {
        try {
            JSONObject root = new JSONObject();
            root.put("app", "musicLINE-playlist");
            root.put("name", playlist.name);
            JSONArray songs = new JSONArray();
            for (Song s : playlist.songs) songs.put(s.toJson());
            root.put("songs", songs);
            String data = Base64.encodeToString(
                    root.toString().getBytes(StandardCharsets.UTF_8),
                    Base64.URL_SAFE | Base64.NO_WRAP);
            return "Playlist musicLINE: " + playlist.name + " (" + playlist.songs.size()
                    + " canciones)\nPégala en musicLINE > Biblioteca > Importar playlist:\n"
                    + "musicline://playlist?data=" + data;
        } catch (Exception e) {
            return "";
        }
    }

    public static void importText(Context context, String text, Callback callback) {
        String clean = text == null ? "" : text.trim();
        if (clean.contains("musicline://playlist")) {
            try {
                int start = clean.indexOf("data=");
                if (start < 0) throw new IllegalArgumentException("sin datos");
                String data = clean.substring(start + 5).split("\\s")[0];
                String json = new String(Base64.decode(data,
                        Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8);
                JSONObject root = new JSONObject(json);
                List<Song> songs = new ArrayList<>();
                JSONArray arr = root.optJSONArray("songs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        songs.add(Song.fromJson(arr.getJSONObject(i)));
                    }
                }
                if (songs.isEmpty()) throw new IllegalArgumentException("vacía");
                callback.onImported(root.optString("name", "Playlist importada"), songs);
            } catch (Exception e) {
                callback.onError("Esa playlist de musicLINE no se pudo leer.");
            }
            return;
        }
        String url = extractUrl(clean);
        if (url == null || !looksLikePlaylist(url)) {
            callback.onError("Pega un enlace de playlist de YouTube o YouTube Music.");
            return;
        }
        PlaybackService.ensureExtractor();
        new Thread(() -> {
            try {
                PlaylistInfo info = PlaylistInfo.getInfo(url);
                List<Song> songs = new ArrayList<>();
                if (info.getRelatedItems() != null) {
                    for (StreamInfoItem item : info.getRelatedItems()) {
                        if (item == null || item.getUrl() == null) continue;
                        String thumb = "";
                        List<Image> thumbs = item.getThumbnails();
                        if (thumbs != null && !thumbs.isEmpty()) thumb = thumbs.get(0).getUrl();
                        songs.add(new Song(item.getName(),
                                item.getUploaderName() == null ? "" : item.getUploaderName(),
                                item.getUrl(), thumb, item.getDuration()));
                    }
                }
                if (songs.isEmpty()) {
                    callback.onError("La playlist se abrió pero no trajo canciones. "
                            + "Puede ser privada.");
                    return;
                }
                String name = info.getName() == null || info.getName().isEmpty()
                        ? "Playlist importada" : info.getName();
                callback.onImported(name, songs);
            } catch (Exception e) {
                Diagnostics.logError(context, "importar playlist", e);
                callback.onError("No se pudo importar: "
                        + PlaybackService.friendlyError(e));
            }
        }, "musicline-playlist-import").start();
    }
}
