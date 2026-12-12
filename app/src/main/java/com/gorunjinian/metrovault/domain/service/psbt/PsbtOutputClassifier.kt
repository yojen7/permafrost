package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.OutputSigningRefusal
import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressCheckResult
import com.gorunjinian.metrovault.domain.bitcoin.carried.OutputOwnership

/**
 * Decides which outputs of a PSBT pay the active wallet, for the transaction review screen, and
 * which of them stop signing, for the signing gate ([SigningGate]): one decision, [ownership], made
 * by both, so an output the review flags is an output the gate refuses, and no other.
 *
 * `Psbt.verifyOutput` (carried from vaultovich) goes first. It rederives the key an output's
 * derivation entry claims from the account xpub we hold and rebuilds the script, so its `Ours` is
 * proof and costs one derivation. It can only judge outputs that carry such an entry, though, and
 * coordinators leave them off outputs they do not recognize as the wallet's, so an output it does
 * not prove ours falls back to the gap-limit address scan, which reads nothing from the PSBT.
 *
 * A `Mismatch` the scan cannot place either becomes [PsbtOutputOwnership.ClaimMismatch]: an entry
 * claims the wallet, but the script pays someone else. An `Ours` at or past [AddressIndexBound]
 * becomes [PsbtOutputOwnership.UntrackedIndex]: it pays the wallet, where no wallet will look. Both
 * refuse the PSBT ([refusal]).
 */
internal object PsbtOutputClassifier {

    /**
     * @param outputAddresses the address shown for each output, in output order, as
     *   [PsbtUtils.extractAddressFromOutput] writes it: an address only when it pays exactly the
     *   output's script, so the scan never places bytes that merely look like a wallet script
     * @param verify `Psbt.verifyOutput` against the active wallet's account for one output index,
     *   or null when there is no account to check against
     * @param scan the gap-limit search for an address in the active wallet, which compares the
     *   address's output script with the wallet's byte for byte, never the address text
     */
    fun classify(
        outputAddresses: List<String>,
        verify: ((Int) -> OutputOwnership)?,
        scan: (String) -> AddressCheckResult?,
    ): List<PsbtOutputOwnership> = outputAddresses.mapIndexed { index, address ->
        ownership(verify?.let { runCatching { it(index) }.getOrNull() }) { scan(address) }
    }

    /**
     * What one output is, from [proof], `Psbt.verifyOutput`'s verdict on it (null when there is
     * none), and [scan], the gap scan's search for its script among the wallet's addresses, which is
     * asked only when [proof] does not prove the output ours.
     *
     * The scan looks at the first `WalletConstants.SINGLE_SIG_ADDRESS_GAP` addresses of each branch,
     * the indices below [AddressIndexBound], so an output it places is never untracked.
     */
    fun ownership(proof: OutputOwnership?, scan: () -> AddressCheckResult?): PsbtOutputOwnership {
        if (proof is OutputOwnership.Ours) {
            // Ours past the address index bound: shown as a payment, never as change
            return if (AddressIndexBound.isPastLimit(proof)) {
                PsbtOutputOwnership.UntrackedIndex(proof.isChange, proof.index)
            } else {
                PsbtOutputOwnership.Ours(proof.isChange, proof.index)
            }
        }
        val scanned = scan()?.takeIf { it.belongs }
        val scannedIndex = scanned?.index
        return when {
            scannedIndex != null -> PsbtOutputOwnership.Ours(scanned.isChange == true, scannedIndex.toLong())
            proof is OutputOwnership.Mismatch -> PsbtOutputOwnership.ClaimMismatch
            else -> PsbtOutputOwnership.External
        }
    }

    /** Why output [index], found to be [ownership], stops signing; null when it doesn't. */
    fun refusal(index: Int, ownership: PsbtOutputOwnership): OutputSigningRefusal? = when (ownership) {
        PsbtOutputOwnership.ClaimMismatch -> OutputSigningRefusal.ClaimMismatch(index)
        is PsbtOutputOwnership.UntrackedIndex -> OutputSigningRefusal.UntrackedIndex(index, ownership.isChange, ownership.index)
        is PsbtOutputOwnership.Ours, PsbtOutputOwnership.External -> null
    }
}
