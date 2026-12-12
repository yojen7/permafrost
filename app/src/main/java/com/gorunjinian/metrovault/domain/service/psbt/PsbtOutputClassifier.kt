package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressCheckResult
import com.gorunjinian.metrovault.domain.bitcoin.carried.OutputOwnership

/**
 * Decides which outputs of a PSBT pay the active wallet, for the transaction review screen.
 *
 * `Psbt.verifyOutput` (carried from vaultovich) goes first. It rederives the key an output's
 * derivation entry claims from the account xpub we hold and rebuilds the script, so its `Ours` is
 * proof and costs one derivation. It can only judge outputs that carry such an entry, though, and
 * coordinators leave them off outputs they do not recognize as the wallet's, so an output it does
 * not prove ours falls back to the gap-limit address scan, which reads nothing from the PSBT.
 *
 * A `Mismatch` the scan cannot place either becomes [PsbtOutputOwnership.ClaimMismatch]: an entry
 * claims the wallet, but the script pays someone else. An `Ours` past [AddressIndexBound] becomes
 * [PsbtOutputOwnership.UntrackedIndex]: it pays the wallet, where no wallet will look.
 */
internal object PsbtOutputClassifier {

    /**
     * @param outputAddresses the address shown for each output, in output order, as
     *   [PsbtUtils.extractAddressFromOutput] writes it: an address only when it pays exactly the
     *   output's script, so the scan never places bytes that merely look like a wallet script
     * @param verify `Psbt.verifyOutput` against the active wallet's account for one output index,
     *   or null when there is no account to check against (silent-payment wallets)
     * @param scan the gap-limit search for an address in the active wallet, which compares the
     *   address's output script with the wallet's byte for byte, never the address text
     */
    fun classify(
        outputAddresses: List<String>,
        verify: ((Int) -> OutputOwnership)?,
        scan: (String) -> AddressCheckResult?,
    ): List<PsbtOutputOwnership> = outputAddresses.mapIndexed { index, address ->
        val verdict = verify?.let { runCatching { it(index) }.getOrNull() }
        // Ours past the address index bound: shown as a payment, never as change
        if (verdict is OutputOwnership.Ours && AddressIndexBound.isPastLimit(verdict)) {
            return@mapIndexed PsbtOutputOwnership.UntrackedIndex(verdict.isChange, verdict.index)
        }
        if (verdict is OutputOwnership.Ours) {
            return@mapIndexed PsbtOutputOwnership.Ours(verdict.isChange, verdict.index)
        }
        val scanned = scan(address)?.takeIf { it.belongs }
        val scannedIndex = scanned?.index
        when {
            scannedIndex != null -> PsbtOutputOwnership.Ours(scanned.isChange == true, scannedIndex.toLong())
            verdict is OutputOwnership.Mismatch -> PsbtOutputOwnership.ClaimMismatch
            else -> PsbtOutputOwnership.External
        }
    }
}
