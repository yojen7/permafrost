package io.github.yojen7.permafrost.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

public abstract class VerifyToolchainDigests extends DefaultTask {
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getPin();

    @TaskAction
    public void run() throws Exception {
        List<String> mismatches = new ArrayList<String>();
        File pin = getPin().get().getAsFile();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(pin), StandardCharsets.UTF_8))) {
            String raw;
            while ((raw = reader.readLine()) != null) {
                String line = raw.split("#", 2)[0].trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split("\\s+", 2);
                if (parts.length != 2 || !parts[0].matches("[0-9a-f]{64}")) {
                    mismatches.add("bad digest line: " + raw);
                    continue;
                }
                File file = new File(parts[1]);
                if (!file.isFile()) {
                    mismatches.add("missing " + parts[1]);
                    continue;
                }
                String actual = sha256(file);
                if (!actual.equals(parts[0])) mismatches.add(parts[1] + " is " + actual + ", pin is " + parts[0]);
            }
        }
        if (!mismatches.isEmpty()) {
            throw new GradleException("toolchain digests:\n" + String.join("\n", mismatches));
        }
    }

    static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
        }
        return hex(digest.digest());
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b));
        return out.toString();
    }
}
