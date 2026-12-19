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
 * Golden vectors of the v3 vault file, for both values of the version byte (0x03, alias A active;
 * 0x83, alias B active), as setup wrote it before the stand-in was sealed at setup: two credential
 * keys, and 100 bytes of key material for a replacement vault in the duress slot. Such a vault
 * still opens, its duress slot as an empty vault.
 *
 * `storage/vault-golden-v3-03.bin` and `-83.bin` were recorded by an independent implementation of
 * the format (Python: hashlib's PBKDF2 and HMAC, the `cryptography` package's AES-GCM), from fixed
 * inputs only: the salts, the two credential keys and the counter key below, fixed IVs, and the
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
        val KEYS = listOf(ByteArray(32) { (0xA0 + it).toByte() }, ByteArray(32) { (0xC0 + it).toByte() })
        val COUNTER = ByteArray(32) { (0xE0 + it).toByte() }
        val MAIN_BODY = "golden-main-v3".toByteArray(Charsets.US_ASCII)
        val DECOY_BODY = "golden-decoy-v3".toByteArray(Charsets.US_ASCII)
        // Role -> slot index, as the recorder placed them
        internal val POSITION = mapOf(Role.MAIN to 2, Role.DECOY to 0, Role.DURESS to 1)

        // Printed by the recorder: the slot key and check tag setup derived under the spare key
        val MATERIAL_KEY = mapOf(
            0 to "4bb0642c12681b57af8659ad8dc124d12415dae29fc16022fcf31c1652b6014f",
            1 to "89f142ac8739c618ce808f16b49c0fdc1ea67cf22478d6f6110ba2a7d88c8c1d",
        )
        const val MATERIAL_TAG = "ead28693a0f2974403b193f5db3788e3c389db2c1a90730308e5f9aba86bd9a8"
        val FILE_SHA256 = mapOf(
            0 to "431dfd5b1185dfec1c5b3a2c641cc130277bccfd0dcf1461f07c8ee3e8e09586",
            1 to "631c9cac869aee9d7077a8238b522dd917b6143b1f576f7fcc3c02184bcedb6c",
        )

        fun golden(alias: Int): ByteArray = checkNotNull(
            VaultV3GoldenTest::class.java.getResourceAsStream("/storage/vault-golden-v3-%02x.bin".format(3 or (alias shl 7)))
        ).use { it.readBytes() }

        /** A device key holding the golden keys, [alias] selected. */
        fun goldenKey(alias: Int) = FakeDeviceKey().apply { install(KEYS, COUNTER, alias) }

        private fun slotKey(device: ByteArray, password: String, salt: ByteArray): ByteArray =
            VaultCrypto.slotKey(FakeDeviceKey.hmac(device, KeyDerivation.pbkdf2(password.toCharArray(), salt, ITERATIONS)))

        private fun sealDeterministic(key: ByteArray, aad: ByteArray, payload: ByteArray, index: Int): ByteArray {
            val iv = ByteArray(KeyDerivation.GCM_IV_SIZE) { ((index + 1) * 16 + it).toByte() }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            return iv + cipher.doFinal(payload)
        }

        /** The golden file for [alias], made with the app's encoders and the fixed inputs. */
        fun build(alias: Int): ByteArray {
            val active = KEYS[alias]
            val spare = KEYS[1 - alias]
            val template = VaultFile(ITERATIONS, SALT, FAILURES, List(VaultFile.SLOTS) { ByteArray(VaultFile.SLOT_SIZE) }, alias)
            val pre = KeyDerivation.pbkdf2(DURESS.toCharArray(), SECOND_SALT, ITERATIONS)
            // "PFD", format 1, a second salt, then the slot key and check tag under the spare key
            val material = byteArrayOf(0x50, 0x46, 0x44, 1) + SECOND_SALT + VaultCrypto.slotKey(FakeDeviceKey.hmac(spare, pre)) +
                VaultCrypto.checkTag(pre)
            val slots = arrayOfNulls<ByteArray>(VaultFile.SLOTS)
            for ((password, role, body) in listOf(
                Triple(MAIN, Role.MAIN, MAIN_BODY), Triple(DECOY, Role.DECOY, DECOY_BODY), Triple(DURESS, Role.DURESS, material),
            )) {
                val index = POSITION.getValue(role)
                slots[index] = sealDeterministic(slotKey(active, password, SALT), template.aad(index), VaultCrypto.payload(role, body)!!, index)
            }
            return VaultFile(ITERATIONS, SALT, FAILURES, slots.map { it!! }, alias).encode(goldenKey(alias))
        }
    }

    @Test
    fun `the app's encoders make the independently recorded v3 files, 0x03 and 0x83`() {
        for (alias in 0..1) {
            val golden = golden(alias)
            assertEquals(VaultFile.TAGGED_SIZE, golden.size)
            assertEquals(FILE_SHA256.getValue(alias), hex(java.security.MessageDigest.getInstance("SHA-256").digest(golden)))
            assertEquals((3 or (alias shl 7)).toByte(), golden[4])
            assertEquals(alias, VaultFile.keyAlias(golden))
            assertArrayEquals("alias $alias", golden, build(alias))
        }
    }

    @Test
    fun `a golden v3 file reads only under its own counter key and alias bit`() {
        for (alias in 0..1) {
            val golden = golden(alias)
            val file = checkNotNull(VaultFile.decode(golden, goldenKey(alias)))
            assertEquals(alias, file.keyAlias)
            assertEquals(ITERATIONS, file.iterations)
            assertEquals(FAILURES, file.failures)
            assertArrayEquals(SALT, file.salt)
            assertArrayEquals(golden, file.encode(goldenKey(alias)))
            // The tag covers the alias bit, the version, the counter and every other header byte
            for (offset in listOf(0, 4, 5, 8, 9, VaultFile.HEADER_SIZE - 1, golden.lastIndex)) {
                val altered = golden.copyOf()
                altered[offset] = (altered[offset].toInt() xor if (offset == 4) 0x80 else 1).toByte()
                assertNull("offset $offset", VaultFile.decode(altered, goldenKey(alias)))
            }
            val otherCounter = FakeDeviceKey().apply { install(KEYS, ByteArray(32) { 7 }, alias) }
            assertNull(VaultFile.decode(golden, otherCounter))
            assertNull(VaultFile.decode(golden.copyOf(VaultFile.FILE_SIZE), goldenKey(alias)))
        }
    }

    @Test
    fun `the golden duress slot holds the 100-byte material made under the spare key`() {
        for (alias in 0..1) {
            val file = checkNotNull(VaultFile.decode(golden(alias), goldenKey(alias)))
            val opened = (0 until VaultFile.SLOTS).associateWith { index ->
                listOf(MAIN, DECOY, DURESS).firstNotNullOfOrNull { pw ->
                    VaultCrypto.open(slotKey(KEYS[alias], pw, SALT), file.aad(index), file.slot(index))?.let { pw to it }
                }
            }
            assertEquals(POSITION.getValue(Role.MAIN), opened.entries.single { it.value?.first == MAIN }.key)
            assertEquals(POSITION.getValue(Role.DECOY), opened.entries.single { it.value?.first == DECOY }.key)
            val (role, body) = checkNotNull(VaultCrypto.parsePayload(opened.getValue(POSITION.getValue(Role.DURESS))!!.second))
            assertEquals(Role.DURESS, role)
            assertEquals(100, body.size)
            assertEquals("50464401", hex(body.copyOf(4)))
            assertArrayEquals(SECOND_SALT, body.copyOfRange(4, 36))
            assertEquals(MATERIAL_KEY.getValue(alias), hex(body.copyOfRange(36, 68)))
            assertEquals(MATERIAL_TAG, hex(body.copyOfRange(68, 100)))
            // Under the other credential key nothing opens
            assertTrue((0 until VaultFile.SLOTS).none { i ->
                listOf(MAIN, DECOY, DURESS).any { VaultCrypto.open(slotKey(KEYS[1 - alias], it, SALT), file.aad(i), file.slot(i)) != null }
            })
        }
    }

    /** A vault set up before the stand-in was sealed at setup: no migration, its material is an empty vault. */
    @Test
    fun `a vault opens each golden v3 file, and its duress slot as an empty vault that destroys the others`() = runBlocking {
        for (alias in 0..1) {
            val dir = tmp.newFolder()
            val store = VaultStore(File(dir, "vault"))
            File(dir, "vault").writeBytes(golden(alias))
            val key = goldenKey(alias)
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
            val aliases = key.aliasSet
            val duress = (vault.unlock(DURESS, vault.sessions.generation()) as Vault.UnlockResult.Opened).session
            assertEquals(1, prompt.shown)
            assertFalse(duress.hasWallet())
            assertNull(duress.metadata())
            val written = checkNotNull(VaultFile.decode(File(dir, "vault").readBytes(), key))
            assertEquals(alias, written.keyAlias)
            assertArrayEquals(SALT, written.salt)
            assertEquals(0, written.failures)
            val original = checkNotNull(VaultFile.decode(golden(alias), key))
            assertArrayEquals(original.slot(POSITION.getValue(Role.DURESS)), written.slot(POSITION.getValue(Role.DURESS)))
            for (pw in listOf(MAIN, DECOY)) {
                assertTrue(pw, (0 until VaultFile.SLOTS).none { VaultCrypto.open(slotKey(KEYS[alias], pw, SALT), written.aad(it), written.slot(it)) != null })
            }
            assertEquals("both keys stay, the spare unused", aliases, key.aliasSet)
            assertTrue(duress.saveWallet(wallet("new")))
            vault.sessions.close()
            assertEquals("new", (vault.unlock(DURESS, vault.sessions.generation()) as Vault.UnlockResult.Opened).session.metadata()!!.name)
            vault.sessions.close()
        }
    }
}
