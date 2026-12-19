package io.github.yojen7.permafrost.build

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CheckoutContractsTest {
    @get:Rule val checkout = TemporaryFolder()

    private fun git(vararg args: String): List<String> {
        val process = ProcessBuilder("git", *args).directory(checkout.root).redirectErrorStream(true).start()
        val lines = process.inputStream.bufferedReader().use { it.readLines() }
        assertEquals(lines.joinToString("\n"), 0, process.waitFor())
        return lines
    }

    @Test fun ignoreOnlyNativeOutputDirectories() {
        git("init", "--quiet")
        File("../.gitignore").copyTo(checkout.root.resolve(".gitignore"))
        val ignored = listOf("app/.cxx/fixture", "app/.externalNativeBuild/fixture")
        assertEquals(ignored, git("check-ignore", "--no-index", "--", *ignored.toTypedArray(),
            "app/.cxx-other/fixture", "app/src/.cxx/fixture"))
    }
}
