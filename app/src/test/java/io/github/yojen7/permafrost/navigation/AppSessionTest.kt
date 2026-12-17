package io.github.yojen7.permafrost.navigation

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.setUp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppSessionTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val crashes = CrashRule()

    @Test
    fun `start over reports failed cleanup and permits retry`() {
        val t = TestVault(tmp.newFolder())
        runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
        t.sessions.close()
        t.key.lose()
        t.failAppWipe = true
        val session = AppSession(t.vault) { Wallet(t.sessions) }
        assertEquals(Entry(Route.UNSUPPORTED, UnsupportedReason.CLEANUP_FAILED), runBlocking { session.startOver() })
        t.failAppWipe = false
        assertEquals(Entry(Route.SETUP_PASSWORD), runBlocking { session.startOver() })
    }
}
