package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.internal.FeeVerification
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtSizeCalculator
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.OP_1
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.createMultiSigMofN
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fee the review screen shows, and whether it can be shown as fact.
 *
 * A segwit v0 or legacy signature commits to its own input's amount at most, so in a transaction
 * with several inputs the fee worked out from the declared amounts holds only if every input
 * proves its amount with its previous transaction. Otherwise the review shows the declared fee
 * marked unverified, because it is still the number that exposes an absurd fee.
 */
class PsbtAnalyzerFeeTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val fingerprint = master.fingerprint()
    private fun key(path: String) = master.derivePrivateKey(KeyPath(path)).publicKey

    private class Coin(val prevTx: Transaction) {
        val txOut: TxOut get() = prevTx.txOut[0]
        val outPoint: OutPoint get() = OutPoint(prevTx, 0L)
    }

    private fun coin(script: List<ScriptElt>, amount: Long) = Coin(
        Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(TxOut(Satoshi(amount), script)),
            0
        )
    )

    private fun p2wpkhCoin(index: Int, amount: Long) = coin(Script.pay2wpkh(key("m/84'/0'/0'/0/$index")), amount)

    private fun p2wpkhInput(coin: Coin, index: Int, withPrevTx: Boolean) = Input.WitnessInput.PartiallySignedWitnessInput(
        coin.txOut, if (withPrevTx) coin.prevTx else null, null, emptyMap(),
        mapOf(key("m/84'/0'/0'/0/$index") to KeyPathWithMaster(fingerprint, KeyPath("m/84'/0'/0'/0/$index"))),
        null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    private fun psbt(coins: List<Coin>, inputs: List<Input>, outputAmounts: List<Long>): Psbt {
        val tx = Transaction(
            2,
            coins.map { TxIn(it.outPoint, ByteVector.empty, 0xfffffffdL) },
            outputAmounts.map { TxOut(Satoshi(it), Script.pay2wpkh(key("m/84'/0'/0'/1/0"))) },
            0
        )
        val outputs = tx.txOut.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    private fun details(coins: List<Coin>, inputs: List<Input>, outputAmounts: List<Long>): PsbtDetails {
        val details = PsbtAnalyzer.getPsbtDetails(psbt(coins, inputs, outputAmounts), isTestnet = false)
        assertNotNull("the analyzer returned no details", details)
        return details!!
    }

    @Test
    fun feeProvenByEveryPreviousTransactionIsVerified() {
        val (a, b) = listOf(p2wpkhCoin(0, 100_000_000), p2wpkhCoin(1, 100_000_000))
        val details = details(listOf(a, b), listOf(p2wpkhInput(a, 0, true), p2wpkhInput(b, 1, true)), listOf(10_000_000, 40_000_000))

        assertEquals(150_000_000L, details.fee)
        assertTrue(details.feeVerified)
    }

    @Test
    fun singleInputFeeIsVerifiedWithoutThePreviousTransaction() {
        // The one BIP-143 signature commits to the only amount there is
        val a = p2wpkhCoin(0, 100_000)
        val details = details(listOf(a), listOf(p2wpkhInput(a, 0, false)), listOf(99_000))

        assertEquals(1_000L, details.fee)
        assertTrue(details.feeVerified)
    }

    /**
     * What proves an amount (F-157): the previous transaction the outpoint spends, holding the output
     * the input shows. The decoder refuses each of these, but an input can be built in memory, as
     * here: a previous transaction that isn't the one spent, an outpoint past its outputs, and a
     * witness UTXO that isn't its output.
     */
    @Test
    fun aPreviousTransactionThatDoesNotMatchTheInputProvesNothing() {
        val (a, b) = listOf(p2wpkhCoin(0, 100_000_000), p2wpkhCoin(1, 100_000_000))
        val sound = p2wpkhInput(b, 1, true)
        val other = p2wpkhCoin(2, 100_000_000)
        val unproven = mapOf(
            "another transaction" to (b.outPoint to sound.copy(nonWitnessUtxo = other.prevTx)),
            // The same output, so only the transaction id tells them apart
            "another transaction with the same output" to (b.outPoint to sound.copy(nonWitnessUtxo = b.prevTx.copy(lockTime = 1L))),
            "outpoint past the outputs" to (OutPoint(b.prevTx, 1L) to sound),
            "another amount" to (b.outPoint to sound.copy(txOut = b.txOut.copy(amount = Satoshi(1)))),
        )
        for ((label, spend) in unproven) {
            val (outPoint, input) = spend
            val base = psbt(listOf(a, b), listOf(p2wpkhInput(a, 0, true), input), listOf(10_000_000, 40_000_000))
            val tx = base.global.tx
            val psbt = base.copy(global = base.global.copy(tx = tx.copy(txIn = listOf(tx.txIn[0], tx.txIn[1].copy(outPoint = outPoint)))))
            assertFalse(label, FeeVerification.isFeeVerifiable(psbt))
            assertEquals(label, listOf(InputSigningRefusal.MissingPreviousTransaction(1)), FeeVerification.missingPreviousTransactions(psbt))
        }
        // The same two inputs as they should be
        val psbt = psbt(listOf(a, b), listOf(p2wpkhInput(a, 0, true), sound), listOf(10_000_000, 40_000_000))
        assertTrue(FeeVerification.isFeeVerifiable(psbt))
        assertEquals(emptyList<InputSigningRefusal>(), FeeVerification.missingPreviousTransactions(psbt))
    }

    /**
     * Two inputs of ours with witness UTXOs only, as several coordinators send multi-input segwit
     * PSBTs over QR: 1 + 1 BTC in, 0.1 BTC out plus 0.4 BTC change, so 1.5 BTC of fee. Signing is
     * refused. The declared fee is still reported, marked unverified.
     */
    @Test
    fun multiInputFeeWithoutPreviousTransactionsIsReportedButNotVerified() {
        val (a, b) = listOf(p2wpkhCoin(0, 100_000_000), p2wpkhCoin(1, 100_000_000))
        val details = details(listOf(a, b), listOf(p2wpkhInput(a, 0, false), p2wpkhInput(b, 1, false)), listOf(10_000_000, 40_000_000))

        assertEquals("the declared fee is still reported", 150_000_000L, details.fee)
        assertFalse("but no previous transaction proves it", details.feeVerified)
    }

    /**
     * Input 1 carries no UTXO data, so it declares no amount and used to count as 0: the screen
     * showed a fee of 5,000 sat where signing that coin as well would pay 1,005,000 sat.
     */
    @Test
    fun inputThatDeclaresNoAmountGivesNoFeeRatherThanAnUnderstatedOne() {
        val (a, b) = listOf(p2wpkhCoin(0, 1_000_000), p2wpkhCoin(1, 1_000_000))
        val withoutUtxo = Input.PartiallySignedInputWithoutUtxo(
            null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val details = details(listOf(a, b), listOf(p2wpkhInput(a, 0, true), withoutUtxo), listOf(600_000, 395_000))

        assertNull(details.fee)
        assertFalse(details.feeVerified)
        // Its own amount is unknown too, not 0: the review shows it as such
        assertEquals(listOf(1_000_000L, null), details.inputs.map { it.value })
    }

    @Test
    fun taprootInputsAreNotExemptAndCantBeSized() {
        // Permafrost doesn't read other signers' Taproot inputs: two of them without their previous
        // transactions leave the fee unverified, the size unknown, and the PSBT refused
        val coins = (0..1).map { index ->
            val internalKey = XonlyPublicKey(key("m/86'/0'/0'/0/$index"))
            coin(listOf(OP_1, OP_PUSHDATA(internalKey.value)), 100_000)
        }
        val inputs = coins.map { coin ->
            Input.WitnessInput.PartiallySignedWitnessInput(
                coin.txOut, null, null, emptyMap(), emptyMap(),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
            )
        }
        val details = details(coins, inputs, listOf(199_000))

        assertEquals(1_000L, details.fee)
        assertFalse(details.feeVerified)
        assertNull(details.virtualSize)
    }

    /** An input spending [coin] as a witness input, with no derivation and no previous transaction. */
    private fun witnessInput(coin: Coin) = Input.WitnessInput.PartiallySignedWitnessInput(
        coin.txOut, null, null, emptyMap(), emptyMap(),
        null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    @Test
    fun aPsbtWithAnInputThatIsntNativeSegwitIsRefused() {
        val ours = p2wpkhCoin(0, 100_000)
        assertNull(PsbtAnalyzer.unsupportedInputRefusal(psbt(listOf(ours), listOf(p2wpkhInput(ours, 0, true)), listOf(99_000))))

        val key = key("m/84'/0'/0'/0/5")
        val others = listOf(
            coin(Script.pay2pkh(key), 100_000),
            coin(Script.pay2sh(Script.pay2wpkh(key)), 100_000),
            coin(Script.pay2wsh(Script.createMultiSigMofN(1, listOf(key))), 100_000),
            coin(listOf(OP_1, OP_PUSHDATA(XonlyPublicKey(key).value)), 100_000),
        )
        for (other in others) {
            val psbt = psbt(listOf(ours, other), listOf(p2wpkhInput(ours, 0, true), witnessInput(other)), listOf(199_000))
            assertEquals(PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL, PsbtAnalyzer.unsupportedInputRefusal(psbt))
            assertNull(PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = false)!!.virtualSize)
        }
        // An input that doesn't say what it spends can't be sized either
        val withoutUtxo = Input.PartiallySignedInputWithoutUtxo(
            null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val other = p2wpkhCoin(1, 100_000)
        assertEquals(
            PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL,
            PsbtAnalyzer.unsupportedInputRefusal(psbt(listOf(ours, other), listOf(p2wpkhInput(ours, 0, true), withoutUtxo), listOf(199_000)))
        )
    }

    @Test
    fun nativeSegwitInputsAreSized() {
        val (a, b) = listOf(p2wpkhCoin(0, 1_000_000), p2wpkhCoin(1, 1_000_000))
        val details = details(listOf(a, b), listOf(p2wpkhInput(a, 0, true), p2wpkhInput(b, 1, true)), listOf(600_000, 395_000))
        // Two P2WPKH inputs with estimated signatures and two P2WPKH outputs
        assertEquals(208, details.virtualSize)
    }

    @Test
    fun twentyInputsMatchTheGroundRegtestSize() {
        val coins = (0 until 20).map { p2wpkhCoin(it, 100_000) }
        val inputs = coins.mapIndexed { index, coin -> p2wpkhInput(coin, index, true) }
        val psbt = psbt(coins, inputs, listOf(100_000, 100_000))
        assertEquals(1_428, PsbtSizeCalculator.calculateVirtualSize(psbt, psbt.global.tx))
    }

    @Test
    fun suppliedSignaturesAreCountedAtTheirActualLength() {
        val coin = p2wpkhCoin(0, 100_000)
        for ((signatureSize, expected) in listOf(70 to 140, 71 to 141, 72 to 141)) {
            val input = p2wpkhInput(coin, 0, true).copy(
                partialSigs = mapOf(key("m/84'/0'/0'/0/0") to ByteVector(ByteArray(signatureSize)))
            )
            val psbt = psbt(listOf(coin), listOf(input), listOf(50_000, 40_000))
            assertEquals("signature size $signatureSize", expected, PsbtSizeCalculator.calculateVirtualSize(psbt, psbt.global.tx))
        }
    }
}
