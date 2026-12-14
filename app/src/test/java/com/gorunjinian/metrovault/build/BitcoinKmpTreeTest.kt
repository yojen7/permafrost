package com.gorunjinian.metrovault.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * bitcoin-kmp is ACINQ's library, vendored unmodified: each directory of `app/src/bitcoin-kmp`
 * named in [TREES] must be, file for file and byte for byte, the directory of the same name under
 * `src/` of the one tag named here. The build compiles the library from nowhere else.
 *
 * The proof has two halves, and the git tree id of each directory anchors both:
 *  1. `bitcoin-kmp.tree` is the tag's file list for those directories (`git ls-tree -r v0.34.1 --
 *     src/commonMain src/jvmMain`: mode, blob id and path of every file). Git's tree ids are
 *     rebuilt from the list alone, bottom up, and each directory's must be the id in [TREES]
 *     (`git rev-parse v0.34.1:src/commonMain`). So the list can't name another blob, path or mode.
 *  2. Every file on disk has the blob id the list gives it, and the directories hold no other
 *     file.
 * To change the pinned release, replace the directories and the list together and set the ids.
 */
class BitcoinKmpTreeTest {

    private class Entry(val mode: String, val id: String, val path: String)

    private val root = File("src/bitcoin-kmp")

    /** The list's entries, their paths relative to the tag's `src/` and so to [root]. */
    private val entries: List<Entry> by lazy {
        File(root, "bitcoin-kmp.tree").readText(Charsets.UTF_8).lines().filter { it.isNotEmpty() }.map { line ->
            val (meta, path) = line.split('\t', limit = 2)
            val (mode, type, id) = meta.split(' ')
            assertEquals("only files are expected: $line", "blob", type)
            assertEquals("a plain file is expected: $line", "100644", mode)
            assertTrue("a full blob id is expected: $line", Regex("[0-9a-f]{40}").matches(id))
            assertTrue("a path under src/ is expected: $line", path.startsWith("src/"))
            Entry(mode, id, path.removePrefix("src/"))
        }
    }

    @Test
    fun `the file list is the tag's tree of each vendored directory`() {
        assertEquals(TREES.keys, entries.map { it.path.substringBefore('/') }.toSet())
        for ((name, tree) in TREES) {
            val inside = entries.filter { it.path.startsWith("$name/") }
            assertEquals(name, tree.files, inside.size)
            assertEquals(name, tree.id, treeId(inside.map { Entry(it.mode, it.id, it.path.removePrefix("$name/")) }))
        }
    }

    @Test
    fun `every file on disk is the blob the list names`() {
        assertTrue("run from the app project directory: ${root.absolutePath}", root.isDirectory)
        for (entry in entries) {
            val file = File(root, entry.path)
            assertTrue("missing ${entry.path}", file.isFile)
            assertEquals(entry.path, entry.id, objectId("blob", file.readBytes()))
        }
    }

    @Test
    fun `the directories hold no file outside the list`() {
        val onDisk = root.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toSortedSet()
        assertEquals((entries.map { it.path } + "bitcoin-kmp.tree").toSortedSet(), onDisk)
    }

    /** Git's id of the tree that holds [entries], whose paths are relative to it. */
    private fun treeId(entries: List<Entry>): String {
        class Item(val mode: String, val name: String, val id: String, val isTree: Boolean)

        val items = ArrayList<Item>()
        for (entry in entries.filter { '/' !in it.path }) items += Item(entry.mode, entry.path, entry.id, false)
        val below = entries.filter { '/' in it.path }.groupBy { it.path.substringBefore('/') }
        for ((name, inside) in below) {
            val id = treeId(inside.map { Entry(it.mode, it.id, it.path.substringAfter('/')) })
            items += Item("40000", name, id, true)
        }
        // Git orders a tree's entries by their names as bytes, a directory's name taken with "/" after it
        items.sortWith { a, b ->
            compareBytes(
                (if (a.isTree) a.name + "/" else a.name).toByteArray(Charsets.UTF_8),
                (if (b.isTree) b.name + "/" else b.name).toByteArray(Charsets.UTF_8),
            )
        }
        val body = ByteArrayOutputStream()
        for (item in items) {
            body.write("${item.mode} ${item.name}".toByteArray(Charsets.UTF_8))
            body.write(0)
            body.write(item.id.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }
        return objectId("tree", body.toByteArray())
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }

    /** Git's object id: SHA-1 of "<type> <length>", a zero byte, and the content. */
    private fun objectId(type: String, content: ByteArray): String {
        val sha1 = MessageDigest.getInstance("SHA-1")
        sha1.update("$type ${content.size}".toByteArray(Charsets.US_ASCII))
        sha1.update(0.toByte())
        return sha1.digest(content).joinToString("") { "%02x".format(it) }
    }

    private class Tree(val id: String, val files: Int)

    private companion object {
        /**
         * ACINQ/bitcoin-kmp tag v0.34.1, commit ccbe6d3a6aa8909641c8a5dad3ddf0d93c7a112f: the
         * tree id and the number of files of each directory of its `src/` that is vendored.
         */
        val TREES = mapOf(
            "commonMain" to Tree("9109695e81ccccd69ddf8271ce857db725f47469", 36),
            "jvmMain" to Tree("05560fc72c9827e43a64b65679da3d6ee51a8472", 4),
        )
    }
}
