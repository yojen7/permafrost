package io.github.yojen7.permafrost.core.crypto

import java.util.concurrent.ConcurrentHashMap

/**
 * Secure cache for BIP39 seeds that ensures proper memory wiping.
 *
 * Seeds go in and out as raw bytes, never as Strings: [store] copies the caller's array into a
 * SecureByteArray, and [copy] hands out a new array, which the caller zeroes.
 *
 * Security guarantees:
 * - When a seed is replaced, the old data is zeroed
 * - When clear() is called, ALL seed data is zeroed immediately
 * - Thread-safe via ConcurrentHashMap
 */
class SecureSeedCache {

    private val cache = ConcurrentHashMap<String, SecureByteArray>()

    // Increased by every clear(), so a seed derived before a clear (the session
    // ended while it was derived) is not stored after it. Guarded by this.
    private var clears = 0L

    /** How many times the cache has been cleared. [store] compares it. */
    fun clearCount(): Long = synchronized(this) { clears }

    /**
     * Stores a copy of [seed] for the given wallet ID; the caller zeroes its own array.
     * If a seed already exists for this ID, the old one is securely wiped first.
     *
     * @param walletId Unique wallet identifier
     * @param seed The BIP-39 seed (64 bytes)
     * @param since [clearCount] read before the seed was derived. If the cache
     *   has been cleared since (the session ended), nothing is stored and false
     *   is returned.
     */
    fun store(walletId: String, seed: ByteArray, since: Long = clearCount()): Boolean {
        synchronized(this) {
            if (clears != since) return false
            val secureArray = SecureByteArray(seed.size)
            secureArray.copyFrom(seed)
            // Atomically replace, then wipe whatever was displaced. put() (not
            // close-then-put) so a concurrent store can never leak an un-wiped
            // array.
            cache.put(walletId, secureArray)?.close()
        }
        return true
    }

    /**
     * A copy of the seed for the given wallet ID, in a new array the caller zeroes; null if there
     * is none.
     */
    fun copy(walletId: String): ByteArray? = copy(walletId, SecureByteArray::copy)

    internal fun copy(walletId: String, read: (SecureByteArray) -> ByteArray): ByteArray? {
        val secureArray = cache[walletId] ?: return null

        return try {
            read(secureArray)
        } catch (_: IllegalStateException) {
            // A store can replace and close this entry between lookup and copy.
            if (cache.remove(walletId, secureArray)) secureArray.close()
            null
        }
    }

    /**
     * Checks if a seed exists for the given wallet ID.
     */
    fun containsKey(walletId: String): Boolean {
        return cache.containsKey(walletId)
    }

    /**
     * Securely wipes ALL cached seeds immediately.
     * This zeros out all seed data in memory before removing references.
     */
    fun clear() {
        synchronized(this) {
            clears++
            val count = cache.size
            if (count > 0) {
                // First, wipe all secure arrays
                cache.values.forEach { secureArray ->
                    try {
                        secureArray.close()
                    } catch (e: Exception) {
                    }
                }
                // Then clear the map
                cache.clear()
            }
        }
    }

    /**
     * Called during finalization to ensure cleanup.
     * Note: Always call clear() explicitly - don't rely on this.
     */
    protected fun finalize() {
        if (cache.isNotEmpty()) {
            clear()
        }
    }
}
