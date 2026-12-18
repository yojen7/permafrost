package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.domain.bitcoin.carried.SignPolicy
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.SigVersion
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.data.model.InputSigningRefusal
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.data.model.SigningResult

/**
 * Signs a PSBT for the open wallet: every input, or none ([SigningGate]).
 */
internal object PsbtSigner {

    /** What a PSBT that couldn't be read, or a signing attempt that failed, is refused with. */
    const val UNREADABLE = "Couldn't read this PSBT, so nothing was signed."

    /**
     * Signs every input of a PSBT with the key [SigningGate] finds for it, within [scope].
     *
     * @param psbtBase64 Base64 encoded PSBT
     * @param masterPrivateKey Master private key, from which each declared path is derived
     * @param isTestnet Whether this is a testnet wallet
     * @param scope See [signParsedPsbt]
     * @param signInput See [signParsedPsbt]
     * @return the signed PSBT, or why nothing was signed
     */
    fun signPsbt(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
        releaseRefusal: () -> SigningRefusal? = { null },
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
    ): Either<SigningRefusal, SigningResult> {
        return try {
            val psbt = PsbtUtils.parsePsbt(psbtBase64) ?: return Either.Left(SigningRefusal(UNREADABLE))
            when (val result = signParsedPsbt(psbt, masterPrivateKey, isTestnet, scope, signInput, releaseRefusal)) {
                is Either.Left -> result
                is Either.Right -> {
                    var released = false
                    try {
                        val signedBytes = Psbt.write(result.value).toByteArray()
                        try {
                            releaseRefusal()?.let { return Either.Left(it) }
                            Either.Right(SigningResult(java.util.Base64.getEncoder().encodeToString(signedBytes)))
                                .also { released = true }
                        } finally {
                            signedBytes.fill(0)
                        }
                    } finally {
                        // Signatures that are not released are zeroed, whatever stopped them
                        if (!released) wipeSignatures(result.value.inputs.flatMap { input -> input.partialSigs.values })
                    }
                }
            }
        } catch (e: Exception) {
            // Keep internal exception text out of the UI
            Either.Left(SigningRefusal(UNREADABLE))
        }
    }

    /**
     * Why [signPsbt] won't sign [psbtBase64], or null when it signs every input: [SigningGate]'s
     * refusal, for the review to show before Sign is offered.
     */
    fun signingRefusal(
        psbtBase64: String,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
    ): SigningRefusal? = try {
        val psbt = PsbtUtils.parsePsbt(psbtBase64)
        if (psbt == null) {
            SigningRefusal(UNREADABLE)
        } else {
            when (val gate = SigningGate.check(psbt, masterPrivateKey, isTestnet, scope)) {
                is Either.Left -> gate.value
                is Either.Right -> {
                    gate.value.forEach { it.wipe() }
                    null
                }
            }
        }
    } catch (e: Exception) {
        SigningRefusal(UNREADABLE)
    }

