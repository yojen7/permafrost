package io.github.yojen7.permafrost.navigation

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.setUp
import io.github.yojen7.permafrost.storage.wallet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class AppSessionTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val crashes = CrashRule()

    @Test
    fun `Home closes a wallet whose load is still waiting for entropy`() {
        val t = TestVault(tmp.newFolder())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stored = wallet("held")
        val current = object : VaultSession {
            @Volatile var open = true
            override val isOpen get() = open
            override fun metadata(): WalletMetadata? = if (open) stored.metadata else null
            override fun entropy(): ByteArray? {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return if (open) stored.entropy.copyOf() else null
            }
            override fun hasWallet() = open
            override fun saveWallet(wallet: StoredWallet) = false
            override fun updateMetadata(metadata: WalletMetadata) = false
            override fun deleteWallet() = false
            override fun checkPassword(password: CharArray) = false
            override suspend fun changePassword(old: CharArray, new: CharArray) = ChangeResult.Failed
            override fun close() { open = false }
        }
        t.sessions.open(current, t.sessions.generation())
        val wallet = Wallet(t.sessions)
        val app = AppSession(t.vault) { wallet }
        app.onHomeOpened()
        assertTrue(current.isOpen)
        assertTrue(runBlocking { wallet.loadWalletList() })
        val outcome = AtomicReference<Boolean?>()
        val loading = thread {
            outcome.set(runBlocking { wallet.openWallet(stored.metadata.id) })
        }
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            app.onHomeOpened()
            assertFalse(current.isOpen)
            assertFalse(app.hasOpenSession())
        } finally {
            release.countDown()
            loading.join(10_000)
        }
        assertFalse(loading.isAlive)
        assertEquals(false, outcome.get())
        assertNull(wallet.getActiveWalletState())
    }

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
