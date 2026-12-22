package io.github.yojen7.permafrost.core.crypto

/** One open vault owns one wallet, so there is one seed. The caller zeroes both store inputs and returned copies. */
class SecureSeedCache {
    private var walletId: String? = null
    private var seed: ByteArray? = null
    private var clears = 0L

    fun clearCount(): Long = synchronized(this) { clears }

    /** Never publish a derivation that crossed a lock. */
    fun store(walletId: String, seed: ByteArray, since: Long = clearCount()): Boolean = synchronized(this) {
        if (clears != since) return false
        val copy = seed.copyOf()
        this.seed?.fill(0)
        this.seed = copy
        this.walletId = walletId
        true
    }

    fun copy(walletId: String): ByteArray? = synchronized(this) {
        if (walletId == this.walletId) seed?.copyOf() else null
    }

    fun containsKey(walletId: String): Boolean = synchronized(this) { walletId == this.walletId }

    fun clear() = synchronized(this) {
        clears++
        seed?.fill(0)
        seed = null
        walletId = null
    }
}
