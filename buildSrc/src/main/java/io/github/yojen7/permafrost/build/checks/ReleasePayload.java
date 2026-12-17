package io.github.yojen7.permafrost.build.checks;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Compare the signed package with the exact dex and library bytes checked before signing. */
public final class ReleasePayload {
    private ReleasePayload() {}

    public static void verify(File checked, File output) throws IOException {
        try {
            Map<String, String> expected = hashes(checked);
            if (!expected.containsKey("classes.dex") ||
                    !expected.containsKey("lib/arm64-v8a/libsecp256k1-jni.so") ||
                    !expected.equals(hashes(output))) {
                throw new IOException("Packaged dex or native library differs from verified inputs: " + output);
            }
        } catch (IOException | RuntimeException failure) {
            Files.deleteIfExists(output.toPath());
            throw failure;
        }
    }

    private static Map<String, String> hashes(File archive) throws IOException {
        Map<String, String> result = new HashMap<>();
        boolean bundle = archive.getName().endsWith(".aab");
        try (ZipFile zip = new ZipFile(archive)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String path = entry.getName();
                if (!path.endsWith(".dex") && !path.endsWith(".so")) continue;
                if (bundle) {
                    if (path.startsWith("base/dex/")) path = path.substring("base/dex/".length());
                    else if (path.startsWith("base/lib/")) path = path.substring("base/".length());
                }
                try (InputStream input = zip.getInputStream(entry)) {
                    MessageDigest hash = MessageDigest.getInstance("SHA-256");
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = input.read(buffer)) != -1) hash.update(buffer, 0, n);
                    if (result.put(path, HexFormat.of().formatHex(hash.digest())) != null) {
                        throw new IOException("Duplicate entry " + path);
                    }
                } catch (NoSuchAlgorithmException impossible) {
                    throw new AssertionError(impossible);
                }
            }
        }
        return result;
    }
}
