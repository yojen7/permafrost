package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class BitcoinKmpTreeTest {

    private data class Entry(val path: String, val upstream: String, val status: String, val blob: String)

    private val app = File("").absoluteFile
    private val record = File("src/bitcoin-kmp/ABSORBED.md")
    private val entries: List<Entry> by lazy {
        record.readLines(Charsets.UTF_8).filter { it.startsWith("| `src/") }.map { line ->
            val columns = line.split('|').map { it.trim() }
            assertEquals("local path, upstream path, status and blob: $line", 6, columns.size)
            Entry(
                columns[1].removeSurrounding("`"),
                columns[2].removeSurrounding("`"),
                columns[3],
                columns[4],
            )
        }
    }

    @Test
    fun `the absorbed record covers every retained library test and resource file`() {
        assertTrue(record.isFile)
        val text = record.readText(Charsets.UTF_8)
        assertTrue(text.contains("ACINQ `bitcoin-kmp`"))
        assertTrue(text.contains("Apache License 2.0"))
        assertTrue(text.contains("ccbe6d3a6aa8909641c8a5dad3ddf0d93c7a112f"))
        assertTrue(text.contains("## Port log"))
        assertTrue(text.contains("not applicable (deleted code)"))
        assertEquals(entries.size, entries.map { it.path }.toSet().size)
        assertTrue(entries.all { it.status in setOf("unchanged", "pruned", "rewritten") })

        val onDisk = (File("src/bitcoin-kmp").walkTopDown() + File("src/test/java/io/github/yojen7/permafrost/btc").walkTopDown())
            .filter { it.isFile }
            .map { it.absoluteFile.relativeTo(app).invariantSeparatorsPath }
            .toSortedSet()
        assertEquals((entries.map { it.path } + "src/bitcoin-kmp/ABSORBED.md").toSortedSet(), onDisk)
        assertTrue(!File("src/bitcoin-kmp/bitcoin-kmp.tree").exists())
    }

    @Test
    fun `every unchanged file still has the upstream blob id`() {
        val unchanged = entries.filter { it.status == "unchanged" }
        assertTrue(unchanged.isNotEmpty())
        for (entry in unchanged) {
            assertTrue("full upstream blob ID for ${entry.path}", Regex("[0-9a-f]{40}").matches(entry.blob))
            val file = File(entry.path)
            assertTrue("missing ${entry.path}", file.isFile)
            assertEquals(entry.path, entry.blob, objectId(file.readBytes()))
        }
    }

    @Test
    fun `every changed source carries the modification notice`() {
        for (entry in entries.filter { it.status != "unchanged" && (it.path.endsWith(".kt") || it.path.endsWith(".java")) }) {
            val text = File(entry.path).readText(Charsets.UTF_8)
            assertTrue(entry.path, text.contains("Modified for Permafrost:") && text.contains("see ABSORBED.md"))
            assertTrue(entry.path, entry.upstream.isNotEmpty())
        }
    }

    @Test
    fun `every changed file is the reviewed blob`() {
        val sidecar = File("src/bitcoin-kmp-reviewed-blobs.txt")
        assertTrue(sidecar.isFile)
        val pinned = sidecar.readLines(Charsets.UTF_8)
            .map { it.substringBefore("#").trim() }
            .filter { it.isNotEmpty() }
            .associate { line ->
                val parts = line.split(Regex("\\s+"), limit = 2)
                assertEquals("reviewed blob line: $line", 2, parts.size)
                assertTrue(parts[0], Regex("[0-9a-f]{40}").matches(parts[0]))
                parts[1] to parts[0]
            }
        val changed = entries.filter { it.status != "unchanged" }
        assertEquals(changed.map { it.path }.toSet(), pinned.keys)
        for (entry in changed) {
            val actual = objectId(File(entry.path).readBytes())
            assertEquals(entry.path, pinned.getValue(entry.path), actual)
            if (Regex("[0-9a-f]{40}").matches(entry.blob)) {
                assertTrue("${entry.path} still has the upstream blob", actual != entry.blob)
            }
        }
    }

    private fun objectId(content: ByteArray): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update("blob ${content.size}".toByteArray(Charsets.US_ASCII))
        sha1.update(0.toByte())
        return sha1.digest(content).joinToString("") { "%02x".format(it) }
    }
}
