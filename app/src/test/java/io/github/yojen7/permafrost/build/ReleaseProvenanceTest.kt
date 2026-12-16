package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.TimeUnit

class ReleaseProvenanceTest {

    @Test
    fun aCleanTreeAndTheOfflineAdapterAreReleaseClean() {
        val head = "pluginManagement {\n        mavenCentral()\n}\nmavenCentral()\n"
        val adapted = head.replace("mavenCentral()", "mavenLocal(); mavenCentral()")
        val mode = setOf("gradlew")
        assertTrue(releaseTreeIsClean("", head, head, emptySet()))
        assertTrue(releaseTreeIsClean(" M settings.gradle.kts\n", head, adapted, emptySet()))
        assertTrue(releaseTreeIsClean(" M gradlew\n M settings.gradle.kts\n", head, adapted, mode))
        assertTrue(releaseTreeIsClean(" M gradlew\n", head, head, mode))
        assertTrue(releaseTreeIsClean(" M gradlew\n?? app/.cxx/RelWithDebInfo/arm64-v8a/build.ninja\n", head, head, mode))
        assertFalse(releaseTreeIsClean(" M gradlew\n", head, head, emptySet()))
        assertFalse(releaseTreeIsClean(" M settings.gradle.kts\n?? extra.txt\n", head, adapted, mode))
        assertFalse(releaseTreeIsClean(" M settings.gradle.kts\n", head, adapted.replace("pluginManagement", "plugins"), mode))
        assertFalse(releaseTreeIsClean(" M app/build.gradle.kts\n", head, head, mode))
        assertFalse(releaseTreeIsClean("?? settings.gradle.kts\n", head, adapted, mode))
    }

    @Test
    fun thisCheckoutIsACleanReleaseTree() {
        val root = File("..").absoluteFile
        val status = git(root, "status", "--porcelain", "--untracked-files=all")
        val head = git(root, "show", "HEAD:settings.gradle.kts")
        val work = File(root, "settings.gradle.kts").readText(Charsets.UTF_8)
        val modeOnly = if (git(root, "rev-parse", "HEAD:gradlew").trim() == git(root, "hash-object", "--", "gradlew").trim()) {
            setOf("gradlew")
        } else {
            emptySet()
        }
        assertTrue(status, releaseTreeIsClean(status, head, work, modeOnly))
        assertTrue(Regex("[0-9a-f]{40}").matches(git(root, "rev-parse", "HEAD").trim()))
        assertTrue(
            Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z""").matches(
                git(root, "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ").trim(),
            ),
        )
    }

    @Test
    fun theReleaseBuildTypeStampsGitAndDebugKeepsTheCallerFlags() {
        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        assertFalse(gradle.substringBefore("buildTypes").contains("SOURCE_COMMIT"))
        assertTrue(gradle.contains("fun releaseTaskRequested()"))
        assertTrue(gradle.contains("""leaf.contains("Release") || leaf == "build" || leaf == "assemble""""))
        assertTrue(gradle.contains("""line == " M settings.gradle.kts""""))
        assertTrue(gradle.contains("""line == " M gradlew""""))
        assertTrue(gradle.contains("""line.startsWith("?? app/.cxx/")"""))
        assertTrue(gradle.contains("""hash-object", "--", "gradlew""""))
        assertTrue(gradle.contains("""replace("mavenCentral()", "mavenLocal(); mavenCentral()")"""))
        assertTrue(gradle.contains("release requires a clean tree"))
        assertTrue(gradle.contains("does not match git HEAD"))
        assertTrue(gradle.contains("must be clean for a release"))
        assertTrue(gradle.contains("git commit date is not UTC"))
        assertTrue(gradle.contains("""buildConfigField("String", "SOURCE_COMMIT", "\"${'$'}suppliedCommit\"")"""))
        assertTrue(gradle.contains("""buildConfigField("String", "SOURCE_COMMIT", "\"${'$'}{releaseProvenance.first}\"")"""))
        assertTrue(gradle.contains("""dependsOn("verifyReleaseProvenance")"""))
        assertEquals(2, Regex("""SOURCE_TREE""").findAll(gradle).count())
    }

    private fun releaseTreeIsClean(
        status: String,
        headSettings: String,
        workSettings: String,
        modeOnlyPaths: Set<String>,
    ): Boolean {
        val lines = status.replace("\r\n", "\n").trimEnd('\n').lines().filter { it.isNotEmpty() }
        if (lines.isEmpty()) return true
        val offlineAdapter = headSettings.replace("\r\n", "\n").replace("mavenCentral()", "mavenLocal(); mavenCentral()")
        val settingsMatch = workSettings.replace("\r\n", "\n").trimEnd('\n') == offlineAdapter.trimEnd('\n')
        for (line in lines) {
            if (line == " M settings.gradle.kts") {
                if (!settingsMatch) return false
            } else if (line == " M gradlew") {
                if ("gradlew" !in modeOnlyPaths) return false
            } else if (line == "?? app/.cxx" || line.startsWith("?? app/.cxx/") ||
                line == "?? app/.externalNativeBuild" || line.startsWith("?? app/.externalNativeBuild/")
            ) {
                continue
            } else {
                return false
            }
        }
        return true
    }

    private fun git(root: File, vararg args: String): String {
        val process = ProcessBuilder(listOf("git", *args))
            .directory(root)
            .redirectErrorStream(true)
            .apply { environment()["TZ"] = "UTC" }
            .start()
        val finished = process.waitFor(30, TimeUnit.SECONDS)
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        assertTrue(output, finished && process.exitValue() == 0)
        return output
    }
}
