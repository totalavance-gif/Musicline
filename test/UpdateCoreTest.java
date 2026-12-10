package com.daniel.musicpipe;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

public class UpdateCoreTest {
    public static void main(String[] args) throws Exception {
        String json = "{\n" +
                "  \"app\": \"musicLINE\",\n" +
                "  \"versionName\": \"2.3.0\",\n" +
                "  \"versionCode\": 5,\n" +
                "  \"apkUrl\": \"https://raw.githubusercontent.com/totalavance-gif/musicline/main/releases/musicline-2.3.0.apk.b64\",\n" +
                "  \"sha256\": \"51ba4fe7fbea81c0b3e49c0eb67d1c7ba903ebaadb0f1dafaccd50498cfe7319\",\n" +
                "  \"sizeBytes\": 1561859,\n" +
                "  \"changelog\": \"Línea uno\\nLínea dos\",\n" +
                "  \"mandatory\": false,\n" +
                "  \"minSupportedVersionCode\": 4,\n" +
                "  \"publishedAt\": \"2026-12-09T22:13:00-06:00\"\n" +
                "}";
        UpdateCore.Info info = UpdateCore.parse(json);
        check(info.versionCode == 5, "versionCode");
        check(info.isNewerThan(4), "newer: v2.2.0 code4 detecta v2.3.0 code5");
        check(!info.isNewerThan(5), "not newer");
        check(!info.isMandatoryFor(4), "not mandatory");
        check(info.changelog.contains("Línea dos"), "changelog escape");

        byte[] original = "musicLINE update test".getBytes(StandardCharsets.UTF_8);
        String encoded = Base64.getMimeEncoder(16, "\n".getBytes(StandardCharsets.UTF_8))
                .encodeToString(original);
        ByteArrayOutputStream decoded = new ByteArrayOutputStream();
        long written = UpdateCore.copyPossiblyBase64(
                new ByteArrayInputStream(encoded.getBytes(StandardCharsets.UTF_8)),
                decoded, true, original.length, null);
        check(written == original.length, "base64 size");
        check(Arrays.equals(original, decoded.toByteArray()), "base64 bytes");
        String sha = UpdateCore.sha256(new ByteArrayInputStream(original));
        check(sha.length() == 64, "sha length");
        System.out.println("UpdateCoreTest OK sha256=" + sha);
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
