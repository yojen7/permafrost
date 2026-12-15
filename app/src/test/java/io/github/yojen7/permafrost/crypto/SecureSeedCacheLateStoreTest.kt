package io.github.yojen7.permafrost.crypto

import io.github.yojen7.permafrost.core.crypto.SecureSeedCache
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A session passphrase is turned into a seed (BIP-39, 2048 rounds) before it is kept for the
 * session, and the session can end meanwhile: the lock clears the cache. A seed stored after that
 * clear would let the passphrase wallet open in the next session without the passphrase.
 */
class SecureSeedCacheLateStoreTest {

    private val cache = SecureSeedCache()

    @Test
    fun `a seed derived before a clear is not stored after it`() {
        val since = cache.clearCount() // the passphrase is entered
        cache.clear() // the session ends while the seed is derived

        assertFalse(cache.store("key", byteArrayOf(0, -1), since))
        assertFalse(cache.containsKey("key"))
        assertNull(cache.copy("key"))
    }

    @Test
    fun `a seed with no clear in between is stored`() {
        assertTrue(cache.store("key", byteArrayOf(0, -1), cache.clearCount()))
        assertArrayEquals(byteArrayOf(0, -1), cache.copy("key"))
    }

    @Test
    fun `the cache keeps a copy of its own and hands out copies`() {
        val seed = ByteArray(64) { it.toByte() }
        assertTrue(cache.store("key", seed, cache.clearCount()))
        seed.fill(0)
        val out = cache.copy("key")!!
        assertArrayEquals(ByteArray(64) { it.toByte() }, out)
        out.fill(0)
        assertArrayEquals(ByteArray(64) { it.toByte() }, cache.copy("key"))
        cache.clear()
        assertNull(cache.copy("key"))
    }
}
