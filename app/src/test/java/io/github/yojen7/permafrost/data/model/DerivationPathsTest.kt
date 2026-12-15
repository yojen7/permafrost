package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permafrost's one account type is BIP-84 native segwit. The path helpers build and read
 * `m/84'/coin'/account'` on mainnet and testnet, and refuse every other path rather than read it
 * as native segwit, as they once defaulted to.
 */
class DerivationPathsTest {

    @Test
    fun aBip84PathIsBuiltAndReadBack() {
        for (testnet in listOf(false, true)) {
            val path = DerivationPaths.nativeSegwit(account = 7, testnet = testnet)
            assertEquals(if (testnet) "m/84'/1'/7'" else "m/84'/0'/7'", path)
            assertEquals(7, DerivationPaths.getAccountNumber(path))
            assertEquals(testnet, DerivationPaths.isTestnet(path))
            assertEquals(ScriptType.P2WPKH, DerivationPaths.getScriptType(path))
        }
    }

    @Test
    fun theImportNetworkPicksTheCoinType() {
        assertEquals(DerivationPaths.NATIVE_SEGWIT, DerivationPaths.forNetwork(testnet = false))
        assertEquals(DerivationPaths.NATIVE_SEGWIT_TESTNET, DerivationPaths.forNetwork(testnet = true))
        assertTrue(DerivationPaths.isTestnet(DerivationPaths.NATIVE_SEGWIT_TESTNET))
        assertFalse(DerivationPaths.isTestnet(DerivationPaths.NATIVE_SEGWIT))
    }

    @Test
    fun anotherAccountKeepsTheNetwork() {
        assertEquals("m/84'/1'/3'", DerivationPaths.withAccountNumber(DerivationPaths.NATIVE_SEGWIT_TESTNET, 3))
        assertEquals("m/84'/0'/0'", DerivationPaths.withAccountNumber("m/84'/0'/5'", 0))
    }

    @Test
    fun everyOtherPathIsRefused() {
        val refused = listOf(
            "m/44'/0'/0'", "m/49'/0'/0'", "m/86'/0'/0'", "m/352'/0'/0'", "m/48'/0'/0'/2'",
            "m/84'/2'/0'", "m/84'/0'/0'/0/0", "m/84'/0'/0", "m/84h/0h/0h", "84'/0'/0'", "", "multisig/2of3",
            "m/84'/0'/99999999999'",
        )
        for (path in refused) {
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.getAccountNumber(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.isTestnet(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.getScriptType(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.withAccountNumber(path, 0) }
        }
        assertThrows(IllegalArgumentException::class.java) { DerivationPaths.nativeSegwit(account = -1) }
    }
}
