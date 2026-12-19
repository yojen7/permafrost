package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.storage.VaultStore.Commit
import kotlin.coroutines.cancellation.CancellationException

/** Translate recoverable failures only. Cancellation and fatal errors belong to the caller. */
internal inline fun <T> storageAttempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** All replacements share the lock held from reading the current file until updating memory.
 * A visible counter replacement reserves a guess even if directory sync fails. */
internal class VaultCommits(private val store: VaultStore, private val deviceKey: DeviceKey) {
    val lock = Any()

    sealed interface Read {
        class Loaded(val file: VaultFile) : Read
        data object Missing : Read
        data object Damaged : Read
        data object Unavailable : Read
    }

    /** Selects the header's key. False for a file that is there but not version 3 (a v1 vault). */
    fun selectKey(): Boolean = synchronized(lock) {
        val bytes = store.read() ?: return true
        deviceKey.aliases.select(VaultFile.keyAlias(bytes) ?: return false)
        true
    }

    fun read(): Read = synchronized(lock) {
        storageAttempt {
            val bytes = store.read() ?: return Read.Missing
            deviceKey.aliases.select(VaultFile.keyAlias(bytes) ?: return Read.Damaged)
            val file = VaultFile.decode(bytes, deviceKey) ?: return Read.Damaged
            Read.Loaded(file)
        }.getOrElse { if (it is CounterKeyLostException) Read.Damaged else Read.Unavailable }
    }

    fun current(): VaultFile? = (read() as? Read.Loaded)?.file

    fun replace(file: VaultFile): Commit = synchronized(lock) { commit { file } }

    fun seal(file: VaultFile, index: Int, key: ByteArray, payload: ByteArray): Commit = synchronized(lock) {
        commit { file.withSlot(index, VaultCrypto.seal(key, file.aad(index), payload)) }
    }

    fun reserve(current: VaultFile, expected: VaultFile, count: Int): VaultFile? {
        if (current.keyAlias != expected.keyAlias || current.iterations != expected.iterations || !current.salt.contentEquals(expected.salt) ||
            current.failures != expected.failures) return null
        return current.withFailures(count).takeIf { replace(it) != Commit.UNCHANGED }
    }

    private inline fun commit(file: () -> VaultFile): Commit =
        storageAttempt { store.write(file().encode(deviceKey)) }.getOrDefault(Commit.UNCHANGED)
}
