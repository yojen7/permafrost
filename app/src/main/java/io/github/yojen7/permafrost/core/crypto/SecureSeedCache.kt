package io.github.yojen7.permafrost.core.crypto

/** One open vault owns one wallet. The caller zeroes both store inputs and returned copies. */
class SecureSeedCache {
    private class Entry(val walletId: String, val seed: SecureByteArray)

    private var current: Entry? = null
    private var clears = 0L

    fun clearCount(): Long = synchronized(this) { clears }

    /** Never publish a derivation that crossed a lock. */
    fun store(walletId: String, seed: ByteArray, since: Long = clearCount()): Boolean = synchronized(this) {
        if (clears != since) return false
        val previous = current
        current = Entry(walletId, SecureByteArray(seed))
        previous?.seed?.close()
        true
    }

    fun copy(walletId: String): ByteArray? = copy(walletId, SecureByteArray::copy)

    internal fun copy(walletId: String, read: (SecureByteArray) -> ByteArray): ByteArray? {
        val entry = synchronized(this) { current?.takeIf { it.walletId == walletId } } ?: return null
        return try {
            read(entry.seed)
        } catch (_: IllegalStateException) {
            synchronized(this) {
                if (current === entry) {
                    current = null
                    entry.seed.close()
                }
            }
            null
        }
    }

    fun containsKey(walletId: String): Boolean = synchronized(this) { current?.walletId == walletId }

    fun clear() = synchronized(this) {
        clears++
        current?.seed?.close()
        current = null
    }
}
