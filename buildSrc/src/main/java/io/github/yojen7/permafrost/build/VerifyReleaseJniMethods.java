package io.github.yojen7.permafrost.build;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * F-047. Every native method declared on Secp256k1CFunctions must still be a string in the
 * release dex. -keepclasseswithmembernames leaves an unreferenced method out; this fails the
 * release if that happens.
 */
public abstract class VerifyReleaseJniMethods extends DefaultTask {
    private static final Pattern NATIVE = Pattern.compile(
            "\\bnative\\s+(?:byte(?:\\[\\])+|\\w+)\\s+(\\w+)\\s*\\(");

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getApk();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getJniSource();

    @TaskAction
    public void run() throws Exception {
        File source = getJniSource().get().getAsFile();
        File apk = getApk().get().getAsFile();
        List<String> names = nativeNames(source);
        if (names.isEmpty()) {
            throw new GradleException("JNI methods: no native methods in " + source);
        }
        byte[][] dexes = dexFiles(apk);
        if (dexes.length == 0) {
            throw new GradleException("JNI methods: no classes.dex in " + apk);
        }
        List<String> missing = new ArrayList<String>();
        for (String name : names) {
            if (!inAnyDex(dexes, name)) missing.add(name);
        }
        if (!missing.isEmpty()) {
            throw new GradleException("JNI methods missing from the release dex:\n" + String.join("\n", missing));
        }
    }

    static List<String> nativeNames(File source) throws Exception {
        String text;
        try (FileInputStream in = new FileInputStream(source)) {
            text = new String(readAll(in), StandardCharsets.UTF_8);
        }
        List<String> names = new ArrayList<String>();
        Matcher matcher = NATIVE.matcher(text);
        while (matcher.find()) names.add(matcher.group(1));
        return names;
    }

    static boolean inAnyDex(byte[][] dexes, String name) {
        byte[] needle = dexString(name);
        for (byte[] dex : dexes) {
            if (indexOf(dex, needle) >= 0) return true;
        }
        return false;
    }

    /** A dex string id: one-byte UTF-16 length, ASCII bytes, NUL. Names here are short ASCII. */
    static byte[] dexString(String name) {
        byte[] raw = name.getBytes(StandardCharsets.US_ASCII);
        if (raw.length == 0 || raw.length > 127 || !name.equals(new String(raw, StandardCharsets.US_ASCII))) {
            throw new GradleException("JNI methods: name is not short ASCII: " + name);
        }
        byte[] needle = new byte[raw.length + 2];
        needle[0] = (byte) raw.length;
        System.arraycopy(raw, 0, needle, 1, raw.length);
        needle[needle.length - 1] = 0;
        return needle;
    }

    private static byte[][] dexFiles(File apk) throws Exception {
        List<byte[]> found = new ArrayList<byte[]>();
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(apk))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String path = entry.getName();
                if (path.startsWith("classes") && path.endsWith(".dex")) {
                    found.add(readAll(zip));
                }
                zip.closeEntry();
            }
        }
        return found.toArray(new byte[found.size()][]);
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        if (needle.length == 0 || hay.length < needle.length) return -1;
        int last = hay.length - needle.length;
        for (int i = 0; i <= last; i++) {
            int j = 0;
            while (j < needle.length && hay[i + j] == needle[j]) j++;
            if (j == needle.length) return i;
        }
        return -1;
    }
}
