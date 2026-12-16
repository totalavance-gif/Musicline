package com.daniel.musicpipe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Servicio en primer plano que reproduce audio con MediaPlayer.
 *
 * Corrección v2.1.0 del error -38/0: máquina de estados explícita,
 * generación por reproducción y comprobación de identidad del MediaPlayer
 * en cada callback. Los callbacks de una canción/instancia anterior se
 * ignoran y ninguna operación se llama fuera de un estado válido.
 */
public class PlaybackService extends Service {
    public static final String ACTION_PLAY_PAUSE = "com.daniel.musicpipe.PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.daniel.musicpipe.NEXT";
    public static final String ACTION_PREV = "com.daniel.musicpipe.PREV";
    public static final String ACTION_STOP = "com.daniel.musicpipe.STOP";
    public static final String ACTION_PLAY_QUEUE = "com.daniel.musicpipe.PLAY_QUEUE";
    public static final String EXTRA_QUEUE_JSON = "queue_json";
    public static final String EXTRA_QUEUE_INDEX = "queue_index";
    private static final int NOTIF_ID = 42;
    private static final String CHANNEL_ID = "musicpipe_playback";

    public interface Listener {
        void onStateChanged();
        void onError(String message);
    }

    private enum State {
        IDLE, EXTRACTING, PREPARING, PLAYING, PAUSED, COMPLETED, ERROR, STOPPED
    }

    private static PlaybackService instance;
    private static Listener listener;
    private static boolean extractorReady = false;

    public static PlaybackService get() { return instance; }
    public static void setListener(Listener l) { listener = l; }

    public Bitmap coverBitmap() { return coverBitmap; }
    public android.media.session.MediaSession.Token mediaSessionToken() {
        return mediaSession != null ? mediaSession.getSessionToken() : null;
    }

