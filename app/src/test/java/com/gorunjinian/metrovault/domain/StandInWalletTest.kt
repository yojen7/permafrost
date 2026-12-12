package com.gorunjinian.metrovault.domain

import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The wallet a duress unlock shows must look like an ordinary import: the same name every import
 * gets, and what the import wizard records by default. Only its seed differs, a new one nobody knows.
 */
class StandInWalletTest {
    private val bitcoin = BitcoinService()

    @Test
    fun `the stand-in wallet is recorded as an import with the wizard's defaults`() {
        val standIn = WalletCreationManager.standInWallet(bitcoin)!!
        val import = WalletCreationManager.buildWallet(
            bitcoin, WalletCreationManager.IMPORTED_WALLET_NAME, List(11) { "abandon" } + "about",
            DerivationPaths.forNetwork(testnet = false), passphrase = "", accountNumber = 0
        )!!
        assertEquals("Imported Wallet", standIn.metadata.name)
        val same = { m: com.gorunjinian.metrovault.data.model.WalletMetadata ->
            listOf(m.name, m.derivationPath, m.hasPassphrase, m.accounts, m.activeAccountNumber, m.accountNames)
        }
        assertEquals(same(import.metadata), same(standIn.metadata))
        assertEquals(import.keys.label, standIn.keys.label)
        assertEquals(12, standIn.keys.mnemonic.split(" ").size)
        assertTrue(bitcoin.validateMnemonic(standIn.keys.mnemonic.split(" ")))
        assertFalse(standIn.metadata.hasPassphrase)
    }

    @Test
    fun `each stand-in wallet has a new seed`() {
        val a = WalletCreationManager.standInWallet(bitcoin)!!
        val b = WalletCreationManager.standInWallet(bitcoin)!!
        assertNotEquals(a.keys.mnemonic, b.keys.mnemonic)
        assertNotEquals(a.metadata.masterFingerprint, b.metadata.masterFingerprint)
    }
}
