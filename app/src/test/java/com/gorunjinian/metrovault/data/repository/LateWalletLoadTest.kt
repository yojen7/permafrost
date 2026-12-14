package com.gorunjinian.metrovault.data.repository

import com.gorunjinian.metrovault.core.run.runBlocking
import com.gorunjinian.metrovault.core.storage.ChangeResult
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.core.storage.StoredWallet
import com.gorunjinian.metrovault.testdata.TestEntropy
import com.gorunjinian.metrovault.core.storage.VaultSession
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opening a wallet derives its keys from the session's record, and the session can end meanwhile
 * (every pause locks the app). The lock's listeners empty what Wallet holds; a wallet derived across
 * the lock must not be kept after them, with its keys, for the next session to find, and neither
 * must a wallet list read across it.
 */
class LateWalletLoadTest {

    private val bitcoin = BitcoinService()
    private val stored = WalletCreationManager.buildWallet(
        bitcoin, WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
        DerivationPaths.forNetwork(testnet = false), passphrase = CharArray(0), accountNumber = 0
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
                sessions.close() // MainActivity.onPause -> emergencyWipe, as the wallet loads
            }
        }
        override fun entropy(): ByteArray? = (if (open) stored.entropy.copyOf() else null).also {
            if (lockAfterRead) {
                lockAfterRead = false
                sessions.close() // MainActivity.onPause -> emergencyWipe, as the wallet loads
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
        assertTrue(runBlocking { wallet.loadWalletList() })
        return Triple(sessions, wallet, session)
    }

    @Test
    fun `a wallet whose session ends while it loads is not kept`() {
        val (sessions, wallet, session) = opened()
        session.lockAfterRead = true
        assertFalse(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        assertNull(sessions.current())
        assertNull(wallet.getActiveWalletState())
        assertFalse("no state kept for the wallet", wallet.setActiveWallet(stored.metadata.id))
    }

    @Test
    fun `a wallet list whose session ends while it loads is not kept`() {
        val sessions = Sessions()
        val wallet = Wallet(sessions)
        val session = Session(sessions, stored)
        assertTrue(sessions.open(session, sessions.generation()))
        // The close comes after the list is read and before it is put in place: the close
        // listeners have emptied the list by then, and what is put there after them must go too
        session.lockAfterList = true
        assertFalse(runBlocking { wallet.loadWalletList() })
        assertNull(sessions.current())
        assertTrue("no wallet listed after the session closed", wallet.wallets.value.isEmpty())
    }

    @Test
    fun `with the session open to the end the wallet loads`() {
        val (_, wallet, _) = opened()
        assertTrue(runBlocking { wallet.openWallet(stored.metadata.id, showLoading = false) })
        assertNotNull(wallet.getActiveWalletState())
    }
}
