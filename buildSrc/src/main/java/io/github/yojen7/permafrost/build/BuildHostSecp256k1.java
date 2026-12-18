package io.github.yojen7.permafrost.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import javax.inject.Inject;

/** Run CMake with literal arguments, including paths containing quotes or spaces. */
public abstract class BuildHostSecp256k1 extends DefaultTask {
    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getSource();

    @InputDirectory @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getJniInclude();

    @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getCmake();

    @InputFile @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getNinja();

    @OutputDirectory
    public abstract DirectoryProperty getDestination();

    @Inject protected abstract ExecOperations getExecOperations();

    @TaskAction public void build() {
        String cmake = getCmake().get().getAsFile().getAbsolutePath();
        String output = getDestination().get().getAsFile().getAbsolutePath();
        getExecOperations().exec(spec -> spec.commandLine(cmake,
                "-S", getSource().get().getAsFile().getAbsolutePath(), "-B", output,
                "-G", "Ninja", "-DCMAKE_MAKE_PROGRAM=" + getNinja().get().getAsFile().getAbsolutePath(),
                "-DCMAKE_C_COMPILER=cc", "-DPF_JNI_INCLUDE=" + getJniInclude().get().getAsFile().getAbsolutePath(),
                "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=" + output)).assertNormalExitValue();
        getExecOperations().exec(spec -> spec.commandLine(cmake,
                "--build", output, "--target", "secp256k1-jni")).assertNormalExitValue();
    }
}
