package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.testdata.TestEntropy
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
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
        DerivationPaths.forNetwork(testnet = false), passphrase = passphrase.toCharArray(), accountNumber = 0
    )!!

    /** A session holding [stored], whose read can be the last thing before a lock. */
    private class Session(private val sessions: Sessions, private val stored: StoredWallet) : VaultSession {
        @Volatile
        private var open = true
        /** Locks right after the key is read. */
        var lockAfterRead = false
        /** Locks right after the wallet list (the metadata) is read. */
        var lockAfterList = false
        override val isOpen get() = open
        override fun metadata(): WalletMetadata? = (if (open) stored.metadata else null).also {
            if (lockAfterList) {
                lockAfterList = false
                sessions.close() // MainActivity.onPause -> emergencyWipe, as the passphrase is checked
            }
        }
        override fun entropy(): ByteArray? = (if (open) stored.entropy.copyOf() else null).also {
            if (lockAfterRead) {
                lockAfterRead = false
                sessions.close() // MainActivity.onPause -> emergencyWipe, as the passphrase is checked
            }
        }
        override fun hasWallet() = open
        override fun saveWallet(wallet: StoredWallet) = false
        override fun updateMetadata(metadata: WalletMetadata) = false
        override fun deleteWallet() = false
        override fun checkPassword(password: CharArray) = false
        override suspend fun changePassword(old: CharArray, new: CharArray) = ChangeResult.Failed
        override fun close() {
            open = false
        }
    }

    private fun opened(): Triple<Sessions, Wallet, Session> {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(sessions, stored)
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
