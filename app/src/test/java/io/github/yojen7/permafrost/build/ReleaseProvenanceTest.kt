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
        val ignored = listOf("signer/.cxx/fixture")
        assertEquals(ignored.joinToString("\n"), git(checkout, "check-ignore", "--no-index", "--",
            *ignored.toTypedArray(), "signer/.cxx-other/fixture", "signer/src/.cxx/fixture"))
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
        // An ignored file passes in the root, not among the sources
        repo.resolve(".git/info/exclude").writeText("*.jks")
        repo.resolve("key.jks").writeText("key")
        checkStamp()
        val hidden = repo.resolve("app/src/main/assets/hidden.jks")
        assertTrue(hidden.parentFile!!.mkdirs())
        hidden.writeText("hidden")
        assertThrows(IOException::class.java) { checkStamp() }
        assertTrue(hidden.delete())
        repo.resolve("gradlew").appendText("edited")
        assertThrows(IOException::class.java) { checkStamp() }
        git("restore", "gradlew")
        checkStamp()
        // Neither an offline build's mavenLocal() nor a gradlew made executable passes
        repo.resolve("settings.gradle.kts").writeText("mavenLocal(); mavenCentral()")
        assertThrows(IOException::class.java) { checkStamp() }
        git("restore", "settings.gradle.kts")
        assertTrue(repo.resolve("gradlew").setExecutable(true))
        assertThrows(IOException::class.java) { checkStamp() }
        assertTrue(repo.resolve("gradlew").setExecutable(false))
        checkStamp()
        commit()
        assertThrows(IOException::class.java) { checkStamp() }
        checkStamp(git("rev-parse", "HEAD"))
    }

    @Test
    fun onlyATreeGitReportsNothingInIsReleaseClean() {
        assertTrue(ReleaseTree.treeIsClean(""))
        // An edited settings file (a mavenLocal() added, say) and a gradlew whose mode alone changed count too
        for (status in listOf(" M settings.gradle.kts\n", " M gradlew\n", " M app/build.gradle.kts\n",
                "?? signer/.cxx/RelWithDebInfo/arm64-v8a/build.ninja\n", " D gradle/verification-metadata.xml\n")) {
            assertFalse(status, ReleaseTree.treeIsClean(status))
        }
    }

    @Test
    fun suppliedFlagsCannotOverrideGit() {
        assertTrue(ReleaseTree.matches("unknown", "clean"))
        assertTrue(ReleaseTree.matches("clean", "clean"))
        assertFalse(ReleaseTree.matches("dirty", "clean"))
        assertFalse(ReleaseTree.matches("a".repeat(40), "b".repeat(40)))
    }

    /** The debug build that the unit tests run on has the flags' values; a release must have git's. */
    @Test
    fun aReleaseShowsTheCommitAndDateThatGitGives() {
        val release = File("build.gradle.kts").readText().substringAfter("selector().withBuildType(\"release\")").substringBefore("\n}")
        for (field in listOf("\"SOURCE_COMMIT\", releaseCommit.map", "\"SOURCE_COMMIT_DATE\", releaseDate.map", "\"SOURCE_TREE\"")) {
            assertTrue(field, release.contains("fields.put($field"))
        }
    }
}
