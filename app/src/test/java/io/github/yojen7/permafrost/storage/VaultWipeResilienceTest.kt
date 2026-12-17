package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Vault
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VaultWipeResilienceTest {
    @get:Rule val tmp = TemporaryFolder()

    private suspend fun ready(): TestVault = TestVault(tmp.newFolder()).also { t ->
        t.vault.setUp(MAIN, DECOY, DURESS, t.sessions.generation())
        t.sessions.close()
    }

    @Test
    fun `a duress unlock wipes app data exactly once before opening its stand-in`() = runBlocking {
        val t = ready()
        t.onStandIn = { assertEquals(1, t.appWipes) }
        assertTrue(t.vault.unlock(DURESS, t.sessions.generation()) is Vault.UnlockResult.Opened)
        assertEquals(1, t.appWipes)
        assertFalse(t.store.wipePending())
        t.sessions.close()
    }

    @Test
    fun `each failed wipe still attempts later steps and remains retryable`() = runBlocking {
        for (component in listOf("key", "file", "app")) {
            val t = ready()
            val blocker = File(t.dir, "vault.new")
            when (component) {
                "key" -> t.key.failDelete = true
                "file" -> {
                    t.key.onDelete = {
                        blocker.mkdir()
                        File(blocker, "child").writeText("throwaway")
                    }
                }
                "app" -> t.failAppWipe = true
            }
            try {
                assertEquals(component, Vault.UnlockResult.Failed, t.vault.unlock(DURESS, t.sessions.generation()))
                assertTrue(component, t.key.deletes > 0)
                assertEquals(component, 1, t.appWipes)
                assertFalse(component, t.file.exists())
                assertNull(component, t.sessions.current())
                assertTrue(component, t.store.wipePending())
            } finally {
                t.key.failDelete = false
                t.key.onDelete = null
                t.failAppWipe = false
                blocker.deleteRecursively()
            }
            assertTrue(component, t.vault.startOver())
            assertFalse(component, t.store.wipePending())
        }
    }
}
