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
 * Which outputs of a PSBT pay the active wallet: one decision, [ownership], made by the review
 * ([classify]) and by the signing gate ([SigningGate]), so an output the review flags is one the gate
 * refuses.
 *
 * `Psbt.verifyOutput` goes first: it rederives the key an output's derivation entry claims, so its
 * `Ours` is proof. Coordinators leave entries off outputs they don't recognize as the wallet's, so an
 * output it doesn't prove ours falls back to the gap scan ([SingleSigSigningScope.place]), which
 * compares the script with the wallet's own and reads nothing else from the PSBT. A `Mismatch` the
 * scan can't place is [PsbtOutputOwnership.ClaimMismatch]; an `Ours` at or past [AddressIndexBound]
 * is [PsbtOutputOwnership.UntrackedIndex]. Both refuse the PSBT ([refusal]).
 */
internal object PsbtOutputClassifier {

    /**
     * Checked against the account key and gap scan the gate uses; null when the key is wiped. Only the
     * account key is derived under the wipe lock. Every output not proven ours is scanned, as one with
     * no entry can still pay the wallet; an output whose check throws is left to the scan (the gate
     * refuses the PSBT then).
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

    /** The scan looks only below [AddressIndexBound], so an output it places is never untracked. */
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

    fun refusal(index: Int, ownership: PsbtOutputOwnership): OutputSigningRefusal? = when (ownership) {
        PsbtOutputOwnership.ClaimMismatch -> OutputSigningRefusal.ClaimMismatch(index)
        is PsbtOutputOwnership.UntrackedIndex -> OutputSigningRefusal.UntrackedIndex(index, ownership.isChange, ownership.index)
        is PsbtOutputOwnership.Ours, PsbtOutputOwnership.External -> null
    }
}
