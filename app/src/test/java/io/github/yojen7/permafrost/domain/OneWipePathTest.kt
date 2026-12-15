package io.github.yojen7.permafrost.domain

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.checkPassword
import io.github.yojen7.permafrost.storage.setUp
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
    /** The entropy of `abandon` eleven times and `about`: all zero. */
    private val entropy = ByteArray(16)

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
        assertTrue(runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) } is Vault.SetupResult.Done)
        wallet = Wallet(t.sessions)
        val created = runBlocking {
            wallet.createWallet("Imported Wallet", entropy, DerivationPaths.forNetwork(testnet = true), CharArray(0))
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
        val again = runBlocking { wallet.createWallet("Imported Wallet", entropy, DerivationPaths.NATIVE_SEGWIT, CharArray(0)) }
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
        val second = runBlocking { wallet.createWallet("Imported Wallet", entropy, DerivationPaths.NATIVE_SEGWIT, CharArray(0)) }
        assertTrue(second is WalletCreationResult.Error)
    }
}
