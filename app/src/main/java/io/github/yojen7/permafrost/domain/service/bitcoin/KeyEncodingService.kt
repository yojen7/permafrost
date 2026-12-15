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
     * Gets a unified output descriptor for the wallet with multipath syntax: the `<0;1>` step and a
     * wildcard.
     * Compatible with Sparrow, Bitcoin Core, and other modern wallets.
     *
     * @param fingerprint Master fingerprint as hex string
     * @param accountPath Account derivation path (e.g., "m/84'/0'/0'")
     * @param accountPublicKey Account-level extended public key
     * @param scriptType Script type for the wallet
     * @param isTestnet Whether to use testnet key prefixes
     * @return Unified descriptor string with checksum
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
