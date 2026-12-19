package io.github.yojen7.permafrost.build

import io.github.yojen7.permafrost.build.checks.ReleaseTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class ReleaseProvenanceTest {
    @get:Rule val temp = TemporaryFolder()

    private fun git(repo: File, vararg args: String): String {
        val process = ProcessBuilder("git", *args).directory(repo).redirectErrorStream(true).apply {
            environment()["TZ"] = "UTC"
        }.start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        assertEquals(text, 0, process.waitFor())
        return text.trim()
    }

    /** ReleaseTree refuses any untracked file git reports, so git must ignore the native build outputs. */
    @Test fun ignoreOnlyNativeOutputDirectories() {
        val checkout = temp.newFolder("checkout")
        git(checkout, "init", "--quiet")
        File("../.gitignore").copyTo(checkout.resolve(".gitignore"))
        val ignored = listOf("app/.cxx/fixture", "app/.externalNativeBuild/fixture")
        assertEquals(ignored.joinToString("\n"), git(checkout, "check-ignore", "--no-index", "--",
            *ignored.toTypedArray(), "app/.cxx-other/fixture", "app/src/.cxx/fixture"))
    }

    @Test
    fun recheckGitAtVerificationTime() {
        val repo = temp.newFolder("release fixture")
        fun git(vararg args: String) = this@ReleaseProvenanceTest.git(repo, *args)
        fun commit() = git("-c", "user.name=Test", "-c", "user.email=test@example.invalid",
            "commit", "--quiet", "--no-gpg-sign", "--allow-empty", "-m", "fixture")
        git("init", "--quiet")
        repo.resolve("gradlew").writeText("wrapper")
        repo.resolve("settings.gradle.kts").writeText("mavenCentral()")
        git("add", "gradlew", "settings.gradle.kts")
        commit()
        val head = git("rev-parse", "HEAD")
        fun date() = git("log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ")
        fun checkStamp(stamp: String = head) =
            ReleaseTree.verify(repo, stamp, date(), "unknown", "unknown", "clean")
        checkStamp()
        val extra = repo.resolve("untracked")
        extra.writeText("extra")
        assertThrows(IOException::class.java) { checkStamp() }
        assertTrue(extra.delete())
        repo.resolve("gradlew").appendText("edited")
        assertThrows(IOException::class.java) { checkStamp() }
        git("restore", "gradlew")
        checkStamp()
        commit()
        assertThrows(IOException::class.java) { checkStamp() }
        checkStamp(git("rev-parse", "HEAD"))
    }

    @Test
    fun aCleanTreeAndTheOfflineAdapterAreReleaseClean() {
        val head = "pluginManagement {\n        mavenCentral()\n}\nmavenCentral()\n"
        val adapted = head.replace("mavenCentral()", "mavenLocal(); mavenCentral()")
        val mode = setOf("gradlew")
        assertTrue(ReleaseTree.treeIsClean("", head, head, emptySet()))
        assertTrue(ReleaseTree.treeIsClean(" M settings.gradle.kts\n", head, adapted, emptySet()))
        assertTrue(ReleaseTree.treeIsClean(" M gradlew\n M settings.gradle.kts\n", head, adapted, mode))
        assertTrue(ReleaseTree.treeIsClean(" M gradlew\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean(" M gradlew\n?? app/.cxx/RelWithDebInfo/arm64-v8a/build.ninja\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean(" M gradlew\n", head, head, emptySet()))
        assertFalse(ReleaseTree.treeIsClean(" M settings.gradle.kts\n?? extra.txt\n", head, adapted, mode))
        assertFalse(ReleaseTree.treeIsClean(" M settings.gradle.kts\n", head, adapted.replace("pluginManagement", "plugins"), mode))
        assertFalse(ReleaseTree.treeIsClean(" M app/build.gradle.kts\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean("?? settings.gradle.kts\n", head, adapted, mode))
    }

    @Test
    fun suppliedFlagsCannotOverrideGit() {
        assertTrue(ReleaseTree.matches("unknown", "clean"))
        assertTrue(ReleaseTree.matches("clean", "clean"))
        assertFalse(ReleaseTree.matches("dirty", "clean"))
        assertFalse(ReleaseTree.matches("a".repeat(40), "b".repeat(40)))
    }

    @Test
    fun releaseSelectionDoesNotDependOnCommandLineSpelling() {
        val gradle = File("build.gradle.kts").readText()
        assertFalse(gradle.contains("startParameter.taskNames"))
        assertTrue(gradle.contains("selector().withBuildType(\"release\")"))
        assertTrue(gradle.contains("checkNotNull(variant.buildConfigFields)"))
        assertTrue(gradle.contains("fields.put(\"SOURCE_COMMIT\", releaseCommit.map"))
        assertTrue(gradle.contains("fields.put(\"SOURCE_COMMIT_DATE\", releaseDate.map"))
        assertTrue(gradle.contains("dependsOn(\"verifyReleaseProvenance\")"))
        assertEquals(2, Regex("SOURCE_TREE").findAll(gradle).count())
    }
}
