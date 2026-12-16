package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.core.run.Work
import java.util.concurrent.atomic.AtomicReference

internal sealed interface Confirmation {
    class Ok(val pre: ByteArray, val op: DeviceKey.Operation) : Confirmation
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
) {
    class Derived(val key: ByteArray, val tag: ByteArray?)

    /** The caller takes ownership only once all requested material is ready. */
    fun derive(confirmed: Confirmation.Ok, includeTag: Boolean): Derived {
        val pre = confirmed.pre
        var key: ByteArray? = null
        var tag: ByteArray? = null
        var complete = false
        try {
            val stretched = confirmed.op.finish(pre)
            key = try {
                deriveSlotKey(stretched)
            } finally {
                stretched.fill(0)
            }
            if (includeTag) tag = deriveCheckTag(pre)
            return Derived(key, tag).also { complete = true }
        } finally {
            pre.fill(0)
            if (!complete) {
                key?.fill(0)
                tag?.fill(0)
            }
        }
    }

    /**
     * Starts a device key operation and shows the credential prompt bound to it, while PBKDF2 of
     * [password] runs. Ok means the operation may finish, with `pre` as its input. [password] is
     * zeroed as soon as PBKDF2 has read it.
     */
    suspend fun confirm(password: CharArray, salt: ByteArray, iterations: Int, subtitle: String?): Confirmation {
        val op = try {
            deviceKey.begin()
        } catch (e: KeyLostException) {
            return Confirmation.Lost
        } catch (e: Exception) {
            return Confirmation.Broken
        }
        // PBKDF2 can't be stopped half way: cancelled, it still runs to its end and makes its output.
        // Nothing here returns or throws before it has ended, and its output is zeroed on every way
        // out but Ok, which hands it over
        val made = AtomicReference<ByteArray?>()
        val pre = Work.start {
            try {
                pbkdf2(password, salt, iterations).also(made::set)
            } finally {
                password.fill('\u0000')
            }
        }
        var handedOver = false
        try {
            val answer = prompt.confirm(op.cryptoObject, subtitle)
            val output = try {
                pre.await()
            } catch (e: IllegalArgumentException) {
                op.abort()
                return Confirmation.Broken
            }
            if (answer == CredentialPrompt.Result.CONFIRMED) {
                handedOver = true
                return Confirmation.Ok(output, op)
            }
            op.abort()
            return Confirmation.No(answer)
        } catch (e: Throwable) {
            // Cancelled, or failed, on the way: the operation ends without a result
            op.abort()
            throw e
        } finally {
            if (!handedOver) {
                pre.join()
                made.get()?.fill(0)
            }
        }
    }
}
