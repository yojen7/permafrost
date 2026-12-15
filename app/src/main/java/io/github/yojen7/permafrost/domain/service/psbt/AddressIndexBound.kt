package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.domain.service.util.WalletConstants

/**
 * How deep into its receive or change branch an output may sit and still be paid by a transaction
 * Permafrost signs.
 *
 * `Psbt.verifyOutput` (carried from vaultovich) proves an output ours at any unhardened index, up
 * to 2^31 − 1. No wallet or coordinator scans that far (gap limits run from 20 to a few thousand),
 * so change sent that deep would never be found again: a hostile coordinator could hide or ransom
 * the coins. Hardware signers bound the index for this reason.
 *
 * The bound is [WalletConstants.SINGLE_SIG_ADDRESS_GAP], one constant for everything: the review's
 * gap scan looks at the addresses below it, the Addresses screen's "Show More" stops at it, and an
 * output of this wallet at it or beyond is flagged on the review and refuses the PSBT
 * ([PsbtOutputClassifier], [SigningGate]). So the app never shows an address it would refuse to pay.
 */
internal object AddressIndexBound {

    /**
     * Whether [ownership] proves an output ours at an index outside 0 to
     * [WalletConstants.SINGLE_SIG_ADDRESS_GAP] − 1: at the bound or beyond, or below 0, where no
     * address is. `Psbt.verifyOutput` proves none below 0 (`addressPath`), but this bound holds
     * whatever it is given.
     */
    fun isPastLimit(ownership: OutputOwnership): Boolean =
        ownership is OutputOwnership.Ours && ownership.index !in 0L until WalletConstants.SINGLE_SIG_ADDRESS_GAP
}
