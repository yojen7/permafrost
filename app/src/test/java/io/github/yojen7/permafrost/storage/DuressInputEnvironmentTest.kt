package io.github.yojen7.permafrost.storage

import android.content.ContextWrapper
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DuressInputEnvironmentTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `replacement restores the current input baseline and later changes still warn`() = runBlocking {
        val data = tmp.newFolder()
        val files = File(data, "files").apply { mkdir() }
        val cache = File(data, "cache").apply { mkdir() }
        val noBackup = File(data, "no_backup").apply { mkdir() }
        val context = object : ContextWrapper(null) {
            override fun getDataDir() = data
            override fun getFilesDir() = files
            override fun getCacheDir() = cache
            override fun getNoBackupFilesDir() = noBackup
        }
        val baselineFile = File(noBackup, "input-environment.v1")
        val original = InputEnvironmentBaseline.snapshot("original/Keyboard", "original/Reader")
        var current = original
        val baseline = InputEnvironmentBaseline(baselineFile) { current }
        assertTrue(baseline.record())
        val oldData = listOf(files, cache, noBackup).map {
            File(it, "old-data").apply { writeText("throwaway") }
        }
        val key = FakeDeviceKey(paired = true)
        val prompt = FakePrompt()
        val store = VaultStore(File(noBackup, "vault"))
        val appData = AndroidAppData(context, baseline)
        fun makeVault() = Vault(store, key, prompt, appData, { wallet("stand-in") }, iterations = 1000)
        val vault = makeVault()
        assertTrue(vault.setUp(MAIN, null, DURESS, vault.sessions.generation()) is Vault.SetupResult.Done)
        vault.sessions.close()

        // Replacement must capture the environment now, rather than restore the setup snapshot.
        val replacement = InputEnvironmentBaseline.snapshot("current/Keyboard", "current/Reader")
        current = replacement
        assertTrue(baseline.changed())
        prompt.shown = 0
        val opened = vault.unlock(DURESS, vault.sessions.generation()) as Vault.UnlockResult.Opened
        assertEquals(1, prompt.shown)
        assertEquals("stand-in", opened.session.metadata()!!.name)
        assertTrue(oldData.none { it.exists() })
        assertTrue(baselineFile.isFile)
        vault.sessions.close()

        // Fresh readers after a relaunch find a normal vault and a matching input environment.
        val restarted = makeVault()
        val reloaded = InputEnvironmentBaseline(baselineFile) { current }
        assertEquals(Vault.Status.Ready, restarted.status())
        assertFalse(reloaded.changed())
        prompt.shown = 0
        assertTrue(restarted.unlock(DURESS, restarted.sessions.generation()) is Vault.UnlockResult.Opened)
        assertEquals(1, prompt.shown)
        restarted.sessions.close()
        assertFalse(reloaded.changed())

        current = replacement.copy(keyboard = "later/Keyboard")
        assertTrue(reloaded.changed())
        current = replacement.copy(accessibility = listOf("later/Reader"))
        assertTrue(reloaded.changed())
        current = replacement
        assertFalse(reloaded.changed())
    }
}
