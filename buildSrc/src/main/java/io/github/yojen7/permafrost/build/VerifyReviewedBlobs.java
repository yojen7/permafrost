package io.github.yojen7.permafrost.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public abstract class VerifyReviewedBlobs extends DefaultTask {
    @Internal
    public abstract DirectoryProperty getRoot();

    @Input
    public abstract MapProperty<String, String> getExpectedBlobs();

    @TaskAction
    public void run() throws Exception {
        File root = getRoot().get().getAsFile();
        List<String> mismatches = new ArrayList<String>();
        for (Map.Entry<String, String> entry : getExpectedBlobs().get().entrySet()) {
            File file = new File(root, entry.getKey());
            if (!file.isFile()) {
                mismatches.add(entry.getKey() + " missing");
                continue;
            }
            String actual = gitBlobId(file);
            if (!actual.equals(entry.getValue())) {
                mismatches.add(entry.getKey() + " is " + actual + ", reviewed blob is " + entry.getValue());
            }
        }
        if (!mismatches.isEmpty()) {
            throw new GradleException("reviewed bitcoin-kmp content drifted:\n" + String.join("\n", mismatches));
        }
    }

    static String gitBlobId(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(("blob " + file.length()).getBytes(StandardCharsets.US_ASCII));
        digest.update(new byte[] {0});
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
        }
        byte[] bytes = digest.digest();
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b));
        return out.toString();
    }
}
