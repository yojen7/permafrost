package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.ReleaseTree;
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
    public abstract Property<String> getSuppliedSourceCommit();

    @Input
    public abstract Property<String> getSuppliedSourceDate();

    @Input
    public abstract Property<String> getSuppliedSourceTree();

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
        if (!head.matches("[0-9a-f]{40}") || !date.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z")
                || !head.equals(stampedCommit) || !date.equals(stampedDate)
                || !ReleaseTree.matches(getSuppliedSourceCommit().get(), head)
                || !ReleaseTree.matches(getSuppliedSourceDate().get(), date)
                || !ReleaseTree.matches(getSuppliedSourceTree().get(), "clean")
                || !ReleaseTree.treeIsClean(status, headSettings, workSettings, modeOnly)) {
            throw new GradleException(
                    "release requires a clean tree and matching provenance (stamped " + stampedCommit + " " + stampedDate
                            + ", git HEAD " + head + " " + date + ")\n" + status);
        }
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
