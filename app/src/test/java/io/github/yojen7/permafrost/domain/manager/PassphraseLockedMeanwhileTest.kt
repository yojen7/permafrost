package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.storage.LockingSession
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.testdata.TestEntropy
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A passphrase is checked off the main thread, and the app can lock meanwhile (every pause does).
 * The lock clears the session seeds, and a seed derived across it is not kept; the entry then says
 * so, rather than being reported as set. Through `Wallet.setSessionPassphrase`, as the prompt calls
 * it. A made-up passphrase on the test mnemonic: test data only.
 */
class PassphraseLockedMeanwhileTest {

    private val passphrase = "made-up passphrase"
    private val stored = WalletCreationManager.buildWallet(
        BitcoinService(), WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
        DerivationPaths.forNetwork(testnet = false), passphrase = passphrase.toCharArray(), highestAccount = 0
    )!!

    private fun opened(): Triple<Sessions, Wallet, LockingSession> {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = LockingSession(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        return Triple(sessions, wallet, session)
    }

    @Test
    fun aPassphraseCheckedAcrossALockIsRefused() {
        val (sessions, wallet, session) = opened()
        assertTrue(wallet.needsPassphraseInput(stored.metadata.id))
        session.lockAfterRead = true
        assertEquals(
            PassphraseManager.LOCKED_MEANWHILE,
            runBlocking { wallet.setSessionPassphrase(stored.metadata.id, passphrase.toCharArray()) }
        )
        assertNull(sessions.current())
    }

    @Test
    fun withTheSessionOpenToTheEndItIsKept() {
        val (_, wallet, _) = opened()
        assertNull(runBlocking { wallet.setSessionPassphrase(stored.metadata.id, passphrase.toCharArray()) })
        assertFalse("the seed is kept", wallet.needsPassphraseInput(stored.metadata.id))
    }
}
