package com.gorunjinian.metrovault.domain.service.bitcoin

import fr.acinq.bitcoin.DeterministicWallet
import com.gorunjinian.metrovault.domain.bitcoin.carried.Descriptors
import com.gorunjinian.metrovault.domain.bitcoin.carried.ScriptType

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
        val xpub = encodeBip32Public(accountPublicKey, isTestnet)
        return Descriptors.getUnifiedDescriptor(fp, accountPath, xpub, scriptType)
    }

    // The descriptor builder refuses private keys by design (Descriptors), and Permafrost exports none:
    // no xprv, no spending descriptor, no root key. Every encoder here is a public one.

    // Descriptors always carry BIP32-format inner keys (xpub/tpub) regardless of
    // script type — the wrapper (wpkh) conveys the script type.
    private fun encodeBip32Public(key: DeterministicWallet.ExtendedPublicKey, isTestnet: Boolean): String =
        key.encode(if (isTestnet) DeterministicWallet.tpub else DeterministicWallet.xpub)
}
