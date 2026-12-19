package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.AppData
import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Golden vector of the v3 vault file (version byte 0x03), as setup wrote it before the stand-in was
 * sealed at setup: 100 bytes of key material for a replacement vault, made under a spare credential
 * key, in the duress slot. Such a vault still opens; its duress slot holds a record that doesn't
 * read, as a damaged wallet.
 *
 * `storage/vault-golden-v3-03.bin` was recorded by an independent implementation of the format
 * (Python: hashlib's PBKDF2 and HMAC, the `cryptography` package's AES-GCM), from fixed inputs
 * only: the salts, the credential key, the spare key and the counter key below, fixed IVs, and the
 * test passwords. [build] makes the same file from the app's own encoders. A change to the header,
 * the version byte, the AAD, the payload, the slot or check derivations or the header tag fails here.
 */
class VaultV3GoldenTest {
    @get:Rule val tmp = TemporaryFolder()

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

        // Printed by the recorder: the slot key and check tag setup derived under the spare key
        const val MATERIAL_KEY = "4bb0642c12681b57af8659ad8dc124d12415dae29fc16022fcf31c1652b6014f"
        const val MATERIAL_TAG = "ead28693a0f2974403b193f5db3788e3c389db2c1a90730308e5f9aba86bd9a8"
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

    @Test
    fun `the golden duress slot holds the 100-byte material made under the spare key`() {
        val file = checkNotNull(VaultFile.decode(golden(), goldenKey()))
        val opened = (0 until VaultFile.SLOTS).associateWith { index ->
            listOf(MAIN, DECOY, DURESS).firstNotNullOfOrNull { pw ->
                VaultCrypto.open(slotKey(KEY, pw, SALT), file.aad(index), file.slot(index))?.let { pw to it }
            }
        }
        assertEquals(POSITION.getValue(Role.MAIN), opened.entries.single { it.value?.first == MAIN }.key)
        assertEquals(POSITION.getValue(Role.DECOY), opened.entries.single { it.value?.first == DECOY }.key)
        val (role, body) = checkNotNull(VaultCrypto.parsePayload(opened.getValue(POSITION.getValue(Role.DURESS))!!.second))
        assertEquals(Role.DURESS, role)
        assertEquals(100, body.size)
        assertEquals("50464401", hex(body.copyOf(4)))
        assertArrayEquals(SECOND_SALT, body.copyOfRange(4, 36))
        assertEquals(MATERIAL_KEY, hex(body.copyOfRange(36, 68)))
        assertEquals(MATERIAL_TAG, hex(body.copyOfRange(68, 100)))
        // Under the spare key nothing opens
        assertTrue((0 until VaultFile.SLOTS).none { i ->
            listOf(MAIN, DECOY, DURESS).any { VaultCrypto.open(slotKey(SPARE, it, SALT), file.aad(i), file.slot(i)) != null }
        })
    }

    /** A vault set up before the stand-in was sealed at setup: no migration, its material is a record that doesn't read. */
    @Test
    fun `a vault opens the golden v3 file, and its duress slot as a damaged wallet that destroys the others`(): Unit = runBlocking {
        val dir = tmp.newFolder()
        val store = VaultStore(File(dir, "vault"))
        File(dir, "vault").writeBytes(golden())
        val key = goldenKey()
        val prompt = FakePrompt()
        val vault = Vault(store, key, prompt, AppData {}, { wallet("stand-in") }, iterations = ITERATIONS)
        assertEquals(Vault.Status.Ready, vault.status())
        fun failures() = VaultFile.decode(File(dir, "vault").readBytes(), key)!!.failures
        assertEquals(Vault.UnlockResult.Wrong, vault.unlock(WRONG, vault.sessions.generation()))
        assertEquals(FAILURES + 1, failures())
        val decoy = (vault.unlock(DECOY, vault.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertTrue(decoy.hasWallet())
        vault.sessions.close()
        assertEquals(FAILURES + 1, failures())
        val main = (vault.unlock(MAIN, vault.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertTrue(main.hasWallet())
        vault.sessions.close()
        assertEquals(0, failures())

        prompt.shown = 0
        val keys = key.aliasSet
        val duress = (vault.unlock(DURESS, vault.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertEquals(1, prompt.shown)
        assertTrue("a wallet that doesn't read", duress.hasWallet())
        assertNull(duress.metadata())
        assertNull(duress.entropy())
        val written = checkNotNull(VaultFile.decode(File(dir, "vault").readBytes(), key))
        assertArrayEquals(SALT, written.salt)
        assertEquals(0, written.failures)
        val original = checkNotNull(VaultFile.decode(golden(), key))
        assertArrayEquals(original.slot(POSITION.getValue(Role.DURESS)), written.slot(POSITION.getValue(Role.DURESS)))
        for (pw in listOf(MAIN, DECOY)) {
            assertTrue(pw, (0 until VaultFile.SLOTS).none { VaultCrypto.open(slotKey(KEY, pw, SALT), written.aad(it), written.slot(it)) != null })
        }
        assertEquals("the keys stay", keys, key.aliasSet)
        assertFalse("not over the damaged record", duress.saveWallet(wallet("new")))
        assertTrue(duress.deleteWallet())
        assertTrue(duress.saveWallet(wallet("new")))
        vault.sessions.close()
        assertEquals("new", (vault.unlock(DURESS, vault.sessions.generation()) as Vault.UnlockResult.Opened).session.metadata()!!.name)
        vault.sessions.close()
    }
}
