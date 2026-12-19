package io.github.yojen7.permafrost.domain.service.util

import io.github.yojen7.permafrost.btc.DeterministicWallet
import java.util.Locale

object BitcoinUtils {

    /** [master]'s fingerprint (BIP-32: the first 4 bytes of hash160 of its public key) as 8 hex characters. */
    fun computeFingerprintHex(master: DeterministicWallet.ExtendedPrivateKey): String =
        String.format(Locale.US, "%08x", master.fingerprint())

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
