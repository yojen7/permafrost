package io.github.yojen7.permafrost.domain.service.util

import io.github.yojen7.permafrost.btc.DeterministicWallet
import java.util.Locale

object BitcoinUtils {

    /** [master]'s fingerprint (BIP-32: the first 4 bytes of hash160 of its public key) as 8 hex characters. */
    fun computeFingerprintHex(master: DeterministicWallet.ExtendedPrivateKey): String =
        String.format(Locale.US, "%08x", master.fingerprint())
}
