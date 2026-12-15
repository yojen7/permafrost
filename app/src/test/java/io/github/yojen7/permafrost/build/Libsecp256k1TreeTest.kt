package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * libsecp256k1 is Bitcoin Core's library, kept unmodified: the directory
 * `app/src/secp256k1/libsecp256k1` must be, file for file and byte for byte, the tree of the one
 * commit named here. The native build reads nothing of libsecp256k1 from anywhere else.
 *
 * The proof has two halves, and one constant anchors both, the commit's git tree id:
 *  1. `libsecp256k1.tree` is that commit's file list (`git ls-tree -r <commit>`: mode, blob id and
 *     path of every file). Git's tree ids are rebuilt from the list alone, bottom up, and the
 *     root must be [TREE]. So the list can't name another blob, path or mode.
 *  2. Every file on disk has the blob id the list gives it, and the directory holds no other
 *     file.
 * To change the pinned commit, replace the directory and the list together and set the two ids.
 */
class Libsecp256k1TreeTest {

    private class Entry(val mode: String, val id: String, val path: String)

    private val root = File("src/secp256k1")
    private val dir = File(root, "libsecp256k1")

    private val entries: List<Entry> by lazy {
        File(root, "libsecp256k1.tree").readText(Charsets.UTF_8).lines().filter { it.isNotEmpty() }.map { line ->
            val (meta, path) = line.split('\t', limit = 2)
            val (mode, type, id) = meta.split(' ')
            assertEquals("only files are expected: $line", "blob", type)
            assertTrue("a plain or executable file is expected: $line", mode == "100644" || mode == "100755")
            assertTrue("a full blob id is expected: $line", Regex("[0-9a-f]{40}").matches(id))
            Entry(mode, id, path)
        }
    }

    @Test
    fun `the file list is the tree of the pinned commit`() {
        assertEquals(189, entries.size)
        assertEquals(TREE, treeId(entries.map { Entry(it.mode, it.id, it.path) }))
    }

    @Test
    fun `every file on disk is the blob the list names`() {
        assertTrue("run from the app project directory: ${dir.absolutePath}", dir.isDirectory)
        for (entry in entries) {
            val file = File(dir, entry.path)
            assertTrue("missing ${entry.path}", file.isFile)
            assertEquals(entry.path, entry.id, objectId("blob", file.readBytes()))
        }
    }

    @Test
    fun `the directory holds no file outside the list`() {
        val onDisk = dir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath }.toSortedSet()
        assertEquals(entries.map { it.path }.toSortedSet(), onDisk)
    }

    @Test
    fun `the license file is the commit's COPYING`() {
        val copying = entries.single { it.path == "COPYING" }
        assertEquals(copying.id, objectId("blob", File("../LICENSE-MIT-libsecp256k1.txt").readBytes()))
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

    private companion object {
        /** bitcoin-core/secp256k1 commit a0e2e23a71bf2aaae910f81cb2bd8aa0ae49d544 (v0.8.0 plus 120 commits) */
        const val TREE = "ad660dac8353a6d1f5bb800ef17b92b287b63e8e"
    }
}
