package com.daniel.musicpipe;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Sincronización por carpeta elegida con SAF. Guarda musicline-sync.json;
 * no usa cuentas ni nube propia. Si la carpeta está en un proveedor que
 * sincroniza, ese proveedor hace el transporte.
 */
public final class SyncManager {
    public static final String FILE_NAME = "musicline-sync.json";
    public static final String BACKUP_NAME = "musicline-respaldo-auto.json";

    private SyncManager() {}

    public interface Callback {
        void onDone(String message);
        void onError(String message);
    }

    public static boolean hasFolder(Store store) {
        return store != null && store.syncTreeUri() != null && !store.syncTreeUri().isEmpty();
    }

    public static void saveFolderPermission(Context context, Store store, Uri treeUri) {
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        try {
            context.getContentResolver().takePersistableUriPermission(treeUri, flags);
        } catch (Exception ignored) {}
        store.setSyncTreeUri(treeUri.toString());
    }

    public static void syncNow(Context context, Store store, Callback callback) {
        run(context, store, true, callback);
    }

    public static void syncAutomatically(Context context, Store store) {
        if (!hasFolder(store)) return;
        run(context, store, false, null);
    }

    /** Respaldo automático diario en la carpeta SAF; sin carpeta no hace nada. */
    public static void autoBackupIfDue(Context context, Store store) {
        if (store == null || !store.autoBackup() || !hasFolder(store)) return;
        long now = System.currentTimeMillis();
        if (now - store.lastAutoBackupAt() < 24L * 60 * 60 * 1000) return;
        new Thread(() -> {
            try {
                writeNamedFile(context, store, BACKUP_NAME, store.exportJson());
                store.setLastAutoBackupAt(now);
            } catch (Exception e) {
                Diagnostics.logError(context, "respaldo automático", e);
            }
        }, "musicline-auto-backup").start();
    }

    public static void restoreAutoBackup(Context context, Store store, Callback callback) {
        if (!hasFolder(store)) {
            if (callback != null) callback.onError(
                    "Primero elige una carpeta: ahí vive el respaldo automático.");
            return;
        }
        new Thread(() -> {
            try {
                String json = readNamedFile(context, store, BACKUP_NAME);
                if (json == null) json = readNamedFile(context, store, FILE_NAME);
                if (json == null) {
                    if (callback != null) callback.onError(
                            "Aún no hay respaldo automático en esa carpeta.");
                    return;
                }
                String summary = store.importJson(json);
                if (callback != null) callback.onDone("Respaldo restaurado ✓: " + summary);
            } catch (Exception e) {
                Diagnostics.logError(context, "restaurar respaldo", e);
                if (callback != null) callback.onError(
                        "No se pudo restaurar. Revisa el permiso de la carpeta.");
            }
        }, "musicline-restore-backup").start();
    }

