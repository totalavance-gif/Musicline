package com.daniel.musicpipe;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONObject;
import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motor rápido sobre NewPipeExtractor (v2.3.0):
 * caché de streams resueltos (memoria + disco, con expiración),
 * deduplicación de extracciones en curso, pool con prioridades
 * (la canción tocada va antes que el prefetch), prefetch de la
 * siguiente, caché de búsqueda stale-while-revalidate y caché de
 * miniaturas en memoria/disco con límite de tamaño.
 */
public final class FastExtractor {
    private FastExtractor() {}

    public static final int PRIORITY_PREFETCH = 0;
    public static final int PRIORITY_NORMAL = 1;
    public static final int PRIORITY_USER = 2;

    private static final long STREAM_CACHE_MAX_AGE_MS = 5L * 60 * 60 * 1000;
    private static final long STREAM_MIN_REMAINING_MS = 10L * 60 * 1000;
    private static final int STREAM_CACHE_MAX_ENTRIES = 120;
    private static final long SEARCH_FRESH_MS = 5L * 60 * 1000;
    private static final int SEARCH_CACHE_MAX_QUERIES = 25;
    private static final long THUMB_DISK_MAX_BYTES = 30L * 1024 * 1024;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // Pool de extracción con prioridades: 3 hilos, la petición del
    // usuario salta delante del prefetch en cola.
    private static final ThreadPoolExecutor EXTRACT_POOL = new ThreadPoolExecutor(
            3, 3, 30, TimeUnit.SECONDS, new PriorityBlockingQueue<Runnable>(),
            r -> {
                Thread t = new Thread(r, "musicline-fast-extract");
                t.setDaemon(true);
                return t;
            });
    private static final java.util.concurrent.ExecutorService SEARCH_POOL =
            Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "musicline-fast-search");
                t.setDaemon(true);
                return t;
            });
    private static final java.util.concurrent.ExecutorService THUMB_POOL =
            Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "musicline-fast-thumb");
                t.setDaemon(true);
                return t;
            });

    public static class Resolved {
        public String audioUrl;
        public int bitrateKbps;
        public String format = "";
        public long expiresAtMs;
        public long resolvedAtMs;
        public boolean fromCache;
        public long extractMs;
        // Metadatos por si vienen de una extracción completa (enlace compartido).
        public String title = "";
        public String artist = "";
        public String thumb = "";
        public long duration = -1;
    }

    public interface ResolveCallback {
        void onResolved(Resolved resolved);
        void onError(Exception error);
    }

    public interface SearchCallback {
        void onResults(List<Song> songs, boolean fromCache, long searchMs);
        void onError(Exception error);
    }

    public interface ThumbCallback {
        void onThumb(Bitmap bitmap);
    }

    private static class PriorityTask implements Runnable, Comparable<PriorityTask> {
        final String key;
        final Runnable body;
        volatile int priority;
        volatile boolean started;
        final long seq;
        PriorityTask(String key, int priority, Runnable body, long seq) {
            this.key = key; this.priority = priority; this.body = body; this.seq = seq;
        }
        @Override public void run() { started = true; body.run(); }
        @Override public int compareTo(PriorityTask other) {
            if (priority != other.priority) return other.priority - priority;
            return Long.compare(seq, other.seq);
        }
    }

    private static long taskSeq = 0;
    private static final Map<String, Resolved> streamCache = new ConcurrentHashMap<>();
    private static final Map<String, List<ResolveCallback>> streamInFlight =
            new ConcurrentHashMap<>();
    private static final Map<String, PriorityTask> streamTasks = new ConcurrentHashMap<>();
    private static volatile boolean streamCacheLoaded = false;

    private static class CachedSearch {
        List<Song> songs;
        long atMs;
    }
    private static final Map<String, CachedSearch> searchCache = new ConcurrentHashMap<>();
    private static final Map<String, List<SearchCallback>> searchInFlight =
            new ConcurrentHashMap<>();
    private static volatile boolean searchCacheLoaded = false;

    private static final LruCache<String, Bitmap> thumbMemory =
            new LruCache<String, Bitmap>(12 * 1024 * 1024) {
                @Override protected int sizeOf(String key, Bitmap value) {
                    return value.getByteCount();
                }
            };
    private static final Map<String, List<ThumbCallback>> thumbInFlight =
            new ConcurrentHashMap<>();

    // ---------- Claves y expiración ----------
    static String videoKey(String url) {
        if (url == null) return "";
        Matcher m = Pattern.compile("(?:[?&]v=|youtu\\.be/|/shorts/|/live/)([A-Za-z0-9_-]{6,})")
                .matcher(url);
        if (m.find()) return m.group(1);
        return url.trim().toLowerCase(Locale.ROOT);
    }

    private static String streamKey(String url, int quality) {
        return videoKey(url) + "|" + quality;
    }

    static long expiryFromUrl(String audioUrl, long nowMs) {
        if (audioUrl != null) {
            Matcher m = Pattern.compile("[?&]expire=(\\d{9,})").matcher(audioUrl);
            if (m.find()) {
                try {
                    long exp = Long.parseLong(m.group(1)) * 1000L;
                    if (exp > nowMs) return Math.min(exp, nowMs + STREAM_CACHE_MAX_AGE_MS);
                } catch (NumberFormatException ignored) {}
            }
        }
        return nowMs + 4L * 60 * 60 * 1000;
    }

    private static boolean usable(Resolved r, long nowMs) {
        return r != null && r.audioUrl != null && !r.audioUrl.isEmpty()
                && r.expiresAtMs - nowMs > STREAM_MIN_REMAINING_MS
                && nowMs - r.resolvedAtMs < STREAM_CACHE_MAX_AGE_MS;
    }

    // ---------- Caché persistente de streams ----------
    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext()
                .getSharedPreferences("musicline_fast_cache", Context.MODE_PRIVATE);
    }

    private static synchronized void loadStreamCache(Context ctx) {
        if (streamCacheLoaded) return;
        streamCacheLoaded = true;
        try {
            JSONObject root = new JSONObject(prefs(ctx).getString("streams", "{}"));
            long now = System.currentTimeMillis();
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject o = root.optJSONObject(key);
                if (o == null) continue;
                Resolved r = new Resolved();
                r.audioUrl = o.optString("u");
                r.bitrateKbps = o.optInt("b");
                r.format = o.optString("f");
                r.expiresAtMs = o.optLong("e");
                r.resolvedAtMs = o.optLong("r");
                r.title = o.optString("t");
                r.artist = o.optString("a");
                r.thumb = o.optString("th");
                r.duration = o.optLong("d", -1);
                if (usable(r, now)) streamCache.put(key, r);
            }
        } catch (Exception ignored) {}
    }

    private static synchronized void saveStreamCache(Context ctx) {
        try {
            List<Map.Entry<String, Resolved>> entries =
                    new ArrayList<>(streamCache.entrySet());
            Collections.sort(entries, (a, b) ->
                    Long.compare(b.getValue().resolvedAtMs, a.getValue().resolvedAtMs));
            JSONObject root = new JSONObject();
            int count = 0;
            for (Map.Entry<String, Resolved> e : entries) {
                if (count++ >= STREAM_CACHE_MAX_ENTRIES) break;
                Resolved r = e.getValue();
                JSONObject o = new JSONObject();
                o.put("u", r.audioUrl);
                o.put("b", r.bitrateKbps);
                o.put("f", r.format);
                o.put("e", r.expiresAtMs);
                o.put("r", r.resolvedAtMs);
                o.put("t", r.title);
                o.put("a", r.artist);
                o.put("th", r.thumb);
                o.put("d", r.duration);
                root.put(e.getKey(), o);
            }
            prefs(ctx).edit().putString("streams", root.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static void invalidate(Context ctx, String songUrl, int quality) {
        loadStreamCache(ctx);
        streamCache.remove(streamKey(songUrl, quality));
        // También otras calidades del mismo video: la URL venció para todas.
        String prefix = videoKey(songUrl) + "|";
        for (String key : new ArrayList<>(streamCache.keySet())) {
            if (key.startsWith(prefix)) streamCache.remove(key);
        }
        saveStreamCache(ctx);
    }

    public static boolean isCached(Context ctx, String songUrl, int quality) {
        loadStreamCache(ctx);
        return usable(streamCache.get(streamKey(songUrl, quality)),
                System.currentTimeMillis());
    }

    // ---------- Selección de stream por calidad de arranque ----------
    /**
     * 0 arranque rápido: M4A de bitrate bajo (~64-96 kbps) para sonar ya.
     * 1 normal: M4A cercano a 128 kbps. 2 alta: mayor bitrate.
     */
    static AudioStream pickAudio(StreamInfo info, int quality) {
        List<AudioStream> streams = new ArrayList<>();
        for (AudioStream a : info.getAudioStreams()) {
            if (a.getUrl() != null && !a.getUrl().isEmpty()) streams.add(a);
        }
        if (streams.isEmpty()) return null;
        AudioStream best = null;
        for (AudioStream a : streams) {
            if (best == null) { best = a; continue; }
            int scoreA = score(a, quality);
            int scoreB = score(best, quality);
            if (scoreA < scoreB) best = a;
        }
        return best;
    }

    private static int score(AudioStream a, int quality) {
        int br = a.getAverageBitrate();
        int formatPenalty = a.getFormat() == MediaFormat.M4A ? 0 : 45;
        if (br <= 0) return 10000 + formatPenalty;
        if (quality == 0) return Math.abs(br - 80) + formatPenalty;
        if (quality == 2) return -br + formatPenalty;
        return Math.abs(br - 128) + formatPenalty;
    }

    private static Resolved fromInfo(StreamInfo info, int quality, long extractMs) {
        AudioStream chosen = pickAudio(info, quality);
        if (chosen == null) return null;
        long now = System.currentTimeMillis();
        Resolved r = new Resolved();
        r.audioUrl = chosen.getUrl();
        r.bitrateKbps = chosen.getAverageBitrate();
        r.format = chosen.getFormat() != null ? chosen.getFormat().name() : "";
        r.resolvedAtMs = now;
        r.expiresAtMs = expiryFromUrl(r.audioUrl, now);
        r.extractMs = extractMs;
        r.title = info.getName() != null ? info.getName() : "";
        r.artist = info.getUploaderName() != null ? info.getUploaderName() : "";
        r.duration = info.getDuration();
        r.thumb = pickThumb(info.getThumbnails());
        return r;
    }

    static String pickThumb(List<Image> images) {
        if (images == null || images.isEmpty()) return "";
        Image best = null;
        for (Image im : images) {
            if (im.getUrl() == null || im.getUrl().isEmpty()) continue;
            if (best == null) { best = im; continue; }
            // Suficiente para lista y portada sin bajar la imagen gigante.
            int scoreA = Math.abs(im.getWidth() - 480);
            int scoreB = Math.abs(best.getWidth() - 480);
            if (scoreA < scoreB) best = im;
        }
        return best != null ? best.getUrl() : "";
    }

    // ---------- Resolución con caché + deduplicación ----------
    public static void resolve(final Context ctx, final String songUrl, final int quality,
                               int priority, boolean forceRefresh,
                               final ResolveCallback callback) {
        final Context app = ctx.getApplicationContext();
        loadStreamCache(app);
        final String key = streamKey(songUrl, quality);
        if (!forceRefresh) {
            Resolved cached = streamCache.get(key);
            if (usable(cached, System.currentTimeMillis())) {
                Resolved hit = copy(cached);
                hit.fromCache = true;
                hit.extractMs = 0;
                Diagnostics.logTiming(app, "extracción (caché)", 0);
                MAIN.post(() -> callback.onResolved(hit));
                return;
            }
        }
        synchronized (streamInFlight) {
            List<ResolveCallback> waiting = streamInFlight.get(key);
            if (waiting != null) {
                waiting.add(callback);
                // Subir prioridad si la tarea aún no arrancó.
                PriorityTask task = streamTasks.get(key);
                if (task != null && !task.started && priority > task.priority) {
                    if (EXTRACT_POOL.remove(task)) {
                        task.priority = priority;
                        EXTRACT_POOL.execute(task);
                    }
                }
                return;
            }
            List<ResolveCallback> first = new ArrayList<>();
            first.add(callback);
            streamInFlight.put(key, first);
        }
        PriorityTask task = new PriorityTask(key, priority, () -> {
            Resolved result = null;
            Exception failure = null;
            long start = System.currentTimeMillis();
            try {
                PlaybackService.ensureExtractor();
                StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, songUrl);
                result = fromInfo(info, quality, System.currentTimeMillis() - start);
                if (result == null) {
                    failure = new Exception("Esta canción no tiene audio disponible.");
                }
            } catch (Exception e) {
                failure = e;
            }
            long elapsed = System.currentTimeMillis() - start;
            Diagnostics.logTiming(app, "extracción", elapsed);
            List<ResolveCallback> callbacks;
            synchronized (streamInFlight) {
                callbacks = streamInFlight.remove(key);
                streamTasks.remove(key);
            }
            if (result != null) {
                streamCache.put(key, result);
                saveStreamCache(app);
            }
            final Resolved finalResult = result;
            final Exception finalFailure = failure;
            if (callbacks != null) {
                MAIN.post(() -> {
                    for (ResolveCallback cb : callbacks) {
                        if (finalResult != null) cb.onResolved(copy(finalResult));
                        else cb.onError(finalFailure);
                    }
                });
            }
        }, ++taskSeq);
        streamTasks.put(key, task);
        EXTRACT_POOL.execute(task);
    }

    private static Resolved copy(Resolved r) {
        Resolved c = new Resolved();
        c.audioUrl = r.audioUrl;
        c.bitrateKbps = r.bitrateKbps;
        c.format = r.format;
        c.expiresAtMs = r.expiresAtMs;
        c.resolvedAtMs = r.resolvedAtMs;
        c.fromCache = r.fromCache;
        c.extractMs = r.extractMs;
        c.title = r.title;
        c.artist = r.artist;
        c.thumb = r.thumb;
        c.duration = r.duration;
        return c;
    }

    /** Resolución síncrona para descargas: aprovecha la misma caché. */
    public static Resolved resolveSync(Context ctx, String songUrl, int quality)
            throws Exception {
        loadStreamCache(ctx);
        String key = streamKey(songUrl, quality);
        Resolved cached = streamCache.get(key);
        if (usable(cached, System.currentTimeMillis())) {
            Resolved hit = copy(cached);
            hit.fromCache = true;
            return hit;
        }
        long start = System.currentTimeMillis();
        PlaybackService.ensureExtractor();
        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, songUrl);
        Resolved result = fromInfo(info, quality, System.currentTimeMillis() - start);
        if (result == null) throw new Exception("No hay audio disponible.");
        streamCache.put(key, result);
        saveStreamCache(ctx);
        return result;
    }

    /**
     * Prefetch limitado y cancelable por prioridad: solo resuelve la URL
     * (no descarga el audio), salta descargadas y respeta solo-Wi-Fi.
     */
    public static void prefetch(Context ctx, List<Song> songs, int limit) {
        if (songs == null || songs.isEmpty()) return;
        Store store = new Store(ctx);
        if (!store.prefetchEnabled()) return;
        if (store.prefetchWifiOnly() && !onWifi(ctx)) return;
        if (!hasNetwork(ctx)) return;
        int quality = store.streamQuality();
        int done = 0;
        for (Song song : songs) {
            if (done >= limit) break;
            if (song == null || song.url == null || song.url.isEmpty()) continue;
            if (Downloads.get(ctx).localFile(song) != null) continue;
            if (isCached(ctx, song.url, quality)) continue;
            done++;
            resolve(ctx, song.url, quality, PRIORITY_PREFETCH, false,
                    new ResolveCallback() {
                        @Override public void onResolved(Resolved r) {}
                        @Override public void onError(Exception e) {}
                    });
        }
    }

    public static boolean onWifi(Context ctx) {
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

    public static boolean hasNetwork(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(
                    NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- Búsqueda con caché stale-while-revalidate ----------
    private static String searchKey(String query) {
        return query == null ? "" : query.trim().toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private static synchronized void loadSearchCache(Context ctx) {
        if (searchCacheLoaded) return;
        searchCacheLoaded = true;
        try {
            JSONObject root = new JSONObject(prefs(ctx).getString("searches", "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject o = root.optJSONObject(key);
                if (o == null) continue;
                CachedSearch cs = new CachedSearch();
                cs.atMs = o.optLong("at");
                cs.songs = new ArrayList<>();
                JSONArray arr = o.optJSONArray("songs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        cs.songs.add(Song.fromJson(arr.getJSONObject(i)));
                    }
                }
                if (!cs.songs.isEmpty()) searchCache.put(key, cs);
            }
        } catch (Exception ignored) {}
    }

    private static synchronized void saveSearchCache(Context ctx) {
        try {
            List<Map.Entry<String, CachedSearch>> entries =
                    new ArrayList<>(searchCache.entrySet());
            Collections.sort(entries, (a, b) ->
                    Long.compare(b.getValue().atMs, a.getValue().atMs));
            JSONObject root = new JSONObject();
            int count = 0;
            for (Map.Entry<String, CachedSearch> e : entries) {
                if (count++ >= SEARCH_CACHE_MAX_QUERIES) break;
                JSONObject o = new JSONObject();
                o.put("at", e.getValue().atMs);
                JSONArray arr = new JSONArray();
                for (Song s : e.getValue().songs) arr.put(s.toJson());
                o.put("songs", arr);
                root.put(e.getKey(), o);
            }
            prefs(ctx).edit().putString("searches", root.toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Resultados guardados para mostrar al instante, o null. */
    public static List<Song> cachedSearch(Context ctx, String query) {
        loadSearchCache(ctx);
        CachedSearch cs = searchCache.get(searchKey(query));
        return cs == null ? null : new ArrayList<>(cs.songs);
    }

    public static boolean searchIsFresh(Context ctx, String query) {
        loadSearchCache(ctx);
        CachedSearch cs = searchCache.get(searchKey(query));
        return cs != null && System.currentTimeMillis() - cs.atMs < SEARCH_FRESH_MS;
    }

    public static void search(final Context ctx, final String query,
                              final SearchCallback callback) {
        final Context app = ctx.getApplicationContext();
        loadSearchCache(app);
        final String key = searchKey(query);
        synchronized (searchInFlight) {
            List<SearchCallback> waiting = searchInFlight.get(key);
            if (waiting != null) {
                waiting.add(callback);
                return;
            }
            List<SearchCallback> first = new ArrayList<>();
            first.add(callback);
            searchInFlight.put(key, first);
        }
        SEARCH_POOL.execute(() -> {
            List<Song> songs = null;
            Exception failure = null;
            long start = System.currentTimeMillis();
            try {
                PlaybackService.ensureExtractor();
                SearchInfo info = SearchInfo.getInfo(ServiceList.YouTube,
                        ServiceList.YouTube.getSearchQHFactory().fromQuery(query));
                songs = new ArrayList<>();
                for (InfoItem item : info.getRelatedItems()) {
                    if (item instanceof StreamInfoItem) {
                        StreamInfoItem s = (StreamInfoItem) item;
                        songs.add(new Song(s.getName(), s.getUploaderName(),
                                s.getUrl(), pickThumb(s.getThumbnails()),
                                s.getDuration()));
                    }
                }
            } catch (Exception e) {
                failure = e;
            }
            long elapsed = System.currentTimeMillis() - start;
            Diagnostics.logTiming(app, "búsqueda", elapsed);
            List<SearchCallback> callbacks;
            synchronized (searchInFlight) {
                callbacks = searchInFlight.remove(key);
            }
            if (songs != null && !songs.isEmpty()) {
                CachedSearch cs = new CachedSearch();
                cs.songs = songs;
                cs.atMs = System.currentTimeMillis();
                searchCache.put(key, cs);
                saveSearchCache(app);
            }
            final List<Song> finalSongs = songs;
            final Exception finalFailure = failure;
            if (callbacks != null) {
                MAIN.post(() -> {
                    for (SearchCallback cb : callbacks) {
                        if (finalSongs != null) cb.onResults(finalSongs, false, elapsed);
                        else cb.onError(finalFailure);
                    }
                });
            }
        });
    }

    // ---------- Miniaturas: memoria + disco con límite ----------
    public static void loadThumb(final Context ctx, final String url,
                                 final ThumbCallback callback) {
        if (url == null || url.isEmpty()) return;
        Bitmap memory = thumbMemory.get(url);
        if (memory != null) {
            MAIN.post(() -> callback.onThumb(memory));
            return;
        }
        synchronized (thumbInFlight) {
            List<ThumbCallback> waiting = thumbInFlight.get(url);
            if (waiting != null) {
                waiting.add(callback);
                return;
            }
            List<ThumbCallback> first = new ArrayList<>();
            first.add(callback);
            thumbInFlight.put(url, first);
        }
        final Context app = ctx.getApplicationContext();
        THUMB_POOL.execute(() -> {
            Bitmap bmp = null;
            File file = thumbFile(app, url);
            try {
                if (file.exists() && file.length() > 0) {
                    bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                    if (bmp != null) {
                        //noinspection ResultOfMethodCallIgnored
                        file.setLastModified(System.currentTimeMillis());
                    }
                }
                if (bmp == null) {
                    HttpURLConnection conn = (HttpURLConnection)
                            new URL(url).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                    conn.setRequestProperty("Accept-Encoding", "gzip");
                    try (InputStream in = conn.getInputStream()) {
                        bmp = BitmapFactory.decodeStream(in);
                    }
                    if (bmp != null) {
                        try (FileOutputStream out = new FileOutputStream(file)) {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
                        }
                        pruneThumbs(app);
                    }
                }
            } catch (Exception ignored) {}
            if (bmp != null) thumbMemory.put(url, bmp);
            List<ThumbCallback> callbacks;
            synchronized (thumbInFlight) {
                callbacks = thumbInFlight.remove(url);
            }
            final Bitmap finalBmp = bmp;
            if (callbacks != null && finalBmp != null) {
                MAIN.post(() -> {
                    for (ThumbCallback cb : callbacks) cb.onThumb(finalBmp);
                });
            }
        });
    }

    private static File thumbFile(Context ctx, String url) {
        File dir = new File(ctx.getCacheDir(), "thumbs");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return new File(dir, sha256Hex(url) + ".jpg");
    }

    private static synchronized void pruneThumbs(Context ctx) {
        try {
            File dir = new File(ctx.getCacheDir(), "thumbs");
            File[] files = dir.listFiles();
            if (files == null) return;
            long total = 0;
            for (File f : files) total += f.length();
            if (total <= THUMB_DISK_MAX_BYTES) return;
            Arrays.sort(files, Comparator.comparingLong(File::lastModified));
            for (File f : files) {
                if (total <= THUMB_DISK_MAX_BYTES) break;
                long len = f.length();
                if (f.delete()) total -= len;
            }
        } catch (Exception ignored) {}
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(value.hashCode());
        }
    }

    public static void clearCaches(Context ctx) {
        streamCache.clear();
        searchCache.clear();
        thumbMemory.evictAll();
        prefs(ctx).edit().remove("streams").remove("searches").apply();
        THUMB_POOL.execute(() -> {
            try {
                File dir = new File(ctx.getApplicationContext().getCacheDir(), "thumbs");
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File f : files) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            } catch (Exception ignored) {}
        });
    }

    public static String cacheSummary(Context ctx) {
        loadStreamCache(ctx);
        loadSearchCache(ctx);
        long thumbBytes = 0;
        try {
            File dir = new File(ctx.getCacheDir(), "thumbs");
            File[] files = dir.listFiles();
            if (files != null) for (File f : files) thumbBytes += f.length();
        } catch (Exception ignored) {}
        return streamCache.size() + " canciones listas en caché · "
                + searchCache.size() + " búsquedas guardadas · miniaturas "
                + Downloads.fmtBytes(thumbBytes);
    }
}
