package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.MESSAGE_SIGNING_REFUSAL
import io.github.yojen7.permafrost.signer.OutputSigningRefusal
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.WalletKey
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
 * 5. each input: already finalized, carrying Taproot or other unsupported fields, not a coin of
 *    this wallet, a sighash type other than SIGHASH_ALL, or a signature for another key;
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

    /** For the review: the keys [check] derived are wiped, as nothing is signed here. */
    fun refusal(psbt: Psbt, key: WalletKey, scope: SingleSigSigningScope): SigningRefusal? =
        when (val gate = check(psbt, key, scope)) {
            is Either.Left -> gate.value
            is Either.Right -> {
                gate.value.forEach { it.wipe() }
                null
            }
        }

    /**
     * The key that signs each input of [psbt], in input order, or why the PSBT is not signed. [onKey]
     * sees every key derived, for a test to check that it is wiped.
     *
     * The master key is used only inside [WalletKey.withMaster], under its holder's wipe lock, so a
     * wipe can't zero it halfway through a derivation, and it is not kept; the keys that come out are
     * this call's own copies. The rest, the address scan included, runs outside the lock.
     */
    fun check(
        psbt: Psbt,
        key: WalletKey,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit = { },
    ): Either<SigningRefusal, List<PrivateKey>> {
        SilentPaymentFieldGate.refusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }
        if (MessageSigningShape.matches(psbt)) return Either.Left(SigningRefusal(MESSAGE_SIGNING_REFUSAL))
        PsbtAnalyzer.unsupportedInputRefusal(psbt)?.let { return Either.Left(SigningRefusal(it)) }

        // Every key derived here is wiped on every way out but the one that hands them over, a
        // check that throws included
        val derivedKeys = ArrayList<PrivateKey>()
        var handedOver = false
        try {
            val derived = key.withMaster { master ->
                derive(psbt, master, key.network == Network.TESTNET, scope) { derivedKeys += it; onKey(it) }
            } ?: return Either.Left(SigningRefusal(WALLET_CHECK_FAILED))
            val (keys, account) = when (derived) {
                is Either.Left -> return derived
                is Either.Right -> derived.value
            }

            val outputs = outputRefusals(psbt, account)
            if (outputs.isNotEmpty()) return Either.Left(SigningRefusal.ofOutputs(outputs))

            // No signature for a transaction that can never be valid; that is the reason to give,
            // before any missing previous transaction
            TransactionValidity.invalidReason(psbt)?.let { return Either.Left(SigningRefusal(it)) }
            val missing = FeeVerification.missingPreviousTransactions(psbt)
            if (missing.isNotEmpty()) return Either.Left(SigningRefusal.of(missing))

            handedOver = true
            return Either.Right(keys)
        } finally {
            if (!handedOver) derivedKeys.forEach { it.wipe() }
        }
    }

    /** What [check] takes from [master] while it holds it: each input's key, and the account. */
    private fun derive(
        psbt: Psbt,
        master: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit,
    ): Either<SigningRefusal, Pair<List<PrivateKey>, SingleSigAccount>> {
        val fingerprint = master.fingerprint()
        networkRefusal(psbt, fingerprint, isTestnet)?.let { return Either.Left(SigningRefusal(it)) }

        val keys = psbt.inputs.mapIndexed { index, input -> inputKey(index, input, master, fingerprint, scope, onKey) }
        val refused = keys.mapNotNull { it.left }
        if (refused.isNotEmpty()) return Either.Left(SigningRefusal.of(refused))
        return Either.Right(keys.map { checkNotNull(it.right) } to scope.account(master, fingerprint))
    }

    const val TESTNET_PSBT =
        "An input lists this seed's fingerprint with testnet's coin type, but this wallet is on " +
            "mainnet. The addresses below use mainnet formatting and may not be the intended addresses. " +
            "Check that Sparrow and Permafrost use the same network, then export the PSBT again."

    const val MAINNET_PSBT =
        "An input lists this seed's fingerprint with mainnet's coin type, but this wallet is on " +
            "testnet. The addresses below use testnet formatting and may not be the intended addresses. " +
            "Check that Sparrow and Permafrost use the same network, then export the PSBT again."

    /**
     * When an input names a key of this seed with the other network's coin type (1' on mainnet, 0' on
     * testnet). A transaction carries no network tag: a testnet wallet that signed for the seed's
     * m/84'/0'/… key would hand out a valid mainnet signature while every address on screen reads tb1….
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
     * One reason per output, in output order. Not one of the five address types ([OutputAddressRule])
     * comes first, from the script's bytes alone, whatever the PSBT says about it. Then the output is
     * judged as the review judges it ([PsbtOutputClassifier.ownership]). Only `Mismatch` outputs are
     * scanned, in one pass: for any other the scan can't change whether it is refused, as it places
     * outputs only below the address index bound.
     */
    internal fun outputRefusals(psbt: Psbt, account: SingleSigAccount): List<OutputSigningRefusal> {
        // The transaction's outputs, the list the review walks, not the PSBT's output maps
        val scripts = psbt.global.tx.txOut.map { it.publicKeyScript }
        val notAddresses = scripts.mapIndexed { index, script -> OutputAddressRule.refusal(index, script) }
        val proofs = scripts.indices.map { psbt.verifyOutput(it, account) }
        val claimed = proofs.indices.filter { proofs[it] is OutputOwnership.Mismatch }.map { scripts[it] }.toSet()
        val placed = if (claimed.isEmpty()) emptyMap() else findScripts(claimed, account.accountKey)
        return proofs.mapIndexedNotNull { index, proof ->
            notAddresses[index]
                ?: PsbtOutputClassifier.refusal(index, PsbtOutputClassifier.ownership(proof) { placed[scripts[index]] })
        }
    }

    private fun inputKey(
        index: Int,
        input: Input,
        master: DeterministicWallet.ExtendedPrivateKey,
        fingerprint: Long,
        scope: SingleSigSigningScope,
        onKey: (PrivateKey) -> Unit,
    ): Either<InputSigningRefusal, PrivateKey> {
        if (input.isFinalized) return Either.Left(InputSigningRefusal.AlreadyFinalized(index))
        // A P2WPKH coin has no Taproot data: whatever else the input says, a PSBT with some is malformed or hostile
        if (carriesTaprootField(input)) return Either.Left(InputSigningRefusal.TaprootFields(index))
        unsupportedInputField(input)?.let { type ->
            return Either.Left(InputSigningRefusal.Other(index, "it carries PSBT input field 0x$type, which Permafrost doesn't support"))
        }
        val key = scope.signingKey(index, input, master, fingerprint)
        if (key is Either.Left) return key
        key.right?.let(onKey)
        // SIGHASH_ALL only; SignPolicy refuses any other type too
        val sighashType = input.sighashType
        if (sighashType != null && sighashType != SigHash.SIGHASH_ALL) {
            return Either.Left(InputSigningRefusal.SighashNotAllowed(index, sighashType))
        }
        val ownPublicKey = key.right?.publicKey()
        if (input.partialSigs.keys.any { it != ownPublicKey }) {
            return Either.Left(InputSigningRefusal.Other(index, "it carries a partial signature for another key"))
        }
        return key
    }

    private val ALLOWED_INPUT_TYPES = setOf(0x00L, 0x01L, 0x02L, 0x03L, 0x06L, 0x07L, 0x08L)

    private fun unsupportedInputField(input: Input): String? = when {
        input.redeemScript != null -> "04"
        input.witnessScript != null -> "05"
        input.ripemd160.isNotEmpty() -> "0a"
        input.sha256.isNotEmpty() -> "0b"
        input.hash160.isNotEmpty() -> "0c"
        input.hash256.isNotEmpty() -> "0d"
        input.taprootKeySignature != null -> "13"
        input.taprootDerivationPaths.isNotEmpty() -> "16"
        input.taprootInternalKey != null -> "17"
        else -> input.unknown.firstNotNullOfOrNull { entry ->
            val type = SilentPaymentFieldGate.keyType(entry.key)
            if (type != null && type in ALLOWED_INPUT_TYPES) null else type?.toULong()?.toString(16) ?: entry.key.toHex()
        }
    }

    /** The per-input key types BIP-371 defines, PSBT_IN_TAP_KEY_SIG (0x13) to PSBT_IN_TAP_MERKLE_ROOT (0x18). */
    internal val TAPROOT_INPUT_TYPES = 0x13L..0x18L

    /**
     * bitcoin-kmp reads 0x13, 0x16 and 0x17 (key signature, derivation, internal key) into properties
     * of [Input], kept on an unfinalized input with a witness UTXO, the only kind that gets this far.
     * It leaves 0x14, 0x15 and 0x18 among the unknown entries, as it does any type written in more
     * bytes than it needs (it reads a key's first byte only), so those are found by key type
     * ([SilentPaymentFieldGate.keyType] reads every encoding).
     */
    internal fun carriesTaprootField(input: Input): Boolean =
        input.taprootKeySignature != null ||
            input.taprootDerivationPaths.isNotEmpty() ||
            input.taprootInternalKey != null ||
            input.unknown.any { entry -> SilentPaymentFieldGate.keyType(entry.key)?.let { it in TAPROOT_INPUT_TYPES } ?: false }

    private val Input.isFinalized: Boolean
        get() = this is Input.FinalizedInputWithoutUtxo ||
            this is Input.WitnessInput.FinalizedWitnessInput ||
            this is Input.NonWitnessInput.FinalizedNonWitnessInput
}
