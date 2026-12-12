package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.PrivateKey
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.SigHash
import com.gorunjinian.vaultovich.utils.Either

/**
 * Whether the open wallet signs a PSBT: own coins only, all or nothing. Every input must be a coin
 * of this wallet ([SingleSigSigningScope.signingKey]), and every one is signed; otherwise nothing
 * is, and the reason is shown.
 *
 * Everything that refuses a PSBT before signing is decided here, once, in this order:
 * 1. silent-payment fields ([SilentPaymentFieldGate]);
 * 2. the shape of a message-signing request ([MessageSigningShape]);
 * 3. an input that isn't native segwit (P2WPKH) ([PsbtAnalyzer.unsupportedInputRefusal]);
 * 4. keys of this seed for the other network ([networkRefusal]);
 * 5. each input: already finalized, not a coin of this wallet, or a sighash type other than
 *    SIGHASH_ALL;
 * 6. a transaction that can never be valid ([TransactionValidity]);
 * 7. a transaction of several inputs without every previous transaction ([FeeVerification]).
 *
 * The review asks it before it offers Sign, and [PsbtSigner] asks it again before it signs, so the
 * two can't disagree.
 */
internal object SigningGate {

    /**
     * The key that signs each input of [psbt], in input order, or why the PSBT is not signed.
     * [master] is the open wallet's master key, [isTestnet] its network, and [scope] what it signs.
     */
    fun check(
        psbt: Psbt,
        master: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): Either<SigningRefusal, List<PrivateKey>> {
        SilentPaymentFieldGate.refusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }
        if (MessageSigningShape.matches(psbt)) return Either.Left(SigningRefusal(MessageSigningShape.REFUSAL))
        PsbtAnalyzer.unsupportedInputRefusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }
        val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
        networkRefusal(psbt, fingerprint, isTestnet)?.let { return Either.Left(SigningRefusal(it)) }

        val keys = psbt.inputs.mapIndexed { index, input -> inputKey(index, input, master, fingerprint, scope) }
        val refused = keys.mapNotNull { it.left }
        if (refused.isNotEmpty()) return Either.Left(SigningRefusal.of(refused))

        // No signature for a transaction that can never be valid; that is the reason to give,
        // before any missing previous transaction
        TransactionValidity.invalidReason(psbt)?.let { reason ->
            return Either.Left(SigningRefusal.of(psbt.inputs.indices.map { InputSigningRefusal.Other(it, reason) }))
        }
        val missing = FeeVerification.missingPreviousTransactions(psbt)
        if (missing.isNotEmpty()) return Either.Left(SigningRefusal.of(missing))

        return Either.Right(keys.map { checkNotNull(it.right) })
    }

    const val TESTNET_PSBT =
        "This transaction is for testnet, and this is a mainnet wallet, so Permafrost won't sign it. " +
            "Its addresses are shown below as mainnet addresses (bc1…), which they are not."

    const val MAINNET_PSBT =
        "This transaction is for mainnet, and this is a testnet wallet, so Permafrost won't sign it. " +
            "Its addresses are shown below as testnet addresses (tb1…), which they are not."

    /**
     * [TESTNET_PSBT] or [MAINNET_PSBT] when an input of [psbt] names a key of this seed (its
     * [fingerprint]) whose path has the other network's coin type: 1' on a mainnet wallet, 0' on a
     * testnet one. A transaction carries no network tag, so this is what says which network it is
     * for. A testnet wallet that signed for the same seed's m/84'/0'/… key would hand out a valid
     * mainnet signature while every address on screen reads tb1….
     */
    internal fun networkRefusal(psbt: Psbt, fingerprint: Long, isTestnet: Boolean): String? {
        val otherCoinType = DeterministicWallet.hardened(if (isTestnet) 0L else 1L)
        val namesOtherNetwork = psbt.inputs.any { input ->
            input.derivationPaths.values.any { it.masterKeyFingerprint == fingerprint && it.keyPath.path.getOrNull(1) == otherCoinType }
        }
        return when {
            !namesOtherNetwork -> null
            isTestnet -> MAINNET_PSBT
            else -> TESTNET_PSBT
        }
    }

    /** The key that signs input [index], or why it can't be signed. */
    private fun inputKey(
        index: Int,
        input: Input,
        master: DeterministicWallet.ExtendedPrivateKey,
        fingerprint: Long,
        scope: SingleSigSigningScope,
    ): Either<InputSigningRefusal, PrivateKey> {
        // Sparrow never sends a finalized input for this wallet. One carries a signature made
        // elsewhere, so this wallet can't sign every input of the transaction.
        if (input.isFinalized) return Either.Left(InputSigningRefusal.AlreadyFinalized(index))
        val key = scope.signingKey(index, input, master, fingerprint)
        if (key is Either.Left) return key
        // vaultovich signs a P2WPKH input with SIGHASH_ALL, and refuses any other type
        val sighashType = input.sighashType
        if (sighashType != null && sighashType != SigHash.SIGHASH_ALL) {
            return Either.Left(InputSigningRefusal.SighashNotAllowed(index, sighashType))
        }
        return key
    }

    /** True for the three finalized [Input] subtypes: nothing further can or should be signed. */
    private val Input.isFinalized: Boolean
        get() = this is Input.FinalizedInputWithoutUtxo ||
            this is Input.WitnessInput.FinalizedWitnessInput ||
            this is Input.NonWitnessInput.FinalizedNonWitnessInput
}
