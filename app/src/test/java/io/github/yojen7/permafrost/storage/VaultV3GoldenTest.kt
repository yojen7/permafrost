package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Golden vector of the vault file's format (version byte 0x03). Its slots hold test bytes, not
 * wallets: the duress slot's are 100 bytes of key material made under a spare key.
 *
 * `storage/vault-golden-v3-03.bin` was recorded by an independent implementation of the format
 * (Python: hashlib's PBKDF2 and HMAC, the `cryptography` package's AES-GCM), from fixed inputs
 * only: the salts, the credential key, the spare key and the counter key below, fixed IVs, and the
 * test passwords. [build] makes the same file from the app's own encoders. A change to the header,
 * the version byte, the AAD, the payload, the slot or check derivations or the header tag fails here.
 */
class VaultV3GoldenTest {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    companion object {
        const val ITERATIONS = 1000
        const val FAILURES = 2
        val SALT = ByteArray(VaultFile.SALT_SIZE) { (it + 1).toByte() }
        val SECOND_SALT = ByteArray(VaultFile.SALT_SIZE) { (0x40 + it).toByte() }
        val KEY = ByteArray(32) { (0xA0 + it).toByte() }
        val SPARE = ByteArray(32) { (0xC0 + it).toByte() }
        val COUNTER = ByteArray(32) { (0xE0 + it).toByte() }
        val MAIN_BODY = "golden-main-v3".toByteArray(Charsets.US_ASCII)
        val DECOY_BODY = "golden-decoy-v3".toByteArray(Charsets.US_ASCII)
        // Role -> slot index, as the recorder placed them
        internal val POSITION = mapOf(Role.MAIN to 2, Role.DECOY to 0, Role.DURESS to 1)

        const val FILE_SHA256 = "431dfd5b1185dfec1c5b3a2c641cc130277bccfd0dcf1461f07c8ee3e8e09586"

        fun golden(): ByteArray = checkNotNull(
            VaultV3GoldenTest::class.java.getResourceAsStream("/storage/vault-golden-v3-03.bin")
        ).use { it.readBytes() }

        /** A device key holding the golden credential and counter keys. */
        fun goldenKey() = FakeDeviceKey().apply { install(KEY, COUNTER) }

        private fun slotKey(device: ByteArray, password: String, salt: ByteArray): ByteArray =
            VaultCrypto.slotKey(FakeDeviceKey.hmac(device, KeyDerivation.pbkdf2(password.toCharArray(), salt, ITERATIONS)))

        private fun sealDeterministic(key: ByteArray, aad: ByteArray, payload: ByteArray, index: Int): ByteArray {
            val iv = ByteArray(KeyDerivation.GCM_IV_SIZE) { ((index + 1) * 16 + it).toByte() }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            return iv + cipher.doFinal(payload)
        }

        /** The golden file, made with the app's encoders and the fixed inputs. */
        fun build(): ByteArray {
            val template = VaultFile(ITERATIONS, SALT, FAILURES, List(VaultFile.SLOTS) { ByteArray(VaultFile.SLOT_SIZE) })
            val pre = KeyDerivation.pbkdf2(DURESS.toCharArray(), SECOND_SALT, ITERATIONS)
            // "PFD", format 1, a second salt, then the slot key and check tag under the spare key
            val material = byteArrayOf(0x50, 0x46, 0x44, 1) + SECOND_SALT + VaultCrypto.slotKey(FakeDeviceKey.hmac(SPARE, pre)) +
                VaultCrypto.checkTag(pre)
            val slots = arrayOfNulls<ByteArray>(VaultFile.SLOTS)
            for ((password, role, body) in listOf(
                Triple(MAIN, Role.MAIN, MAIN_BODY), Triple(DECOY, Role.DECOY, DECOY_BODY), Triple(DURESS, Role.DURESS, material),
            )) {
                val index = POSITION.getValue(role)
                slots[index] = sealDeterministic(slotKey(KEY, password, SALT), template.aad(index), VaultCrypto.payload(role, body)!!, index)
            }
            return VaultFile(ITERATIONS, SALT, FAILURES, slots.map { it!! }).encode(goldenKey())
        }
    }

    @Test
    fun `the app's encoders make the independently recorded v3 file`() {
        val golden = golden()
        assertEquals(VaultFile.TAGGED_SIZE, golden.size)
        assertEquals(FILE_SHA256, hex(java.security.MessageDigest.getInstance("SHA-256").digest(golden)))
        assertEquals(3.toByte(), golden[4])
        assertArrayEquals(golden, build())
    }

    @Test
    fun `the golden v3 file reads only under its own counter key`() {
        val golden = golden()
        val file = checkNotNull(VaultFile.decode(golden, goldenKey()))
        assertEquals(ITERATIONS, file.iterations)
        assertEquals(FAILURES, file.failures)
        assertArrayEquals(SALT, file.salt)
        assertArrayEquals(golden, file.encode(goldenKey()))
        // The tag covers the version, the counter and every other header byte
        for (offset in listOf(0, 4, 5, 8, 9, VaultFile.HEADER_SIZE - 1, golden.lastIndex)) {
            val altered = golden.copyOf()
            altered[offset] = (altered[offset].toInt() xor if (offset == 4) 0x80 else 1).toByte()
            assertNull("offset $offset", VaultFile.decode(altered, goldenKey()))
        }
        val otherCounter = FakeDeviceKey().apply { install(KEY, ByteArray(32) { 7 }) }
        assertNull(VaultFile.decode(golden, otherCounter))
        assertNull(VaultFile.decode(golden.copyOf(VaultFile.FILE_SIZE), goldenKey()))
    }
}
