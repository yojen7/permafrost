package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.LegacyMnemonicCode
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.ParseFailure
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `Signer.sign` and `PsbtSigner.signPsbt` under it, the entry point the app calls, with the steps
 * after the last signature. On the KAT kit's cases ([KatKit], public test data).
 */
class PsbtSignerEntryTest {

    private val testnet = "m/84'/1'/0'"
    private val kat06 = KatKit.case("kat-06")
    private val gone = SigningRefusal(WALLET_CHECK_FAILED)

    private fun master(case: KatKit.Case): DeterministicWallet.ExtendedPrivateKey {
        val wallet = KatKit.wallet(case.wallet)
        return DeterministicWallet.generate(LegacyMnemonicCode.toSeed(wallet.mnemonic.split(" "), wallet.passphrase))
    }

    private fun bytes(base64: String) = java.util.Base64.getDecoder().decode(base64)

    /** kat-06's wallet key, which answers "open" as [open] says each time it is asked. */
    private fun key(isTestnet: Boolean = true, open: () -> Boolean = { true }): WalletKey {
        val key = walletKey(master(kat06), isTestnet)
        return object : WalletKey by key {
            override val isOpen: Boolean get() = open()
        }
    }

    private fun sign(
        psbt: ByteArray = bytes(kat06.unsignedPsbt),
        key: WalletKey = key(),
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, k, index -> unsigned.sign(k, index) },
        write: (Psbt) -> ByteVector = { Psbt.write(it) },
    ) = PsbtSigner.signPsbt(psbt, key, scope = singleSigScope(testnet), signInput = signInput, write = write)

    private fun assertSigned(label: String, expectedBase64: String, result: Signed) {
        assertTrue("$label: $result", result is Signed.Ok)
        assertArrayEquals(label, bytes(expectedBase64), (result as Signed.Ok).psbt)
    }

    @Test
    fun everySignedCaseOfTheKitComesBackAsTheKitsBytes() {
        // kat-03 and kat-04 carry a signed PSBT too, but Permafrost refuses them
        val signedCases = KatKit.cases.filter { it.expect == "sign" }
        assertEquals(listOf("kat-01", "kat-02", "kat-06", "kat-07"), signedCases.map { it.id })
        for (case in signedCases) {
            // Through the door the app uses, which works the scope out from the key
            assertSigned(case.id, case.signedPsbt!!, Signer.sign(bytes(case.unsignedPsbt), walletKey(master(case), true)))
        }
    }

    @Test
    fun aWalletGoneOnceThePsbtIsWrittenReleasesNothingAndZeroesTheSignatures() {
        // The key is asked three times: before anything, after the last signature, and again
        // once the PSBT is written
        val made = ArrayList<ByteVector>()
        var asked = 0
        var written: ByteVector? = null
        val result = sign(
            key = key { ++asked < 3 },
            signInput = recording(made),
            write = { Psbt.write(it).also { vector -> written = vector } },
        )
        assertEquals(Signed.Refused(gone), result)
        assertEquals(3, asked)
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
        written!!.map { bytes, _, _ -> assertArrayEquals(ByteArray(bytes.size), bytes) }
    }

    @Test
    fun aWalletGoneAfterTheLastSignatureReleasesNothingAndZeroesTheSignatures() {
        val made = ArrayList<ByteVector>()
        var asked = 0
        val result = sign(key = key { ++asked < 2 }, signInput = recording(made))
        assertEquals(Signed.Refused(gone), result)
        assertEquals(2, asked)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aWalletAlreadyGoneSignsNothingWhateverThePsbtIs() {
        val made = ArrayList<ByteVector>()
        for (psbt in listOf(bytes(kat06.unsignedPsbt), ByteArray(0), "not a PSBT".toByteArray())) {
            assertEquals(Signed.Refused(gone), sign(psbt, key { false }, recording(made)))
        }
        assertTrue(made.isEmpty())
    }

    @Test
    fun aReleasedSignatureIsLeftAsItIs() {
        val made = ArrayList<ByteVector>()
        assertSigned("kat-06", kat06.signedPsbt!!, sign(signInput = recording(made)))
        assertEquals(1, made.size)
        assertTrue(made.none { it.isZeroed() })
    }

    @Test
    fun bytesThatAreNoPsbtAreRefusedAsUnreadable() {
        val unsigned = bytes(kat06.unsignedPsbt)
        for (psbt in listOf(ByteArray(0), "hello".toByteArray(), kat06.unsignedPsbt.toByteArray(), unsigned.copyOf(unsigned.size - 6))) {
            assertEquals("${psbt.size} bytes", Signed.Refused(SigningRefusal(PsbtSigner.UNREADABLE)), sign(psbt))
        }
    }

    /** The reader's check, and the only one a single input's previous transaction gets. */
    @Test
    fun aSingleInputWhosePreviousTransactionDoesNotMatchIsRefusedAsUnreadable() {
        val sound = Psbt.read(bytes(kat06.unsignedPsbt)).right!!
        val input = sound.inputs.single() as Input.WitnessInput.PartiallySignedWitnessInput
        val previous = input.nonWitnessUtxo!!
        val outPoint = sound.global.tx.txIn.single().outPoint
        val spent = outPoint.index.toInt()

        fun spending(index: Long): Psbt {
            val tx = sound.global.tx
            val txIn = tx.txIn.single().copy(outPoint = outPoint.copy(index = index))
            return sound.copy(global = sound.global.copy(tx = tx.copy(txIn = listOf(txIn))))
        }
        fun with(changed: Input) = sound.copy(inputs = listOf(changed))
        val anotherScript = previous.txOut[spent].publicKeyScript.toByteArray().also { it[it.size - 1] = (it.last() + 1).toByte() }

        val otherOutPoint = ParseFailure.InvalidTxInput("non-witness utxo does not match psbt outpoint")
        val otherOutput = ParseFailure.InvalidTxInput("witness utxo does not match non-witness utxo output")
        val cases = listOf(
            // The same outputs, so only the transaction id tells them apart
            Triple("another transaction", with(input.copy(nonWitnessUtxo = previous.copy(lockTime = previous.lockTime + 1))), otherOutPoint),
            Triple("one past the outputs", spending(previous.txOut.size.toLong()), otherOutPoint),
            Triple("the last index there is", spending(0xffffffffL), otherOutPoint),
            Triple("another amount", with(input.copy(txOut = input.txOut.copy(amount = Satoshi(input.txOut.amount.sat + 1)))), otherOutput),
            Triple("another script", with(input.copy(txOut = input.txOut.copy(publicKeyScript = ByteVector(anotherScript)))), otherOutput),
        )
        for ((label, psbt, failure) in cases) {
            val written = Psbt.write(psbt).toByteArray()
            assertEquals(label, Either.Left(failure), Psbt.read(written))
            assertEquals(label, Signed.Refused(SigningRefusal(PsbtSigner.UNREADABLE)), Signer.sign(written, walletKey(master(kat06), true)))
        }
        // The same PSBT, written the same way with nothing changed, signs
        assertSigned("kat-06", kat06.signedPsbt!!, Signer.sign(Psbt.write(sound).toByteArray(), walletKey(master(kat06), true)))
    }

    @Test
    fun anExceptionWhileSigningIsRefusedAsUnreadableWithItsTextKeptBack() {
        val result = sign(signInput = { _, _, _ -> throw IllegalStateException("internal detail") })
        assertEquals(Signed.Refused(SigningRefusal(PsbtSigner.UNREADABLE)), result)
    }

    @Test
    fun anInputBitcoinKmpWontSignIsRefusedWithoutItsReason() {
        val declined = PsbtSigner.signParsedPsbt(
            Kat06.psbt, walletKey(Kat06.master, isTestnet = true), Kat06.scope,
            signInput = { _, _, index -> Either.Left(UpdateFailure.CannotSignInput(index, "already finalized")) },
        )
        val refusal = (declined as Either.Left).value
        assertEquals(listOf(InputSigningRefusal.declined(0)), refusal.inputs)
        assertEquals("Input #0: Permafrost won't sign this input: it couldn't be checked.", refusal.message)
    }

    @Test
    fun theReviewAndTheSignerBothGiveTheGatesRefusal() {
        // kat-01 spends a coin of the same words with a passphrase: another seed's, on either network
        val notThisWallet = SigningRefusal.of(listOf(InputSigningRefusal.NotThisWallet(0)))
        for ((id, isTestnet, refusal) in listOf(
            Triple("kat-06", false, SigningRefusal(SigningGate.TESTNET_PSBT)),
            Triple("kat-01", false, notThisWallet),
            Triple("kat-01", true, notThisWallet),
        )) {
            val psbt = bytes(KatKit.case(id).unsignedPsbt)
            val key = walletKey(master(kat06), isTestnet)
            assertEquals("$id, testnet wallet: $isTestnet", refusal, (Signer.review(psbt, key) as Review.Readable).refusal)
            assertEquals("$id, testnet wallet: $isTestnet", Signed.Refused(refusal), Signer.sign(psbt, key))
        }
    }
}
