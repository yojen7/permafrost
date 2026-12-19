package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class BitcoinKmpTreeTest {

    private val tree = File("src/bitcoin-kmp")
    private val record = File(tree, "ABSORBED.md")

    @Test
    fun `the record names the upstream, its commit and its licence`() {
        val text = record.readText(Charsets.UTF_8)
        for (fact in listOf("ACINQ `bitcoin-kmp`", "`v0.34.1`", "ccbe6d3a6aa8909641c8a5dad3ddf0d93c7a112f", "Apache License 2.0")) {
            assertTrue(fact, text.contains(fact))
        }
        // The Apache License 2.0 as apache.org publishes it (LICENSE-2.0.txt), byte for byte
        assertEquals("cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30", sha256(File("../LICENSE-APACHE-2.0.txt").readBytes()))
    }

    // Apache 2.0 section 4(b): every changed file says so.
    @Test
    fun `every absorbed source carries one modification notice`() {
        val sources = listOf(tree, File("src/test/java/io/github/yojen7/permafrost/btc"), File("src/sharedTest/java/io/github/yojen7/permafrost/btc"))
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList() }
        assertTrue(sources.size > 50)
        for (source in sources) {
            val notices = source.readLines(Charsets.UTF_8).filter { it.contains("Modified for Permafrost") }
            assertEquals(source.path, 1, notices.size)
            assertTrue(source.path, notices.single().contains("see ABSORBED.md"))
        }
    }

    @Test
    fun `the tree holds the sources, the record and the pinned vectors only`() {
        val vectors = File(tree, "commonTest/resources")
        val pinned = record.readLines(Charsets.UTF_8)
            .mapNotNull { Regex("""^\| `([^`]+)` \| `([0-9a-f]{64})` \|$""").find(it)?.groupValues }
            .associate { it[1] to it[2] }
        val found = vectors.walkTopDown().filter { it.isFile }
            .associate { it.relativeTo(vectors).invariantSeparatorsPath to sha256(it.readBytes()) }
        assertEquals(pinned, found)

        val others = tree.walkTopDown().filter { it.isFile && !it.startsWith(vectors) }
            .map { it.relativeTo(tree).invariantSeparatorsPath }
            .filterNot { it.startsWith("commonMain/kotlin/") && it.endsWith(".kt") }
            .toSet()
        assertEquals(setOf("ABSORBED.md"), others)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
