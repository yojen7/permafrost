package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.internal.OutputScripts
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.signer.chainHash
import io.github.yojen7.permafrost.btc.BlockHash
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.TxOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A witness program is decided by its bytes, as BIP-141 defines it: `OP_0` or `OP_1`..`OP_16`,
 * then one direct push of 2 to 40 bytes, and nothing else. Three kinds are addresses Permafrost
 * shows and pays: P2WPKH and P2WSH (version 0, 20 and 32 bytes) and P2TR (version 1, exactly 32
 * bytes). Every other one has a BIP-173/BIP-350 encoding too, which reads like an address, but no
 * rule protects its coins: anyone can spend a version 1 program of another length or a program of
 * version 2 to 16, and no one can ever spend a version 0 program that is not 20 or 32 bytes long
 * (BIP-141). Those are shown as non-standard scripts, never as an address, and refused
 * (`OutputAddressRuleTest`). Addresses are still read back for every version and length
 * (`OutputScripts.scriptOf`). A script that is not exactly a witness program never gets one's
 * address. Addresses are BIP-350's test vectors where it has one.
 */
class WitnessProgramOutputTest {

    private val mainnet = chainHash(false)
    private val testnet = chainHash(true)

    private fun networkOf(address: String) = if (address.lowercase().startsWith("bc1")) mainnet else testnet
    private fun bytes(hex: String) = ByteVector(hex).toByteArray()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun shown(script: ByteArray, chainHash: BlockHash = mainnet) =
        PsbtUtils.extractAddressFromOutput(TxOut(Satoshi(1), script), chainHash)

    /** BIP-350's valid segwit addresses and their scripts ("Test vectors for v0-v16 native segregated witness addresses"). */
    private val bip350Valid = listOf(
        "BC1QW508D6QEJXTDG4Y5R3ZARVARY0C5XW7KV8F3T4" to "0014751e76e8199196d454941c45d1b3a323f1433bd6",
        "tb1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3q0sl5k7" to "00201863143c14c5166804bd19203356da136c985678cd4d27a1b8c6329604903262",
        "bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y" to "5128751e76e8199196d454941c45d1b3a323f1433bd6751e76e8199196d454941c45d1b3a323f1433bd6",
        "BC1SW50QGDZ25J" to "6002751e",
        "bc1zw508d6qejxtdg4y5r3zarvaryvaxxpcs" to "5210751e76e8199196d454941c45d1b3a323",
        "tb1qqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesrxh6hy" to "0020000000c4a5cad46221b2a187905e5266362b99d5e91c6ce24d165dab93e86433",
        "tb1pqqqqp399et2xygdj5xreqhjjvcmzhxw4aywxecjdzew6hylgvsesf3hn0c" to "5120000000c4a5cad46221b2a187905e5266362b99d5e91c6ce24d165dab93e86433",
        "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqzk5jj0" to "512079be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798",
    )

    /** BIP-350's invalid segwit addresses. */
    private val bip350Invalid = listOf(
        "tc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq5zuyut", // Invalid human-readable part
        "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqh2y7hd", // Invalid checksum (Bech32 instead of Bech32m)
        "tb1z0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vqglt7rf", // Invalid checksum (Bech32 instead of Bech32m)
        "BC1S0XLXVLHEMJA6C4DQV22UAPCTQUPFHLXM9H8Z3K2E72Q4K9HCZ7VQ54WELL", // Invalid checksum (Bech32 instead of Bech32m)
        "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kemeawh", // Invalid checksum (Bech32m instead of Bech32)
        "tb1q0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq24jc47", // Invalid checksum (Bech32m instead of Bech32)
        "bc1p38j9r5y49hruaue7wxjce0updqjuyyx0kh56v8s25huc6995vvpql3jow4", // Invalid character in checksum
        "BC130XLXVLHEMJA6C4DQV22UAPCTQUPFHLXM9H8Z3K2E72Q4K9HCZ7VQ7ZWS8R", // Invalid witness version
        "bc1pw5dgrnzv", // Invalid program length (1 byte)
        "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7v8n0nx0muaewav253zgeav", // Invalid program length (41 bytes)
        "BC1QR508D6QEJXTDG4Y5R3ZARVARYV98GJ9P", // Invalid program length for witness version 0 (per BIP141)
        "tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vq47Zagq", // Mixed case
        "bc1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7v07qwwzcrf", // zero padding of more than 4 bits
        "tb1p0xlxvlhemja6c4dqv22uapctqupfhlxm9h8z3k2e72q4k9hcz7vpggkg4j", // Non-zero padding in 8-to-5 conversion
        "bc1gmk9yu", // Empty data section
    )

