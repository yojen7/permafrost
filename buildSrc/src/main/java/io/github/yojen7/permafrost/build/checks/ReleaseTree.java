package io.github.yojen7.permafrost.build.checks;

import java.io.IOException;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ReleaseTree {
    private ReleaseTree() {}

    public static boolean matches(String supplied, String actual) {
        return "unknown".equals(supplied) || actual.equals(supplied);
    }

    /** Clean only when git reports nothing: no change, mode change or untracked file. */
    public static boolean treeIsClean(String status) {
        return status.trim().isEmpty();
    }

    public static void verify(File repo, String stampedCommit, String stampedDate, String suppliedCommit,
                              String suppliedDate, String suppliedTree) throws IOException, InterruptedException {
        String head = git(repo, "rev-parse", "HEAD").trim();
        String date = git(repo, "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ").trim();
        // An ignored file is fine in the root (the key), not among the sources, where it could be built in
        String status = git(repo, "status", "--porcelain", "--untracked-files=all")
                + git(repo, "status", "--porcelain", "--untracked-files=all", "--ignored", "--",
                        "app/src", "signer/src", "buildSrc/src");
        if (!head.matches("[0-9a-f]{40}") || !date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")
                || !head.equals(stampedCommit) || !date.equals(stampedDate)
                || !matches(suppliedCommit, head)
                || !matches(suppliedDate, date)
                || !matches(suppliedTree, "clean")
                || !treeIsClean(status)) {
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
