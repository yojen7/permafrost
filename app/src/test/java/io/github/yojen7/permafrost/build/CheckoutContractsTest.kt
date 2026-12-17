package io.github.yojen7.permafrost.build

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun everyReviewedBlobKeepsItsBytesOnCheckout() {
        git("init", "--quiet")
        File("../.gitattributes").copyTo(checkout.root.resolve(".gitattributes"))
        val paths = File("src/bitcoin-kmp-reviewed-blobs.txt").readLines().mapNotNull { line ->
            line.substringBefore('#').trim().takeIf { it.isNotEmpty() }?.substringAfter(' ')?.trim()
        }
        assertTrue(paths.isNotEmpty())
        val attrs = git("-c", "core.autocrlf=true", "check-attr", "text", "--", *paths.map { "app/$it" }.toTypedArray())
        assertEquals(paths.map { "app/$it: text: unset" }, attrs)
    }
}
