package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.ReleasePayload;
import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Task;

import java.io.File;
import java.io.IOException;

public final class CheckSignedPayload implements Action<Task> {
    private final File checked;
    private final File output;

    public CheckSignedPayload(File checked, File output) {
        this.checked = checked;
        this.output = output;
    }

    @Override
    public void execute(Task task) {
        try {
            ReleasePayload.verify(checked, output);
        } catch (IOException e) {
            throw new GradleException("Release payload verification failed", e);
        }
    }
}
