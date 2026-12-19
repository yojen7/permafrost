package io.github.yojen7.permafrost.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permafrost's one account type is BIP-84 native segwit. The path helpers build and read
 * `m/84'/coin'/account'` on mainnet and testnet, and refuse every other path rather than read it
 * as native segwit.
 */
class DerivationPathsTest {

    @Test
    fun aBip84PathIsBuiltAndReadBack() {
        for (testnet in listOf(false, true)) {
            val path = DerivationPaths.nativeSegwit(account = 7, testnet = testnet)
            assertEquals(if (testnet) "m/84'/1'/7'" else "m/84'/0'/7'", path)
            assertEquals(7, DerivationPaths.getAccountNumber(path))
            assertEquals(testnet, DerivationPaths.isTestnet(path))
            DerivationPaths.requireNativeSegwit(path)
        }
    }

    @Test
    fun theImportNetworkPicksTheCoinType() {
        assertEquals("m/84'/0'/0'", DerivationPaths.forNetwork(testnet = false))
        assertEquals("m/84'/1'/0'", DerivationPaths.forNetwork(testnet = true))
        assertTrue(DerivationPaths.isTestnet("m/84'/1'/0'"))
        assertFalse(DerivationPaths.isTestnet("m/84'/0'/0'"))
    }

    @Test
    fun anotherAccountKeepsTheNetwork() {
        assertEquals("m/84'/1'/3'", DerivationPaths.withAccountNumber("m/84'/1'/0'", 3))
        assertEquals("m/84'/0'/0'", DerivationPaths.withAccountNumber("m/84'/0'/5'", 0))
    }

    @Test
    fun everyOtherPathIsRefused() {
        val refused = listOf(
            "m/44'/0'/0'", "m/49'/0'/0'", "m/86'/0'/0'", "m/352'/0'/0'", "m/48'/0'/0'/2'",
            "m/84'/2'/0'", "m/84'/0'/0'/0/0", "m/84'/0'/0", "m/84h/0h/0h", "84'/0'/0'", "", "multisig/2of3",
            "m/84'/0'/99999999999'",
            // and the other shapes the signing core refuses a scope for (SignWithinAccountTest)
            "m/84/0'/0'", "m/84'/0'", "m/84'/0'/0'/0",
        )
        for (path in refused) {
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.getAccountNumber(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.isTestnet(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.requireNativeSegwit(path) }
            assertThrows(path, IllegalArgumentException::class.java) { DerivationPaths.withAccountNumber(path, 0) }
        }
        assertThrows(IllegalArgumentException::class.java) { DerivationPaths.nativeSegwit(account = -1) }
    }
}
