package io.github.yojen7.permafrost.build.checks;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Pin the stripped library, ignoring only the linker-generated GNU build ID. */
public final class NativePin {
    private static final byte[] NOTE = ".note.gnu.build-id\0".getBytes(StandardCharsets.US_ASCII);

    private NativePin() {}

    public static void verify(File archive, File pin, List<String> abis) throws IOException {
        Map<String, String> hashes = new HashMap<>();
        for (String raw : Files.readAllLines(pin.toPath())) {
            String line = raw.split("#", 2)[0].trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\\s+");
            if (parts.length != 2 || !parts[0].matches("[0-9a-f]{64}") ||
                    hashes.put(parts[1], parts[0]) != null) {
                throw new IOException("Invalid or duplicate native pin: " + raw);
            }
        }
        Map<String, String> expected = new HashMap<>();
        for (String abi : abis) {
            if (!hashes.containsKey(abi)) throw new IOException("Missing native pin for " + abi);
            expected.put("lib/" + abi + "/libsecp256k1-jni.so", hashes.get(abi));
        }
        try (ZipFile zip = new ZipFile(archive)) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".so")) continue;
                String wanted = expected.remove(entry.getName());
                if (wanted == null) throw new IOException("Unexpected library: " + entry.getName());
                try (var input = zip.getInputStream(entry)) {
                    String actual = maskedHash(input.readAllBytes());
                    if (!wanted.equals(actual)) {
                        throw new IOException(entry.getName() + " masked " + actual + " != pin " + wanted);
                    }
                }
            }
        }
        if (!expected.isEmpty()) throw new IOException("Missing libraries: " + expected.keySet());
    }

    public static String maskedHash(byte[] image) throws IOException {
        byte[] bytes = image.clone();
        try {
            maskBuildId(bytes);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (IndexOutOfBoundsException | ArithmeticException invalid) {
            throw new IOException("Invalid ELF section bounds", invalid);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static void maskBuildId(byte[] bytes) throws IOException {
        // Both supported ABIs use little-endian ELF64.
        ByteBuffer elf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (elf.getInt(0) != 0x464c457f || elf.get(4) != 2 || elf.get(5) != 1) {
            throw new IOException("Expected little-endian ELF64");
        }
        int table = Math.toIntExact(elf.getLong(0x28));
        int stride = elf.getChar(0x3a);
        int count = elf.getChar(0x3c);
        int strings = elf.getChar(0x3e);
        if (count == 0 && table == 0) return;
        if (stride != 64 || strings >= count || table < 64 || (long) table + count * stride > bytes.length) {
            throw new IOException("Invalid ELF section table");
        }
        int names = Math.toIntExact(elf.getLong(table + strings * stride + 24));
        boolean found = false;
        for (int i = 0; i < count; ++i) {
            int header = table + i * stride;
            if (elf.getInt(header + 4) != 7) continue; // SHT_NOTE
            int name = Math.addExact(names, elf.getInt(header));
            if (!Arrays.equals(bytes, name, Math.addExact(name, NOTE.length), NOTE, 0, NOTE.length)) continue;
            int start = Math.toIntExact(elf.getLong(header + 24));
            long size = elf.getLong(header + 32);
            // namesz, descsz, NT_GNU_BUILD_ID, "GNU\0", then exactly 20 bytes.
            if (found || size != 36 || start < 0 || start > bytes.length - 36 ||
                    elf.getInt(start) != 4 || elf.getInt(start + 4) != 20 ||
                    elf.getInt(start + 8) != 3 || elf.getInt(start + 12) != 0x00554e47) {
                throw new IOException("Invalid or duplicate GNU build ID");
            }
            Arrays.fill(bytes, start + 16, start + 36, (byte) 0);
            found = true;
        }
    }
}
