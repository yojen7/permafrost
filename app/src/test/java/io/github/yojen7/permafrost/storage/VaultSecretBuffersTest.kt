package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Vault
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultSecretBuffersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun assertWiped(t: TestVault) {
        assertTrue(t.secrets.isNotEmpty())
        for ((kind, bytes) in t.secrets) assertTrue("$kind retained bytes", bytes.all { it == 0.toByte() })
    }

    @Test
    fun `close wipes every recorded session, payload and derivation buffer`() = runBlocking {
        val t = TestVault(tmp.newFolder())
        val session = (t.vault.setUp(MAIN, null, null, t.sessions.generation()) as Vault.SetupResult.Done).session
        assertTrue(session.saveWallet(wallet("live")))
        assertTrue(session.checkPassword(MAIN))
        assertTrue(t.secrets.any { (kind, bytes) -> kind == "session body" && bytes.any { it != 0.toByte() } } ||
            t.secrets.any { (kind, bytes) -> kind == "pending body" && bytes.any { it != 0.toByte() } })
        t.sessions.close()
        assertWiped(t)
        assertTrue(t.secrets.map { it.first }.containsAll(listOf(
            "setup payload", "write payload", "pre", "stretched", "slot key", "check tag",
            "password tag copy", "password pre", "password check")))
    }

    @Test
    fun `failed unlock leaves no derived buffer and password change wipes both generations`() = runBlocking {
        val t = TestVault(tmp.newFolder())
        t.vault.setUp(MAIN, null, null, t.sessions.generation())
        t.sessions.close()
        t.secrets.clear()
        assertEquals(Vault.UnlockResult.Wrong, t.vault.unlock(WRONG, t.sessions.generation()))
        assertWiped(t)
        val session = (t.vault.unlock(MAIN, t.sessions.generation()) as Vault.UnlockResult.Opened).session
        assertTrue(session.saveWallet(wallet("before")))
        val oldKeys = t.secrets.filter { it.first == "slot key" || it.first == "check tag" }.map { it.second }
        assertEquals(ChangeResult.Changed, session.changePassword(MAIN, "test-replacement-pass"))
        assertTrue(oldKeys.all { bytes -> bytes.all { it == 0.toByte() } })
        assertTrue(session.checkPassword("test-replacement-pass"))
        t.sessions.close()
        assertWiped(t)
        assertTrue(t.secrets.any { it.first == "opened payload" })
        assertTrue(t.secrets.any { it.first == "change payload" })
    }
}
