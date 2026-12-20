package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/**
 * Every signature is verified after it is made and before any is released
 * (`PsbtSigner.signatureVerifies`): ECDSA verification by libsecp256k1 against the input's BIP-143
 * hash, worked out again from the PSBT as it was before signing, and the input's public key. One
 * that fails means nothing is released, for any input.
 *
 * The faults are made here, by a signer that stands in for bitcoin-kmp's `Psbt.sign` and spoils
 * what it returns; the app has no such signer. On KAT kat-06 ([Kat06]) and on a two-input spend of
 * the test mnemonic's mainnet wallet. Public test data only.
 */
class PsbtSignerSignatureCheckTest {

    private val notVerified =
        "The signature made for this input didn't verify, so no signed transaction was released. That is a fault in this " +
            "device or in Permafrost, not in the transaction: don't sign with this device until the cause is known."

    /** kat-06's input 0: Core's low-R signature for the key at m/84'/1'/0'/0/0. */
    private val kat06Signature = ByteVector(
        "304402204050750c44e919ee369ba75e7da97470f40a1cdda61b7110dbd2441663d7a71402205d902daac60b33c138f8e80c22d7b01d303005276bcd8fe5c4d3119cc30b011a01"
    )

    /** The order of the secp256k1 group. */
    private val n = BigInteger("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16)

    /**
     * A signer that signs as bitcoin-kmp does, then replaces the signature it made for input
     * [onInput] (every input when null) with [spoil]'s answer: another signature, or none (null).
     */
    private fun faultySigner(
        onInput: Int? = null,
        spoil: (signature: ByteVector, unsigned: Psbt, key: PrivateKey, index: Int) -> ByteVector?,
    ): (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index ->
        unsigned.sign(key, index).map { result ->
            if (onInput != null && onInput != index) return@map result
            val input = result.psbt.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            val publicKey = key.publicKey()
            val spoiled = spoil(input.partialSigs.getValue(publicKey), unsigned, key, index)
            val signatures = if (spoiled == null) input.partialSigs - publicKey else input.partialSigs + (publicKey to spoiled)
            val inputs = result.psbt.inputs.toMutableList().also { it[index] = input.copy(partialSigs = signatures) }
            SignPsbtResult(result.psbt.copy(inputs = inputs), spoiled ?: ByteVector.empty)
        }
    }

    private fun signKat06(signer: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult>) =
        PsbtSigner.signParsedPsbt(Kat06.psbt, walletKey(Kat06.master, true), scope = Kat06.scope, signInput = signer)

    private fun assertNothingReleased(label: String, result: Either<SigningRefusal, Psbt>, inputs: List<Int> = listOf(0)) {
        assertTrue("$label: a signature was released: $result", result is Either.Left)
        val refusal = (result as Either.Left).value
        assertEquals(label, inputs.map { InputSigningRefusal.SignatureNotVerified(it) }, refusal.inputs)
        if (inputs == listOf(0)) assertEquals(label, "Input #0: $notVerified", refusal.message)
    }

    /** [signature] (DER and a sighash byte) with its S replaced by the group order less S: the same signature, in its high-S form. */
    private fun highS(signature: ByteVector): ByteVector {
        val bytes = signature.toByteArray()
        val compact = Secp256k1.der2compact(bytes.copyOfRange(0, bytes.size - 1))
        val s = n.subtract(BigInteger(1, compact.copyOfRange(32, 64))).toByteArray()
        val s32 = ByteArray(32)
        val significant = s.dropWhile { it == 0.toByte() }.toByteArray()
        significant.copyInto(s32, 32 - significant.size)
        return ByteVector(Secp256k1.compact2der(compact.copyOfRange(0, 32) + s32) + bytes.last())
    }

    @Test
    fun theKitsSignatureVerifiesAndASignerThatSpoilsNothingSigns() {
        val signed = (signKat06(faultySigner { signature, _, _, _ -> signature }) as Either.Right).value
        assertEquals(mapOf(Kat06.key(0, 0) to kat06Signature), signed.inputs[0].partialSigs)
        val key = Kat06.master.derivePrivateKey(Kat06.accountPath.append(listOf(0L, 0L))).privateKey
        assertTrue(PsbtSigner.signatureVerifies(Kat06.psbt, signed, 0, key))
        // Not with another key of the wallet, and not on the unsigned PSBT
        val otherKey = Kat06.master.derivePrivateKey(Kat06.accountPath.append(listOf(0L, 1L))).privateKey
        assertFalse(PsbtSigner.signatureVerifies(Kat06.psbt, signed, 0, otherKey))
        assertFalse(PsbtSigner.signatureVerifies(Kat06.psbt, Kat06.psbt, 0, key))
    }

    @Test
    fun failedVerificationWipesTheSignatureDerAndCompactCopies() {
        val signed = (signKat06(faultySigner { signature, _, _, _ -> signature }) as Either.Right).value
        val key = Kat06.master.derivePrivateKey(Kat06.accountPath.append(listOf(0L, 0L))).privateKey
        var signature: ByteArray? = null
        var der: ByteArray? = null
        var compact: ByteArray? = null
        val verified = PsbtSigner.signatureVerifies(
            Kat06.psbt,
            signed,
            0,
            key,
            readSignature = { signature = it.toByteArray(); signature!! },
            der2compact = {
                der = it
                compact = Secp256k1.der2compact(it)
                compact!!
            },
            verify = { _, _, _ -> false },
        )
        assertFalse(verified)
        assertArrayEquals(ByteArray(kat06Signature.size()), signature)
        assertArrayEquals(ByteArray(kat06Signature.size() - 1), der)
        assertArrayEquals(ByteArray(64), compact)
        assertEquals(kat06Signature, signed.inputs[0].partialSigs.values.single())
    }

    @Test
    fun aSignatureWithOneBitFlippedIsRefused() {
        // Every bit of S's last byte and of R's: still DER, no longer this signature. Core's
        // signature is 30 44, 02 20 <R, 32 bytes>, 02 20 <S, 32 bytes>, then the sighash byte
        assertEquals(71, kat06Signature.size())
        for (at in listOf(kat06Signature.size() - 2, 35)) {
            for (bit in 0..7) {
                val result = signKat06(faultySigner { signature, _, _, _ ->
                    val bytes = signature.toByteArray()
                    bytes[at] = (bytes[at].toInt() xor (1 shl bit)).toByte()
                    ByteVector(bytes)
                })
                assertNothingReleased("byte $at, bit $bit", result)
            }
        }
    }

    @Test
    fun aSignatureByAnotherKeyIsRefused() {
        val otherKey = Kat06.master.derivePrivateKey(Kat06.accountPath.append(listOf(0L, 1L))).privateKey
        val result = signKat06(faultySigner { _, unsigned, key, index ->
            // A sound signature of the same hash by the wrong key, filed under the right one
            val input = unsigned.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            ByteVector(
                unsigned.global.tx.signInput(index, Script.pay2pkh(key.publicKey()), 1, input.amount, otherKey)
            )
        })
        assertNothingReleased("another key", result)
    }

    @Test
    fun aSignatureOverAnotherTransactionIsRefused() {
        val result = signKat06(faultySigner { _, unsigned, key, index ->
            // The same key and input, but the payment is 1 sat larger
            val tx = unsigned.global.tx
            val outputs = tx.txOut.toMutableList().also { it[0] = it[0].copy(amount = Satoshi(it[0].amount.toLong() + 1)) }
            val input = unsigned.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            ByteVector(tx.copy(txOut = outputs).signInput(index, Script.pay2pkh(key.publicKey()), 1, input.amount, key))
        })
        assertNothingReleased("another transaction", result)
    }

    @Test
    fun aSignatureOverAnotherAmountIsRefused() {
        val result = signKat06(faultySigner { _, unsigned, key, index ->
            val input = unsigned.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            val amount = Satoshi(input.amount.toLong() + 1)
            ByteVector(unsigned.global.tx.signInput(index, Script.pay2pkh(key.publicKey()), 1, amount, key))
        })
        assertNothingReleased("another amount", result)
    }

    @Test
    fun aSignatureWithAnotherSighashTypeIsRefused() {
        // The right DER signature under a byte that says SIGHASH_ALL|ANYONECANPAY, and a sound
        // signature that really is of that type
        assertNothingReleased("the byte alone", signKat06(faultySigner { signature, _, _, _ ->
            val bytes = signature.toByteArray()
            bytes[bytes.size - 1] = 0x81.toByte()
            ByteVector(bytes)
        }))
        assertNothingReleased("signed as ANYONECANPAY", signKat06(faultySigner { _, unsigned, key, index ->
            val input = unsigned.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            ByteVector(unsigned.global.tx.signInput(index, Script.pay2pkh(key.publicKey()), 0x81, input.amount, key))
        }))
    }

    @Test
    fun theSameSignatureInItsHighSFormIsRefused() {
        assertNothingReleased("high S", signKat06(faultySigner { signature, _, _, _ -> highS(signature) }))
    }

    @Test
    fun aSignatureThatIsNotDerIsRefused() {
        for ((label, spoiled) in listOf(
            "empty" to ByteVector.empty,
            "the sighash byte alone" to ByteVector("01"),
            "64 raw bytes and the sighash byte" to ByteVector(ByteArray(64) { 0x11 } + byteArrayOf(1)),
            "DER cut short" to ByteVector(kat06Signature.toByteArray().copyOfRange(0, 40) + byteArrayOf(1)),
            "DER with a byte added" to ByteVector(kat06Signature.toByteArray().copyOfRange(0, kat06Signature.size() - 1) + byteArrayOf(0, 1)),
        )) {
            assertNothingReleased(label, signKat06(faultySigner { _, _, _, _ -> spoiled }))
        }
    }

    @Test
    fun aSignerThatReturnsNoSignatureIsRefused() {
        assertNothingReleased("no signature", signKat06(faultySigner { _, _, _, _ -> null }))
    }

    @Test
    fun theLibraryVerificationFailureUsesTheSameRefusal() {
        val result = signKat06 { _, _, _ -> throw Crypto.SignatureVerificationException() }
        assertNothingReleased("library self-verification", result)
    }

    @Test
    fun signingWipesTheTransferredKeyAfterRelease() {
        val seen = ArrayList<PrivateKey>()
        val result = signKat06 { unsigned, key, index ->
            seen += key
            unsigned.sign(key, index)
        }
        assertTrue(result is Either.Right)
        assertEquals(1, seen.size)
        assertTrue(seen.single().value.toByteArray().all { it == 0.toByte() })
    }

    @Test
    fun aWipeDuringSigningReleasesNothingAndZeroesTheProducedSignature() {
        val seed = io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(KatKit.wallet("K1").mnemonic.split(" "), "")
        val state = LockedTestKey(DeterministicWallet.generate(seed), "m/84'/1'/0'")
        val produced = ArrayList<ByteVector>()
        val result = PsbtSigner.signParsedPsbt(
            Kat06.psbt,
            state.key(),
            scope = Kat06.scope,
            signInput = { unsigned, key, index ->
                unsigned.sign(key, index).also { signed ->
                    signed.right?.let { produced += it.sig }
                    state.wipe()
                }
            },
        )
        assertTrue("a signature was released: $result", result is Either.Left)
        assertEquals(WALLET_CHECK_FAILED, (result as Either.Left).value.message)
        assertEquals(1, produced.size)
        assertTrue(produced.single().toByteArray().all { it == 0.toByte() })
    }

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val path = "m/84'/0'/0'"
    private val accountPath = KeyPath(path)
    private val fingerprint = master.fingerprint()

    private fun key(index: Long) = master.derivePrivateKey(accountPath.append(listOf(0L, index)))

    /** Two coins of the mainnet wallet (receive addresses 0 and 1, 60,000 sat each, with their previous transactions) paying 100,000 sat. */
    private val twoInputs: Psbt = run {
        val prevTxs = listOf(0L, 1L).map { index ->
            Transaction(
                2,
                listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector(byteArrayOf(index.toByte())), 0xffffffffL)),
                listOf(TxOut(Satoshi(60_000), Script.pay2wpkh(key(index).publicKey))),
                0
            )
        }
        val inputs = prevTxs.mapIndexed { index, prevTx ->
            Input.WitnessInput.PartiallySignedWitnessInput(
                prevTx.txOut[0], prevTx, null, emptyMap(),
                mapOf(key(index.toLong()).publicKey to KeyPathWithMaster(fingerprint, accountPath.append(listOf(0L, index.toLong())))),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
            )
        }
        val payee = Script.pay2wpkh(DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey)
        val tx = Transaction(2, prevTxs.map { TxIn(OutPoint(it, 0L), ByteVector.empty, 0xfffffffdL) }, listOf(TxOut(Satoshi(100_000), payee)), 0)
        Psbt(Global(0, tx, emptyList(), emptyList()), inputs, listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())))
    }

    private fun signTwoInputs(signer: ((Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult>)? = null): Either<SigningRefusal, Psbt> {
        val scope = singleSigScope(path)
        return if (signer == null) {
            PsbtSigner.signParsedPsbt(twoInputs, walletKey(master, false), scope = scope)
        } else {
            PsbtSigner.signParsedPsbt(twoInputs, walletKey(master, false), scope = scope, signInput = signer)
        }
    }

    private val flipLastBit: (ByteVector, Psbt, PrivateKey, Int) -> ByteVector? = { signature, _, _, _ ->
        val bytes = signature.toByteArray()
        bytes[bytes.size - 2] = (bytes[bytes.size - 2].toInt() xor 1).toByte()
        ByteVector(bytes)
    }

    @Test
    fun twoSoundSignaturesAreReleased() {
        val signed = (signTwoInputs() as Either.Right).value
        assertEquals(listOf(1, 1), signed.inputs.map { it.partialSigs.size })
    }

    @Test
    fun aRefusedGateWipesKeysFromInputsItAlreadyAccepted() {
        val second = twoInputs.inputs[1] as Input.WitnessInput.PartiallySignedWitnessInput
        val malformed = twoInputs.copy(inputs = listOf(twoInputs.inputs[0], second.copy(derivationPaths = emptyMap())))
        val seen = ArrayList<PrivateKey>()
        val result = SigningGate.check(malformed, walletKey(master, false), scope = singleSigScope(path)) {
            seen += it
        }
        assertTrue(result is Either.Left)
        assertEquals(1, seen.size)
        assertTrue(seen.single().value.toByteArray().all { it == 0.toByte() })
    }

    @Test
    fun oneFaultySignatureOfTwoReleasesNeither() {
        for (faulty in listOf(0, 1)) {
            val result = signTwoInputs(faultySigner(onInput = faulty, spoil = flipLastBit))
            assertNothingReleased("input $faulty", result, inputs = listOf(faulty))
            assertEquals("Input #$faulty: $notVerified", (result as Either.Left).value.message)
        }
    }

    @Test
    fun twoFaultySignaturesAreNamedTogether() {
        val result = signTwoInputs(faultySigner(spoil = flipLastBit))
        assertNothingReleased("both", result, inputs = listOf(0, 1))
        assertEquals(
            "Inputs #0 and #1: The signatures made for these inputs didn't verify, so no signed transaction was released. That is a " +
                "fault in this device or in Permafrost, not in the transaction: don't sign with this device until the " +
                "cause is known.",
            (result as Either.Left).value.message
        )
    }

    @Test
    fun releasedSignaturesAreLeftAsTheyAre() {
        val made = ArrayList<ByteVector>()
        val signed = (signTwoInputs(recording(made)) as Either.Right).value
        assertEquals(2, made.size)
        assertTrue(made.none { it.isZeroed() })
        assertEquals(made, signed.inputs.flatMap { it.partialSigs.values })
    }

    @Test
    fun aSignatureThatFailsItsCheckIsZeroedWithTheSoundOneBesideIt() {
        for (faulty in listOf(0, 1)) {
            val made = ArrayList<ByteVector>()
            val result = signTwoInputs(recording(made, faultySigner(onInput = faulty, spoil = flipLastBit)))
            assertNothingReleased("input $faulty", result, inputs = listOf(faulty))
            assertEquals(2, made.size)
            assertTrue("input $faulty", made.all { it.isZeroed() })
        }
    }

    @Test
    fun anInputTheLibraryDeclinesZeroesTheSignaturesAlreadyMade() {
        val made = ArrayList<ByteVector>()
        val result = signTwoInputs(recording(made) { unsigned, key, index ->
            if (index == 1) Either.Left(UpdateFailure.CannotSignInput(1, "declined")) else unsigned.sign(key, index)
        })
        assertTrue("a signature was released: $result", result is Either.Left)
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aLibraryVerificationFailureZeroesTheSignaturesAlreadyMade() {
        val made = ArrayList<ByteVector>()
        val result = signTwoInputs(recording(made) { unsigned, key, index ->
            if (index == 1) throw Crypto.SignatureVerificationException() else unsigned.sign(key, index)
        })
        assertNothingReleased("library self-verification", result, inputs = listOf(1))
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun anExceptionWhileSigningZeroesTheSignaturesAlreadyMade() {
        val made = ArrayList<ByteVector>()
        val thrown = runCatching {
            signTwoInputs(recording(made) { unsigned, key, index ->
                if (index == 1) throw IllegalStateException("fault") else unsigned.sign(key, index)
            })
        }.exceptionOrNull()
        assertTrue("$thrown", thrown is IllegalStateException)
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aLaterInputFailureZeroesTheFirstSignaturesTemporaryArrays() {
        lateinit var compact: ByteVector64
        var compactCopy: ByteArray? = null
        var der: ByteArray? = null
        val result = signTwoInputs { unsigned, key, index ->
            if (index == 1) throw Crypto.SignatureVerificationException()
            val input = unsigned.inputs[index] as Input.WitnessInput.PartiallySignedWitnessInput
            val signature = unsigned.global.tx.signInput(
                index, Script.write(Script.pay2pkh(key.publicKey())), 1, input.amount, key,
                signer = { hash, privateKey -> Crypto.sign(hash, privateKey).also { compact = it } },
                compact2der = { bytes ->
                    compactCopy = bytes
                    Secp256k1.compact2der(bytes).also { der = it }
                },
            )
            val vector = ByteVector(signature)
            val signedInput = input.copy(partialSigs = input.partialSigs + (key.publicKey() to vector))
            val inputs = unsigned.inputs.toMutableList().also { it[index] = signedInput }
            Either.Right(SignPsbtResult(unsigned.copy(inputs = inputs), vector))
        }
        assertNothingReleased("second input", result, inputs = listOf(1))
        compact.map { bytes, _, _ -> assertArrayEquals(ByteArray(64), bytes) }
        assertArrayEquals(ByteArray(64), compactCopy)
        assertArrayEquals(ByteArray(der!!.size), der)
    }

    @Test
    fun theLibraryZeroesASignatureThatFailsItsOwnCheck() {
        // Crypto.sign verifies what libsecp256k1 hands back; here the signer hands back 64 bytes
        // that are no signature of this hash
        val made = ByteArray(64) { 0x11 }
        val thrown = runCatching { Crypto.sign(ByteArray(32) { 1 }, key(0).privateKey) { _, _ -> made } }.exceptionOrNull()
        assertTrue("$thrown", thrown is Crypto.SignatureVerificationException)
        assertTrue(made.all { it == 0.toByte() })
    }

    @Test
    fun theSignaturesOfTwoInputsSwappedAreRefused() {
        // Each a sound signature by the right key, for the other input's hash
        val result = signTwoInputs(faultySigner { _, unsigned, key, index ->
            val other = 1 - index
            val input = unsigned.inputs[other] as Input.WitnessInput.PartiallySignedWitnessInput
            ByteVector(unsigned.global.tx.signInput(other, Script.pay2pkh(key.publicKey()), 1, input.amount, key))
        })
        assertNothingReleased("swapped", result, inputs = listOf(0, 1))
    }
}
