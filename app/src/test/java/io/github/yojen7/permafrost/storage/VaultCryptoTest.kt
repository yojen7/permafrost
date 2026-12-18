package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The slot format under the vault. The HKDF vectors were computed with an independent HKDF-SHA256
 * (zero salt, one expand round with info || 0x01), the same that pins "wallet-encryption" in
 * KeyDerivationTest: a vault written by one build must open in the next.
 */
class VaultCryptoTest {
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val ikm = ByteArray(32) { it.toByte() }

    @Test
    fun `the slot key and the check tag match pinned vectors and differ`() {
        assertArrayEquals(hex("efd62340e95581c46dbd884737a528a2ae9b3d9a5d0338a6fc0c3ea296a6c433"), VaultCrypto.slotKey(ikm))
        assertArrayEquals(hex("96c8cfb24c614900e7698ef9ea018fc6c60bd057a56a7157be3ebc2ea49644a3"), VaultCrypto.checkTag(ikm))
        assertFalse(VaultCrypto.slotKey(ikm).contentEquals(VaultCrypto.checkTag(ikm)))
    }

    @Test
    fun `a sealed payload is one slot and opens only with its key and AAD`() {
        val key = VaultCrypto.slotKey(ikm)
        val payload = VaultCrypto.payload(Role.DECOY, "body".toByteArray())!!
        val sealed = VaultCrypto.seal(key, byteArrayOf(1, 2, 3), payload)
        assertEquals(VaultFile.SLOT_SIZE, sealed.size)
        assertArrayEquals(payload, VaultCrypto.open(key, byteArrayOf(1, 2, 3), sealed))
        assertNull(VaultCrypto.open(key, byteArrayOf(1, 2, 4), sealed))
        assertNull(VaultCrypto.open(VaultCrypto.checkTag(ikm), byteArrayOf(1, 2, 3), sealed))
        val (role, body) = VaultCrypto.parsePayload(payload)!!
        assertEquals(Role.DECOY, role)
        assertArrayEquals("body".toByteArray(), body)
    }

    @Test
    fun `a slot tag binds the file salt independently of the derived key`() {
        val file = VaultFile(1000, ByteArray(32) { 9 }, 0, List(3) { ByteArray(VaultFile.SLOT_SIZE) })
        val other = VaultFile(file.iterations, file.salt.copyOf().also { it[0] = 10 }, 0,
            List(3) { file.slot(it) })
        val key = VaultCrypto.slotKey(ikm)
        val payload = VaultCrypto.payload(Role.MAIN, byteArrayOf(42))!!
        try {
            val sealed = VaultCrypto.seal(key, file.aad(0), payload)
            assertFalse(file.aad(0).contentEquals(other.aad(0)))
            assertArrayEquals(payload, VaultCrypto.open(key, file.aad(0), sealed))
            assertNull(VaultCrypto.open(key, other.aad(0), sealed))
        } finally {
            key.fill(0)
            payload.fill(0)
        }
    }

    @Test
    fun `invalid AES key errors escape the bad tag path`() {
        val result = runCatching { VaultCrypto.open(ByteArray(1), ByteArray(0), ByteArray(VaultFile.SLOT_SIZE)) }
        assertEquals(true, result.exceptionOrNull() is java.security.InvalidKeyException)
    }

    @Test
    fun `a payload is padded to one size and a body too large is refused`() {
        assertEquals(VaultFile.PAYLOAD_SIZE, VaultCrypto.payload(Role.MAIN, ByteArray(0))!!.size)
        assertEquals(VaultFile.PAYLOAD_SIZE, VaultCrypto.payload(Role.MAIN, ByteArray(VaultCrypto.MAX_BODY))!!.size)
        assertNull(VaultCrypto.payload(Role.MAIN, ByteArray(VaultCrypto.MAX_BODY + 1)))
    }

    @Test
    fun `tagged header matches the independent golden vault and cannot be stripped`() {
        val key = FakeDeviceKey(paired = false)
        val legacy = checkNotNull(javaClass.getResourceAsStream("/equivalence/vault-golden-v1.bin")).use { it.readBytes() }
        val golden = checkNotNull(javaClass.getResourceAsStream("/storage/vault-golden-v2.bin")).use { it.readBytes() }
        val file = checkNotNull(VaultFile.parse(legacy))
        assertArrayEquals(golden, file.encode(key))
        assertArrayEquals(legacy, VaultFile.decode(golden, key)!!.toBytes())
        assertNull(VaultFile.decode(legacy, key))
        for (offset in listOf(0, 4, 8, 10, VaultFile.HEADER_SIZE - 1, golden.lastIndex)) {
            val altered = golden.copyOf()
            altered[offset] = (altered[offset].toInt() xor 1).toByte()
            assertNull(VaultFile.decode(altered, key))
        }
    }

    @Test
    fun `parser bounds the iteration count on legacy files too`() {
        val bytes = VaultFile(1, ByteArray(32), 0, List(3) { ByteArray(VaultFile.SLOT_SIZE) }).toBytes()
        val buf = java.nio.ByteBuffer.wrap(bytes)
        buf.putInt(5, io.github.yojen7.permafrost.core.storage.Vault.PBKDF2_ITERATIONS)
        assertArrayEquals(bytes, VaultFile.parse(bytes)!!.toBytes())
        buf.putInt(5, VaultFile.MAX_READ_ITERATIONS)
        assertArrayEquals(bytes, VaultFile.parse(bytes)!!.toBytes())
        buf.putInt(5, VaultFile.MAX_READ_ITERATIONS + 1)
        assertNull(VaultFile.parse(bytes))
        buf.putInt(5, Int.MAX_VALUE)
        assertNull(VaultFile.parse(bytes))
    }

    @Test
    fun `a file round-trips and anything else is refused`() {
        val f = VaultFile(1000, ByteArray(32) { 9 }, 3, List(3) { i -> ByteArray(VaultFile.SLOT_SIZE) { i.toByte() } })
        val bytes = f.toBytes()
        assertEquals(VaultFile.FILE_SIZE, bytes.size)
        val back = VaultFile.parse(bytes)!!
        assertEquals(1000, back.iterations)
        assertEquals(3, back.failures)
        assertArrayEquals(bytes, back.toBytes())
        assertNull(VaultFile.parse(bytes.copyOf(bytes.size - 1)))
        assertNull(VaultFile.parse(bytes.copyOf().also { it[0] = 'X'.code.toByte() }))
        assertNull(VaultFile.parse(bytes.copyOf().also { it[4] = 2 }))
        // The counter is not covered by the slots' AAD; the index and the salt are
        assertArrayEquals(f.aad(1), f.withFailures(7).aad(1))
        assertFalse(f.aad(1).contentEquals(f.aad(2)))
    }
}
