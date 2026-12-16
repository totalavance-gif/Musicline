package com.daniel.musicpipe;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Datos locales persistentes: favoritos, historial, playlists y ajustes.
 * Se conserva el nombre interno de preferencias de la v1 para no perder datos
 * al actualizar a musicLINE (mismo paquete).
 */
public class Store {
    private final SharedPreferences prefs;

    public Store(Context ctx) {
        prefs = ctx.getSharedPreferences("musicpipe", Context.MODE_PRIVATE);
    }

    private List<Song> readSongs(String key) {
        List<Song> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(Song.fromJson(arr.getJSONObject(i)));
        } catch (JSONException ignored) {}
        return out;
    }

    private void writeSongs(String key, List<Song> list) {
        JSONArray arr = new JSONArray();
        for (Song s : list) arr.put(s.toJson());
        prefs.edit().putString(key, arr.toString())
                .putLong("data_modified_at", System.currentTimeMillis()).apply();
    }

    public long dataModifiedAt() { return prefs.getLong("data_modified_at", 0); }
    public void touchDataModified() {
        prefs.edit().putLong("data_modified_at", System.currentTimeMillis()).apply();
    }

    public List<Song> favorites() { return readSongs("favorites"); }
    public List<Song> history() { return readSongs("history"); }

    public boolean isFavorite(Song song) {
        if (song == null) return false;
        for (Song s : favorites()) if (s.url.equals(song.url)) return true;
        return false;
    }

    public boolean toggleFavorite(Song song) {
        List<Song> favs = favorites();
        for (int i = 0; i < favs.size(); i++) {
            if (favs.get(i).url.equals(song.url)) {
                favs.remove(i);
                writeSongs("favorites", favs);
                return false;
            }
        }
        favs.add(0, song);
        writeSongs("favorites", favs);
        return true;
    }

    public void addHistory(Song song) {
        List<Song> hist = history();
        for (int i = hist.size() - 1; i >= 0; i--) {
            if (hist.get(i).url.equals(song.url)) hist.remove(i);
        }
        hist.add(0, song);
        while (hist.size() > 50) hist.remove(hist.size() - 1);
        writeSongs("history", hist);
    }

    // ---------- Playlists ----------
    public static class Playlist {
        public String name;
        public List<Song> songs = new ArrayList<>();
        public Playlist(String name) { this.name = name; }
    }

    public List<Playlist> playlists() {
        List<Playlist> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("playlists", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Playlist p = new Playlist(o.optString("name", "Playlist"));
                JSONArray songs = o.optJSONArray("songs");
                if (songs != null) {
                    for (int j = 0; j < songs.length(); j++) {
                        p.songs.add(Song.fromJson(songs.getJSONObject(j)));
                    }
                }
                out.add(p);
            }
        } catch (JSONException ignored) {}
        return out;
    }

    public void savePlaylists(List<Playlist> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Playlist p : list) {
                JSONObject o = new JSONObject();
                o.put("name", p.name);
                JSONArray songs = new JSONArray();
                for (Song s : p.songs) songs.put(s.toJson());
                o.put("songs", songs);
                arr.put(o);
            }
            prefs.edit().putString("playlists", arr.toString())
                    .putLong("data_modified_at", System.currentTimeMillis()).apply();
        } catch (JSONException ignored) {}
    }

    public int createPlaylist(String name) {
        List<Playlist> list = playlists();
        list.add(new Playlist(name));
        savePlaylists(list);
        return list.size() - 1;
    }

    public void renamePlaylist(int index, String name) {
        List<Playlist> list = playlists();
        if (index >= 0 && index < list.size()) {
            list.get(index).name = name;
            savePlaylists(list);
        }
    }

    public void deletePlaylist(int index) {
        List<Playlist> list = playlists();
        if (index >= 0 && index < list.size()) {
            list.remove(index);
            savePlaylists(list);
        }
    }

    public boolean addToPlaylist(int index, Song song) {
        List<Playlist> list = playlists();
        if (index < 0 || index >= list.size()) return false;
        for (Song s : list.get(index).songs) {
            if (s.url.equals(song.url)) return false;
        }
        list.get(index).songs.add(song);
        savePlaylists(list);
        return true;
    }

    public void removeFromPlaylist(int index, String url) {
        List<Playlist> list = playlists();
        if (index < 0 || index >= list.size()) return;
        List<Song> songs = list.get(index).songs;
        for (int i = songs.size() - 1; i >= 0; i--) {
            if (songs.get(i).url.equals(url)) songs.remove(i);
        }
        savePlaylists(list);
    }

    // ---------- Ajustes ----------
    public int downloadQuality() { return prefs.getInt("dl_quality", 1); }
    public void setDownloadQuality(int q) { prefs.edit().putInt("dl_quality", q).apply(); }
    public boolean wifiOnly() { return prefs.getBoolean("dl_wifi_only", false); }
    public void setWifiOnly(boolean v) { prefs.edit().putBoolean("dl_wifi_only", v).apply(); }
    public boolean shuffle() { return prefs.getBoolean("shuffle", false); }
    public void setShuffle(boolean v) { prefs.edit().putBoolean("shuffle", v).apply(); }
    public int repeatMode() { return prefs.getInt("repeat", 0); }
    public void setRepeatMode(int v) { prefs.edit().putInt("repeat", v).apply(); }
    public boolean eqEnabled() { return prefs.getBoolean("eq_enabled", false); }
    public void setEqEnabled(boolean v) { prefs.edit().putBoolean("eq_enabled", v).apply(); }
    public int eqPreset() { return prefs.getInt("eq_preset", 0); }
    public void setEqPreset(int v) { prefs.edit().putInt("eq_preset", v).apply(); }
    public boolean normalize() { return prefs.getBoolean("normalize", false); }
    public void setNormalize(boolean v) { prefs.edit().putBoolean("normalize", v).apply(); }
    public int normalizeGainMb() { return prefs.getInt("normalize_gain", 400); }
    public void setNormalizeGainMb(int v) { prefs.edit().putInt("normalize_gain", v).apply(); }
    public float playbackSpeed() { return prefs.getFloat("playback_speed", 1f); }
    public void setPlaybackSpeed(float v) { prefs.edit().putFloat("playback_speed", v).apply(); }
    public boolean onlyDownloaded() { return prefs.getBoolean("only_downloaded", false); }
    public void setOnlyDownloaded(boolean v) { prefs.edit().putBoolean("only_downloaded", v).apply(); }
    public int downloadSort() { return prefs.getInt("download_sort", 0); }
    public void setDownloadSort(int v) { prefs.edit().putInt("download_sort", v).apply(); }
    public long lastUpdateCheckAt() { return prefs.getLong("last_update_check_at", 0); }
    public void setLastUpdateCheckAt(long v) {
        prefs.edit().putLong("last_update_check_at", v).apply();
    }
    public int streamQuality() { return prefs.getInt("stream_quality", 1); }
    public void setStreamQuality(int v) { prefs.edit().putInt("stream_quality", v).apply(); }
    public boolean prefetchEnabled() { return prefs.getBoolean("prefetch_enabled", true); }
    public void setPrefetchEnabled(boolean v) { prefs.edit().putBoolean("prefetch_enabled", v).apply(); }
    public boolean prefetchWifiOnly() { return prefs.getBoolean("prefetch_wifi_only", false); }
    public void setPrefetchWifiOnly(boolean v) { prefs.edit().putBoolean("prefetch_wifi_only", v).apply(); }
    public boolean updateWifiOnly() { return prefs.getBoolean("update_wifi_only", false); }
    public void setUpdateWifiOnly(boolean v) {
        prefs.edit().putBoolean("update_wifi_only", v).apply();
    }
    public String syncTreeUri() { return prefs.getString("sync_tree_uri", ""); }
    public void setSyncTreeUri(String v) {
        prefs.edit().putString("sync_tree_uri", v == null ? "" : v).apply();
    }
    public long lastSyncAt() { return prefs.getLong("last_sync_at", 0); }
    public void setLastSyncAt(long v) { prefs.edit().putLong("last_sync_at", v).apply(); }
    public int crossfadeSeconds() { return prefs.getInt("crossfade_seconds", 3); }
    public void setCrossfadeSeconds(int v) { prefs.edit().putInt("crossfade_seconds", v).apply(); }
    public int themeVariant() { return prefs.getInt("theme_variant", 0); }
    public void setThemeVariant(int v) { prefs.edit().putInt("theme_variant", v).apply(); }
    public boolean reduceAnimations() { return prefs.getBoolean("reduce_animations", false); }
    public void setReduceAnimations(boolean v) {
        prefs.edit().putBoolean("reduce_animations", v).apply();
    }
    public boolean autoBackup() { return prefs.getBoolean("auto_backup", true); }
    public void setAutoBackup(boolean v) { prefs.edit().putBoolean("auto_backup", v).apply(); }
    public long lastAutoBackupAt() { return prefs.getLong("last_auto_backup_at", 0); }
    public void setLastAutoBackupAt(long v) { prefs.edit().putLong("last_auto_backup_at", v).apply(); }
    public long lastSyncExportedAt() { return prefs.getLong("last_sync_exported_at", 0); }
    public void setLastSyncExportedAt(long v) {
        prefs.edit().putLong("last_sync_exported_at", v).apply();
    }

    // ---------- Sesión para reanudar donde ibas ----------
    public static class Session {
        public List<Song> queue = new ArrayList<>();
        public int index = -1;
        public int positionMs = 0;
    }
    public void saveSession(List<Song> queue, int index, int positionMs) {
        if (queue == null || queue.isEmpty() || index < 0 || index >= queue.size()) {
            prefs.edit().remove("session_queue").remove("session_index")
                    .remove("session_position").apply();
            return;
        }
        JSONArray arr = new JSONArray();
        for (Song song : queue) arr.put(song.toJson());
        prefs.edit().putString("session_queue", arr.toString())
                .putInt("session_index", index)
                .putInt("session_position", Math.max(0, positionMs)).apply();
    }
    public Session session() {
        Session out = new Session();
        out.queue = readSongs("session_queue");
        out.index = prefs.getInt("session_index", -1);
        out.positionMs = prefs.getInt("session_position", 0);
        if (out.index < 0 || out.index >= out.queue.size()) {
            out.queue = new ArrayList<>();
            out.index = -1;
            out.positionMs = 0;
        }
        return out;
    }
    public boolean hasSession() { return session().index >= 0; }
    public void clearSession() { saveSession(null, -1, 0); }

    // ---------- Respaldo JSON ----------
    public String exportJson() throws JSONException {
        JSONObject root = new JSONObject();
        root.put("app", "musicLINE");
        root.put("backupVersion", 1);
        root.put("exportedAt", System.currentTimeMillis());
        root.put("favorites", songsToJson(favorites()));
        root.put("history", songsToJson(history()));
        JSONArray pls = new JSONArray();
        for (Playlist p : playlists()) {
            JSONObject o = new JSONObject();
            o.put("name", p.name);
            o.put("songs", songsToJson(p.songs));
            pls.put(o);
        }
        root.put("playlists", pls);
        JSONObject settings = new JSONObject();
        settings.put("dl_quality", downloadQuality());
        settings.put("dl_wifi_only", wifiOnly());
        settings.put("shuffle", shuffle());
        settings.put("repeat", repeatMode());
        settings.put("eq_enabled", eqEnabled());
        settings.put("eq_preset", eqPreset());
        settings.put("normalize", normalize());
        settings.put("normalize_gain", normalizeGainMb());
        settings.put("playback_speed", playbackSpeed());
        settings.put("only_downloaded", onlyDownloaded());
        settings.put("download_sort", downloadSort());
        settings.put("update_wifi_only", updateWifiOnly());
        settings.put("stream_quality", streamQuality());
        settings.put("prefetch_enabled", prefetchEnabled());
        settings.put("prefetch_wifi_only", prefetchWifiOnly());
        settings.put("crossfade_seconds", crossfadeSeconds());
        settings.put("auto_backup", autoBackup());
        settings.put("theme_variant", themeVariant());
        settings.put("reduce_animations", reduceAnimations());
        root.put("settings", settings);
        return root.toString(2);
    }

    private JSONArray songsToJson(List<Song> songs) {
        JSONArray arr = new JSONArray();
        for (Song s : songs) arr.put(s.toJson());
        return arr;
    }

    /** Valida antes de tocar datos; si falla, no modifica nada. */
    public String importJson(String text) throws JSONException {
        JSONObject root = new JSONObject(text);
        if (!root.has("favorites") && !root.has("playlists") && !root.has("history")) {
            throw new JSONException("El archivo no parece un respaldo de musicLINE.");
        }
        List<Song> favs = parseSongs(root.optJSONArray("favorites"));
        List<Song> hist = parseSongs(root.optJSONArray("history"));
        List<Playlist> pls = new ArrayList<>();
        JSONArray plsArr = root.optJSONArray("playlists");
        if (plsArr != null) {
            for (int i = 0; i < plsArr.length(); i++) {
                JSONObject o = plsArr.getJSONObject(i);
                Playlist p = new Playlist(o.optString("name", "Playlist"));
                p.songs = parseSongs(o.optJSONArray("songs"));
                pls.add(p);
            }
        }
        JSONObject settings = root.optJSONObject("settings");
        writeSongs("favorites", favs);
        writeSongs("history", hist);
        savePlaylists(pls);
        if (settings != null) {
            prefs.edit()
                    .putInt("dl_quality", clamp(settings.optInt("dl_quality", 1), 0, 2))
                    .putBoolean("dl_wifi_only", settings.optBoolean("dl_wifi_only", false))
                    .putBoolean("shuffle", settings.optBoolean("shuffle", false))
                    .putInt("repeat", clamp(settings.optInt("repeat", 0), 0, 2))
                    .putBoolean("eq_enabled", settings.optBoolean("eq_enabled", false))
                    .putInt("eq_preset", Math.max(0, settings.optInt("eq_preset", 0)))
                    .putBoolean("normalize", settings.optBoolean("normalize", false))
                    .putInt("normalize_gain", clamp(settings.optInt("normalize_gain", 400), 0, 1000))
                    .putFloat("playback_speed", (float) Math.max(0.5,
                            Math.min(2.0, settings.optDouble("playback_speed", 1.0))))
                    .putBoolean("only_downloaded", settings.optBoolean("only_downloaded", false))
                    .putInt("download_sort", clamp(settings.optInt("download_sort", 0), 0, 3))
                    .putBoolean("update_wifi_only", settings.optBoolean("update_wifi_only", false))
                    .putInt("stream_quality", clamp(settings.optInt("stream_quality", 1), 0, 2))
                    .putBoolean("prefetch_enabled", settings.optBoolean("prefetch_enabled", true))
                    .putBoolean("prefetch_wifi_only", settings.optBoolean("prefetch_wifi_only", false))
                    .putInt("crossfade_seconds", clamp(settings.optInt("crossfade_seconds", 3), 0, 8))
                    .putBoolean("auto_backup", settings.optBoolean("auto_backup", true))
                    .putInt("theme_variant", clamp(settings.optInt("theme_variant", 0), 0, 3))
                    .putBoolean("reduce_animations", settings.optBoolean("reduce_animations", false))
                    .apply();
        }
        long exportedAt = root.optLong("exportedAt", 0);
        if (exportedAt > 0) {
            prefs.edit().putLong("data_modified_at", exportedAt).apply();
        }
        return favs.size() + " favoritos, " + pls.size() + " playlists y " +
                hist.size() + " del historial";
    }

    private List<Song> parseSongs(JSONArray arr) throws JSONException {
        List<Song> out = new ArrayList<>();
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            Song s = Song.fromJson(arr.getJSONObject(i));
            if (s.url == null || s.url.isEmpty()) {
                throw new JSONException("Hay una canción sin enlace en el respaldo.");
            }
            out.add(s);
        }
        return out;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
