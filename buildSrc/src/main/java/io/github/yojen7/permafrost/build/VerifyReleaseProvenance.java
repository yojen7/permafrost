package io.github.yojen7.permafrost.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Re-reads git at execution. Configuration can be restored from cache; this task always runs.
 * app/.cxx and app/.externalNativeBuild are this build's own native output, so an untracked
 * file there is not a dirty source tree. Any other untracked path still fails.
 */
public abstract class VerifyReleaseProvenance extends DefaultTask {
    @Internal
    public abstract DirectoryProperty getRepo();

    @Input
    public abstract Property<String> getStampedCommit();

    @Input
    public abstract Property<String> getStampedDate();

    @Input
    public abstract Property<String> getStampedTree();

    public VerifyReleaseProvenance() {
        getOutputs().upToDateWhen(task -> false);
    }

    @TaskAction
    public void run() throws Exception {
        File repo = getRepo().get().getAsFile();
        String head = git(repo, "rev-parse", "HEAD").trim();
        String date = git(repo, "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ").trim();
        String status = git(repo, "status", "--porcelain", "--untracked-files=all");
        String headSettings = git(repo, "show", "HEAD:settings.gradle.kts");
        String workSettings = new String(Files.readAllBytes(new File(repo, "settings.gradle.kts").toPath()), StandardCharsets.UTF_8);
        String headGradlew = git(repo, "rev-parse", "HEAD:gradlew").trim();
        String workGradlew = git(repo, "hash-object", "--", "gradlew").trim();
        Set<String> modeOnly = headGradlew.equals(workGradlew) ? Collections.singleton("gradlew") : Collections.<String>emptySet();
        String stampedCommit = getStampedCommit().get();
        String stampedDate = getStampedDate().get();
        String stampedTree = getStampedTree().get();
        if (!head.matches("[0-9a-f]{40}") || !date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")
                || !"clean".equals(stampedTree) || !head.equals(stampedCommit) || !date.equals(stampedDate)
                || !treeIsClean(status, headSettings, workSettings, modeOnly)) {
            throw new GradleException(
                    "release provenance changed after configuration (stamped " + stampedCommit + " " + stampedDate
                            + " " + stampedTree + ", git HEAD " + head + " " + date + ")\n" + status);
        }
    }

    static boolean treeIsClean(String status, String headSettings, String workSettings, Set<String> modeOnlyPaths) {
        String offline = headSettings.replace("\r\n", "\n").replace("mavenCentral()", "mavenLocal(); mavenCentral()");
        boolean settingsMatch = trimEndNewlines(workSettings.replace("\r\n", "\n")).equals(trimEndNewlines(offline));
        for (String line : status.replace("\r\n", "\n").split("\n", -1)) {
            if (line.isEmpty()) continue;
            if (line.equals(" M settings.gradle.kts")) {
                if (!settingsMatch) return false;
            } else if (line.equals(" M gradlew")) {
                if (!modeOnlyPaths.contains("gradlew")) return false;
            } else if (isNativeBuildOutput(line)) {
                continue;
            } else {
                return false;
            }
        }
        return true;
    }

    static boolean isNativeBuildOutput(String line) {
        if (!line.startsWith("?? ")) return false;
        String path = line.substring(3);
        return path.equals("app/.cxx") || path.startsWith("app/.cxx/")
                || path.equals("app/.externalNativeBuild") || path.startsWith("app/.externalNativeBuild/");
    }

    private static String trimEndNewlines(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        return text.substring(0, end);
    }

    private static String git(File repo, String... args) throws Exception {
        List<String> command = new ArrayList<String>();
        command.add("git");
        command.addAll(Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(repo);
        builder.environment().put("TZ", "UTC");
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process process = builder.start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = process.getInputStream().read(buffer)) >= 0) output.write(buffer, 0, read);
        int code = process.waitFor();
        String text = new String(output.toByteArray(), StandardCharsets.UTF_8);
        if (code != 0) throw new GradleException("git " + command + " failed: " + text);
        return text;
    }
}
