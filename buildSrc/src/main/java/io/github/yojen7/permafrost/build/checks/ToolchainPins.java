package io.github.yojen7.permafrost.build.checks;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Tool identities have stable names. Their locations come from the running build. */
public final class ToolchainPins {
    private ToolchainPins() {}

    public static void requireOfflineJdk(String property, String systemOverride) {
        if (!"false".equals(property) || (systemOverride != null && !"false".equals(systemOverride))) {
            throw new IllegalArgumentException("org.gradle.java.installations.auto-download must be false");
        }
    }

    public static void verify(File pin, Map<String, File> tools) throws IOException {
        Map<String, String> expected = new HashMap<>();
        for (String raw : Files.readAllLines(pin.toPath())) {
            String line = raw.split("#", 2)[0].trim();
            if (line.isEmpty()) continue;
            String[] fields = line.split("\\s+");
            if (fields.length != 2 || !fields[0].matches("[0-9a-f]{64}") ||
                    expected.put(fields[1], fields[0]) != null) {
                throw new IOException("Invalid or duplicate toolchain pin: " + raw);
            }
        }
        if (expected.isEmpty() || !expected.keySet().equals(tools.keySet())) {
            throw new IOException("Toolchain pin names differ from the tools used by this build");
        }
        for (var tool : tools.entrySet()) {
            if (!tool.getValue().isFile()) {
                throw new IOException("Unsupported or incomplete release toolchain. Missing " + tool.getKey() +
                        " at " + tool.getValue() + ". Use the pinned release toolchain.");
            }
            String actual = sha256(tool.getValue());
            if (!actual.equals(expected.get(tool.getKey()))) {
                throw new IOException("Toolchain digest mismatch for " + tool.getKey() + " at " + tool.getValue() +
                        ": " + actual + " != " + expected.get(tool.getKey()));
            }
        }
    }

    public static File compiler(Set<File> metadata) throws IOException {
        File selected = null;
        Pattern pattern = Pattern.compile("(?m)^set[(]CMAKE_C_COMPILER \"([^\"]+)\"[)]");
        for (File file : metadata) {
            var matcher = pattern.matcher(Files.readString(file.toPath()));
            if (!matcher.find()) throw new IOException("No CMake compiler in " + file);
            File candidate = new File(matcher.group(1)).getCanonicalFile();
            if (matcher.find() || (selected != null && !selected.equals(candidate))) {
                throw new IOException("Conflicting CMake compilers. Delete signer/.cxx and rebuild. If the conflict persists, check the selected tools.");
            }
            selected = candidate;
        }
        if (selected == null) throw new IOException("Missing CMake compiler metadata");
        return selected;
    }

    public static File cachedTool(Set<File> caches, String key) throws IOException {
        File selected = null;
        Pattern pattern = Pattern.compile("(?m)^" + Pattern.quote(key) + ":[^=]+=([^\r\n]+)$");
        for (File cache : caches) {
            var matcher = pattern.matcher(Files.readString(cache.toPath()));
            if (!matcher.find()) throw new IOException("No " + key + " in " + cache);
            File candidate = new File(matcher.group(1)).getCanonicalFile();
            if (matcher.find() || (selected != null && !selected.equals(candidate))) {
                throw new IOException("Conflicting CMake tool paths. Delete signer/.cxx and rebuild. If the conflict persists, check the selected tools.");
            }
            selected = candidate;
        }
        if (selected == null) throw new IOException("Missing CMake cache for " + key);
        return selected;
    }

    public static String sha256(File file) throws IOException {
        try (var input = Files.newInputStream(file.toPath())) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            int n;
            while ((n = input.read(buffer)) != -1) hash.update(buffer, 0, n);
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
