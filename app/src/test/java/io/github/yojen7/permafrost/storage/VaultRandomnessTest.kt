package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.storage.AppData
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom

/**
 * Where the vault's randomness comes from (signer survey B12). The vault draws the file's salt,
 * the slots' positions and the bytes of every unused slot from its `random`, which the app never
 * sets (app/AppVault.kt) and which is then the platform's own `SecureRandom()`. The IV of each
 * sealed slot is not the vault's: the cipher draws it (KeyDerivation.encryptAesGcm passes none).
 * So a vault that used a weaker or a seeded source, or the same IV twice, fails here.
 */
class VaultRandomnessTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun setUp(vault: TestVault) =
        assertTrue(runBlocking { vault.vault.setUp(MAIN, DECOY, null, vault.sessions.generation()) } is SetupResult.Done)

    private fun file(vault: TestVault) = VaultFile.decode(vault.bytes(), vault.key)!!

    private fun iv(slot: ByteArray) = slot.copyOfRange(0, KeyDerivation.GCM_IV_SIZE).toList()

    @Test
    fun `the vault's random source is the platform's SecureRandom`() {
        // Built as AppVault builds it: no random given, so the vault's own default
        val vault = Vault(VaultStore(File(tmp.newFolder(), "vault")), FakeDeviceKey(), FakePrompt(), AppData {}, { null })
        val field = Vault::class.java.getDeclaredField("random").apply { isAccessible = true }
        val random = field.get(vault)
        assertEquals("the class itself, not a subclass that could fix its output", SecureRandom::class.java, random.javaClass)
        val platform = SecureRandom()
        assertEquals(platform.algorithm, (random as SecureRandom).algorithm)
        assertEquals(platform.provider.name, random.provider.name)
    }

    @Test
    fun `two setups give different salts, slots and IVs`() {
        val vaults = List(2) { TestVault(tmp.newFolder()).also(::setUp) }
        val (a, b) = vaults.map(::file)

        assertFalse("salt", a.salt.contentEquals(b.salt))
        for (i in 0 until VaultFile.SLOTS) {
            assertFalse("slot $i", a.slot(i).contentEquals(b.slot(i)))
        }
        // Two sealed slots and an unused one in each file: six IVs, all different
        val ivs = (0 until VaultFile.SLOTS).flatMap { listOf(iv(a.slot(it)), iv(b.slot(it))) }
        assertEquals(ivs.size, ivs.toSet().size)
        // No IV is all zeros, nor any salt
        assertTrue(ivs.none { it.all { byte -> byte == 0.toByte() } })
        assertTrue(listOf(a.salt, b.salt).none { it.all { byte -> byte == 0.toByte() } })
    }

    @Test
    fun `every sealing of a slot under the same key takes a new IV`() {
        val t = TestVault(tmp.newFolder())
        setUp(t)
        val session = t.sessions.current()!!
        val slot = t.slotOf(MAIN)!!
        val ivs = mutableListOf(iv(file(t).slot(slot)))
        assertTrue(session.saveWallet(wallet("main")))
        ivs += iv(file(t).slot(slot))
        assertTrue(session.updateMetadata(wallet("main").metadata.copy(name = "renamed")))
        ivs += iv(file(t).slot(slot))
        assertTrue(session.updateMetadata(wallet("main").metadata.copy(name = "renamed again")))
        ivs += iv(file(t).slot(slot))

        assertEquals("the main vault stays in its slot", slot, t.slotOf(MAIN))
        assertEquals("AES-GCM must never take one IV twice under a key", ivs.size, ivs.toSet().size)
    }
}
