package com.gorunjinian.metrovault.domain

import com.gorunjinian.metrovault.core.run.runBlocking
import com.gorunjinian.metrovault.core.storage.Vault
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.storage.MAIN
import com.gorunjinian.metrovault.storage.TestVault
import com.gorunjinian.metrovault.storage.checkPassword
import com.gorunjinian.metrovault.storage.setUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The vault holds one seed and has one way to empty it, Delete All Wallets. Deleting from Wallet
 * Details crashed the app: the screen was composed once more after the wallet had gone, and read
 * the network from an empty derivation path (IllegalArgumentException in DerivationPaths.parse).
 * Whatever takes the wallet away (the delete, a lock), the open wallet's queries answer "none".
 */
class OneWipePathTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault
    private lateinit var wallet: Wallet
    private val mnemonic = List(11) { "abandon" } + "about"

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
        assertTrue(runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) } is Vault.SetupResult.Done)
        wallet = Wallet(t.sessions)
        val created = runBlocking {
            wallet.createWallet("Imported Wallet", mnemonic, DerivationPaths.forNetwork(testnet = true))
        }
        assertTrue(created is WalletCreationResult.Success)
        val id = (created as WalletCreationResult.Success).metadata.id
        assertTrue(runBlocking { wallet.openWallet(id, showLoading = false) })
        assertTrue(wallet.isActiveWalletTestnet())
    }

    private fun assertNoOpenWallet() {
        assertNull(wallet.getActiveWalletId())
        assertFalse(wallet.isActiveWalletTestnet())
        assertEquals("", wallet.getActiveWalletDerivationPath())
        assertNull(wallet.getActiveDerivationPath())
        assertNull(wallet.getMasterFingerprint())
        assertEquals("No Wallet", wallet.getActiveWalletName())
    }

    @Test
    fun `after Delete All Wallets the open wallet's queries answer none, and nothing throws`() {
        assertTrue(runBlocking { wallet.deleteVaultWallet() })
        assertTrue(wallet.wallets.value.isEmpty())
        assertFalse(t.sessions.current()!!.hasWallet())
        assertNoOpenWallet()
        // The vault and its password stay, and it takes a wallet again
        assertTrue(t.sessions.current()!!.checkPassword(MAIN))
        val again = runBlocking { wallet.createWallet("Imported Wallet", mnemonic, DerivationPaths.NATIVE_SEGWIT) }
        assertTrue(again is WalletCreationResult.Success)
    }

    @Test
    fun `after a lock the open wallet's queries answer none, and nothing throws`() {
        wallet.emergencyWipe()
        assertTrue(wallet.wallets.value.isEmpty())
        assertNoOpenWallet()
    }

    @Test
    fun `a vault with a wallet refuses a second one`() {
        val second = runBlocking { wallet.createWallet("Imported Wallet", mnemonic, DerivationPaths.NATIVE_SEGWIT) }
        assertTrue(second is WalletCreationResult.Error)
    }
}
