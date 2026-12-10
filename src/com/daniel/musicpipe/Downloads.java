package com.daniel.musicpipe;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.media.MediaMetadataRetriever;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Descargas offline: cola secuencial, pausa/reanudar con Range, cancelar,
 * reintentar, calidad por bitrate, solo Wi-Fi, portada local y metadatos
 * persistentes en filesDir/downloads.json. Los parciales quedan como .part
 * y nunca se marcan completos hasta terminar y renombrar.
 */
public class Downloads {
    public static final int ST_QUEUED = 0;
    public static final int ST_DOWNLOADING = 1;
    public static final int ST_PAUSED = 2;
    public static final int ST_DONE = 3;
    public static final int ST_ERROR = 4;
    public static final int ST_BROKEN = 5;

    public interface Listener { void onDownloadsChanged(); }

    public static class Entry {
        public Song song;
        public int state = ST_QUEUED;
        public long bytes = 0;
        public long total = -1;
        public String fileName = "";
        public String coverName = "";
        public String error = "";
        public int quality = 1;
        public long addedAt = System.currentTimeMillis();
        volatile boolean pauseRequested = false;
        volatile boolean cancelRequested = false;

        public String id() { return idFor(song.url); }
        public int percent() {
            if (state == ST_DONE) return 100;
            if (total <= 0) return 0;
            return (int) Math.min(100, bytes * 100 / total);
        }
    }

