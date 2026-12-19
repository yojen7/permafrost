package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.internal.AddressCheckResult
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.signer.internal.OutputScripts
import io.github.yojen7.permafrost.signer.internal.findScripts
import io.github.yojen7.permafrost.signer.chainHash
import io.github.yojen7.permafrost.signer.WalletConstants
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * Test code only: where [address], as text, is among the wallet's first [scanRange] receive or
 * change addresses, or null. The app asks this of output scripts and never of text
 * (`findScripts`); it was the app's own function until nothing but tests called it.
 *
 * Compared as output scripts: [address] is decoded on the wallet's network and its script is
 * matched byte for byte against the wallet's. A string that is not a valid address there belongs
 * to no wallet. Comparing the text would be wrong for Base58, which is case-sensitive: a string
 * that differs from one of ours only in case is another address.
 */
internal fun AddressService.checkAddressBelongsToWallet(
    address: String,
    accountPublicKey: DeterministicWallet.ExtendedPublicKey,
    isTestnet: Boolean = false,
    scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP,
): AddressCheckResult? = try {
    OutputScripts.scriptOf(address, chainHash(isTestnet))?.let { findScripts(setOf(it), accountPublicKey, scanRange)[it] }
} catch (_: Exception) {
    null
}
