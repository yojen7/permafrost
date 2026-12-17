package io.github.yojen7.permafrost.build.checks;

import java.io.IOException;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

public final class ReleaseTree {
    private ReleaseTree() {}

    public static boolean matches(String supplied, String actual) {
        return "unknown".equals(supplied) || actual.equals(supplied);
    }

    public static boolean treeIsClean(String status, String headSettings, String workSettings, Set<String> modeOnlyPaths) {
        String offline = headSettings.replace("\r\n", "\n").replace("mavenCentral()", "mavenLocal(); mavenCentral()");
        boolean settingsMatch = trimEndNewlines(workSettings.replace("\r\n", "\n")).equals(trimEndNewlines(offline));
        for (String line : status.replace("\r\n", "\n").split("\n", -1)) {
            if (line.isEmpty()) continue;
            if (line.equals(" M settings.gradle.kts")) {
                if (!settingsMatch) return false;
            } else if (line.equals(" M gradlew")) {
                if (!modeOnlyPaths.contains("gradlew")) return false;
            } else {
                return false;
            }
        }
        return true;
    }

    private static String trimEndNewlines(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\n') end--;
        return text.substring(0, end);
    }

    public static void verify(File repo, String stampedCommit, String stampedDate, String suppliedCommit,
                              String suppliedDate, String suppliedTree) throws IOException, InterruptedException {
        String head = git(repo, "rev-parse", "HEAD").trim();
        String date = git(repo, "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ").trim();
        String status = git(repo, "status", "--porcelain", "--untracked-files=all");
        String headSettings = git(repo, "show", "HEAD:settings.gradle.kts");
        String workSettings = new String(Files.readAllBytes(new File(repo, "settings.gradle.kts").toPath()), StandardCharsets.UTF_8);
        String headGradlew = git(repo, "rev-parse", "HEAD:gradlew").trim();
        String workGradlew = git(repo, "hash-object", "--", "gradlew").trim();
        Set<String> modeOnly = headGradlew.equals(workGradlew) ? Collections.singleton("gradlew") : Collections.<String>emptySet();
        if (!head.matches("[0-9a-f]{40}") || !date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")
                || !head.equals(stampedCommit) || !date.equals(stampedDate)
                || !matches(suppliedCommit, head)
                || !matches(suppliedDate, date)
                || !matches(suppliedTree, "clean")
                || !treeIsClean(status, headSettings, workSettings, modeOnly)) {
            throw new IOException(
                    "release requires a clean tree and matching provenance (stamped " + stampedCommit + " " + stampedDate
                            + ", git HEAD " + head + " " + date + ")\n" + status);
        }
    }

    private static String git(File repo, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<String>();
        command.add("git");
        command.addAll(Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(repo);
        builder.environment().put("TZ", "UTC");
        builder.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process process = builder.start();
        String text;
        try (var stream = process.getInputStream()) {
            text = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        int code = process.waitFor();
        if (code != 0) throw new IOException("git " + command + " failed: " + text);
        return text;
    }
}
