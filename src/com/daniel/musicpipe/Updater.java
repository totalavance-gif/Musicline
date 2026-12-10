package com.daniel.musicpipe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Actualizador por GitHub: chequeo, descarga verificada e instalador. */
public final class Updater {
    public static final String VERSION_URL =
            "https://raw.githubusercontent.com/totalavance-gif/musicline/main/version.json";
    private static final long CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private Updater() {}

    public static int installedVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return (int) Math.min(Integer.MAX_VALUE, info.getLongVersionCode());
            }
            return info.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    public static String installedVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Exception e) {
            return "";
        }
    }

    public static void checkAutomatically(Activity activity, Store store) {
        long last = store.lastUpdateCheckAt();
        if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return;
        check(activity, store, false);
    }

    public static void check(Activity activity, Store store, boolean manual) {
        if (manual) {
            Toast.makeText(activity, "Buscando actualizaciones…", Toast.LENGTH_SHORT).show();
        }
        new Thread(() -> {
            try {
                UpdateCore.Info info = fetchInfo();
                store.setLastUpdateCheckAt(System.currentTimeMillis());
                int installed = installedVersionCode(activity);
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (info.isNewerThan(installed)) {
                        showUpdateDialog(activity, store, info, installed);
                    } else if (manual) {
                        Toast.makeText(activity,
                                "musicLINE está actualizada ✓ (" +
                                        installedVersionName(activity) + ")",
                                Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                Diagnostics.logError(activity, "actualizador", e);
                if (manual) {
                    activity.runOnUiThread(() -> {
                        if (activity.isFinishing() || activity.isDestroyed()) return;
                        new AlertDialog.Builder(activity)
                                .setTitle("Actualizaciones")
                                .setMessage(friendlyCheckError(e))
                                .setPositiveButton("Entendido", null)
                                .show();
                    });
                }
            }
        }, "musicline-update-check").start();
    }

    static UpdateCore.Info fetchInfo() throws IOException {
        HttpURLConnection conn = open(VERSION_URL);
        int code = conn.getResponseCode();
        if (code == 404) {
            throw new IOException("Todavía no hay actualizaciones publicadas en GitHub.");
        }
        if (code < 200 || code >= 300) {
            throw new IOException("GitHub respondió HTTP " + code + ".");
        }
        try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
            return UpdateCore.parse(UpdateCore.readUtf8(in, 128 * 1024));
        } finally {
            conn.disconnect();
        }
    }

    private static String friendlyCheckError(Exception e) {
        String message = e.getMessage();
        if (message != null && message.contains("Todavía no hay")) return message;
        if (e instanceof IOException) {
            return "No se pudo comprobar la actualización. Revisa tu conexión e inténtalo otra vez. " +
                    "musicLINE seguirá funcionando normalmente.";
        }
        return "No se pudo comprobar la actualización. musicLINE seguirá funcionando normalmente.";
    }

    private static void showUpdateDialog(Activity activity, Store store,
                                         UpdateCore.Info info, int installed) {
        boolean mandatory = info.isMandatoryFor(installed);
        StringBuilder message = new StringBuilder();
        message.append("Versión ").append(info.versionName)
                .append(" disponible. Tienes la ")
                .append(installedVersionName(activity)).append(".\n");
        if (info.sizeBytes > 0) {
            message.append("Tamaño: ").append(Downloads.fmtBytes(info.sizeBytes)).append("\n");
        }
        if (!info.changelog.trim().isEmpty()) {
            message.append("\nCambios:\n").append(info.changelog.trim());
        }
        if (mandatory) {
            message.append("\n\nEsta actualización es necesaria para seguir usando musicLINE.");
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle("Actualización de musicLINE")
                .setMessage(message.toString())
                .setCancelable(!mandatory)
                .setPositiveButton("Actualizar", (dialog, which) ->
                        downloadAndInstall(activity, store, info));
        if (mandatory) {
            builder.setNegativeButton("Salir", (dialog, which) -> activity.finish());
        } else {
            builder.setNegativeButton("Después", null);
        }
        builder.show();
    }

    private static void downloadAndInstall(Activity activity, Store store, UpdateCore.Info info) {
        if (store.updateWifiOnly() && !onWifi(activity)) {
            new AlertDialog.Builder(activity)
                    .setTitle("Actualización")
                    .setMessage("Activaste descargar actualizaciones solo con Wi-Fi. " +
                            "Conéctate a Wi-Fi o cambia esa opción en Ajustes.")
                    .setPositiveButton("Entendido", null)
                    .show();
            return;
        }

        ProgressBar progressBar = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgress(0);
        TextView progressText = new TextView(activity);
        progressText.setText("Descargando actualización…");
        progressText.setPadding(48, 24, 48, 8);
        android.widget.LinearLayout box = new android.widget.LinearLayout(activity);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.addView(progressText);
        box.addView(progressBar);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Actualizando musicLINE")
                .setView(box)
                .setCancelable(false)
                .create();
        dialog.show();

        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File apk = null;
            try {
                apk = downloadVerifiedApk(activity, info, (done, total) -> {
                    if (total > 0) {
                        int percent = (int) Math.min(100, done * 100 / total);
                        main.post(() -> {
                            progressBar.setProgress(percent);
                            progressText.setText("Descargando actualización… " + percent + "%");
                        });
                    }
                });
                final File ready = apk;
                main.post(() -> {
                    dialog.dismiss();
                    openInstaller(activity, ready);
                });
            } catch (Exception e) {
                if (apk != null && apk.exists()) apk.delete();
                Diagnostics.logError(activity, "actualizador", e);
                main.post(() -> {
                    dialog.dismiss();
                    new AlertDialog.Builder(activity)
                            .setTitle("No se pudo actualizar")
                            .setMessage(friendlyDownloadError(e))
                            .setPositiveButton("Entendido", null)
                            .show();
                });
            }
        }, "musicline-update-download").start();
    }

    static File downloadVerifiedApk(Context context, UpdateCore.Info info,
                                    UpdateCore.Progress progress) throws IOException {
        File dir = new File(context.getCacheDir(), "updates");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("No se pudo preparar la carpeta de actualización.");
        }
        File partial = new File(dir, "musicline-" + info.versionName + ".apk.part");
        File apk = new File(dir, "musicline-" + info.versionName + ".apk");
        if (partial.exists()) partial.delete();
        if (apk.exists()) apk.delete();

        boolean base64 = info.apkUrl.toLowerCase().contains(".apk.b64");
        HttpURLConnection conn = open(info.apkUrl);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("GitHub respondió HTTP " + code + " al descargar.");
            }
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream out = new FileOutputStream(partial)) {
                long written = UpdateCore.copyPossiblyBase64(
                        in, out, base64, info.sizeBytes, progress);
                out.getFD().sync();
                if (info.sizeBytes > 0 && written != info.sizeBytes) {
                    throw new IOException("La descarga quedó incompleta.");
                }
            }
        } finally {
            conn.disconnect();
        }

        String actualSha;
        try (InputStream in = new BufferedInputStream(new FileInputStream(partial))) {
            actualSha = UpdateCore.sha256(in);
        }
        if (!info.sha256.equalsIgnoreCase(actualSha)) {
            partial.delete();
            throw new IOException("La huella SHA-256 no coincide; se borró el archivo.");
        }

        PackageInfo archive = context.getPackageManager()
                .getPackageArchiveInfo(partial.getAbsolutePath(), 0);
        if (archive == null || !context.getPackageName().equals(archive.packageName)) {
            partial.delete();
            throw new IOException("El archivo descargado no es musicLINE.");
        }
        int archiveCode = Build.VERSION.SDK_INT >= 28
                ? (int) Math.min(Integer.MAX_VALUE, archive.getLongVersionCode())
                : archive.versionCode;
        if (archiveCode != info.versionCode) {
            partial.delete();
            throw new IOException("La versión descargada no coincide con version.json.");
        }
        if (!partial.renameTo(apk)) {
            partial.delete();
            throw new IOException("No se pudo preparar el APK descargado.");
        }
        return apk;
    }

    private static String friendlyDownloadError(Exception e) {
        String message = e.getMessage();
        if (message != null && (message.contains("SHA-256") || message.contains("incompleta")
                || message.contains("no es musicLINE") || message.contains("no coincide"))) {
            return message + " Inténtalo otra vez más tarde.";
        }
        return "No se pudo descargar o verificar la actualización. Revisa tu conexión " +
                "e inténtalo otra vez. No se instaló nada.";
    }

    private static void openInstaller(Activity activity, File apk) {
        if (Build.VERSION.SDK_INT >= 26 &&
                !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle("Permitir instalación")
                    .setMessage("Android necesita que permitas a musicLINE instalar " +
                            "actualizaciones. Activa «Permitir desde esta fuente» y vuelve " +
                            "a tocar Buscar actualizaciones.")
                    .setPositiveButton("Abrir ajustes", (dialog, which) -> {
                        try {
                            Intent settings = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivity(settings);
                        } catch (Exception e) {
                            Diagnostics.logError(activity, "actualizador", e);
                            Toast.makeText(activity,
                                    "Abre Ajustes > Apps > musicLINE > Instalar apps desconocidas.",
                                    Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
            return;
        }
        try {
            Uri uri = UpdateFileProvider.uriFor(apk);
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            install.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(install);
        } catch (Exception e) {
            Diagnostics.logError(activity, "actualizador", e);
            new AlertDialog.Builder(activity)
                    .setTitle("Actualización descargada")
                    .setMessage("No se pudo abrir el instalador automáticamente. " +
                            "Vuelve a tocar Buscar actualizaciones para reintentarlo.")
                    .setPositiveButton("Entendido", null)
                    .show();
        }
    }

    static boolean onWifi(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network network = cm.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) {
            return false;
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "musicLINE-Android");
        conn.setRequestProperty("Accept", "application/json,text/plain,*/*");
        return conn;
    }
}
