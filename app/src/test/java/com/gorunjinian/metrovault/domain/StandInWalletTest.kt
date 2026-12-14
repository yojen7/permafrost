package com.gorunjinian.metrovault.domain

import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.testdata.TestEntropy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
            bitcoin, WalletCreationManager.IMPORTED_WALLET_NAME, TestEntropy.of(TestEntropy.ABANDON_ABOUT),
            DerivationPaths.forNetwork(testnet = false), passphrase = CharArray(0), accountNumber = 0
        )!!
        assertEquals("Imported Wallet", standIn.metadata.name)
        val same = { m: com.gorunjinian.metrovault.data.model.WalletMetadata ->
            listOf(m.name, m.derivationPath, m.hasPassphrase, m.accounts, m.activeAccountNumber)
        }
        assertEquals(same(import.metadata), same(standIn.metadata))
        assertEquals(import.metadata.keyIds, standIn.metadata.keyIds)
        // 12 words' entropy
        assertEquals(16, standIn.entropy.size)
        assertEquals(import.entropy.size, standIn.entropy.size)
        assertFalse(standIn.metadata.hasPassphrase)
    }

    @Test
    fun `each stand-in wallet has a new seed`() {
        val a = WalletCreationManager.standInWallet(bitcoin)!!
        val b = WalletCreationManager.standInWallet(bitcoin)!!
        assertFalse(a.entropy.contentEquals(b.entropy))
        assertNotEquals(a.metadata.masterFingerprint, b.metadata.masterFingerprint)
    }
}
