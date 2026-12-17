package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.NativePin;
import java.io.IOException;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.TaskAction;

public abstract class VerifyNativeLibrary extends DefaultTask {
    @InputFile public abstract RegularFileProperty getArchive();
    @InputFile public abstract RegularFileProperty getPin();
    @Input public abstract ListProperty<String> getAbis();

    @TaskAction
    public void verify() throws IOException {
        NativePin.verify(getArchive().get().getAsFile(), getPin().get().getAsFile(), getAbis().get());
    }
}
