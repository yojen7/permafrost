package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.domain.bitcoin.carried.SingleSigAccount
import io.github.yojen7.permafrost.domain.bitcoin.carried.verifyOutput
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.utils.Either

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
 * 5. each input: already finalized, carrying Taproot fields ([carriesTaprootField]), not a coin of
 *    this wallet, or a sighash type other than SIGHASH_ALL;
 * 6. each output ([outputRefusals]): one that is not one of the five address types
 *    ([OutputAddressRule]), one the PSBT passes off as this wallet's, or one that pays this wallet
 *    past the address index bound;
 * 7. a transaction that can never be valid ([TransactionValidity]);
 * 8. a transaction of several inputs without every previous transaction ([FeeVerification]).
 *
 * The review asks it before it offers Sign, and [PsbtSigner] asks it again before it signs, so the
 * two can't disagree. It decides from the PSBT, the wallet's key and the signing scope alone.
 */
internal object SigningGate {

    /**
     * Why [check] refuses [psbt], for the review to show before Sign is offered; null when the
     * signer signs every input. The keys [check] derived are wiped: nothing is signed here.
     */
    fun refusal(psbt: Psbt, key: WalletKey, scope: SingleSigSigningScope): SigningRefusal? =
        when (val gate = check(psbt, key, scope)) {
            is Either.Left -> gate.value
            is Either.Right -> {
                gate.value.forEach { it.wipe() }
                null
            }
        }

    /** What a wallet whose key is wiped, or which is no longer open, is refused with. */
    const val KEYS_UNAVAILABLE = "Failed to access wallet keys. Try reloading the wallet."