    public static void playExternalQueue(Context context, List<Song> songs, int startIndex) {
        if (context == null || songs == null || songs.isEmpty()) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Song song : songs) arr.put(song.toJson());
            Intent intent = new Intent(context, PlaybackService.class)
                    .setAction(ACTION_PLAY_QUEUE)
                    .putExtra(EXTRA_QUEUE_JSON, arr.toString())
                    .putExtra(EXTRA_QUEUE_INDEX, startIndex);
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (Exception e) {
            Diagnostics.logError(context, "reproducción externa", e);
        }
    }

    private void playQueueFromIntent(Intent intent) {
        try {
            String json = intent.getStringExtra(EXTRA_QUEUE_JSON);
            org.json.JSONArray arr = new org.json.JSONArray(json == null ? "[]" : json);
            List<Song> songs = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                songs.add(Song.fromJson(arr.getJSONObject(i)));
            }
            playQueue(songs, intent.getIntExtra(EXTRA_QUEUE_INDEX, 0));
        } catch (Exception e) {
            Diagnostics.logError(this, "reproducción externa", e);
            notifyError("No se pudo abrir esa lista desde Android Auto.");
        }
    }

    public static synchronized void ensureExtractor() {
        if (!extractorReady) {
            NewPipe.init(new PipeDownloader(),
                    new Localization("es", "MX"), new ContentCountry("MX"));
            extractorReady = true;
        }
    }

    private MediaPlayer player;
    private MediaPlayer fadeOutPlayer;
    private int crossfadeForGeneration = -1;
    private boolean crossfadeInVolume = false;
    private FileInputStream localInput;
    private final Handler main = new Handler(Looper.getMainLooper());
    private List<Song> queue = new ArrayList<>();
    private int index = -1;
    private State state = State.IDLE;
    private boolean wantPlay = false;
    private boolean sourceOffline = false;
    private int generation = 0;
    private int playerGeneration = -1;
    private int cachedPositionMs = 0;
    private int cachedDurationMs = 0;
    private int pendingSeekMs = 0;
    private int retryCount = 0;
    private boolean triedStreamFallback = false;
    private Store store;
    private Equalizer equalizer;
    private LoudnessEnhancer loudness;
    private final Random random = new Random();
    private long sleepAtMs = 0;
    private MediaSession mediaSession;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean resumeOnFocusGain = false;
    private Bitmap coverBitmap;
    private String coverForUrl = "";
    private long playRequestedAtMs = 0;
    private long prepareStartedAtMs = 0;
    private int tickerTicks = 0;

    private final Runnable sleepRunnable = () -> {
        sleepAtMs = 0;
        pausePlayback();
        notifyState();
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (state == State.PLAYING) {
                int pos = queryPositionSafely();
                if (pos >= 0) cachedPositionMs = pos;
                tickerTicks++;
                maybeCrossfade(pos);
                if (tickerTicks % 3 == 0) saveSession();
                if (tickerTicks % 5 == 0) {
                    updateMediaSession();
                    updateNotification();
                }
            }
            main.postDelayed(this, 1000);
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener = change -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocusGain = false;
            pausePlayback();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            resumeOnFocusGain = state == State.PLAYING;
            pausePlayback();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (player != null && isPreparedState()) {
                try { player.setVolume(0.3f, 0.3f); } catch (Exception ignored) {}
            }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (player != null && isPreparedState()) {
                try { player.setVolume(1f, 1f); } catch (Exception ignored) {}
            }
            if (resumeOnFocusGain && state == State.PAUSED) {
                resumeOnFocusGain = false;
                togglePlayPause();
            }
        }
    };

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                pausePlayback();
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        store = new Store(this);
        ensureExtractor();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null && Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    "Reproducción", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Controles de musicLINE");
            nm.createNotificationChannel(ch);
        }
        setupMediaSession();
        try {
            registerReceiver(noisyReceiver,
                    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        } catch (Exception ignored) {}
        restoreSession();
        main.post(ticker);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case ACTION_PLAY_PAUSE: togglePlayPause(); break;
                case ACTION_NEXT: next(); break;
                case ACTION_PREV: previous(); break;
                case ACTION_STOP: stopPlayback(); break;
                case ACTION_PLAY_QUEUE: playQueueFromIntent(intent); break;
            }
        } else if (currentSong() != null) {
            startForegroundWithNotification();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        saveSession();
        main.removeCallbacks(ticker);
        main.removeCallbacks(sleepRunnable);
        generation++;
        releasePlayer();
        abandonAudioFocus();
        try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); }
            catch (Exception ignored) {}
            mediaSession = null;
        }
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void restoreSession() {
        Store.Session session = store.session();
        if (session.index < 0) return;
        queue = new ArrayList<>(session.queue);
        index = session.index;
        cachedPositionMs = Math.max(0, session.positionMs);
        Song song = currentSong();
        cachedDurationMs = song != null && song.duration > 0
                ? (int) Math.min(Integer.MAX_VALUE, song.duration * 1000L) : 0;
        pendingSeekMs = cachedPositionMs;
        sourceOffline = song != null && Downloads.get(this).localFile(song) != null;
        state = State.PAUSED;
        wantPlay = false;
        loadCoverAsync(song);
        updateMediaSession();
    }

    private void saveSession() {
        if (store != null) store.saveSession(queue, index, positionMs());
    }

    // ---------- Estado para la UI ----------
    public Song currentSong() {
        return (index >= 0 && index < queue.size()) ? queue.get(index) : null;
    }
    public List<Song> queue() { return new ArrayList<>(queue); }
    public int queueIndex() { return index; }
    public boolean isPlaying() { return state == State.PLAYING; }
    public boolean isLoading() {
        return state == State.EXTRACTING || state == State.PREPARING;
    }
    public boolean isOfflineSource() { return sourceOffline; }
    public String sourceLabel() { return sourceOffline ? "Offline" : "En línea"; }
    public float playbackSpeed() { return store == null ? 1f : store.playbackSpeed(); }

    private boolean isPreparedState() {
        return player != null && (state == State.PLAYING || state == State.PAUSED
                || state == State.COMPLETED);
    }

    private int queryPositionSafely() {
        if (!isPreparedState()) return -1;
        try {
            int pos = player.getCurrentPosition();
            return pos < 0 ? -1 : pos;
        } catch (Exception e) {
            return -1;
        }
    }

    public int positionMs() {
        int pos = queryPositionSafely();
        if (pos >= 0) cachedPositionMs = pos;
        return Math.max(0, cachedPositionMs);
    }

    public int durationMs() {
        if (isPreparedState() && cachedDurationMs <= 0) {
            try {
                int dur = player.getDuration();
                if (dur > 0) cachedDurationMs = dur;
            } catch (Exception ignored) {}
        }
        if (cachedDurationMs > 0) return cachedDurationMs;
        Song song = currentSong();
        return song != null && song.duration > 0
                ? (int) Math.min(Integer.MAX_VALUE, song.duration * 1000L) : 0;
    }

    public void seekTo(int ms) {
        cancelCrossfade();
        int target = Math.max(0, ms);
        int dur = durationMs();
        if (dur > 0) target = Math.min(target, dur);
        cachedPositionMs = target;
        if (isPreparedState()) {
            try { player.seekTo(target); } catch (Exception ignored) {}
            pendingSeekMs = 0;
        } else {
            pendingSeekMs = target;
        }
        saveSession();
        updateMediaSession();
        notifyState();
    }

    public boolean isShuffle() { return store != null && store.shuffle(); }
    public void setShuffle(boolean v) {
        if (store != null) store.setShuffle(v);
        saveSession();
        notifyState();
    }
    public int repeatMode() { return store == null ? 0 : store.repeatMode(); }
    public void setRepeatMode(int v) {
        if (store != null) store.setRepeatMode(v);
        saveSession();
        notifyState();
    }

    public boolean setPlaybackSpeed(float speed) {
        float safe = Math.max(0.5f, Math.min(2f, speed));
        if (store != null) store.setPlaybackSpeed(safe);
        boolean ok = true;
        if (isPreparedState()) {
            try {
                player.setPlaybackParams(new PlaybackParams().setSpeed(safe));
            } catch (Exception e) {
                ok = false;
            }
        }
        updateMediaSession();
        notifyState();
        return ok;
    }

    public void pausePlayback() {
        wantPlay = false;
        if (fadeOutPlayer != null) {
            try { fadeOutPlayer.pause(); } catch (Exception ignored) {}
            releaseFadeOut(fadeOutPlayer);
        }
        if (state == State.PLAYING && player != null) {
            int pos = queryPositionSafely();
            if (pos >= 0) cachedPositionMs = pos;
            try { player.pause(); } catch (Exception ignored) {}
            state = State.PAUSED;
        } else if (state == State.PREPARING || state == State.EXTRACTING) {
            // No se llama pause() fuera de estado válido; al preparar quedará pausada.
        }
        saveSession();
        updateMediaSession();
        updateNotification();
        notifyState();
    }

    public void setSleepTimerMinutes(int minutes) {
        main.removeCallbacks(sleepRunnable);
        if (minutes <= 0) {
            sleepAtMs = 0;
        } else {
            sleepAtMs = System.currentTimeMillis() + minutes * 60000L;
            main.postDelayed(sleepRunnable, minutes * 60000L);
        }
        notifyState();
    }

    public int sleepRemainingMinutes() {
        if (sleepAtMs <= 0) return 0;
        long left = sleepAtMs - System.currentTimeMillis();
        return left <= 0 ? 0 : (int) Math.ceil(left / 60000.0);
    }

    /** Nombres de presets del ecualizador del dispositivo, o vacío si no hay. */
    public static List<String> eqPresetNames() {
        List<String> out = new ArrayList<>();
        try {
            Equalizer eq = new Equalizer(0, 0);
            for (short i = 0; i < eq.getNumberOfPresets(); i++) out.add(eq.getPresetName(i));
            eq.release();
        } catch (Exception ignored) {}
        return out;
    }

    public static boolean eqSupported() { return !eqPresetNames().isEmpty(); }

    public void applyAudioFx() {
        releaseAudioFx();
        if (player == null || store == null || state == State.ERROR
                || state == State.STOPPED) return;
        int session = 0;
        try { session = player.getAudioSessionId(); } catch (Exception ignored) {}
        if (session == 0) return;
        if (store.eqEnabled()) {
            try {
                equalizer = new Equalizer(0, session);
                short preset = (short) Math.max(0,
                        Math.min(store.eqPreset(), equalizer.getNumberOfPresets() - 1));
                if (equalizer.getNumberOfPresets() > 0) equalizer.usePreset(preset);
                equalizer.setEnabled(true);
            } catch (Exception e) {
                if (equalizer != null) {
                    try { equalizer.release(); } catch (Exception ignored) {}
                    equalizer = null;
                }
            }
        }
        if (store.normalize()) {
            try {
                loudness = new LoudnessEnhancer(session);
                loudness.setTargetGain(store.normalizeGainMb());
                loudness.setEnabled(true);
            } catch (Exception ignored) {
                if (loudness != null) {
                    try { loudness.release(); } catch (Exception ignored2) {}
                    loudness = null;
                }
            }
        }
    }

    private void releaseAudioFx() {
        if (equalizer != null) {
            try { equalizer.release(); } catch (Exception ignored) {}
            equalizer = null;
        }
        if (loudness != null) {
            try { loudness.release(); } catch (Exception ignored) {}
            loudness = null;
        }
    }

    // ---------- Controles y cola ----------
    public void playQueue(List<Song> songs, int startIndex) {
        if (songs == null || songs.isEmpty()) return;
        queue = new ArrayList<>(songs);
        index = Math.max(0, Math.min(startIndex, queue.size() - 1));
        cachedPositionMs = 0;
        pendingSeekMs = 0;
        playCurrent(0, true, true);
    }

    public void jumpToQueue(int target) {
        if (target < 0 || target >= queue.size()) return;
        index = target;
        cachedPositionMs = 0;
        pendingSeekMs = 0;
        playCurrent(0, true, true);
    }

    public void removeFromQueue(int target) {
        if (target < 0 || target >= queue.size()) return;
        boolean removingCurrent = target == index;
        queue.remove(target);
        if (queue.isEmpty()) {
            stopPlayback();
            return;
        }
        if (target < index) {
            index--;
            saveSession();
            notifyState();
        } else if (removingCurrent) {
            if (index >= queue.size()) index = queue.size() - 1;
            cachedPositionMs = 0;
            pendingSeekMs = 0;
            playCurrent(0, true, true);
        } else {
            saveSession();
            notifyState();
        }
    }

    /** Limpia la cola dejando solo la canción actual; no borra descargas. */
    public void clearQueueKeepCurrent() {
        Song song = currentSong();
        if (song == null) {
            queue.clear();
            index = -1;
            if (store != null) store.clearSession();
        } else {
            List<Song> only = new ArrayList<>();
            only.add(song);
            queue = only;
            index = 0;
            saveSession();
        }
        notifyState();
    }

    /** Fundido: arranca la siguiente mientras la actual baja de volumen. */
    private void maybeCrossfade(int posMs) {
        if (store == null || state != State.PLAYING || player == null) return;
        int secs = store.crossfadeSeconds();
        if (secs <= 0 || crossfadeForGeneration == generation) return;
        if (isShuffle() || repeatMode() == 2) return;
        int dur = durationMs();
        if (dur <= 0 || posMs <= 0) return;
        int nextIdx = index + 1 < queue.size() ? index + 1
                : (repeatMode() == 1 && queue.size() > 1 ? 0 : -1);
        if (nextIdx < 0) return;
        int remaining = dur - posMs;
        if (remaining > secs * 1000 || remaining < 400) return;
        crossfadeForGeneration = generation;
        MediaPlayer old = player;
        player = null;
        playerGeneration = -1;
        fadeOutPlayer = old;
        try {
            old.setOnPreparedListener(null);
            old.setOnCompletionListener(null);
            old.setOnErrorListener(null);
        } catch (Exception ignored) {}
        final long fadeMs = Math.max(600, remaining);
        final long started = System.currentTimeMillis();
        Runnable fade = new Runnable() {
            @Override public void run() {
                float t = Math.min(1f, (System.currentTimeMillis() - started)
                        / (float) fadeMs);
                try { old.setVolume(1f - t, 1f - t); } catch (Exception ignored) {}
                if (t < 1f && fadeOutPlayer == old) {
                    main.postDelayed(this, 120);
                } else {
                    releaseFadeOut(old);
                }
            }
        };
        main.post(fade);
        crossfadeInVolume = true;
        index = nextIdx;
        cachedPositionMs = 0;
        playCurrent(0, true, true);
    }

    private void releaseFadeOut(MediaPlayer old) {
        if (fadeOutPlayer == old) fadeOutPlayer = null;
        if (old == null) return;
        try { old.stop(); } catch (Exception ignored) {}
        try { old.release(); } catch (Exception ignored) {}
    }

    private void cancelCrossfade() {
        if (fadeOutPlayer != null) releaseFadeOut(fadeOutPlayer);
        crossfadeInVolume = false;
    }

    public void togglePlayPause() {
        if (currentSong() == null) return;
        if (state == State.PLAYING) {
            pausePlayback();
            return;
        }
        if (state == State.PREPARING || state == State.EXTRACTING) {
            wantPlay = !wantPlay;
            notifyState();
            return;
        }
        if (isPreparedState()) {
            if (!requestAudioFocus()) {
                notifyError("Otra app está usando el audio. Inténtalo otra vez.");
                return;
            }
            try {
                if (state == State.COMPLETED) {
                    player.seekTo(0);
                    cachedPositionMs = 0;
                }
                player.start();
                state = State.PLAYING;
                wantPlay = true;
            } catch (Exception e) {
                // Reintento limpio desde la posición guardada, sin código crudo.
                playCurrent(cachedPositionMs, true, true);
                return;
            }
            saveSession();
            updateMediaSession();
            updateNotification();
            notifyState();
            return;
        }
        playCurrent(cachedPositionMs, true, true);
    }

    public void next() { advance(false); }

    private void advance(boolean automatic) {
        if (queue.isEmpty()) return;
        if (automatic && repeatMode() == 2) {
            cachedPositionMs = 0;
            if (isPreparedState()) {
                try {
                    player.seekTo(0);
                    player.start();
                    state = State.PLAYING;
                    wantPlay = true;
                    saveSession();
                    updateMediaSession();
                    updateNotification();
                    notifyState();
                    return;
                } catch (Exception ignored) {}
            }
            playCurrent(0, true, true);
            return;
        }
        if (isShuffle() && queue.size() > 1) {
            int nextIdx;
            do { nextIdx = random.nextInt(queue.size()); } while (nextIdx == index);
            index = nextIdx;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
            return;
        }
        if (index + 1 < queue.size()) {
            index++;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
        } else if (repeatMode() == 1 && !queue.isEmpty()) {
            index = 0;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
        } else {
            wantPlay = false;
            state = State.COMPLETED;
            cachedPositionMs = durationMs();
            saveSession();
            updateMediaSession();
            updateNotification();
            notifyState();
        }
    }

    public void previous() {
        if (positionMs() > 4000) {
            seekTo(0);
            return;
        }
        if (isShuffle() && queue.size() > 1) {
            int prevIdx;
            do { prevIdx = random.nextInt(queue.size()); } while (prevIdx == index);
            index = prevIdx;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
        } else if (index > 0) {
            index--;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
        } else if (repeatMode() == 1 && queue.size() > 1) {
            index = queue.size() - 1;
            cachedPositionMs = 0;
            playCurrent(0, true, true);
        } else {
            seekTo(0);
        }
    }

    public void stopPlayback() {
        cancelCrossfade();
        generation++;
        wantPlay = false;
        state = State.STOPPED;
        releasePlayer();
        queue.clear();
        index = -1;
        cachedPositionMs = 0;
        cachedDurationMs = 0;
        if (store != null) store.clearSession();
        abandonAudioFocus();
        try { stopForeground(true); } catch (Exception ignored) {}
        updateMediaSession();
        notifyState();
        stopSelf();
    }

    // ---------- Reproducción ----------
    private void playCurrent(int startPositionMs, boolean allowLocal, boolean resetRetries) {
        final Song song = currentSong();
        if (song == null) return;
        final int gen = ++generation;
        if (resetRetries) {
            retryCount = 0;
            triedStreamFallback = false;
        }
        wantPlay = true;
        playRequestedAtMs = System.currentTimeMillis();
        pendingSeekMs = Math.max(0, startPositionMs);
        cachedPositionMs = pendingSeekMs;
        cachedDurationMs = song.duration > 0
                ? (int) Math.min(Integer.MAX_VALUE, song.duration * 1000L) : 0;
        releasePlayer();
        startForegroundWithNotification();
        loadCoverAsync(song);
        saveSession();
        notifyState();

        File local = allowLocal ? Downloads.get(this).localFile(song) : null;
        if (local != null) {
            String problem = Downloads.validateAudioFile(local, song.duration);
            if (problem == null) {
                sourceOffline = true;
                Diagnostics.logTiming(this, "extracción (caché)", 0);
                startPlayer(song, local, null, gen);
                prefetchNext();
                return;
            }
            Downloads.get(this).markBroken(song, problem
                    + " Toca Reparar descargas en Biblioteca.");
        }
        sourceOffline = false;
        if (!hasNetwork()) {
            state = State.ERROR;
            wantPlay = false;
            notifyError(allowLocal
                    ? "Sin internet y esta canción no está descargada correctamente. "
                        + "Repara la descarga cuando tengas conexión."
                    : "Sin internet. Descarga la canción para escucharla offline.");
            updateMediaSession();
            updateNotification();
            notifyState();
            return;
        }
        state = State.EXTRACTING;
        notifyState();
        final int quality = store != null ? store.streamQuality() : 1;
        final boolean forceRefresh = retryCount > 0;
        FastExtractor.resolve(this, song.url, quality,
                FastExtractor.PRIORITY_USER, forceRefresh,
                new FastExtractor.ResolveCallback() {
                    @Override public void onResolved(FastExtractor.Resolved resolved) {
                        if (!isCurrentGeneration(gen, song)) return;
                        sourceOffline = false;
                        startPlayer(song, null, resolved.audioUrl, gen);
                        prefetchNext();
                    }
                    @Override public void onError(Exception e) {
                        if (!isCurrentGeneration(gen, song)) return;
                        state = State.ERROR;
                        wantPlay = false;
                        notifyError(friendlyError(e));
                        updateMediaSession();
                        updateNotification();
                        notifyState();
                    }
                });
    }

    /** Pre-resuelve la siguiente de la cola sin descargar su audio. */
    private void prefetchNext() {
        if (store == null || !store.prefetchEnabled() || queue.size() < 2) return;
        List<Song> upcoming = new ArrayList<>();
        if (isShuffle()) {
            // En aleatorio no se sabe la siguiente: pre-resolver dos al azar.
            for (int i = 0; i < 2; i++) {
                int idx = random.nextInt(queue.size());
                if (idx != index) upcoming.add(queue.get(idx));
            }
        } else if (index + 1 < queue.size()) {
            upcoming.add(queue.get(index + 1));
        } else if (repeatMode() == 1 && !queue.isEmpty()) {
            upcoming.add(queue.get(0));
        }
        FastExtractor.prefetch(this, upcoming, 2);
    }

    private boolean isCurrentGeneration(int gen, Song song) {
        Song current = currentSong();
        return gen == generation && current != null && song != null
                && current.url.equals(song.url);
    }

    private boolean isCurrentPlayer(MediaPlayer mp, int gen) {
        return mp != null && mp == player && gen == generation
                && gen == playerGeneration;
    }

    /** Compatibilidad: selección rápida según calidad normal. */
    static String pickAudioUrl(StreamInfo info) {
        AudioStream chosen = FastExtractor.pickAudio(info, 1);
        return chosen == null ? null : chosen.getUrl();
    }

    private void startPlayer(final Song song, File localFile, String audioUrl, final int gen) {
        if (!isCurrentGeneration(gen, song)) return;
        prepareStartedAtMs = System.currentTimeMillis();
        MediaPlayer mp = new MediaPlayer();
        player = mp;
        playerGeneration = gen;
        state = State.PREPARING;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setWakeMode(getApplicationContext(),
                    android.os.PowerManager.PARTIAL_WAKE_LOCK);
            if (localFile != null) {
                localInput = new FileInputStream(localFile);
                mp.setDataSource(localInput.getFD());
            } else {
                Map<String, String> headers = new HashMap<>();
                headers.put("User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36");
                mp.setDataSource(this, android.net.Uri.parse(audioUrl), headers);
            }
            mp.setOnPreparedListener(prepared -> {
                if (!isCurrentPlayer(prepared, gen) || state != State.PREPARING) return;
                try {
                    int dur = prepared.getDuration();
                    if (dur > 0) cachedDurationMs = dur;
                } catch (Exception ignored) {}
                applyAudioFx();
                try {
                    prepared.setPlaybackParams(
                            new PlaybackParams().setSpeed(playbackSpeed()));
                } catch (Exception ignored) {}
                if (pendingSeekMs > 0) {
                    int target = cachedDurationMs > 0
                            ? Math.min(pendingSeekMs, cachedDurationMs) : pendingSeekMs;
                    try { prepared.seekTo(target); } catch (Exception ignored) {}
                    cachedPositionMs = target;
                    pendingSeekMs = 0;
                }
                Diagnostics.logTiming(this, "preparación",
                        System.currentTimeMillis() - prepareStartedAtMs);
                if (wantPlay) {
                    if (!requestAudioFocus()) {
                        state = State.PAUSED;
                        notifyError("Otra app está usando el audio. Toca reproducir otra vez.");
                    } else {
                        try {
                            if (crossfadeInVolume) {
                                crossfadeInVolume = false;
                                try { prepared.setVolume(0.15f, 0.15f); }
                                catch (Exception ignored) {}
                                final long started = System.currentTimeMillis();
                                final int fadeSecs = store != null
                                        ? Math.max(1, store.crossfadeSeconds()) : 3;
                                Runnable ramp = new Runnable() {
                                    @Override public void run() {
                                        float t = Math.min(1f,
                                                (System.currentTimeMillis() - started)
                                                / (fadeSecs * 1000f));
                                        float v = 0.15f + 0.85f * t;
                                        try { prepared.setVolume(v, v); }
                                        catch (Exception ignored) {}
                                        if (t < 1f) main.postDelayed(this, 150);
                                    }
                                };
                                main.postDelayed(ramp, 150);
                            }
                            prepared.start();
                            state = State.PLAYING;
                            Diagnostics.logTiming(this, "primer audio",
                                    System.currentTimeMillis() - playRequestedAtMs);
                        } catch (Exception e) {
                            handlePlaybackFailure(song, gen, localFile != null);
                            return;
                        }
                    }
                } else {
                    state = State.PAUSED;
                }
                new Store(this).addHistory(song);
                saveSession();
                updateMediaSession();
                updateNotification();
                notifyState();
            });
            mp.setOnCompletionListener(completed -> {
                if (!isCurrentPlayer(completed, gen)) return;
                if (state != State.PLAYING && state != State.PAUSED) return;
                state = State.COMPLETED;
                cachedPositionMs = durationMs();
                notifyState();
                advance(true);
            });
            mp.setOnErrorListener((errorPlayer, what, extra) -> {
                if (!isCurrentPlayer(errorPlayer, gen)) return true;
                // Si ya sonaba y la posición sigue avanzando, fue un aviso
                // transitorio: no interrumpir ni mostrar toast.
                if (state == State.PLAYING) {
                    final int before = queryPositionSafely();
                    main.postDelayed(() -> {
                        if (!isCurrentPlayer(errorPlayer, gen)) return;
                        int after = queryPositionSafely();
                        if (state == State.PLAYING && before >= 0 && after > before + 150) {
                            return;
                        }
                        handlePlaybackFailure(song, gen, localFile != null);
                    }, 800);
                } else {
                    handlePlaybackFailure(song, gen, localFile != null);
                }
                return true;
            });
            try { mp.setVolume(1f, 1f); } catch (Exception ignored) {}
            mp.prepareAsync();
            updateMediaSession();
            updateNotification();
            notifyState();
        } catch (Exception e) {
            if (isCurrentPlayer(mp, gen)) {
                handlePlaybackFailure(song, gen, localFile != null);
            }
        }
    }

    private void handlePlaybackFailure(Song song, int gen, boolean wasLocal) {
        if (!isCurrentGeneration(gen, song)) return;
        int resumeAt = Math.max(cachedPositionMs, pendingSeekMs);
        releasePlayer();
        if (wasLocal && !triedStreamFallback) {
            triedStreamFallback = true;
            Downloads.get(this).markBroken(song,
                    "La descarga no se pudo reproducir. Toca Reparar descargas en Biblioteca.");
            if (hasNetwork()) {
                // Respaldo en línea sin mostrar el código crudo.
                playCurrent(resumeAt, false, false);
                return;
            }
            state = State.ERROR;
            wantPlay = false;
            notifyError("La descarga está dañada y no hay internet para reproducirla en línea. "
                    + "Cuando tengas conexión, usa Reparar descargas en Biblioteca.");
        } else if (!wasLocal && retryCount < 1 && hasNetwork()) {
            // URL vencida o rechazada: invalidar caché y re-resolver fresco.
            FastExtractor.invalidate(this, song.url,
                    store != null ? store.streamQuality() : 1);
            retryCount++;
            playCurrent(resumeAt, false, false);
            return;
        } else {
            state = State.ERROR;
            wantPlay = false;
            notifyError(hasNetwork()
                    ? "No se pudo reproducir esta canción. Prueba con la siguiente o inténtalo otra vez."
                    : "Sin internet y la canción no está disponible offline.");
        }
        updateMediaSession();
        updateNotification();
        notifyState();
    }

    private void releasePlayer() {
        releaseAudioFx();
        MediaPlayer old = player;
        player = null;
        playerGeneration = -1;
        if (old != null) {
            // Primero quitar callbacks: cualquier aviso tardío queda sin destino.
            try { old.setOnPreparedListener(null); } catch (Exception ignored) {}
            try { old.setOnCompletionListener(null); } catch (Exception ignored) {}
            try { old.setOnErrorListener(null); } catch (Exception ignored) {}
            // No llamar stop() en estados donde Android lo considera inválido
            // (por ejemplo PREPARING): eso era una vía al error -38.
            if (state == State.PLAYING || state == State.PAUSED
                    || state == State.COMPLETED) {
                try { old.stop(); } catch (Exception ignored) {}
            }
            try { old.release(); } catch (Exception ignored) {}
        }
        if (localInput != null) {
            try { localInput.close(); } catch (Exception ignored) {}
            localInput = null;
        }
    }

    private boolean hasNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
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

    static String friendlyError(Exception e) {
        String msg = e.getMessage();
        String name = e.getClass().getSimpleName();
        String lower = ((msg == null ? "" : msg) + " " + name).toLowerCase();
        if (name.contains("ReCaptcha") || lower.contains("captcha")
                || lower.contains("sign in") || lower.contains("bot")) {
            return "YouTube pidió verificación (captcha/límite). Espera un momento e inténtalo otra vez.";
        }
        if (e instanceof java.io.IOException) {
            return "Sin conexión o red lenta. Revisa tu internet e inténtalo otra vez.";
        }
        if (lower.contains("extract") || lower.contains("parse") || lower.contains("parsing")
                || lower.contains("signature") || lower.contains("cipher")
                || lower.contains("player") || lower.contains("403")
                || lower.contains("could not") || lower.contains("unable")) {
            return "No se pudo obtener la canción. Puede que YouTube haya cambiado algo " +
                    "y el extractor necesite actualización: revisa en Ajustes > Buscar actualizaciones.";
        }
        if (msg == null || msg.isEmpty()) msg = name;
        return "No se pudo obtener la canción: " + msg;
    }

    // ---------- Audio focus y sesión multimedia ----------
    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener(focusListener, main)
                    .setWillPauseWhenDucked(false)
                    .build();
            return audioManager.requestAudioFocus(focusRequest)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception e) {
            return true;
        }
    }

    private void abandonAudioFocus() {
        if (audioManager != null && focusRequest != null) {
            try { audioManager.abandonAudioFocusRequest(focusRequest); }
            catch (Exception ignored) {}
        }
        focusRequest = null;
    }

    private void setupMediaSession() {
        try {
            mediaSession = new MediaSession(this, "musicLINE");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() {
                    if (state != State.PLAYING) togglePlayPause();
                }
                @Override public void onPause() { pausePlayback(); }
                @Override public void onSkipToNext() { next(); }
                @Override public void onSkipToPrevious() { previous(); }
                @Override public void onSeekTo(long pos) {
                    seekTo((int) Math.min(Integer.MAX_VALUE, Math.max(0, pos)));
                }
                @Override public void onStop() { stopPlayback(); }
            }, main);
            mediaSession.setActive(true);
        } catch (Exception ignored) {
            mediaSession = null;
        }
    }

    private void updateMediaSession() {
        if (mediaSession == null) return;
        Song song = currentSong();
        try {
            MediaMetadata.Builder meta = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE,
                            song != null ? song.title : "musicLINE")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            song != null ? song.artist : "")
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, sourceLabel())
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs());
            if (coverBitmap != null) {
                meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBitmap);
                meta.putBitmap(MediaMetadata.METADATA_KEY_ART, coverBitmap);
            }
            mediaSession.setMetadata(meta.build());
            int playbackState;
            if (state == State.PLAYING) playbackState = PlaybackState.STATE_PLAYING;
            else if (isLoading()) playbackState = PlaybackState.STATE_BUFFERING;
            else if (state == State.PAUSED || state == State.COMPLETED) {
                playbackState = PlaybackState.STATE_PAUSED;
            } else if (state == State.ERROR) playbackState = PlaybackState.STATE_ERROR;
            else playbackState = PlaybackState.STATE_STOPPED;
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_STOP;
            mediaSession.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(playbackState, positionMs(),
                            state == State.PLAYING ? playbackSpeed() : 0f)
                    .build());
        } catch (Exception ignored) {}
    }

    private void loadCoverAsync(final Song song) {
        if (song == null || song.url.equals(coverForUrl)) return;
        coverForUrl = song.url;
        coverBitmap = null;
        Downloads.Entry entry = Downloads.get(this).find(song.url);
        File cover = entry != null ? Downloads.get(this).coverFile(entry) : null;
        if (cover != null && cover.exists() && cover.length() > 0) {
            Bitmap bmp = BitmapFactory.decodeFile(cover.getAbsolutePath());
            if (bmp != null) {
                coverBitmap = bmp;
                updateMediaSession();
                updateNotification();
                MusicWidgetProvider.refresh(this);
                return;
            }
        }
        if (song.thumb == null || song.thumb.isEmpty()) return;
        FastExtractor.loadThumb(this, song.thumb, bmp -> {
            if (song.url.equals(coverForUrl) && bmp != null) {
                coverBitmap = bmp;
                updateMediaSession();
                updateNotification();
                MusicWidgetProvider.refresh(this);
            }
        });
    }

    // ---------- Notificación ----------
    private PendingIntent serviceIntent(String action, int code) {
        Intent i = new Intent(this, PlaybackService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, code, i, flags);
    }

    private Notification buildNotification() {
        Song song = currentSong();
        Intent open = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(this, 0, open, flags);
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID);
        b.setSmallIcon(R.drawable.ic_stat_music)
                .setContentTitle(song != null ? song.title : "musicLINE")
                .setContentText(isLoading() ? "Cargando…"
                        : (song != null ? song.artist : ""))
                .setSubText(sourceLabel())
                .setContentIntent(content)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(state == State.PLAYING || isLoading())
                .setShowWhen(false)
                .addAction(android.R.drawable.ic_media_previous, "Anterior",
                        serviceIntent(ACTION_PREV, 1))
                .addAction(state == State.PLAYING
                                ? android.R.drawable.ic_media_pause
                                : android.R.drawable.ic_media_play,
                        state == State.PLAYING ? "Pausar" : "Reproducir",
                        serviceIntent(ACTION_PLAY_PAUSE, 2))
                .addAction(android.R.drawable.ic_media_next, "Siguiente",
                        serviceIntent(ACTION_NEXT, 3));
        if (coverBitmap != null) b.setLargeIcon(coverBitmap);
        int dur = durationMs();
        if (dur > 0 && song != null) {
            b.setProgress(dur, Math.min(positionMs(), dur), isLoading());
        }
        if (mediaSession != null) {
            b.setStyle(new Notification.MediaStyle()
                    .setMediaSession(mediaSession.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2));
        }
        return b.build();
    }

    private void startForegroundWithNotification() {
        try {
            startForeground(NOTIF_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } catch (Exception ignored) {}
    }

    private void updateNotification() {
        if (currentSong() == null) return;
        startForegroundWithNotification();
    }

    private void notifyState() {
        MusicWidgetProvider.refresh(this);
        if (listener != null) {
            main.post(() -> { if (listener != null) listener.onStateChanged(); });
        }
    }

    private void notifyError(String message) {
        Diagnostics.log(this, "reproducción", message);
        MusicWidgetProvider.refresh(this);
        if (listener != null) {
            main.post(() -> { if (listener != null) listener.onError(message); });
        }
    }
}
