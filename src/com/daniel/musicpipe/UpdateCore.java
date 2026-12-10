package com.daniel.musicpipe;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lógica pura del actualizador: parser JSON plano, comparación de versiones,
 * decodificación base64 en streaming y SHA-256. Se puede probar en JVM.
 */
public final class UpdateCore {
    private UpdateCore() {}

    public static final class Info {
        public String app = "";
        public String versionName = "";
        public int versionCode = -1;
        public String apkUrl = "";
        public String sha256 = "";
        public long sizeBytes = -1;
        public String changelog = "";
        public boolean mandatory = false;
        public int minSupportedVersionCode = 0;
        public String publishedAt = "";

        public boolean isNewerThan(int installedVersionCode) {
            return versionCode > installedVersionCode;
        }

        public boolean isMandatoryFor(int installedVersionCode) {
            return mandatory || installedVersionCode < minSupportedVersionCode;
        }

        public void validate() throws IOException {
            if (!"musicLINE".equalsIgnoreCase(app)) {
                throw new IOException("El archivo de actualización no es de musicLINE.");
            }
            if (versionCode <= 0 || versionName.isEmpty()) {
                throw new IOException("La actualización no trae una versión válida.");
            }
            if (!apkUrl.startsWith("https://")) {
                throw new IOException("La actualización no trae un enlace seguro.");
            }
            String lower = apkUrl.toLowerCase();
            int query = lower.indexOf('?');
            String path = query >= 0 ? lower.substring(0, query) : lower;
            if (!path.endsWith(".apk") && !path.endsWith(".apk.b64")) {
                throw new IOException("El enlace de actualización no apunta a un APK.");
            }
            if (!sha256.matches("(?i)[0-9a-f]{64}")) {
                throw new IOException("La actualización no trae una huella SHA-256 válida.");
            }
            sha256 = sha256.toLowerCase();
        }
    }

    public static Info parse(String json) throws IOException {
        Map<String, Object> values = new FlatJsonParser(json).parseObject();
        Info info = new Info();
        info.app = stringValue(values, "app");
        info.versionName = stringValue(values, "versionName");
        info.versionCode = (int) longValue(values, "versionCode", -1);
        info.apkUrl = stringValue(values, "apkUrl");
        info.sha256 = stringValue(values, "sha256");
        info.sizeBytes = longValue(values, "sizeBytes", -1);
        info.changelog = stringValue(values, "changelog");
        Object mandatory = values.get("mandatory");
        info.mandatory = mandatory instanceof Boolean && (Boolean) mandatory;
        info.minSupportedVersionCode = (int) longValue(values, "minSupportedVersionCode", 0);
        info.publishedAt = stringValue(values, "publishedAt");
        info.validate();
        return info;
    }

    private static String stringValue(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }

    private static long longValue(Map<String, Object> values, String key, long fallback) {
        Object value = values.get(key);
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) {
            try { return Long.parseLong(((String) value).trim()); }
            catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    public interface Progress {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    /** Copia o decodifica base64 sin cargar el APK completo en memoria. */
    public static long copyPossiblyBase64(InputStream input, OutputStream output,
                                          boolean base64, long expectedOutputBytes,
                                          Progress progress) throws IOException {
        InputStream source = base64 ? Base64.getMimeDecoder().wrap(input) : input;
        byte[] buffer = new byte[32 * 1024];
        long total = 0;
        int read;
        while ((read = source.read(buffer)) != -1) {
            if (read == 0) continue;
            output.write(buffer, 0, read);
            total += read;
            if (progress != null) progress.onProgress(total, expectedOutputBytes);
        }
        output.flush();
        return total;
    }

    public static String sha256(InputStream input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (read > 0) digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest.digest()) hex.append(String.format("%02x", b & 0xff));
            return hex.toString();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("No se pudo verificar la huella del archivo.", e);
        }
    }

    public static String readUtf8(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (out.size() + read > maxBytes) {
                throw new IOException("La respuesta de actualización es demasiado grande.");
            }
            out.write(buffer, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    /** Parser suficiente y estricto para el objeto plano version.json. */
    private static final class FlatJsonParser {
        private final String text;
        private int pos;

        FlatJsonParser(String text) {
            this.text = text == null ? "" : text;
        }

        Map<String, Object> parseObject() throws IOException {
            skipWhitespace();
            expect('{');
            Map<String, Object> values = new LinkedHashMap<>();
            skipWhitespace();
            if (consume('}')) return values;
            while (true) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                expect(':');
                skipWhitespace();
                values.put(key, parseValue());
                skipWhitespace();
                if (consume('}')) break;
                expect(',');
            }
            skipWhitespace();
            if (pos != text.length()) throw error("sobran datos al final");
            return values;
        }

        private Object parseValue() throws IOException {
            if (pos >= text.length()) throw error("valor incompleto");
            char c = text.charAt(pos);
            if (c == '"') return parseString();
            if (consumeLiteral("true")) return Boolean.TRUE;
            if (consumeLiteral("false")) return Boolean.FALSE;
            if (consumeLiteral("null")) return null;
            int start = pos;
            if (c == '-') pos++;
            boolean anyDigit = false;
            while (pos < text.length()) {
                char ch = text.charAt(pos);
                if (Character.isDigit(ch)) {
                    anyDigit = true;
                    pos++;
                } else if (ch == '.' || ch == 'e' || ch == 'E' || ch == '+' || ch == '-') {
                    pos++;
                } else break;
            }
            if (!anyDigit) throw error("valor no válido");
            String number = text.substring(start, pos);
            try {
                if (number.contains(".") || number.contains("e") || number.contains("E")) {
                    return Double.parseDouble(number);
                }
                return Long.parseLong(number);
            } catch (NumberFormatException e) {
                throw error("número no válido");
            }
        }

        private String parseString() throws IOException {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (pos < text.length()) {
                char c = text.charAt(pos++);
                if (c == '"') return out.toString();
                if (c != '\\') {
                    out.append(c);
                    continue;
                }
                if (pos >= text.length()) throw error("escape incompleto");
                char esc = text.charAt(pos++);
                switch (esc) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        if (pos + 4 > text.length()) throw error("escape unicode incompleto");
                        try {
                            out.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException e) {
                            throw error("escape unicode no válido");
                        }
                        pos += 4;
                        break;
                    default: throw error("escape no válido");
                }
            }
            throw error("texto sin cerrar");
        }

        private boolean consumeLiteral(String literal) {
            if (text.startsWith(literal, pos)) {
                pos += literal.length();
                return true;
            }
            return false;
        }

        private void skipWhitespace() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) pos++;
        }

        private boolean consume(char expected) {
            if (pos < text.length() && text.charAt(pos) == expected) {
                pos++;
                return true;
            }
            return false;
        }

        private void expect(char expected) throws IOException {
            if (!consume(expected)) throw error("se esperaba '" + expected + "'");
        }

        private IOException error(String detail) {
            return new IOException("version.json no válido: " + detail + ".");
        }
    }
}
