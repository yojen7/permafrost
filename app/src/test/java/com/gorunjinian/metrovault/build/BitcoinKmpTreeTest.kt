package com.gorunjinian.metrovault.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/**
 * bitcoin-kmp is ACINQ's library, vendored unmodified: each directory of `app/src/bitcoin-kmp`
 * must be, file for file and byte for byte, the directory of the same name under `src/` of the
 * one tag named here. The build compiles the library from nowhere else, and the library's own
 * tests read their vectors from nowhere else.
 *
 * The proof has two halves, and the git tree id of each directory anchors both:
 *  1. `bitcoin-kmp.tree` is the tag's file list for the four directories in [TREES] (`git ls-tree
 *     -r v0.34.1 -- src/commonMain src/jvmMain src/commonTest src/jvmTest`: mode, blob id and path
 *     of every file). Git's tree ids are rebuilt from the list alone, bottom up, and each
 *     directory's must be the id in [TREES] (`git rev-parse v0.34.1:src/commonMain`). So the list
 *     can't name another blob, path or mode.
 *  2. Every file on disk has the blob id the list gives it, and the directories hold no other
 *     file. This holds for the library (commonMain, jvmMain) and for the tests' vectors
 *     (commonTest/resources).
 *
 * The tests' sources (commonTest/kotlin, jvmTest) can't be kept byte for byte: they are written
 * for kotlin.test, kotlinx.serialization and kotlinx.io, which Permafrost's tests don't have.
 * They are ported into `src/test/java`, and the list proves the port too: a ported file, with its
 * imports of Permafrost's stand-ins (`vendortest`) written back to the originals, must be the
 * tag's blob. The files in [EDITED] are the exceptions, changed by hand, each for the reason
 * given there.
 * To change the pinned release, replace the directories and the list together and set the ids.
 */
class BitcoinKmpTreeTest {

    private class Entry(val mode: String, val id: String, val path: String)

    private val root = File("src/bitcoin-kmp")
    private val portedRoot = File("src/test/java")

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

    /** The source root, of [PORTED], that holds a test source of the tag, or null for any other file. */
    private fun portedFrom(entry: Entry): String? = PORTED.firstOrNull { entry.path.startsWith(it) }

    /** Kept as they are: the library and the vectors. */
    private val kept: List<Entry> by lazy { entries.filter { portedFrom(it) == null } }

    /** The tests' sources, each with the file it is ported to. */
    private val ported: List<Pair<Entry, File>> by lazy {
        entries.mapNotNull { entry -> portedFrom(entry)?.let { entry to File(portedRoot, entry.path.removePrefix(it)) } }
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
        assertEquals(36 + 4 + 2791, kept.size)
        for (entry in kept) {
            val file = File(root, entry.path)
            assertTrue("missing ${entry.path}", file.isFile)
            assertEquals(entry.path, entry.id, objectId("blob", file.readBytes()))
        }
    }

    @Test
    fun `the directories hold no file outside the list`() {
        val onDisk = root.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toSortedSet()
        assertEquals((kept.map { it.path } + "bitcoin-kmp.tree").toSortedSet(), onDisk)
    }

    @Test
    fun `every ported test file is the tag's file but for the imports of the stand-ins`() {
        assertEquals(45, ported.size)
        assertTrue(EDITED.keys.toString(), ported.map { it.first.path }.containsAll(EDITED.keys))
        for ((entry, file) in ported) {
            assertTrue("missing ${file.path}", file.isFile)
            val original = objectId("blob", withOriginalImports(file.readBytes()))
            if (entry.path in EDITED) {
                assertNotEquals("${entry.path} is listed as edited and is not", entry.id, original)
            } else {
                assertEquals(entry.path, entry.id, original)
            }
        }
    }

    @Test
    fun `the ported tests' packages hold no other file`() {
        val onDisk = File(portedRoot, "fr/acinq/bitcoin").walkTopDown().filter { it.isFile }
            .map { it.relativeTo(portedRoot).invariantSeparatorsPath }.toSortedSet()
        assertEquals(ported.map { it.second.relativeTo(portedRoot).invariantSeparatorsPath }.toSortedSet(), onDisk)
    }

    /** [ported] file content with each import of a stand-in written back to the library it stands in for. */
    private fun withOriginalImports(content: ByteArray): ByteArray {
        // ISO-8859-1 keeps every byte as one char, so the file's other bytes come back untouched
        val lines = content.toString(Charsets.ISO_8859_1).split('\n').map { line ->
            val standIn = STAND_INS.entries.firstOrNull { line.startsWith("import " + it.key) }
            if (standIn == null) line else "import " + standIn.value + line.removePrefix("import " + standIn.key)
        }
        return lines.joinToString("\n").toByteArray(Charsets.ISO_8859_1)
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
            "commonTest" to Tree("4cbf2164be915e00337da77e08cfebfb2be1d863", 42 + 2791),
            "jvmTest" to Tree("7517173fd3de669aca44b28ee36c532f9a62e456", 3),
        )

        /** The tag's test source roots, ported into `src/test/java` under the same package paths. */
        val PORTED = listOf("commonTest/kotlin/", "jvmTest/kotlin/", "jvmTest/java/")

        /** Permafrost's stand-in packages (src/test/java/.../vendortest) and what each stands in for. */
        val STAND_INS = mapOf(
            "com.gorunjinian.metrovault.vendortest.kotlintest." to "kotlin.test.",
            "com.gorunjinian.metrovault.vendortest.json." to "kotlinx.serialization.json.",
            "com.gorunjinian.metrovault.vendortest.io." to "kotlinx.io.",
        )

        /** The ported files that differ from the tag's by more than those imports, and why. */
        val EDITED = mapOf(
            "commonTest/kotlin/fr/acinq/bitcoin/TestHelpers.kt" to
                "the `expect fun readEnvironmentVariable` is dropped: the function is in TestHelpers.jvm.kt",
            "jvmTest/kotlin/fr/acinq/bitcoin/TestHelpers.jvm.kt" to
                "`actual` is dropped from readEnvironmentVariable",
        )
    }
}
