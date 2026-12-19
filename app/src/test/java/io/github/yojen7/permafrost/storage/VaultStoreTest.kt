package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.VaultCommits
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultStore
import io.github.yojen7.permafrost.core.storage.storageAttempt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * The vault file's writes: a temporary file, synced, renamed over the file, then the directory
 * synced, so the rename itself is on disk when a write returns DURABLE. Without the directory sync a power
 * cut can bring the old file back, and with it a wrong-password count from before the last guess.
 */
class VaultStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `storage failures preserve cancellation and fatal errors`() {
        val io = IOException("unavailable")
        assertEquals(io, storageAttempt<Unit> { throw io }.exceptionOrNull())
        for (failure in listOf(kotlin.coroutines.cancellation.CancellationException(), AssertionError())) {
            val caught = runCatching { storageAttempt<Unit> { throw failure } }.exceptionOrNull()
            assertEquals(failure, caught)
        }
    }

    @Test
    fun `an absent vault and a malformed vault are different read outcomes`() {
        val file = File(tmp.newFolder(), "vault")
        val commits = VaultCommits(VaultStore(file), FakeDeviceKey())
        assertEquals(VaultCommits.Read.Missing, commits.read())
        file.writeBytes(byteArrayOf(1))
        assertEquals(VaultCommits.Read.Damaged, commits.read())
    }

    @Test
    fun `failure before the rename is unchanged and keeps the previous file`() {
        val dir = tmp.newFolder()
        val file = File(dir, "vault")
        file.writeBytes(byteArrayOf(9))
        File(dir, "vault.new").mkdir()
        val commits = VaultCommits(VaultStore(file), FakeDeviceKey().apply { aliases.createPair(0) })
        val next = VaultFile(1, ByteArray(VaultFile.SALT_SIZE), 0, List(VaultFile.SLOTS) { ByteArray(VaultFile.SLOT_SIZE) }, 0)
        assertEquals(VaultStore.Commit.UNCHANGED, commits.replace(next))
        assertArrayEquals(byteArrayOf(9), file.readBytes())
    }

    @Test
    fun `a write syncs the directory after the rename, with the new file in place`() {
        val dir = tmp.newFolder()
        val file = File(dir, "vault")
        val seen = mutableListOf<String>()
        val store = VaultStore(file) { d ->
            val same = d.canonicalPath == dir.canonicalPath
            seen += "sync dir=$same file=${file.readBytes().toList()} temporary=${File(dir, "vault.new").exists()}"
            VaultStore.fsyncDirectory(d)
        }
        assertEquals(VaultStore.Commit.DURABLE, store.write(byteArrayOf(1)))
        store.write(byteArrayOf(2))
        assertEquals(
            listOf("sync dir=true file=[1] temporary=false", "sync dir=true file=[2] temporary=false"),
            seen
        )
    }

    @Test
    fun `a directory sync failure reports a visible rename without promising durability`() {
        val file = File(tmp.newFolder(), "vault")
        val store = VaultStore(file) { throw IOException("refused (test)") }
        assertEquals(VaultStore.Commit.RENAMED, store.write(byteArrayOf(1)))
        assertArrayEquals(byteArrayOf(1), store.read())
    }

    @Test
    fun `the real directory sync works here, and so does a write through it`() {
        val dir = tmp.newFolder()
        VaultStore.fsyncDirectory(dir)
        val store = VaultStore(File(dir, "vault"))
        store.write(byteArrayOf(7, 8))
        assertArrayEquals(byteArrayOf(7, 8), store.read())
    }
}
