package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.domain.service.util.WalletConstants

/**
 * How deep into its receive or change branch an output may sit and still be paid. `Psbt.verifyOutput`
 * proves an output ours at any unhardened index, but no wallet scans to 2^31 − 1 (gap limits run from
 * 20 to a few thousand), so change sent that deep would never be found: a hostile coordinator could
 * hide or ransom the coins.
 *
 * The bound, [WalletConstants.SINGLE_SIG_ADDRESS_GAP], is also where the review's gap scan and the
 * Addresses screen stop, so the app never shows an address it would refuse to pay.
 */
internal object AddressIndexBound {

    /** Below 0 counts as past the limit too, whatever `Psbt.verifyOutput` gives. */
    fun isPastLimit(ownership: OutputOwnership): Boolean =
        ownership is OutputOwnership.Ours && ownership.index !in 0L until WalletConstants.SINGLE_SIG_ADDRESS_GAP
}
