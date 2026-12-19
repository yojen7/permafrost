package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.domain.bitcoin.carried.Descriptors
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType

/**
 * Builds the account's public output descriptor, Permafrost's one export. It encodes no private
 * key.
 */
class KeyEncodingService {

    /**
     * The unified output descriptor for the wallet with multipath syntax (the `<0;1>` step and a
     * wildcard) and its checksum; Sparrow and Bitcoin Core read it. [accountPath] is e.g. "m/84'/0'/0'".
     */
    fun getWalletDescriptor(
        fingerprint: String,
        accountPath: String,
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): String {
        val fp = fingerprint.toLongOrNull(16) ?: 0L
        return when (scriptType) {
            ScriptType.P2WPKH -> Descriptors.wpkh(fp, accountPath, accountPublicKey, isTestnet)
        }
    }

    // The descriptor builder takes an extended public key only (Descriptors), and Permafrost
    // exports no private key: no xprv, no spending descriptor, no root key.
}
