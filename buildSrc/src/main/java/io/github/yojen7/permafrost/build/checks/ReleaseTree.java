package io.github.yojen7.permafrost.build.checks;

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

}