    private static Downloads instance;
    public static synchronized Downloads get(Context ctx) {
        if (instance == null) instance = new Downloads(ctx.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Store store;
    private final File dir;
    private final File metaFile;
    private final List<Entry> entries = new ArrayList<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Listener listener;
    private boolean workerRunning = false;
    private long lastSave = 0;

    private Downloads(Context ctx) {
        this.ctx = ctx;
        this.store = new Store(ctx);
        dir = new File(ctx.getFilesDir(), "downloads");
        if (!dir.exists()) dir.mkdirs();
        metaFile = new File(ctx.getFilesDir(), "downloads.json");
        load();
    }

    public void setListener(Listener l) { listener = l; }

    public static String idFor(String url) {
        if (url == null) return "sin-id";
        Matcher m = Pattern.compile("[?&]v=([A-Za-z0-9_-]{6,})").matcher(url);
        if (m.find()) return m.group(1);
        m = Pattern.compile("youtu\\.be/([A-Za-z0-9_-]{6,})").matcher(url);
        if (m.find()) return m.group(1);
        m = Pattern.compile("/(?:shorts|live|embed)/([A-Za-z0-9_-]{6,})").matcher(url);
        if (m.find()) return m.group(1);
        return "h" + Integer.toHexString(url.hashCode());
    }

    public synchronized List<Entry> entries() { return new ArrayList<>(entries); }

    public synchronized Entry find(String url) {
        String id = idFor(url);
        for (Entry e : entries) if (e.id().equals(id)) return e;
        return null;
    }

    public synchronized boolean isDownloaded(Song song) {
        return localFile(song) != null;
    }

    public synchronized File localFile(Song song) {
        Entry e = song == null ? null : find(song.url);
        if (e != null && e.state == ST_DONE) {
            File f = audioFile(e);
            if (validateAudioFile(f, 0) == null) return f;
            e.state = ST_BROKEN;
            e.error = "Archivo dañado o incompleto. Toca Reparar descargas.";
            save();
            notifyChanged();
        }
        return null;
    }

    /** Marca una descarga como dañada sin borrarla hasta repararla. */
    public synchronized void markBroken(Song song, String reason) {
        Entry e = song == null ? null : find(song.url);
        if (e == null) return;
        e.state = ST_BROKEN;
        e.error = reason == null || reason.isEmpty()
                ? "Archivo dañado o incompleto. Toca Reparar descargas." : reason;
        save();
        notifyChanged();
    }

    /** Revisa archivos marcados como completos y devuelve cuántos están dañados. */
    public synchronized int scanBroken() {
        int broken = 0;
        for (Entry e : entries) {
            if (e.state == ST_DONE && validateAudioFile(audioFile(e),
                    e.song == null ? 0 : e.song.duration) != null) {
                e.state = ST_BROKEN;
                e.error = "Archivo dañado o incompleto. Toca Reparar descargas.";
            }
            if (e.state == ST_BROKEN) broken++;
        }
        if (broken > 0) { save(); notifyChanged(); }
        return broken;
    }

    public synchronized int brokenCount() {
        int n = 0;
        for (Entry e : entries) if (e.state == ST_BROKEN) n++;
        return n;
    }

    /** Re-descarga desde cero las dañadas; no toca las sanas. */
    public synchronized int repairBroken() {
        int n = 0;
        for (Entry e : entries) {
            if (e.state != ST_BROKEN) continue;
            removeEntryFiles(e);
            e.bytes = 0;
            e.total = -1;
            e.error = "";
            e.pauseRequested = false;
            e.cancelRequested = false;
            e.quality = store.downloadQuality();
            e.state = ST_QUEUED;
            n++;
        }
        if (n > 0) { save(); notifyChanged(); startWorker(); }
        return n;
    }

    /**
     * Validación local: tamaño mínimo, cabecera reconocible y duración legible.
     * Devuelve null si está bien o el motivo si está dañado.
     */
    public static String validateAudioFile(File f, long expectedDurationSec) {
        if (f == null || !f.exists()) return "El archivo descargado ya no está.";
        if (f.length() < 16384) return "La descarga quedó incompleta.";
        byte[] head = new byte[16];
        int read = 0;
        try (InputStream in = new FileInputStream(f)) {
            while (read < head.length) {
                int n = in.read(head, read, head.length - read);
                if (n < 0) break;
                read += n;
            }
        } catch (Exception e) {
            return "No se pudo leer el archivo descargado.";
        }
        String h = new String(head, 0, Math.max(0, read), StandardCharsets.ISO_8859_1);
        boolean known = h.contains("ftyp") || h.startsWith("ID3")
                || h.startsWith("OggS") || h.startsWith("RIFF")
                || (read >= 4 && (head[0] & 0xFF) == 0x1A && (head[1] & 0xFF) == 0x45
                    && (head[2] & 0xFF) == 0xDF && (head[3] & 0xFF) == 0xA3)
                || (read >= 2 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0);
        if (!known) return "El archivo descargado no parece audio válido.";
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(f.getAbsolutePath());
            String dur = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            long durationMs = dur == null ? 0 : Long.parseLong(dur);
            if (durationMs <= 0) return "No se pudo leer la duración del audio descargado.";
            if (expectedDurationSec > 20 && durationMs < expectedDurationSec * 700L) {
                return "La descarga quedó incompleta.";
            }
        } catch (Exception e) {
            return "El audio descargado está dañado.";
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
        return null;
    }

    public File audioFile(Entry e) { return new File(dir, e.fileName); }
    public File coverFile(Entry e) {
        return e.coverName == null || e.coverName.isEmpty() ? null : new File(dir, e.coverName);
    }
    private File partFile(Entry e) { return new File(dir, e.id() + ".part"); }

    public synchronized long totalBytesUsed() {
        long sum = 0;
        for (Entry e : entries) {
            File f = audioFile(e);
            if (f.exists()) sum += f.length();
            File c = coverFile(e);
            if (c != null && c.exists()) sum += c.length();
            File p = partFile(e);
            if (p.exists()) sum += p.length();
        }
        return sum;
    }

    // ---------- Acciones ----------
    public synchronized void enqueue(Song song) {
        Entry e = find(song.url);
        if (e == null) {
            e = new Entry();
            e.song = song;
            e.quality = store.downloadQuality();
            entries.add(0, e);
        } else {
            e.song = song;
            if (e.state == ST_DONE && validateAudioFile(audioFile(e), song.duration) == null) {
                notifyChanged(); return;
            }
            if (e.state == ST_DONE || e.state == ST_BROKEN) {
                removeEntryFiles(e);
                e.bytes = 0;
                e.total = -1;
            }
            e.quality = store.downloadQuality();
        }
        e.pauseRequested = false;
        e.cancelRequested = false;
        e.error = "";
        e.state = ST_QUEUED;
        save();
        notifyChanged();
        startWorker();
    }

    public synchronized void enqueueAll(List<Song> songs) {
        for (Song s : songs) {
            Entry e = find(s.url);
            if (e != null && e.state == ST_DONE
                    && validateAudioFile(audioFile(e), s.duration) == null) continue;
            if (e != null && (e.state == ST_DONE || e.state == ST_BROKEN)) {
                removeEntryFiles(e);
                e.bytes = 0;
                e.total = -1;
            }
            if (e == null) {
                e = new Entry();
                e.song = s;
                entries.add(e);
            }
            e.song = s;
            e.quality = store.downloadQuality();
            e.pauseRequested = false;
            e.cancelRequested = false;
            e.error = "";
            e.state = ST_QUEUED;
        }
        save();
        notifyChanged();
        startWorker();
    }

    public synchronized void pause(Entry e) {
        if (e.state == ST_DOWNLOADING || e.state == ST_QUEUED) {
            e.pauseRequested = true;
            if (e.state == ST_QUEUED) e.state = ST_PAUSED;
            save();
            notifyChanged();
        }
    }

    public synchronized void resume(Entry e) {
        if (e.state == ST_BROKEN) {
            removeEntryFiles(e);
            e.bytes = 0;
            e.total = -1;
            e.pauseRequested = false;
            e.cancelRequested = false;
            e.error = "";
            e.state = ST_QUEUED;
            save();
            notifyChanged();
            startWorker();
        } else if (e.state == ST_PAUSED || e.state == ST_ERROR) {
            e.pauseRequested = false;
            e.cancelRequested = false;
            e.error = "";
            e.state = ST_QUEUED;
            save();
            notifyChanged();
            startWorker();
        }
    }

    public synchronized void cancel(Entry e) {
        e.cancelRequested = true;
        e.pauseRequested = false;
        if (e.state != ST_DOWNLOADING) {
            removeEntryFiles(e);
            entries.remove(e);
            save();
            notifyChanged();
        }
        // Si está descargando, el worker lo quita al notar la cancelación.
    }

    public synchronized void delete(Entry e) {
        e.cancelRequested = true;
        if (e.state != ST_DOWNLOADING) {
            removeEntryFiles(e);
            entries.remove(e);
            save();
            notifyChanged();
        }
    }

    public synchronized void deleteAll() {
        for (Entry e : new ArrayList<>(entries)) {
            e.cancelRequested = true;
            if (e.state != ST_DOWNLOADING) {
                removeEntryFiles(e);
                entries.remove(e);
            }
        }
        save();
        notifyChanged();
    }

    private void removeEntryFiles(Entry e) {
        try { audioFile(e).delete(); } catch (Exception ignored) {}
        try { partFile(e).delete(); } catch (Exception ignored) {}
        File c = coverFile(e);
        if (c != null) try { c.delete(); } catch (Exception ignored) {}
    }

    // ---------- Worker ----------
    private void startWorker() {
        synchronized (this) {
            if (workerRunning) return;
            workerRunning = true;
        }
        new Thread(this::workerLoop, "musicline-downloads").start();
    }

    private void workerLoop() {
        while (true) {
            Entry next = null;
            synchronized (this) {
                for (Entry e : entries) {
                    if (e.state == ST_QUEUED) { next = e; break; }
                }
                if (next == null) {
                    workerRunning = false;
                    return;
                }
                next.state = ST_DOWNLOADING;
                next.error = "";
                save();
            }
            notifyChanged();
            downloadOne(next);
            synchronized (this) {
                if (next.cancelRequested) {
                    removeEntryFiles(next);
                    entries.remove(next);
                }
                save();
            }
            notifyChanged();
        }
    }

    private void downloadOne(Entry e) {
        try {
            if (store.wifiOnly() && !onWifi()) {
                e.state = ST_PAUSED;
                e.error = "Esperando Wi-Fi (solo Wi-Fi activado).";
                return;
            }
            // Misma caché/deduplicación que la reproducción: si ya sonó o
            // fue pre-resuelta, descargar no vuelve a extraer.
            FastExtractor.Resolved chosen =
                    FastExtractor.resolveSync(ctx, e.song.url, e.quality);
            String ext = "M4A".equals(chosen.format) ? ".m4a"
                    : "WEBMA_OPUS".equals(chosen.format) ? ".webm" : ".audio";
            e.fileName = e.id() + ext;
            downloadCover(e);
            File part = partFile(e);
            long existing = part.exists() ? part.length() : 0;
            HttpURLConnection conn = open(chosen.audioUrl);
            if (existing > 0) conn.setRequestProperty("Range", "bytes=" + existing + "-");
            int code = conn.getResponseCode();
            boolean append = false;
            if (code == 206 && existing > 0) {
                append = true;
                e.total = existing + Math.max(0, conn.getContentLengthLong());
            } else if (code == 200) {
                existing = 0;
                e.total = conn.getContentLengthLong();
            } else if (code == 416 && existing > 0) {
                // Ya estaba completo en el parcial.
                finishPart(e, part);
                return;
            } else {
                throw new Exception("El servidor respondió HTTP " + code + ".");
            }
            e.bytes = existing;
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(part, append)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (e.cancelRequested) {
                        out.flush();
                        try { out.getFD().sync(); } catch (Exception ignored) {}
                        return;
                    }
                    if (e.pauseRequested) {
                        out.flush();
                        try { out.getFD().sync(); } catch (Exception ignored) {}
                        e.state = ST_PAUSED;
                        e.bytes = part.length();
                        saveThrottled(true);
                        return;
                    }
                    if (store.wifiOnly() && !onWifi()) {
                        out.flush();
                        try { out.getFD().sync(); } catch (Exception ignored) {}
                        e.state = ST_PAUSED;
                        e.error = "Pausada: se perdió el Wi-Fi.";
                        e.bytes = part.length();
                        saveThrottled(true);
                        return;
                    }
                    out.write(buf, 0, n);
                    e.bytes += n;
                    saveThrottled(false);
                    notifyChangedThrottled();
                }
                out.flush();
                try { out.getFD().sync(); } catch (Exception ignored) {}
            }
            if (e.cancelRequested) return;
            if (e.total > 0 && part.length() < e.total) {
                throw new Exception("La descarga quedó incompleta; toca reintentar.");
            }
            finishPart(e, part);
        } catch (Exception ex) {
            if (e.cancelRequested) return;
            e.state = ST_ERROR;
            e.error = PlaybackService.friendlyError(ex);
            File part = partFile(e);
            e.bytes = part.exists() ? part.length() : 0;
        }
    }

