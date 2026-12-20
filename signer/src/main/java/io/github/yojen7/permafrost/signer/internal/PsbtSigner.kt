package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.WalletKey

/** Signs a PSBT for the open wallet: every input, or none ([SigningGate]). */
internal object PsbtSigner {

    const val UNREADABLE =
        "This transaction couldn't be checked, so no signed transaction was released. Export it from Sparrow again and scan it once more."

    /** See [signParsedPsbt]. A wallet that is gone is refused as that, whatever the PSBT is. */
    fun signPsbt(
        psbt: ByteArray,
        walletKey: WalletKey,
        scope: SingleSigSigningScope,
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
        write: (Psbt) -> ByteVector = { Psbt.write(it) },
    ): Signed {
        closedRefusal(walletKey)?.let { return Signed.Refused(it) }
        return try {
            val parsed = PsbtUtils.readPsbt(psbt) ?: return Signed.Refused(SigningRefusal(UNREADABLE))
            when (val result = signParsedPsbt(parsed, walletKey, scope, signInput)) {
                is Either.Left -> Signed.Refused(result.value)
                is Either.Right -> {
                    var written: ByteVector? = null
                    var signedBytes: ByteArray? = null
                    var released = false
                    try {
                        written = write(result.value)
                        signedBytes = written!!.toByteArray()
                        closedRefusal(walletKey)?.let { return Signed.Refused(it) }
                        Signed.Ok(signedBytes).also { released = true }
                    } finally {
                        // Signatures that are not released are zeroed, whatever stopped them
                        if (!released) {
                            written?.map { bytes, offset, size -> bytes.fill(0, offset, offset + size) }
                            signedBytes?.fill(0)
                            wipeSignatures(result.value.inputs.flatMap { input -> input.partialSigs.values })
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Keep internal exception text out of the UI
            Signed.Refused(SigningRefusal(UNREADABLE))
        }
    }

    /** Once the wallet is gone or replaced, a reload doesn't help: the key that reviewed the PSBT signs it. */
    private fun closedRefusal(walletKey: WalletKey): SigningRefusal? =
        if (walletKey.isOpen) null else SigningRefusal(WALLET_CHECK_FAILED)

    /**
     * No signature leaves the device unless every input has one, every one verifies
     * ([signatureVerifies]), and [walletKey] is still open once they are made; otherwise every
     * signature made is zeroed. Only a test passes another [signInput], to hand back a faulty one.
     */
    internal fun signParsedPsbt(
        psbt: Psbt,
        walletKey: WalletKey,
        scope: SingleSigSigningScope,
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
    ): Either<SigningRefusal, Psbt> {
        // The gate derives the input keys under the wallet's wipe lock; they are signed with here,
        // outside it, and wiped below
        val keys = when (val gate = SigningGate.check(psbt, walletKey, scope)) {
            is Either.Left -> return Either.Left(gate.value)
            is Either.Right -> gate.value
        }
        // bitcoin-kmp's Psbt.sign takes no policy, so SignPolicy is checked first. Its previous-
        // transaction check (the BIP-143 fee attack, CVE-2020-14199) needs two or more inputs and two
        // signing rounds, so a single input is trusted on its witness UTXO: Sparrow omits previous
        // transactions for segwit wallets over QR, and demanding them would refuse every ordinary
        // spend for no gain. A multi-input spend must carry them (the gate has checked).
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
                    is Either.Left -> return Either.Left(SigningRefusal.of(listOf(InputSigningRefusal.declined(index))))
                }
            }
            // Every signature is verified before any is released, as Bitcoin Core does (CKey::Sign): a
            // faulty one, from a bad computation or a bad library, could give the key away or be
            // worthless, and nothing else on this device would notice
            val unverified = keys.indices.filter { index -> !signatureVerifies(psbt, signed, index, keys[index]) }
            if (unverified.isNotEmpty()) {
                return Either.Left(SigningRefusal.of(unverified.map { InputSigningRefusal.SignatureNotVerified(it) }))
            }
            closedRefusal(walletKey)?.let { return Either.Left(it) }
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
     * Whether input [index] of [signed] carries a signature by [key] that libsecp256k1 verifies (low-S
     * only): strict DER plus the SIGHASH_ALL byte, over the BIP-143 hash for this input (script code
     * the key's P2PKH script, amount as declared). The hash is recomputed from [unsigned], the PSBT the
     * gate passed, so a signature over any other transaction, amount or sighash type fails. Anything
     * that can't be checked is a failure.
     */
    internal fun signatureVerifies(
        unsigned: Psbt,
        signed: Psbt,
        index: Int,
        key: PrivateKey,
        readSignature: (ByteVector) -> ByteArray = { it.toByteArray() },
        der2compact: (ByteArray) -> ByteArray = { Secp256k1.der2compact(it) },
        verify: (ByteArray, ByteVector64, PublicKey) -> Boolean = { hash, signature, publicKey ->
            Crypto.verifySignature(hash, signature, publicKey)
        },
    ): Boolean {
        var signature: ByteArray? = null
        var der: ByteArray? = null
        var compact: ByteArray? = null
        return try {
            val reviewed = unsigned.inputs[index] as? Input.WitnessInput.PartiallySignedWitnessInput ?: return false
            val publicKey = key.publicKey()
            signature = signed.inputs[index].partialSigs[publicKey]?.let(readSignature) ?: return false
            if (signature!!.isEmpty() || signature!!.last() != SigHash.SIGHASH_ALL.toByte()) return false
            der = signature!!.copyOfRange(0, signature!!.size - 1)
            compact = der2compact(der!!)
            val hash = unsigned.global.tx.hashForSigning(
                index, Script.pay2pkh(publicKey), SigHash.SIGHASH_ALL, reviewed.amount
            )
            verify(hash, ByteVector64(compact!!), publicKey)
        } catch (_: Exception) {
            false
        } finally {
            signature?.fill(0)
            der?.fill(0)
            compact?.fill(0)
        }
    }
}
