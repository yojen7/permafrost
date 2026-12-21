package io.github.yojen7.permafrost.feature.auth

import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.ui.ResStrings
import io.github.yojen7.permafrost.navigation.Entry
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.entryFor
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.setUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

/**
 * The two states whose screen tries again, each reached as the app reaches it, at startup: a wipe
 * cut short, and a vault file that couldn't be looked up. Each has its own title, text and action;
 * only the first speaks of erasing. (The screen itself is checked on the emulator.)
 */
class RetryScreensTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** The title, text and action of the screen [status] leads to, in English. */
    private fun page(status: Vault.Status): List<String> {
        val entry = entryFor(status)
        assertEquals(Route.UNSUPPORTED, entry.route)
        val reason = checkNotNull(entry.reason)
        val (title, action) = checkNotNull(retryLabels(reason))
        return listOf(title, unsupportedReasonText(reason), action).map { id ->
            ResStrings[R.string::class.java.fields.single { it.getInt(null) == id }.name]
        }
    }

    @Test
    fun `a vault file that couldn't be looked up and a wipe cut short each have their own screen`() {
        // Every lookup of the file fails: the key stays, and nothing was erased
        val unchecked = TestVault(tmp.newFolder()).apply {
            key.create()
            Files.createSymbolicLink(file.toPath(), file.toPath())
        }
        assertEquals(
            listOf(
                "Couldn't check the stored wallet",
                "Permafrost couldn't check its stored wallet. Nothing was erased. Tap Retry to check again.",
                "Retry",
            ),
            page(runBlocking { unchecked.vault.recover() }),
        )

        // A Start over whose app data couldn't be cleared, and still can't be
        val cut = TestVault(tmp.newFolder())
        assertTrue(runBlocking { cut.vault.setUp(MAIN, null, null, cut.sessions.generation()) } is Vault.SetupResult.Done)
        cut.sessions.close()
        cut.key.lose()
        cut.failAppWipe = true
        assertFalse(runBlocking { cut.vault.startOver() })
        assertEquals(
            listOf(
                "Cleanup incomplete",
                "Permafrost couldn't finish erasing its stored data. Tap Retry cleanup.",
                "Retry cleanup",
            ),
            page(runBlocking { cut.vault.recover() }),
        )
    }

    @Test
    fun `coming back to the app keeps the screen while the lookup still fails, and goes to setup once the file is known absent`() {
        val t = TestVault(tmp.newFolder())
        Files.createSymbolicLink(t.file.toPath(), t.file.toPath())
        // A resume after a pause, a lock, or an unlock that found no file goes where the status says
        assertEquals(page(runBlocking { t.vault.recover() }), page(t.vault.status()))
        Files.delete(t.file.toPath())
        assertEquals(Entry(Route.SETUP_PASSWORD), entryFor(t.vault.status()))
    }
}