    private void finishPart(Entry e, File part) throws Exception {
        String problem = validateAudioFile(part, e.song == null ? 0 : e.song.duration);
        if (problem != null) {
            e.state = ST_BROKEN;
            e.error = problem + " Toca Reparar descargas.";
            e.bytes = part.exists() ? part.length() : 0;
            save();
            notifyChanged();
            return;
        }
        File dest = audioFile(e);
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) {
            // Copia de respaldo si rename falla entre volúmenes.
            try (InputStream in = new FileInputStream(part);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            part.delete();
        }
        e.bytes = dest.length();
        e.total = dest.length();
        e.addedAt = System.currentTimeMillis();
        e.state = ST_DONE;
        e.error = "";
    }

    private void downloadCover(Entry e) {
        try {
            if (e.song.thumb == null || e.song.thumb.isEmpty()) return;
            String name = e.id() + ".jpg";
            File f = new File(dir, name);
            if (f.exists() && f.length() > 0) { e.coverName = name; return; }
            HttpURLConnection conn = open(e.song.thumb);
            if (conn.getResponseCode() != 200) return;
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new FileOutputStream(f)) {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            if (f.length() > 0) e.coverName = name;
            else f.delete();
        } catch (Exception ignored) {}
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36");
        return conn;
    }

    /**
     * Calidad: 0 ahorro = menor bitrate razonable; 1 normal = M4A cercano a
     * 128 kbps; 2 alta = mayor bitrate (prefiere M4A si empata en compatibilidad).
     */
    static AudioStream pickByQuality(StreamInfo info, int quality) {
        List<AudioStream> streams = new ArrayList<>();
        for (AudioStream a : info.getAudioStreams()) {
            if (a.getUrl() != null && !a.getUrl().isEmpty()) streams.add(a);
        }
        if (streams.isEmpty()) return null;
        AudioStream best = null;
        for (AudioStream a : streams) {
            if (best == null) { best = a; continue; }
            int br = a.getAverageBitrate(), bb = best.getAverageBitrate();
            if (quality == 0) {
                if (br > 0 && (bb <= 0 || br < bb)) best = a;
            } else if (quality == 2) {
                if (br > bb) best = a;
                else if (br == bb && a.getFormat() == MediaFormat.M4A
                        && best.getFormat() != MediaFormat.M4A) best = a;
            } else {
                // Normal: prefiere M4A y bitrate cercano a 128 kbps.
                int scoreA = Math.abs(br - 128) + (a.getFormat() == MediaFormat.M4A ? 0 : 40);
                int scoreB = Math.abs(bb - 128) + (best.getFormat() == MediaFormat.M4A ? 0 : 40);
                if (scoreA < scoreB) best = a;
            }
        }
        return best;
    }

