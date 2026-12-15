package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressCheckResult
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.domain.service.bitcoin.OutputScripts
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.domain.service.util.WalletConstants
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * Test code only: whether [address], as text, is one of the wallet's first [scanRange] receive or
 * change addresses. The app asks this of output scripts and never of text
 * (`AddressService.findScripts`); it was the app's own function until nothing but tests called it.
 *
 * Compared as output scripts: [address] is decoded on the wallet's network and its script is
 * matched byte for byte against the wallet's. A string that is not a valid address there belongs
 * to no wallet. Comparing the text would be wrong for Base58, which is case-sensitive: a string
 * that differs from one of ours only in case is another address.
 */
internal fun AddressService.checkAddressBelongsToWallet(
    address: String,
    accountPublicKey: DeterministicWallet.ExtendedPublicKey,
    scriptType: ScriptType,
    isTestnet: Boolean = false,
    scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP,
): AddressCheckResult? = try {
    val script = OutputScripts.scriptOf(address, BitcoinUtils.getChainHash(isTestnet))
    val found = script?.let { findScripts(setOf(it), accountPublicKey, scriptType, scanRange)[it] }
    found ?: AddressCheckResult(false, null, null, null)
} catch (_: Exception) {
    null
}
