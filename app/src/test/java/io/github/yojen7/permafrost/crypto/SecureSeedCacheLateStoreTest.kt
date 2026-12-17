package io.github.yojen7.permafrost.crypto

import io.github.yojen7.permafrost.core.crypto.SecureSeedCache
import io.github.yojen7.permafrost.core.crypto.SecureByteArray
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
    fun `switching wallet closes the previous seed and a clear invalidates a pending read`() {
        cache.store("first", byteArrayOf(1))
        assertNull(cache.copy("first") { old ->
            assertTrue(cache.store("second", byteArrayOf(2)))
            old.copy()
        })
        assertFalse(cache.containsKey("first"))
        assertArrayEquals(byteArrayOf(2), cache.copy("second"))
        assertNull(cache.copy("second") { pending ->
            cache.clear()
            pending.copy()
        })
        assertFalse(cache.containsKey("second"))
    }

    @Test
    fun `closing twice still denies new copies without clearing caller buffers`() {
        val seed = byteArrayOf(7)
        lateinit var backing: ByteArray
        val owned = SecureByteArray(seed) { backing = it }
        val copy = owned.copy()
        assertArrayEquals(seed, backing)
        owned.close()
        assertArrayEquals(byteArrayOf(0), backing)
        owned.close()
        assertArrayEquals(byteArrayOf(7), seed)
        assertArrayEquals(seed, copy)
        assertTrue(runCatching { owned.copy() }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun `a copy racing a replacement cannot evict the new seed`() {
        cache.store("key", byteArrayOf(1))
        assertNull(cache.copy("key") { previous ->
            assertTrue(cache.store("key", byteArrayOf(2)))
            previous.copy()
        })
        assertArrayEquals(byteArrayOf(2), cache.copy("key"))
        cache.clear()
    }

    @Test
    fun `an entry evicted on read failure is closed`() {
        cache.store("key", byteArrayOf(1))
        lateinit var failed: SecureByteArray
        assertNull(cache.copy("key") {
            failed = it
            error("read failed")
        })
        assertFalse(cache.containsKey("key"))
        assertTrue(runCatching { failed.copy() }.exceptionOrNull() is IllegalStateException)
    }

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
