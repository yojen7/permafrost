package io.github.yojen7.permafrost.build;

import io.github.yojen7.permafrost.build.checks.ToolchainPins;
import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.TaskAction;

/** No outputs. Every release rechecks the actual tools, including restored configuration. */
public abstract class VerifyToolchainDigests extends DefaultTask {
    @InputFile public abstract RegularFileProperty getPin();
    @InputFile public abstract RegularFileProperty getAndroidJar();
    @Internal public abstract DirectoryProperty getSdk();
    @Internal public abstract DirectoryProperty getJdk();
    @Input public abstract Property<String> getBuildToolsVersion();
    @InputFiles public abstract ConfigurableFileCollection getNativeCompilerMetadata();
    @InputFiles public abstract ConfigurableFileCollection getNativeCaches();
    @InputFiles public abstract ConfigurableFileCollection getHostCompilerMetadata();

    @TaskAction
    public void verify() throws IOException {
        Map<String, File> tools = new LinkedHashMap<>();
        File jdk = getJdk().get().getAsFile();
        tools.put("java", new File(jdk, "bin/java"));
        tools.put("javac", new File(jdk, "bin/javac"));
        tools.put("java-release", new File(jdk, "release"));
        tools.put("jvm", new File(jdk, "lib/server/libjvm.so"));
        tools.put("java-modules", new File(jdk, "lib/modules"));
        tools.put("clang", ToolchainPins.compiler(getNativeCompilerMetadata().getFiles()));
        tools.put("host-cc", ToolchainPins.compiler(getHostCompilerMetadata().getFiles()));
        tools.put("lld", ToolchainPins.cachedTool(getNativeCaches().getFiles(), "CMAKE_LINKER"));
        tools.put("cmake", ToolchainPins.cachedTool(getNativeCaches().getFiles(), "CMAKE_COMMAND"));
        tools.put("ninja", ToolchainPins.cachedTool(getNativeCaches().getFiles(), "CMAKE_MAKE_PROGRAM"));
        File buildTools = new File(getSdk().get().getAsFile(), "build-tools/" + getBuildToolsVersion().get());
        tools.put("apksigner", new File(buildTools, "apksigner"));
        tools.put("apksigner-jar", new File(buildTools, "lib/apksigner.jar"));
        tools.put("zipalign", new File(buildTools, "zipalign"));
        tools.put("android-jar", getAndroidJar().get().getAsFile());
        ToolchainPins.verify(getPin().get().getAsFile(), tools);
        for (var tool : tools.entrySet()) getLogger().lifecycle("verified tool {} {}", tool.getKey(), tool.getValue());
    }
}
