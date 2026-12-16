package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.storage.VaultStore.Commit
import kotlin.coroutines.cancellation.CancellationException

/** All replacements share the lock held from reading the current file until updating memory.
 * Slot edits follow visible renames. A guess requires a durable counter replacement. */
internal class VaultCommits(private val store: VaultStore, private val deviceKey: DeviceKey) {
    val lock = Any()

    sealed interface Read {
        class Loaded(val file: VaultFile) : Read
        data object Missing : Read
        data object Damaged : Read
        data object Unavailable : Read
    }

    fun read(): Read = synchronized(lock) {
        try {
            val bytes = store.read() ?: return Read.Missing
            val file = VaultFile.decode(bytes, deviceKey) ?: return Read.Damaged
            Read.Loaded(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Read.Unavailable
        }
    }

    fun current(): VaultFile? = (read() as? Read.Loaded)?.file

    fun replace(file: VaultFile): Commit = synchronized(lock) { commit { file } }

    fun seal(file: VaultFile, index: Int, key: ByteArray, payload: ByteArray): Commit = synchronized(lock) {
        commit { file.withSlot(index, VaultCrypto.seal(key, file.aad(index), payload)) }
    }

    fun reserve(current: VaultFile, expected: VaultFile, count: Int): VaultFile? {
        if (current.iterations != expected.iterations || !current.salt.contentEquals(expected.salt) ||
            current.failures != expected.failures) return null
        return current.withFailures(count).takeIf { replace(it) == Commit.DURABLE }
    }

    private inline fun commit(file: () -> VaultFile): Commit = try {
        store.write(file().encode(deviceKey))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Commit.UNCHANGED
    }
}