    /**
     * Witness programs of versions and lengths no soft fork defines. The first two are BIP-350
     * vectors; the other two were computed with a BIP-350 encoder that reproduces all of them.
     */
    private val undefined = listOf(
        "bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kw508d6qejxtdg4y5r3zarvary0c5xw7kt5nd6y" to
            "5128751e76e8199196d454941c45d1b3a323f1433bd6751e76e8199196d454941c45d1b3a323f1433bd6", // v1, 40 bytes
        "bc1sw50qgdz25j" to "6002751e", // v16, 2 bytes
        "bc1pw508d6qejxtdg4y5r3zarvary0c5xw7kj9wkru" to "5114751e76e8199196d454941c45d1b3a323f1433bd6", // v1, 20 bytes
        "bc1zpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyys9r6a40" to "5220" + "09".repeat(32), // v2, 32 bytes
    )
    private val v1Of40 = bytes(undefined[0].second)
    private val v16Of2 = bytes(undefined[1].second)

    @Test
    fun aBip350AddressIsShownForItsScriptOnlyWhenItIsOneOfTheAddressTypes() {
        var addresses = 0
        for ((address, script) in bip350Valid) {
            // P2WPKH, P2WSH and P2TR: version 0 with 20 or 32 bytes, version 1 with 32
            val isAnAddressType = script.startsWith("0014") || script.startsWith("0020") || script.startsWith("5120")
            val expected = if (isAnAddressType) address.lowercase() else "Non-standard script: $script"
            assertEquals(script, expected, shown(bytes(script), networkOf(address)))
            if (isAnAddressType) addresses++
        }
        assertEquals(5, addresses)
    }

    @Test
    fun everyBip350AddressReadsBackToItsScriptOnItsNetworkOnly() {
        for ((address, script) in bip350Valid) {
            assertEquals(address, ByteVector(script), OutputScripts.scriptOf(address, networkOf(address)))
            assertNull(address, OutputScripts.scriptOf(address, if (networkOf(address) == mainnet) testnet else mainnet))
        }
        for (address in bip350Invalid) {
            assertNull(address, OutputScripts.scriptOf(address, mainnet))
            assertNull(address, OutputScripts.scriptOf(address, testnet))
        }
    }

    @Test
    fun undefinedWitnessProgramsAreNeverShownWithTheirAddress() {
        for ((address, script) in undefined) {
            assertEquals(address, "Non-standard script: $script", shown(bytes(script)))
            assertNull(address, OutputScripts.addressOf(ByteVector(script), mainnet))
            // The address still reads back to the script: it is a valid encoding, of no address type
            assertEquals(address, ByteVector(script), OutputScripts.scriptOf(address, mainnet))
        }
    }

    @Test
    fun aScriptThatIsNotExactlyAWitnessProgramHasNoAddress() {
        val p2tr = bytes(bip350Valid.last().second)
        for ((label, script) in listOf(
            "v1, 40 bytes, OP_PUSHDATA1" to widenPush(v1Of40, 1),
            "v16, 2 bytes, OP_PUSHDATA1" to widenPush(v16Of2, 1),
            "v1, 40 bytes, and a trailing byte" to v1Of40 + byteArrayOf(0x00),
            "v16, 2 bytes, and a trailing byte" to v16Of2 + byteArrayOf(0x51),
            "P2TR and a trailing byte" to p2tr + byteArrayOf(0x51),
            "OP_1NEGATE version, 2 bytes" to byteArrayOf(0x4f) + v16Of2.copyOfRange(1, v16Of2.size),
            "OP_1NEGATE version, 32 bytes" to byteArrayOf(0x4f) + p2tr.copyOfRange(1, p2tr.size),
        )) {
            val asShown = shown(script)
            assertTrue(
                "$label: shown as '$asShown'",
                asShown == "Unknown" || asShown == "Non-standard script: ${script.hex()}"
            )
            assertNull(label, OutputScripts.addressOf(ByteVector(script), mainnet))
        }
    }
}
