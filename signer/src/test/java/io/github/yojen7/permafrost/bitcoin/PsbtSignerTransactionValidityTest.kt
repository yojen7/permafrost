package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.MESSAGE_SIGNING_REFUSAL
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.signer.internal.TransactionValidity
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * No signature for a transaction that can never be valid: one with no outputs, or whose outputs
 * are worth more than its inputs or add up to more than 21 million BTC. Such a transaction can't
 * confirm, so no funds are at risk, but the review screen would show it with a negative fee or none,
 * and a careful signer refuses SIGHASH_ALL over it.
 */
class PsbtSignerTransactionValidityTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val accountPath = KeyPath("m/84'/0'/0'")
    private val accountKey = master.derivePrivateKey(accountPath)
    private val fingerprint = master.fingerprint()
    private val payee = Script.pay2wpkh(DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey)

    private fun key(index: Int) = master.derivePrivateKey(accountPath.append(listOf(0L, index.toLong())))

    private fun prevTx(index: Int, amount: Long) = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(amount), Script.pay2wpkh(key(index).publicKey))),
        0
    )

    private fun input(prevTx: Transaction, index: Int, withPrevTx: Boolean = true) =
        Input.WitnessInput.PartiallySignedWitnessInput(
            prevTx.txOut[0], if (withPrevTx) prevTx else null, null, emptyMap(),
            mapOf(key(index).publicKey to KeyPathWithMaster(fingerprint, accountPath.append(listOf(0L, index.toLong())))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )

    private fun psbt(prevTxs: List<Transaction>, inputs: List<Input>, txOuts: List<TxOut>): Psbt {
        val tx = Transaction(2, prevTxs.map { TxIn(OutPoint(it, 0L), ByteVector.empty, 0xfffffffdL) }, txOuts, 0)
        val outputs = txOuts.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    private fun sign(psbt: Psbt) = PsbtSigner.signParsedPsbt(
        psbt, walletKey(master, false), scope = SingleSigSigningScope(accountPath),
    )

    /** The refusal of the whole transaction, with no input named, and nothing signed. */
    private fun transactionRefusal(result: Either<SigningRefusal, Psbt>): SigningRefusal {
        assertTrue("a signature was released: $result", result is Either.Left)
        val refusal = (result as Either.Left).value
        assertEquals(emptyList<InputSigningRefusal>(), refusal.inputs)
        assertTrue(refusal.outputs.isEmpty())
        return refusal
    }

    private fun neverValid(why: String) =
        SigningRefusal("This transaction can never be valid: $why. Check it in Sparrow and make it again.")

    @Test
    fun negativeOutputIsRefusedAfterDecoding() {
        val a = prevTx(0, 100_000)
        val spend = psbt(listOf(a), listOf(input(a, 0)), listOf(TxOut(Satoshi(-1), payee)))
        val decoded = (Psbt.read(Psbt.write(spend).toByteArray()) as Either.Right).value
        assertTrue(transactionRefusal(sign(decoded)).message.contains("negative"))
    }

    @Test
    fun transactionWithoutOutputsIsNotSigned() {
        val a = prevTx(0, 100_000)
        val psbt = psbt(listOf(a), listOf(input(a, 0)), emptyList())
        assertTrue("the decoder accepts it, so only the signer can refuse", Psbt.read(Psbt.write(psbt).toByteArray()) is Either.Right)

        assertEquals(neverValid("it has no outputs"), transactionRefusal(sign(psbt)))
    }

    @Test
    fun outputsAddingUpPastTwentyOneMillionBtcAreNotSigned() {
        // Each output is within the decoder's bound; the fewest maximal ones whose sum wraps a Long
        val maxMoney = Satoshi.MAX_MONEY.sat
        val txOuts = List((Long.MAX_VALUE / maxMoney + 1).toInt()) { TxOut(Satoshi(maxMoney), payee) }
        assertTrue("a plain sum wraps to a negative total", txOuts.sumOf { it.amount.sat } < 0)
        val a = prevTx(0, 100_000)

        assertEquals(
            neverValid("an amount is negative or over 21 million BTC, or the total exceeds 21 million BTC"),
            transactionRefusal(sign(psbt(listOf(a), listOf(input(a, 0)), txOuts)))
        )
    }

    @Test
    fun inputsAddingUpPastTwentyOneMillionBtcAreNotSigned() {
        // Two coins of 21 million BTC each, with their previous transactions: each amount is in
        // range, their sum is not
        val maxMoney = Satoshi.MAX_MONEY.sat
        val (a, b) = listOf(prevTx(0, maxMoney), prevTx(1, maxMoney))
        val psbt = psbt(listOf(a, b), listOf(input(a, 0), input(b, 1)), listOf(TxOut(Satoshi(99_000), payee)))

        assertEquals(neverValid("an amount is negative or over 21 million BTC, or the total exceeds 21 million BTC"), transactionRefusal(sign(psbt)))
    }

    @Test
    fun theGateWipesEveryKeyItDerivedWhenALaterCheckRefuses() {
        val scope = SingleSigSigningScope(accountPath)
        val (a, b) = listOf(prevTx(0, 100_000), prevTx(1, 100_000))
        val refused = mapOf(
            // An output that is no address (check 6)
            "output" to psbt(listOf(a), listOf(input(a, 0)), listOf(TxOut(Satoshi(1_000), listOf(OP_RETURN)))),
            // Outputs worth more than the inputs (check 7)
            "validity" to psbt(listOf(a), listOf(input(a, 0)), listOf(TxOut(Satoshi(150_000), payee))),
            // Two inputs, one without its previous transaction (check 8)
            "previous transaction" to psbt(listOf(a, b), listOf(input(a, 0), input(b, 1, withPrevTx = false)), listOf(TxOut(Satoshi(150_000), payee))),
        )
        for ((label, psbt) in refused) {
            val derived = ArrayList<PrivateKey>()
            val result = SigningGate.check(psbt, walletKey(master, false), scope = scope) { derived += it }
            assertTrue("$label: $result", result is Either.Left)
            assertEquals(label, psbt.inputs.size, derived.size)
            assertTrue(label, derived.all { key -> key.value.toByteArray().all { it == 0.toByte() } })
        }
    }

    @Test
    fun theGateWipesEveryKeyItDerivedWhenALaterStepThrows() {
        val scope = SingleSigSigningScope(accountPath)
        val (a, b) = listOf(prevTx(0, 100_000), prevTx(1, 100_000))
        val signable = psbt(listOf(a, b), listOf(input(a, 0), input(b, 1)), listOf(TxOut(Satoshi(150_000), payee)))
        val open = walletKey(master, false)
        val throwsAfter = object : WalletKey by open {
            override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? {
                open.withMaster(use)
                throw IllegalStateException("after the keys")
            }
        }
        // While the second input's key is made, and once every key and the account are
        for ((label, holder, throwAt) in listOf(Triple("second key", open, 2), Triple("after the keys", throwsAfter, 0))) {
            val derived = ArrayList<PrivateKey>()
            assertThrows(label, IllegalStateException::class.java) {
                SigningGate.check(signable, holder, scope) {
                    derived += it
                    if (derived.size == throwAt) throw IllegalStateException(label)
                }
            }
            assertEquals(label, 2, derived.size)
            assertTrue(label, derived.all { k -> k.value.toByteArray().all { it == 0.toByte() } })
        }
    }

    @Test
    fun aTransactionThatCanNeverBeValidIsReportedAsSuch() {
        // Input 1 lacks its previous transaction, which alone would hold the attempt back; no
        // previous transaction could make these outputs affordable, so that is the reason given.
        val (a, b) = listOf(prevTx(0, 100_000), prevTx(1, 100_000))
        val psbt = psbt(listOf(a, b), listOf(input(a, 0), input(b, 1, withPrevTx = false)), listOf(TxOut(Satoshi(250_000), payee)))

        val refusal = transactionRefusal(sign(psbt))
        assertTrue(refusal.message, refusal.message.startsWith("This transaction can never be valid: its outputs"))
    }

    @Test
    fun transactionWithoutInputsIsNotSigned() {
        // With a 0-sat output nothing else refuses it: it came back signed, with no signature
        for (amount in listOf(0L, 1_000L)) {
            val psbt = psbt(emptyList(), emptyList(), listOf(TxOut(Satoshi(amount), payee)))
            assertEquals("$amount sats", neverValid("it has no inputs"), transactionRefusal(sign(psbt)))
        }
    }

    @Test
    fun transactionSpendingOneOutpointTwiceIsNotSigned() {
        val a = prevTx(0, 100_000)
        val psbt = psbt(listOf(a, a), listOf(input(a, 0), input(a, 0)), listOf(TxOut(Satoshi(150_000), payee)))
        assertEquals(neverValid("it spends the same coin more than once"), transactionRefusal(sign(psbt)))
    }

    @Test
    fun transactionSpendingACoinbaseOutpointIsNotSigned() {
        val a = prevTx(0, 100_000)
        val base = psbt(listOf(a), listOf(input(a, 0, withPrevTx = false)), listOf(TxOut(Satoshi(90_000), payee)))
        val tx = base.global.tx.copy(
            txIn = listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL))
        )
        val psbt = base.copy(global = base.global.copy(tx = tx))
        assertEquals(neverValid("it spends a coinbase outpoint"), transactionRefusal(sign(psbt)))
    }

    @Test
    fun zeroAmountsAreNotInvalidButAMessageSigningPsbtIsRefusedAsOne() {
        // The shape of a BIP-322 to_sign transaction: a 0-sat input and a 0-sat OP_RETURN output.
        // Nothing here rules it out; the signing gate refuses it as a message-signing request.
        val toSpend = prevTx(0, 0)
        val opReturn = TxOut(Satoshi(0), listOf(OP_RETURN))
        val psbt = psbt(listOf(toSpend), listOf(input(toSpend, 0)), listOf(opReturn))

        assertNull(TransactionValidity.invalidReason(psbt))
        assertEquals(Either.Left(SigningRefusal(MESSAGE_SIGNING_REFUSAL)), sign(psbt))
    }
}