    /**
     * The key that signs each input of [psbt], in input order, or why the PSBT is not signed.
     * [key] is the open wallet's key and [scope] what it signs.
     * [onKey] is given every key derived for an input, for a test to see that it is wiped.
     *
     * The master key is used only inside [WalletKey.withMaster], under its holder's wipe lock, so
     * a wipe can't zero it halfway through a derivation: the seed's fingerprint, every input's key
     * and the account's public key are derived there, and the master key is not kept. The keys
     * that come out are this call's own copies. The rest, the scan of the wallet's addresses
     * included, runs outside the lock.
     */
    fun check(
        psbt: Psbt,
        key: WalletKey,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit = { },
    ): Either<SigningRefusal, List<PrivateKey>> {
        SilentPaymentFieldGate.refusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }
        if (MessageSigningShape.matches(psbt)) return Either.Left(SigningRefusal(MessageSigningShape.REFUSAL))
        PsbtAnalyzer.unsupportedInputRefusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }

        // Every key derived here is wiped on every way out but the one that hands them over, a
        // check that throws included
        val derivedKeys = ArrayList<PrivateKey>()
        var handedOver = false
        try {
            val derived = key.withMaster { master ->
                derive(psbt, master, key.network == Network.TESTNET, scope) { derivedKeys += it; onKey(it) }
            } ?: return Either.Left(SigningRefusal(KEYS_UNAVAILABLE))
            val (keys, account) = when (derived) {
                is Either.Left -> return derived
                is Either.Right -> derived.value
            }

            val outputs = outputRefusals(psbt, account, scope)
            if (outputs.isNotEmpty()) return Either.Left(SigningRefusal.ofOutputs(outputs))

            // No signature for a transaction that can never be valid; that is the reason to give,
            // before any missing previous transaction
            TransactionValidity.invalidReason(psbt)?.let { reason ->
                return Either.Left(SigningRefusal.of(psbt.inputs.indices.map { InputSigningRefusal.Other(it, reason) }))
            }
            val missing = FeeVerification.missingPreviousTransactions(psbt)
            if (missing.isNotEmpty()) return Either.Left(SigningRefusal.of(missing))

            handedOver = true
            return Either.Right(keys)
        } finally {
            if (!handedOver) derivedKeys.forEach { it.wipe() }
        }
    }

    /**
     * What [check] takes from [master] while it holds it: the key that signs each input, each
     * given to [onKey] as it is made, and the wallet's account for the output checks; or the
     * refusal of a PSBT for the other network, or of the inputs that are not this wallet's to sign.
     */
    private fun derive(
        psbt: Psbt,
        master: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit,
    ): Either<SigningRefusal, Pair<List<PrivateKey>, SingleSigAccount>> {
        val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
        networkRefusal(psbt, fingerprint, isTestnet)?.let { return Either.Left(SigningRefusal(it)) }

        val keys = psbt.inputs.mapIndexed { index, input -> inputKey(index, input, master, fingerprint, scope, onKey) }
        val refused = keys.mapNotNull { it.left }
        if (refused.isNotEmpty()) return Either.Left(SigningRefusal.of(refused))
        return Either.Right(keys.map { checkNotNull(it.right) } to scope.account(master, fingerprint))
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

    /**
     * The outputs of [psbt] that stop signing, each with its one reason, in output order.
     *
     * First, an output that is not one of the five address types ([OutputAddressRule]): its coins
     * could be taken by anyone, or lost. That is decided from the script's bytes alone, and it is
     * the reason given for such an output whatever the PSBT says about it.
     *
     * Then, decided as the review flags them ([PsbtOutputClassifier.ownership], with the same
     * `Psbt.verifyOutput` against the same [account], and the same gap scan): an output whose
     * derivation entry names this seed's key but which pays no address of this wallet, and one that
     * pays this wallet at an address index at or past [AddressIndexBound].
     *
     * The scan is run, in one pass, only for the outputs whose answer it can change: those whose
     * entry names a key of this seed that doesn't derive the output. An output with no such entry is
     * never refused by it (the scan would place it below the address index bound, or not at all), so
     * it is not scanned; a Sparrow PSBT has no output of the other kind, and so costs no scan here.
     */
    internal fun outputRefusals(psbt: Psbt, account: SingleSigAccount, scope: SingleSigSigningScope): List<OutputSigningRefusal> {
        // The transaction's outputs, the list the review walks, not the PSBT's output maps
        val scripts = psbt.global.tx.txOut.map { it.publicKeyScript }
        val notAddresses = scripts.mapIndexed { index, script -> OutputAddressRule.refusal(index, script) }
        val proofs = scripts.indices.map { psbt.verifyOutput(it, account) }
        val claimed = proofs.indices.filter { proofs[it] is OutputOwnership.Mismatch }.map { scripts[it] }.toSet()
        val placed = if (claimed.isEmpty()) emptyMap() else scope.place(claimed, account)
        return proofs.mapIndexedNotNull { index, proof ->
            notAddresses[index]
                ?: PsbtOutputClassifier.refusal(index, PsbtOutputClassifier.ownership(proof) { placed[scripts[index]] })
        }
    }

    /** The key that signs input [index], or why it can't be signed. */
    private fun inputKey(
        index: Int,
        input: Input,
        master: DeterministicWallet.ExtendedPrivateKey,
        fingerprint: Long,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit,
    ): Either<InputSigningRefusal, PrivateKey> {
        // Sparrow never sends a finalized input for this wallet. One carries a signature made
        // elsewhere, so this wallet can't sign every input of the transaction.
        if (input.isFinalized) return Either.Left(InputSigningRefusal.AlreadyFinalized(index))
        // Permafrost signs P2WPKH coins only, and none has Taproot data: whatever else the input
        // says, a PSBT that carries some is malformed or hostile
        if (carriesTaprootField(input)) return Either.Left(InputSigningRefusal.TaprootFields(index))
        val key = scope.signingKey(index, input, master, fingerprint)
        if (key is Either.Left) return key
        key.right?.let(onKey)
        // Permafrost signs a P2WPKH input with SIGHASH_ALL only (the signing policy refuses any other type too)
        val sighashType = input.sighashType
        if (sighashType != null && sighashType != SigHash.SIGHASH_ALL) {
            return Either.Left(InputSigningRefusal.SighashNotAllowed(index, sighashType))
        }
        return key
    }

    /** The per-input key types BIP-371 defines, PSBT_IN_TAP_KEY_SIG (0x13) to PSBT_IN_TAP_MERKLE_ROOT (0x18). */
    internal val TAPROOT_INPUT_TYPES = 0x13L..0x18L

    /**
     * Whether [input] carries any Taproot field (BIP-371). bitcoin-kmp reads three of the six into
     * properties of [Input], and keeps them on an input that is not finalized and has a witness
     * UTXO, the only kind that gets this far: PSBT_IN_TAP_KEY_SIG (0x13, `taprootKeySignature`),
     * PSBT_IN_TAP_BIP32_DERIVATION (0x16, `taprootDerivationPaths`) and PSBT_IN_TAP_INTERNAL_KEY
     * (0x17, `taprootInternalKey`). The other three, PSBT_IN_TAP_SCRIPT_SIG (0x14),
     * PSBT_IN_TAP_LEAF_SCRIPT (0x15) and PSBT_IN_TAP_MERKLE_ROOT (0x18), it leaves among the
     * unknown entries, as it does any of the six whose type is written in more bytes than it needs
     * (it reads a key's first byte only), so those are found by their key type
     * ([SilentPaymentFieldGate.keyType], which reads every encoding).
     */
    internal fun carriesTaprootField(input: Input): Boolean =
        input.taprootKeySignature != null ||
            input.taprootDerivationPaths.isNotEmpty() ||
            input.taprootInternalKey != null ||
            input.unknown.any { entry -> SilentPaymentFieldGate.keyType(entry.key)?.let { it in TAPROOT_INPUT_TYPES } ?: false }

    /** True for the three finalized [Input] subtypes: nothing further can or should be signed. */
    private val Input.isFinalized: Boolean
        get() = this is Input.FinalizedInputWithoutUtxo ||
            this is Input.WitnessInput.FinalizedWitnessInput ||
            this is Input.NonWitnessInput.FinalizedNonWitnessInput
}
