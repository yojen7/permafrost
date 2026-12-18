package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressCheckResult
import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.domain.bitcoin.carried.verifyOutput
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.psbt.Psbt

/**
 * Decides which outputs of a PSBT pay the active wallet, for the transaction review screen
 * ([classify]), and which of them stop signing, for the signing gate ([SigningGate]): one decision,
 * [ownership], made by both, so an output the review flags is an output the gate refuses. The gate
 * refuses one more kind, which the review shows with no address: an output that is not one of the
 * five address types ([OutputAddressRule]).
 *
 * `Psbt.verifyOutput` (carried from vaultovich) goes first. It rederives the key an output's
 * derivation entry claims from the account key and rebuilds the script, so its `Ours` is proof and
 * costs one derivation. It can only judge outputs that carry such an entry, though, and
 * coordinators leave them off outputs they do not recognize as the wallet's, so an output it does
 * not prove ours falls back to the gap scan ([SingleSigSigningScope.place]), which compares the
 * output's script with the wallet's own and reads nothing else from the PSBT.
 *
 * A `Mismatch` the scan cannot place either becomes [PsbtOutputOwnership.ClaimMismatch]: an entry
 * claims the wallet, but the script pays someone else. An `Ours` at or past [AddressIndexBound]
 * becomes [PsbtOutputOwnership.UntrackedIndex]: it pays the wallet, where no wallet will look. Both
 * refuse the PSBT ([refusal]).
 */
internal object PsbtOutputClassifier {

    /**
     * Every output of [psbt], in output order, as the review shows it, for the open wallet whose
     * key is [key] and whose signing scope is [scope]: the two the signing gate is given
     * (`SigningGate.check`). So the review checks each output against the account key the gate
     * derives ([SingleSigSigningScope.account]), and places it with the gate's scan
     * ([SingleSigSigningScope.place]). Null when the key is wiped: nothing can be checked then.
     *
     * Only the account key is derived under the key's wipe lock; the scan runs outside it.
     *
     * The scan runs once, for all the outputs `Psbt.verifyOutput` does not prove ours: an output
     * with no entry of this seed can still pay the wallet, and the review shows which address. The
     * gate scans only those whose entry is false, the only ones whose refusal depends on it. An
     * output whose check throws is left to the scan (the gate refuses the PSBT then).
     *
     * No Android and no wallet state: `Wallet.classifyPsbtOutputs` calls it with the open wallet's
     * keys, and the tests call it as it does.
     */
    fun classify(
        psbt: Psbt,
        key: WalletKey,
        scope: SingleSigSigningScope,
    ): List<PsbtOutputOwnership>? {
        val account = key.withMaster { master -> scope.account(master, BitcoinUtils.computeFingerprintLong(master.publicKey)) }
            ?: return null
        return classifyScripts(
            psbt.global.tx.txOut.map { it.publicKeyScript },
            { index -> psbt.verifyOutput(index, account) },
            { unproven -> scope.place(unproven, account) },
        )
    }

    /**
     * [classify]'s work on the outputs' [scripts], in output order: [verify] is `Psbt.verifyOutput`
     * against the account for one output index, and [place] the gap scan, which is given every
     * script [verify] does not prove ours, at once, and only when there is one.
     */
    fun classifyScripts(
        scripts: List<ByteVector>,
        verify: (Int) -> OutputOwnership,
        place: (Set<ByteVector>) -> Map<ByteVector, AddressCheckResult>,
    ): List<PsbtOutputOwnership> {
        val proofs = scripts.indices.map { index -> runCatching { verify(index) }.getOrNull() }
        val unproven = scripts.filterIndexed { index, _ -> proofs[index] !is OutputOwnership.Ours }.toSet()
        val placed = if (unproven.isEmpty()) emptyMap() else place(unproven)
        return proofs.mapIndexed { index, proof -> ownership(proof) { placed[scripts[index]] } }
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