    /**
     * Signs every input of an already-parsed PSBT.
     *
     * @param scope Which inputs this session may sign, and with which keys: the open wallet's
     *   (`WalletSigningService.signSingleSig`)
     * @param signInput What makes one input's signature: bitcoin-kmp's `Psbt.sign`. Only a test
     *   passes another, to hand back a faulty signature.
     * @param releaseRefusal Why the result may not be released, checked again after signing.
     * @return the psbt with every input signed, or why nothing was signed: [SigningGate]'s
     *   refusal, the signing policy's or bitcoin-kmp's for an input they then declined, or a
     *   signature that failed its check ([signatureVerifies]). No signature leaves the device
     *   unless every input has one, every one verifies, and [releaseRefusal] permits release;
     *   otherwise every signature made is zeroed.
     */
    internal fun signParsedPsbt(
        psbt: Psbt,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        isTestnet: Boolean,
        scope: SingleSigSigningScope,
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
        releaseRefusal: () -> SigningRefusal? = { null },
    ): Either<SigningRefusal, Psbt> {
        val keys = when (val gate = SigningGate.check(psbt, masterPrivateKey, isTestnet, scope)) {
            is Either.Left -> return Either.Left(gate.value)
            is Either.Right -> gate.value
        }
        // bitcoin-kmp's Psbt.sign takes no policy, so the one vaultovich applied inside it is checked
        // first (SignPolicy): a P2WPKH input paying the key, SIGHASH_ALL, and its previous
        // transaction. That last refuses a segwit v0 input that lacks PSBT_IN_NON_WITNESS_UTXO:
        // without the previous transaction the *other* inputs' amounts, and so the fee, cannot be
        // verified (the BIP-143 fee attack, CVE-2020-14199). That attack needs two or more inputs
        // and two signing rounds; with a single input the one signature commits to the only amount
        // there is. Sparrow omits previous transactions for segwit wallets over QR, so demanding
        // them for single-input spends would refuse every ordinary transaction for no gain. A
        // multi-input spend must carry them (the gate has checked); Permafrost has no override.
        val producedSignatures = ArrayList<ByteVector>()
        var released = false
        return try {
            val trustWitnessUtxo = psbt.inputs.size == 1
            var signed = psbt
            keys.forEachIndexed { index, key ->
                SignPolicy.refusal(signed, key, index, trustWitnessUtxo)?.let { return Either.Left(SigningRefusal.of(listOf(it))) }
                val result = try {
                    signInput(signed, key, index)
                } catch (_: Crypto.SignatureVerificationException) {
                    return Either.Left(SigningRefusal.of(listOf(InputSigningRefusal.SignatureNotVerified(index))))
                }
                signed = when (result) {
                    is Either.Right -> {
                        producedSignatures += result.value.sig
                        result.value.psbt
                    }
                    is Either.Left -> return Either.Left(SigningRefusal.of(listOf(InputSigningRefusal.from(index, result.value))))
                }
            }
            // Every signature is verified before any is released, as Bitcoin Core does (CKey::Sign): a
            // faulty one, from a bad computation or a bad library, could give the key away or be
            // worthless, and nothing else on this device would notice
            val unverified = keys.indices.filter { index -> !signatureVerifies(psbt, signed, index, keys[index]) }
            if (unverified.isNotEmpty()) {
                return Either.Left(SigningRefusal.of(unverified.map { InputSigningRefusal.SignatureNotVerified(it) }))
            }
            releaseRefusal()?.let { return Either.Left(it) }
            released = true
            Either.Right(signed)
        } finally {
            keys.forEach { it.wipe() }
            // Every signature made is zeroed on every way out but the release: a refusal after
            // some inputs were signed, a signature that failed its check, or an exception
            if (!released) wipeSignatures(producedSignatures)
        }
    }

    private fun wipeSignatures(signatures: Collection<ByteVector>) {
        signatures.forEach { signature ->
            signature.map { bytes, offset, size -> bytes.fill(0, offset, offset + size) }
        }
    }

    /**
     * Whether input [index] of [signed] carries a signature by [key] that libsecp256k1 verifies
     * (`secp256k1_ecdsa_verify`, which takes a low-S signature only) for that input of [unsigned],
     * the PSBT the gate passed: an ECDSA signature in strict DER followed by the SIGHASH_ALL byte,
     * over the BIP-143 hash of [unsigned]'s transaction for this input, whose script code is the
     * key's P2PKH script and whose amount is the one [unsigned] declares, against [key]'s public
     * key. The hash is worked out here again, from the PSBT as it was before signing, so a
     * signature over any other transaction, amount or sighash type fails. Anything that can't be
     * checked is a failure.
     */
    internal fun signatureVerifies(unsigned: Psbt, signed: Psbt, index: Int, key: PrivateKey): Boolean = runCatching {
        val reviewed = unsigned.inputs[index] as? Input.WitnessInput.PartiallySignedWitnessInput ?: return false
        val publicKey = key.publicKey()
        val signature = signed.inputs[index].partialSigs[publicKey]?.toByteArray() ?: return false
        if (signature.isEmpty() || signature.last() != SigHash.SIGHASH_ALL.toByte()) return false
        val compact = Secp256k1.der2compact(signature.copyOfRange(0, signature.size - 1))
        val hash = unsigned.global.tx.hashForSigning(
            index, Script.pay2pkh(publicKey), SigHash.SIGHASH_ALL, reviewed.amount, SigVersion.SIGVERSION_WITNESS_V0
        )
        Crypto.verifySignature(hash, ByteVector64(compact), publicKey)
    }.getOrDefault(false)
}
