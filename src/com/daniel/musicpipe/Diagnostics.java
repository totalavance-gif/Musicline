package com.daniel.musicpipe;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Registro local y privado de errores recientes, sin URLs ni datos personales. */
public final class Diagnostics {
    private static final String PREFS = "musicline_diagnostics";
    private static final String KEY = "events";
    private static final int MAX_EVENTS = 30;

    private Diagnostics() {}

    public static synchronized void log(Context context, String category, String message) {
        if (context == null) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray old = new JSONArray(prefs.getString(KEY, "[]"));
            JSONArray next = new JSONArray();
            JSONObject event = new JSONObject();
            event.put("at", System.currentTimeMillis());
            event.put("category", sanitize(category, 40));
            event.put("message", sanitize(message, 320));
            next.put(event);
            for (int i = 0; i < old.length() && next.length() < MAX_EVENTS; i++) {
                next.put(old.get(i));
            }
            prefs.edit().putString(KEY, next.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static synchronized void logError(Context context, String category, Throwable error) {
        if (error == null) return;
        String message = error.getClass().getSimpleName();
        if (error.getMessage() != null && !error.getMessage().trim().isEmpty()) {
            message += ": " + error.getMessage();
        }
        log(context, category, message);
    }

    public static synchronized String report(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("Diagnóstico musicLINE\n");
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            out.append("Versión: ").append(info.versionName)
                    .append(" (").append(info.versionCode).append(")\n");
        } catch (Exception ignored) {}
        out.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        out.append("Dispositivo: ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append("\n\n");
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONArray events = new JSONArray(prefs.getString(KEY, "[]"));
            if (events.length() == 0) {
                out.append("Sin errores recientes registrados.");
            } else {
                SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
                for (int i = 0; i < events.length(); i++) {
                    JSONObject e = events.getJSONObject(i);
                    out.append(format.format(new Date(e.optLong("at"))))
                            .append(" [").append(e.optString("category")).append("] ")
                            .append(e.optString("message")).append('\n');
                }
            }
        } catch (Exception e) {
            out.append("No se pudo leer el registro local.");
        }
        out.append("\n\nTiempos de rendimiento\n").append(timingSummary(context));
        out.append("\n\nNo incluye enlaces, canciones, playlists ni datos de cuenta.");
        return out.toString();
    }

    /** Tiempos locales de rendimiento, sin enlaces ni datos personales. */
    public static synchronized void logTiming(Context context, String category, long ms) {
        if (context == null || ms < 0) return;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String key = "timing_" + sanitize(category, 40).replaceAll("[^\\p{L}\\p{N}]+", "_");
            long count = prefs.getLong(key + "_count", 0);
            long avg = prefs.getLong(key + "_avg", 0);
            long nextAvg = count == 0 ? ms : Math.round((avg * count + ms) / (double) (count + 1));
            prefs.edit().putLong(key + "_last", ms)
                    .putLong(key + "_avg", nextAvg)
                    .putLong(key + "_count", count + 1).apply();
        } catch (Exception ignored) {}
    }

    public static synchronized String timingSummary(Context context) {
        if (context == null) return "";
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String[] categories = {"búsqueda", "extracción", "extracción (caché)",
                    "preparación", "primer audio"};
            StringBuilder out = new StringBuilder();
            for (String category : categories) {
                String key = "timing_" + sanitize(category, 40)
                        .replaceAll("[^\\p{L}\\p{N}]+", "_");
                long count = prefs.getLong(key + "_count", 0);
                if (count == 0) continue;
                if (out.length() > 0) out.append(" · ");
                out.append(category).append(": último ")
                        .append(prefs.getLong(key + "_last", 0)).append(" ms, promedio ")
                        .append(prefs.getLong(key + "_avg", 0)).append(" ms (")
                        .append(count).append(")");
            }
            return out.length() == 0
                    ? "Aún no hay tiempos medidos. Busca y reproduce una canción."
                    : out.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static synchronized void clear(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }

    static String sanitize(String value, int maxLength) {
        if (value == null) return "";
        String clean = value
                .replaceAll("https?://\\S+", "[enlace]")
                .replaceAll("(?i)(token|password|passwd|secret|authorization|cookie)\\s*[:=]\\s*\\S+", "$1=[oculto]")
                .replaceAll("/(?:storage|data|home)/\\S+", "[ruta]")
                .replaceAll("\\s+", " ")
                .trim();
        if (clean.length() > maxLength) clean = clean.substring(0, maxLength) + "…";
        return clean;
    }
}
