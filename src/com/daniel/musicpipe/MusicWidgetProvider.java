package com.daniel.musicpipe;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.widget.RemoteViews;

import java.io.File;

/** Widget de pantalla principal con portada y controles. */
public class MusicWidgetProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    public static void refresh(Context context) {
        if (context == null) return;
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName component = new ComponentName(context, MusicWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(component);
            if (ids == null || ids.length == 0) return;
            RemoteViews views = buildViews(context);
            for (int id : ids) manager.updateAppWidget(id, views);
        } catch (Exception ignored) {}
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_musicline);
        PlaybackService service = PlaybackService.get();
        Song song = service != null ? service.currentSong() : null;
        boolean playing = service != null && service.isPlaying();
        if (song == null) {
            Store.Session session = new Store(context).session();
            if (session.index >= 0 && session.index < session.queue.size()) {
                song = session.queue.get(session.index);
            }
        }
        views.setTextViewText(R.id.widget_title, song != null ? song.title : "musicLINE");
        views.setTextViewText(R.id.widget_artist,
                song != null ? song.artist : "Toca para abrir");
        views.setTextViewText(R.id.widget_play, playing ? "⏸" : "▶");

        Bitmap cover = service != null ? service.coverBitmap() : null;
        if (cover == null && song != null) {
            try {
                Downloads downloads = Downloads.get(context);
                Downloads.Entry entry = downloads.find(song.url);
                File coverFile = entry != null ? downloads.coverFile(entry) : null;
                if (coverFile != null && coverFile.exists()) {
                    cover = BitmapFactory.decodeFile(coverFile.getAbsolutePath());
                }
            } catch (Exception ignored) {}
        }
        if (cover != null) {
            views.setImageViewBitmap(R.id.widget_cover, cover);
        } else {
            views.setImageViewResource(R.id.widget_cover, R.mipmap.ic_launcher);
        }

        Intent open = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(context, 100, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_cover, openIntent);
        views.setOnClickPendingIntent(R.id.widget_title, openIntent);
        views.setOnClickPendingIntent(R.id.widget_artist, openIntent);
        views.setOnClickPendingIntent(R.id.widget_prev,
                servicePendingIntent(context, PlaybackService.ACTION_PREV, 101));
        views.setOnClickPendingIntent(R.id.widget_play,
                servicePendingIntent(context, PlaybackService.ACTION_PLAY_PAUSE, 102));
        views.setOnClickPendingIntent(R.id.widget_next,
                servicePendingIntent(context, PlaybackService.ACTION_NEXT, 103));
        return views;
    }

    private static PendingIntent servicePendingIntent(Context context, String action, int code) {
        Intent intent = new Intent(context, PlaybackService.class).setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        if (Build.VERSION.SDK_INT >= 26) {
            return PendingIntent.getForegroundService(context, code, intent, flags);
        }
        return PendingIntent.getService(context, code, intent, flags);
    }
}
