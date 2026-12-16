package com.daniel.musicpipe;

import android.content.Intent;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.service.media.MediaBrowserService;

import java.util.ArrayList;
import java.util.List;

/**
 * MediaBrowserService del sistema para Android Auto y otros clientes.
 * Sin AndroidX/Media3: expone descargas, favoritos y playlists y delega
 * la reproducción a PlaybackService. Es compatibilidad básica; algunos
 * clientes modernos pueden preferir una implementación Media3.
 */
public class MusicBrowserService extends MediaBrowserService {
    private static final String ROOT = "root";
    private static final String DOWNLOADS = "downloads";
    private static final String FAVORITES = "favorites";
    private static final String PLAYLISTS = "playlists";
    private MediaSession session;
    private static List<Song> lastSearch = new ArrayList<>();

    @Override
    public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "musicLINE Auto");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { sendPlaybackAction(PlaybackService.ACTION_PLAY_PAUSE); }
            @Override public void onPause() { sendPlaybackAction(PlaybackService.ACTION_PLAY_PAUSE); }
            @Override public void onSkipToNext() { sendPlaybackAction(PlaybackService.ACTION_NEXT); }
            @Override public void onSkipToPrevious() { sendPlaybackAction(PlaybackService.ACTION_PREV); }
            @Override public void onStop() { sendPlaybackAction(PlaybackService.ACTION_STOP); }
            @Override public void onPlayFromMediaId(String mediaId, Bundle extras) {
                playFromMediaId(mediaId);
            }
            @Override public void onPlayFromSearch(String query, Bundle extras) {
                searchSongs(query, songs -> {
                    if (!songs.isEmpty()) {
                        PlaybackService.playExternalQueue(
                                MusicBrowserService.this, songs, 0);
                        updateSessionState();
                    }
                });
            }
        });
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        updateSessionState();
    }

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        Bundle extras = new Bundle();
        extras.putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true);
        extras.putBoolean("android.media.browse.SEARCH_SUPPORTED", true);
        return new BrowserRoot(ROOT, extras);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        List<MediaBrowser.MediaItem> items = new ArrayList<>();
        try {
            if (ROOT.equals(parentId)) {
                items.add(category(DOWNLOADS, "Descargas", "Música offline"));
                items.add(category(FAVORITES, "Favoritos", "Tus canciones favoritas"));
                items.add(category(PLAYLISTS, "Playlists", "Tus listas"));
            } else if (DOWNLOADS.equals(parentId)) {
                addSongs(items, DOWNLOADS, downloadedSongs());
            } else if (FAVORITES.equals(parentId)) {
                addSongs(items, FAVORITES, new Store(this).favorites());
            } else if (PLAYLISTS.equals(parentId)) {
                List<Store.Playlist> playlists = new Store(this).playlists();
                for (int i = 0; i < playlists.size(); i++) {
                    Store.Playlist playlist = playlists.get(i);
                    items.add(category("playlist:" + i, playlist.name,
                            playlist.songs.size() + " canciones"));
                }
            } else if (parentId.startsWith("playlist:")) {
                int index = parseInt(parentId.substring("playlist:".length()), -1);
                List<Store.Playlist> playlists = new Store(this).playlists();
                if (index >= 0 && index < playlists.size()) {
                    addSongs(items, parentId, playlists.get(index).songs);
                }
            }
        } catch (Exception e) {
            Diagnostics.logError(this, "Android Auto", e);
        }
        result.sendResult(items);
    }

    public void onSearch(String query, Bundle extras,
                         Result<List<MediaBrowser.MediaItem>> result) {
        result.detach();
        searchSongs(query, songs -> {
            List<MediaBrowser.MediaItem> items = new ArrayList<>();
            addSongs(items, "search", songs);
            result.sendResult(items);
        });
    }

    private interface SearchDone { void done(List<Song> songs); }

    /** Busca primero en lo local y, si hay red, también en YouTube. */
    private void searchSongs(String query, SearchDone done) {
        String q = query == null ? "" : query.trim();
        List<Song> local = new ArrayList<>();
        String needle = q.toLowerCase(java.util.Locale.ROOT);
        List<Song> pool = new ArrayList<>();
        Store store = new Store(this);
        pool.addAll(store.favorites());
        pool.addAll(downloadedSongs());
        pool.addAll(store.history());
        for (Store.Playlist pl : store.playlists()) pool.addAll(pl.songs);
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (Song song : pool) {
            if (!seen.add(song.url)) continue;
            if (needle.isEmpty() || (song.title + " " + song.artist)
                    .toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                local.add(song);
            }
        }
        if (q.isEmpty() || !FastExtractor.hasNetwork(this)) {
            lastSearch = local;
            done.done(local);
            return;
        }
        PlaybackService.ensureExtractor();
        FastExtractor.search(this, q, new FastExtractor.SearchCallback() {
            @Override public void onResults(List<Song> songs, boolean fromCache, long ms) {
                List<Song> merged = new ArrayList<>(local);
                java.util.HashSet<String> urls = new java.util.HashSet<>();
                for (Song song : merged) urls.add(song.url);
                for (Song song : songs) if (urls.add(song.url)) merged.add(song);
                lastSearch = merged;
                done.done(merged);
            }
            @Override public void onError(Exception e) {
                lastSearch = local;
                done.done(local);
            }
        });
    }

    private MediaBrowser.MediaItem category(String id, String title, String subtitle) {
        MediaDescription description = new MediaDescription.Builder()
                .setMediaId(id)
                .setTitle(title)
                .setSubtitle(subtitle)
                .build();
        return new MediaBrowser.MediaItem(description, MediaBrowser.MediaItem.FLAG_BROWSABLE);
    }

    private void addSongs(List<MediaBrowser.MediaItem> items, String parentId, List<Song> songs) {
        for (int i = 0; i < songs.size(); i++) {
            Song song = songs.get(i);
            MediaDescription.Builder builder = new MediaDescription.Builder()
                    .setMediaId(parentId + ":song:" + i)
                    .setTitle(song.title)
                    .setSubtitle(song.artist)
                    .setDescription(song.durationText());
            if (song.thumb != null && song.thumb.startsWith("https://")) {
                builder.setIconUri(Uri.parse(song.thumb));
            }
            items.add(new MediaBrowser.MediaItem(
                    builder.build(), MediaBrowser.MediaItem.FLAG_PLAYABLE));
        }
    }

    private List<Song> downloadedSongs() {
        Downloads downloads = Downloads.get(this);
        List<Song> songs = new ArrayList<>();
        for (Downloads.Entry entry : downloads.entries()) {
            if (entry.state == Downloads.ST_DONE && downloads.localFile(entry.song) != null) {
                songs.add(entry.song);
            }
        }
        return songs;
    }

    private void playFromMediaId(String mediaId) {
        if (mediaId == null) return;
        int marker = mediaId.lastIndexOf(":song:");
        if (marker < 0) return;
        String parentId = mediaId.substring(0, marker);
        int index = parseInt(mediaId.substring(marker + ":song:".length()), -1);
        List<Song> songs;
        if ("search".equals(parentId)) {
            songs = lastSearch;
        } else if (DOWNLOADS.equals(parentId)) {
            songs = downloadedSongs();
        } else if (FAVORITES.equals(parentId)) {
            songs = new Store(this).favorites();
        } else if (parentId.startsWith("playlist:")) {
            int playlistIndex = parseInt(parentId.substring("playlist:".length()), -1);
            List<Store.Playlist> playlists = new Store(this).playlists();
            songs = playlistIndex >= 0 && playlistIndex < playlists.size()
                    ? playlists.get(playlistIndex).songs : new ArrayList<>();
        } else {
            songs = new ArrayList<>();
        }
        if (index >= 0 && index < songs.size()) {
            PlaybackService.playExternalQueue(this, songs, index);
            updateSessionState();
        }
    }

    private void sendPlaybackAction(String action) {
        Intent intent = new Intent(this, PlaybackService.class).setAction(action);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception e) {
            Diagnostics.logError(this, "Android Auto", e);
        }
        updateSessionState();
    }

    private void updateSessionState() {
        if (session == null) return;
        PlaybackService service = PlaybackService.get();
        Song song = service != null ? service.currentSong() : null;
        boolean playing = service != null && service.isPlaying();
        try {
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE,
                            song != null ? song.title : "musicLINE")
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            song != null ? song.artist : "")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION,
                            service != null ? service.durationMs() : 0)
                    .build());
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP
                    | PlaybackState.ACTION_PLAY_FROM_MEDIA_ID
                    | PlaybackState.ACTION_PLAY_FROM_SEARCH;
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            service != null ? service.positionMs() : 0, playing ? 1f : 0f)
                    .build());
        } catch (Exception ignored) {}
    }

    private static int parseInt(String value, int fallback) {
        try { return Integer.parseInt(value); }
        catch (Exception e) { return fallback; }
    }

    @Override
    public void onDestroy() {
        if (session != null) {
            try {
                session.setActive(false);
                session.release();
            } catch (Exception ignored) {}
            session = null;
        }
        super.onDestroy();
    }
}
