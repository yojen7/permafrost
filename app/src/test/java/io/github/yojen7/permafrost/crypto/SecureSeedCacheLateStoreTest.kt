package io.github.yojen7.permafrost.crypto

import io.github.yojen7.permafrost.core.crypto.SecureSeedCache
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// A BIP-39 derivation that outlives a lock must never unlock the next session without its passphrase.
class SecureSeedCacheLateStoreTest {

    private val cache = SecureSeedCache()

    /** The cache's own array, which it never hands out. */
    private fun owned() = SecureSeedCache::class.java.getDeclaredField("seed")
        .apply { isAccessible = true }.get(cache) as ByteArray?

    @Test
    fun `replacement and clear zero the cache's own seed, not the caller's copies`() {
        for (id in listOf("first", "second")) {
            cache.store("first", byteArrayOf(1))
            val first = owned()!!
            val out = cache.copy("first")
            assertTrue(cache.store(id, byteArrayOf(2)))
            assertArrayEquals(byteArrayOf(0), first)
            assertArrayEquals(byteArrayOf(1), out)
            if (id != "first") {
                assertFalse(cache.containsKey("first"))
                assertNull(cache.copy("first"))
            }
            assertArrayEquals(byteArrayOf(2), cache.copy(id))

            val second = owned()!!
            cache.clear()
            assertArrayEquals(byteArrayOf(0), second)
            assertNull(owned())
            assertFalse(cache.containsKey(id))
            assertNull(cache.copy(id))
        }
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
