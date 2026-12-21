package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.run.Work
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.cancellation.CancellationException

internal sealed interface Confirmation {
    class Ok(val key: ByteArray, val tag: ByteArray?) : Confirmation
    class No(val answer: CredentialPrompt.Result) : Confirmation
    data object Lost : Confirmation
    data object Broken : Confirmation
}

/** Owns the device operation and the temporary derivation buffers, without access to a session. */
internal class VaultAuthentication(
    private val deviceKey: DeviceKey,
    private val prompt: CredentialPrompt,
    private val pbkdf2: (CharArray, ByteArray, Int) -> ByteArray,
    private val deriveSlotKey: (ByteArray) -> ByteArray,
    private val deriveCheckTag: (ByteArray) -> ByteArray,
    private val observe: (String, ByteArray) -> Unit,
) {
    /** The caller takes ownership only once all requested material is ready. */
    private fun derive(op: DeviceKey.Operation, pre: ByteArray, includeTag: Boolean): Confirmation.Ok {
        var key: ByteArray? = null
        var tag: ByteArray? = null
        var complete = false
        try {
            val stretched = op.finish(pre).also { observe("stretched", it) }
            key = try {
                deriveSlotKey(stretched).also { observe("slot key", it) }
            } finally {
                stretched.fill(0)
            }
            if (includeTag) tag = deriveCheckTag(pre).also { observe("check tag", it) }
            return Confirmation.Ok(key, tag).also { complete = true }
        } finally {
            if (!complete) {
                key?.fill(0)
                tag?.fill(0)
            }
        }
    }

    /** Only an unlock has a reservation. It must be in the file before the operation can finish. */
    suspend fun confirm(
        password: CharArray,
        salt: ByteArray,
        iterations: Int,
        subtitle: String? = null,
        includeTag: Boolean = true,
        reserve: () -> Boolean = { true },
    ): Confirmation {
        val op = try {
            deviceKey.begin()
        } catch (e: KeyLostException) {
            return Confirmation.Lost
        } catch (e: Exception) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            return Confirmation.Broken
        }
        // Join even on cancellation so there can be no late, unwiped PBKDF2 output.
        val made = AtomicReference<ByteArray?>()
        val pre = Work.start {
            try {
                pbkdf2(password, salt, iterations).also(made::set).also { observe("pre", it) }
            } finally {
                password.fill('\u0000')
            }
        }
        var finishing = false
        try {
            val answer = prompt.confirm(op.cryptoObject, subtitle)
            val output = try {
                pre.await()
            } catch (_: IllegalArgumentException) {
                return Confirmation.Broken
            }
            if (answer != CredentialPrompt.Result.CONFIRMED) return Confirmation.No(answer)
            if (!reserve()) return Confirmation.Broken
            finishing = true
            return try {
                derive(op, output, includeTag)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Confirmation.Broken
            }
        } finally {
            try {
                if (!finishing) op.abort()
            } finally {
                pre.join()
                made.get()?.fill(0)
            }
        }
    }
}