    private static Uri findFile(Context context, Store store, String name) throws Exception {
        Uri treeUri = Uri.parse(store.syncTreeUri());
        ContentResolver resolver = context.getContentResolver();
        String treeId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId);
        try (Cursor cursor = resolver.query(childrenUri, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null) while (cursor.moveToNext()) {
                if (name.equals(cursor.getString(1))) {
                    return DocumentsContract.buildDocumentUriUsingTree(
                            treeUri, cursor.getString(0));
                }
            }
        }
        return null;
    }

    private static void writeNamedFile(Context context, Store store, String name,
                                       String content) throws Exception {
        Uri fileUri = findFile(context, store, name);
        ContentResolver resolver = context.getContentResolver();
        if (fileUri == null) {
            Uri treeUri = Uri.parse(store.syncTreeUri());
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, DocumentsContract.getTreeDocumentId(treeUri));
            fileUri = DocumentsContract.createDocument(
                    resolver, parent, "application/json", name);
            if (fileUri == null) throw new IllegalStateException("sin archivo");
        }
        try (OutputStream out = resolver.openOutputStream(fileUri, "wt")) {
            if (out == null) throw new IllegalStateException("sin salida");
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    private static String readNamedFile(Context context, Store store, String name)
            throws Exception {
        Uri fileUri = findFile(context, store, name);
        if (fileUri == null) return null;
        return readText(context.getContentResolver(), fileUri);
    }

    private static void run(Context context, Store store, boolean manual, Callback callback) {
        if (!hasFolder(store)) {
            if (callback != null) callback.onError("Primero elige una carpeta de sincronización.");
            return;
        }
        new Thread(() -> {
            try {
                String result = syncBlocking(context, store, manual);
                if (callback != null) callback.onDone(result);
            } catch (Exception e) {
                Diagnostics.logError(context, "sincronización", e);
                if (callback != null) {
                    callback.onError("No se pudo sincronizar. Revisa que la carpeta siga " +
                            "disponible y que musicLINE tenga permiso.");
                }
            }
        }, "musicline-sync").start();
    }

    private static synchronized String syncBlocking(Context context, Store store,
                                                    boolean manual) throws Exception {
        Uri treeUri = Uri.parse(store.syncTreeUri());
        ContentResolver resolver = context.getContentResolver();
        String treeId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId);
        Uri fileUri = null;
        long remoteModified = 0;
        try (Cursor cursor = resolver.query(childrenUri, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(1);
                    if (FILE_NAME.equals(name)) {
                        String docId = cursor.getString(0);
                        fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                        if (!cursor.isNull(2)) remoteModified = cursor.getLong(2);
                        break;
                    }
                }
            }
        }

        String remoteJson = null;
        long remoteExportedAt = 0;
        if (fileUri != null) {
            remoteJson = readText(resolver, fileUri);
            try {
                remoteExportedAt = new JSONObject(remoteJson).optLong("exportedAt", 0);
            } catch (Exception ignored) {}
            if (remoteExportedAt <= 0) remoteExportedAt = remoteModified;
        }

        long localModified = store.dataModifiedAt();
        long lastSyncExported = store.lastSyncExportedAt();
        boolean remoteNewer = fileUri != null && remoteExportedAt > Math.max(localModified, lastSyncExported);
        boolean localNewer = localModified > Math.max(remoteExportedAt, lastSyncExported);

        if (remoteNewer) {
            String summary = store.importJson(remoteJson);
            store.setLastSyncAt(System.currentTimeMillis());
            store.setLastSyncExportedAt(remoteExportedAt);
            return "Sincronizado desde la carpeta ✓: " + summary;
        }

        if (fileUri == null || localNewer || manual) {
            String json = store.exportJson();
            long exportedAt = new JSONObject(json).optLong("exportedAt", System.currentTimeMillis());
            if (fileUri == null) {
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId);
                fileUri = DocumentsContract.createDocument(
                        resolver, parent, "application/json", FILE_NAME);
                if (fileUri == null) throw new IllegalStateException("No se pudo crear el archivo");
            }
            try (OutputStream out = resolver.openOutputStream(fileUri, "wt")) {
                if (out == null) throw new IllegalStateException("No se pudo abrir el archivo");
                out.write(json.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            store.setLastSyncAt(System.currentTimeMillis());
            store.setLastSyncExportedAt(exportedAt);
            // exportJson no cambia datos; alinear para no re-sincronizar en bucle.
            if (store.dataModifiedAt() < exportedAt) {
                // No se toca data_modified_at: lastSyncExportedAt marca lo ya subido.
            }
            return "Sincronizado a la carpeta ✓";
        }

        store.setLastSyncAt(System.currentTimeMillis());
        return "Ya estaba sincronizado ✓";
    }

    private static String readText(ContentResolver resolver, Uri uri) throws Exception {
        StringBuilder out = new StringBuilder();
        try (InputStream in = resolver.openInputStream(uri);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buffer = new char[8192];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                out.append(buffer, 0, read);
                if (out.length() > 5 * 1024 * 1024) {
                    throw new IllegalStateException("Archivo de sincronización demasiado grande");
                }
            }
        }
        return out.toString();
    }
}
