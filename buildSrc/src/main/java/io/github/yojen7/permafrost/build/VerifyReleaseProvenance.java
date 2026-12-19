package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.ReleaseTree;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;

/**
 * Re-reads git at execution. Configuration can be restored from cache; this task always runs.
 * Git ignores generated native outputs. Reject any untracked file it reports.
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
        ReleaseTree.verify(getRepo().get().getAsFile(), getStampedCommit().get(), getStampedDate().get(),
                getSuppliedSourceCommit().get(), getSuppliedSourceDate().get(), getSuppliedSourceTree().get());
    }
}
