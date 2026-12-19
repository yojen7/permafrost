package io.github.yojen7.permafrost.data.repository

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.storage.LockingSession
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.testdata.TestEntropy
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.PassphraseManager
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Opening a wallet derives its keys from the session's record, and the session can end meanwhile
 * (every pause locks the app). The lock's listeners empty what Wallet holds; a wallet derived across
 * the lock must not be kept after them, with its keys, for the next session to find, and neither
 * must a wallet list read across it.
 */
class LateWalletLoadTest {

    @get:Rule
    val crashes = CrashRule()

    private val bitcoin = BitcoinService()
    private val stored = WalletCreationManager.buildWallet(
        bitcoin, WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
        DerivationPaths.forNetwork(testnet = false), passphrase = CharArray(0), accountNumber = 0
    )!!

    private fun opened(): Triple<Sessions, Wallet, LockingSession> {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = LockingSession(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        assertTrue(runBlocking { wallet.loadWalletList() })
        return Triple(sessions, wallet, session)
    }

    @Test
    fun `a wallet whose session ends while it loads is not kept`() {
        val sessions = Sessions()
        val session = LockingSession(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        val states = ConcurrentHashMap<String, WalletState>()
        val repo = WalletRepository(sessions, bitcoin, PassphraseManager(sessions, bitcoin), states, WalletListStore())
        session.lockAfterRead = true
        assertFalse(runBlocking { repo.loadWalletFull(stored.metadata.id) }.first)
        assertNull(sessions.current())
        assertTrue("no state kept for the wallet", states.isEmpty())
    }

    @Test
    fun `a wallet list whose session ends while it loads is not kept`() {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = LockingSession(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        // The close comes after the list is read and before it is put in place: the close
        // listeners have emptied the list by then, and what is put there after them must go too
        session.lockAfterList = true
        assertFalse(runBlocking { wallet.loadWalletList() })
        assertNull(sessions.current())
        assertTrue("no wallet listed after the session closed", wallet.wallets.value.isEmpty())
    }

    @Test
    fun `first Home permits loading but returning closes the session even after unloading`() {
        val (sessions, wallet, session) = opened()
        sessions.closeAfterWalletUse()
        assertTrue(session.isOpen)
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        wallet.unloadWallet(stored.metadata.id)
        sessions.closeAfterWalletUse()
        assertFalse(session.isOpen)
        assertNull(wallet.getActiveWalletState())
        assertFalse(runBlocking { wallet.openWallet(stored.metadata.id) })
        val replacement = LockingSession(sessions, stored)
        assertTrue(sessions.open(replacement, sessions.generation()))
        sessions.closeAfterWalletUse()
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        sessions.closeAfterWalletUse()
        assertNull(wallet.getActiveWalletState())
        assertNull(sessions.current())
    }

    @Test
    fun `address generation sees no keys if a lock wipes a still-listed wallet`() {
        val (sessions, wallet, _) = opened()
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        assertTrue(wallet.generateAddresses(1)!!.isNotEmpty())
        // unload wipes each state before clearing the map.
        val state = wallet.getActiveWalletState()!!
        state.wipe()
        assertNull(state.key().withMaster { it })
        assertNull(state.getAccountPublicKey())
        assertNull(wallet.generateAddresses(1))
        sessions.close()
    }

    @Test
    fun `with the session open to the end the wallet loads`() {
        val (_, wallet, _) = opened()
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id) })
        assertNotNull(wallet.getActiveWalletState())
    }

    @Test
    fun `a lock after loadWalletFull finishes but before openWallet resumes discards the load`() {
        val (_, wallet, _) = opened()
        val loop = TestLoop()
        var openedResult: Boolean? = null
        Scope(loop).launch {
            openedResult = wallet.openWallet(stored.metadata.id)
        }
        // Starts openWallet and dispatches loadWalletFull to Dispatch.background
        loop.runUntilIdle()
        // Wait until loadWalletFull finishes on the pool and posts openWallet's resumption to loop
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (loop.readyCount == 0 && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue("loadWalletFull finished and queued resumption", loop.readyCount > 0)

        // onPause calls lock before openWallet resumes on main
        wallet.lock()
        loop.runUntilIdle()

        assertFalse("interrupted load must be discarded, not reported as open", openedResult!!)
        assertNull(wallet.getActiveWalletId())
        assertNull(wallet.getActiveWalletState())
    }

    @Test
    fun `a displaced WalletState in loadWalletFull has its master key zeroed`() {
        val sessions = Sessions()
        val session = LockingSession(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        val states = ConcurrentHashMap<String, WalletState>()
        val list = WalletListStore()
        val repo = WalletRepository(sessions, bitcoin, PassphraseManager(sessions, bitcoin), states, list)

        val first = runBlocking { repo.loadWalletFull(stored.metadata.id) }
        assertTrue(first.first)
        val firstKey = first.second!!.key().withMaster { it }!!

        // A second load for the same id replaces the entry and must wipe the displaced state's key
        val second = runBlocking { repo.loadWalletFull(stored.metadata.id) }
        assertTrue(second.first)
        assertTrue(firstKey.secretkeybytes.toByteArray().all { it == 0.toByte() })
        assertTrue(firstKey.chaincode.toByteArray().all { it == 0.toByte() })
    }
}
