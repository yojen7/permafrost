package com.gorunjinian.metrovault.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the mapping the "Address Type & Network" screen and `Wallet.changeDerivation` rely on:
 * a stored derivation path resolves to exactly one [AddressFormat], each format maps back to its
 * base path on either network, and the labels users see carry the right prefix.
 */
class AddressFormatTest {

    @Test
    fun `every format round-trips through its base path on both networks`() {
        for (format in AddressFormat.entries) {
            for (testnet in listOf(false, true)) {
                val base = DerivationPaths.baseForFormat(format, testnet)
                assertEquals(format, AddressFormat.fromPath(base))
                assertEquals(testnet, DerivationPaths.isTestnet(base))
                assertEquals(format.purpose, DerivationPaths.getPurpose(base))
            }
        }
    }

    @Test
    fun `account-level paths resolve by purpose regardless of account or coin type`() {
        // Permafrost has no Taproot format: a BIP-86 path falls back like any unknown purpose
        assertEquals(AddressFormat.NATIVE_SEGWIT, AddressFormat.fromPath("m/86'/0'/0'"))
        assertEquals(AddressFormat.NATIVE_SEGWIT, AddressFormat.fromPath("m/84'/1'/9'"))
        assertEquals(AddressFormat.NESTED_SEGWIT, AddressFormat.fromPath("m/49'/0'/2'"))
        assertEquals(AddressFormat.LEGACY, AddressFormat.fromPath("m/44'/1'/0'"))
    }

    @Test
    fun `unknown purpose falls back to native segwit like getScriptType does`() {
        assertEquals(AddressFormat.NATIVE_SEGWIT, AddressFormat.fromPath("m/1000'/0'/0'"))
        assertEquals(AddressFormat.NATIVE_SEGWIT, AddressFormat.fromPath(""))
    }

    @Test
    fun `every format has its path's script type`() {
        for (format in AddressFormat.entries) {
            assertEquals(DerivationPaths.getScriptType(DerivationPaths.baseForFormat(format, false)), format.scriptType)
        }
    }

    @Test
    fun `labels carry the network-specific prefix`() {
        assertEquals("Native SegWit (bc1q…)", AddressFormat.NATIVE_SEGWIT.label(testnet = false))
        assertEquals("Native SegWit (tb1q…)", AddressFormat.NATIVE_SEGWIT.label(testnet = true))
        assertEquals("Nested SegWit (2…)", AddressFormat.NESTED_SEGWIT.label(testnet = true))
        assertEquals("Legacy (1…)", AddressFormat.LEGACY.label(testnet = false))
    }
}
