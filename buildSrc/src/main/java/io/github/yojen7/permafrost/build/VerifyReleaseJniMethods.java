package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.DexJni;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipInputStream;

/** Verify defined JNI methods and the exception constructor in the shrunk release payload. */
public abstract class VerifyReleaseJniMethods extends DefaultTask {
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getApk();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getJniSource();

    @TaskAction
    public void run() throws Exception {
        List<byte[]> dexes = new ArrayList<>();
        Set<String> paths = new HashSet<>();
        try (var zip = new ZipInputStream(Files.newInputStream(getApk().get().getAsFile().toPath()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().matches("classes(?:[2-9]|[1-9][0-9]+)?\\.dex")) {
                    if (!paths.add(entry.getName())) throw new IOException("Duplicate DEX entry " + entry.getName());
                    dexes.add(zip.readAllBytes());
                }
            }
        }
        if (dexes.isEmpty()) throw new IOException("No classes.dex or secondary DEX files in the release payload");
        DexJni.verify(dexes, JniDeclarations.natives(getJniSource().get().getAsFile()));
    }
}
