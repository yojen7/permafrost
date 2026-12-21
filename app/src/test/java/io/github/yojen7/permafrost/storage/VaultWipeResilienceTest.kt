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
    fun `a retired key failure leaves only that key and keeps the wipe pending`() = runBlocking {
        val retired = listOf("permafrost.device.v1", "permafrost.device.v2", "permafrost.device.v3.b")
        for (throws in listOf(true, false)) {
            val t = ready()
            for (alias in retired) t.key.keys[alias] = ByteArray(32)
            val attempts = mutableListOf<String>()
            val remove = t.key.deleteEntry
            t.key.deleteEntry = { alias ->
                attempts += alias
                if (alias != retired.first()) remove(alias)
                else if (throws) error("deletion refused")
            }
            assertFalse(t.vault.wipe())
            assertEquals(listOf("permafrost.device.v3.a", "permafrost.counter.v2") + retired, attempts)
            assertEquals(setOf(retired.first()), t.key.aliasSet)
            assertTrue(t.store.wipePending())
            assertFalse(t.file.exists())
            assertEquals(1, t.appWipes)
            t.key.deleteEntry = remove
            assertEquals(Vault.Status.Fresh, t.vault.recover())
            assertTrue(t.key.aliasSet.isEmpty())
            assertFalse(t.store.wipePending())
        }
    }

    @Test
    fun `a wipe whose directory syncs fail is done once the key and the files are gone`() = runBlocking {
        val t = ready()
        t.failSync = true
        repeat(Vault.MAX_FAILURES - 1) { assertEquals(Vault.UnlockResult.Wrong, t.vault.unlock(WRONG, t.sessions.generation())) }
        assertEquals(Vault.UnlockResult.Wiped, t.vault.unlock(WRONG, t.sessions.generation()))
        assertTrue(t.key.aliasSet.isEmpty())
        assertFalse(t.file.exists())
        assertFalse(t.store.wipePending())
        assertEquals(Vault.Status.Fresh, t.vault.status())
    }

    @Test
    fun `each failed wipe still attempts later steps and remains retryable`() = runBlocking {
        for (component in listOf("key", "file", "app")) {
            val t = ready()
            repeat(Vault.MAX_FAILURES - 1) { t.vault.unlock(WRONG, t.sessions.generation()) }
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
                assertEquals(component, Vault.UnlockResult.Failed, t.vault.unlock(WRONG, t.sessions.generation()))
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
