package io.github.yojen7.permafrost.domain.service.util

import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.BlockHash
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.PublicKey
import java.util.Locale

object BitcoinUtils {

    /**
     * [satoshis] as Permafrost writes an amount in sats, in English (US) whatever the phone's
     * region: with a comma between thousands, "1,234,567 sats", and "1 sat" for one.
     */
    fun formatSats(satoshis: Long): String =
        if (satoshis == 1L) "1 sat" else String.format(Locale.US, "%,d sats", satoshis)

    fun getChainHash(isTestnet: Boolean): BlockHash {
        return if (isTestnet) Block.Testnet4GenesisBlock.hash else Block.LivenetGenesisBlock.hash
    }

    /** The master key fingerprint as 8 hex characters: the first 4 bytes of hash160(public key). */
    fun computeFingerprintHex(publicKey: PublicKey): String {
        val hash160 = Crypto.hash160(publicKey.value.toByteArray())
        return hash160.take(4).joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    /** The same fingerprint as an unsigned Long (big-endian), for BIP-174 PSBT matching. */
    fun computeFingerprintLong(publicKey: PublicKey): Long {
        val hash160 = Crypto.hash160(publicKey.value.toByteArray())
        return ((hash160[0].toLong() and 0xFF) shl 24) or
               ((hash160[1].toLong() and 0xFF) shl 16) or
               ((hash160[2].toLong() and 0xFF) shl 8) or
               (hash160[3].toLong() and 0xFF)
    }

    /**
     * Parses a BIP32 path such as "m/44'/0'/0'" or "m/44h/0h/0h" into indices, the hardened flag applied.
     * @throws IllegalArgumentException if the format is invalid
     */
    fun parseDerivationPath(pathString: String): List<Long> {
        val pathRegex = Regex("""^m(/\d+['h]?)+$""")
        require(pathString.matches(pathRegex)) {
            "Invalid derivation path format: $pathString. Expected format: m/44'/0'/0'"
        }

        val path = pathString.removePrefix("m/").split("/")
        return path.map { segment ->
            val isHardened = segment.endsWith("'") || segment.endsWith("h")
            val indexStr = segment.removeSuffix("'").removeSuffix("h")

            val index = indexStr.toLongOrNull()
                ?: throw IllegalArgumentException("Invalid path index: $segment")

            // Validate index range (BIP32 allows 0 to 2^31-1)
            require(index in 0..2147483647L) {
                "Path index out of range: $index"
            }

            if (isHardened) DeterministicWallet.hardened(index) else index
        }
    }
}