    public boolean onWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- Persistencia ----------
    private void load() {
        try {
            if (!metaFile.exists()) return;
            byte[] data = new byte[(int) metaFile.length()];
            try (InputStream in = new FileInputStream(metaFile)) {
                int off = 0, n;
                while (off < data.length && (n = in.read(data, off, data.length - off)) != -1) {
                    off += n;
                }
            }
            JSONArray arr = new JSONArray(new String(data, StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Entry e = new Entry();
                e.song = Song.fromJson(o.getJSONObject("song"));
                e.state = o.optInt("state", ST_PAUSED);
                e.bytes = o.optLong("bytes", 0);
                e.total = o.optLong("total", -1);
                e.fileName = o.optString("fileName", "");
                e.coverName = o.optString("coverName", "");
                e.error = o.optString("error", "");
                e.quality = o.optInt("quality", 1);
                e.addedAt = o.optLong("addedAt", 0);
                // Recuperación: lo que iba descargando queda pausado, no completo.
                if (e.state == ST_DOWNLOADING || e.state == ST_QUEUED) {
                    e.state = ST_PAUSED;
                    File part = partFile(e);
                    e.bytes = part.exists() ? part.length() : 0;
                }
                if (e.state == ST_DONE
                        && validateAudioFile(audioFile(e), e.song.duration) != null) {
                    e.state = ST_BROKEN;
                    e.error = "Archivo dañado o incompleto. Toca Reparar descargas.";
                }
                entries.add(e);
            }
        } catch (Exception ignored) {}
    }

    private synchronized void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : entries) {
                JSONObject o = new JSONObject();
                o.put("song", e.song.toJson());
                o.put("state", e.state);
                o.put("bytes", e.bytes);
                o.put("total", e.total);
                o.put("fileName", e.fileName);
                o.put("coverName", e.coverName);
                o.put("error", e.error);
                o.put("quality", e.quality);
                o.put("addedAt", e.addedAt);
                arr.put(o);
            }
            File tmp = new File(ctx.getFilesDir(), "downloads.json.tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(metaFile)) {
                try (OutputStream out = new FileOutputStream(metaFile)) {
                    out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                }
                tmp.delete();
            }
            lastSave = System.currentTimeMillis();
        } catch (Exception ignored) {}
    }

    private void saveThrottled(boolean force) {
        long now = System.currentTimeMillis();
        if (force || now - lastSave > 1500) save();
    }

    private long lastNotify = 0;
    private void notifyChangedThrottled() {
        long now = System.currentTimeMillis();
        if (now - lastNotify > 700) {
            lastNotify = now;
            notifyChanged();
        }
    }

    private void notifyChanged() {
        if (listener != null) {
            main.post(() -> { if (listener != null) listener.onDownloadsChanged(); });
        }
    }

    public static String fmtBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.0f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
    }

    public static String stateText(Entry e) {
        switch (e.state) {
            case ST_QUEUED: return "En cola";
            case ST_DOWNLOADING:
                return "Descargando " + e.percent() + "% · " + fmtBytes(e.bytes) +
                        (e.total > 0 ? " / " + fmtBytes(e.total) : "");
            case ST_PAUSED:
                return (e.error != null && !e.error.isEmpty()) ? e.error
                        : "Pausada " + e.percent() + "%";
            case ST_DONE: return "Descargada · " + fmtBytes(e.bytes);
            case ST_ERROR:
                return (e.error != null && !e.error.isEmpty()) ? e.error : "Error al descargar";
            case ST_BROKEN:
                return (e.error != null && !e.error.isEmpty()) ? e.error
                        : "Dañada · toca Reparar descargas";
            default: return "";
        }
    }
}
