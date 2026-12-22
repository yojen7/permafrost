package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The previous-transaction rule for segwit v0 inputs (`FeeVerification`), through the signer.
 *
 * The BIP-143 fee attack needs two or more inputs and two signing rounds, so a single-input
 * transaction signs without `PSBT_IN_NON_WITNESS_UTXO`. A multi-input transaction that omits it
 * for any input is refused with nothing signed: releasing the inputs that *could* be signed would
 * hand out the first round of the attack. Permafrost has no override.
 */
class PsbtSignerPolicyTest : SpendFixture(isTestnet = true) {

    private fun coin(index: Int): Transaction = coin(index, 50_000)

    /** [coins] spent to receive address 9, less 1,000 sat. */
    private fun psbtOf(coins: List<Transaction>, inputs: List<Input>): Psbt {
        val total = coins.sumOf { it.txOut[0].amount.toLong() }
        return psbt(coins, inputs, listOf(TxOut(Satoshi(total - 1_000), Script.pay2wpkh(key(9).publicKey))))
    }

    @Test
    fun singleInputSignsWithoutThePreviousTransaction() {
        val a = coin(0)
        val result = sign(psbtOf(listOf(a), listOf(input(a, 0, withPrevTx = false))))

        assertTrue("a single-input spend needs no previous transaction: $result", result is Either.Right)
        assertTrue((result as Either.Right).value.inputs[0].partialSigs.isNotEmpty())
    }

    @Test
    fun aPartialSignatureForAnotherKeyIsRefused() {
        val a = coin(0)
        val foreignKey = DeterministicWallet.generate(ByteArray(32) { 9 }).publicKey
        val withSignature = input(a, 0, true).copy(partialSigs = mapOf(foreignKey to ByteVector(ByteArray(71))))
        val result = sign(psbtOf(listOf(a), listOf(withSignature)))
        assertEquals(
            listOf(InputSigningRefusal.Other(0, "it carries a partial signature for another key")),
            (result as Either.Left).value.inputs,
        )
    }

    @Test
    fun anOwnKeyPartialSignatureDoesNotChangeTheSignedBytes() {
        val a = coin(0)
        val plain = psbtOf(listOf(a), listOf(input(a, 0, true)))
        val withSignature = psbtOf(
            listOf(a),
            listOf(input(a, 0, true).copy(partialSigs = mapOf(key(0).publicKey to ByteVector(ByteArray(70))))),
        )
        val first = (sign(plain) as Either.Right).value
        val second = (sign(withSignature) as Either.Right).value
        assertEquals(Psbt.write(first), Psbt.write(second))
    }

    @Test
    fun inputFieldsOutsideTheP2wpkhSetAreRefusedByType() {
        val a = coin(0)
        val base = input(a, 0, true)
        val cases = listOf(
            "04" to base.copy(redeemScript = emptyList()),
            "05" to base.copy(witnessScript = emptyList()),
            "0a" to base.copy(ripemd160 = setOf(ByteVector("01"))),
            "0b" to base.copy(sha256 = setOf(ByteVector("01"))),
            "0c" to base.copy(hash160 = setOf(ByteVector("01"))),
            "0d" to base.copy(hash256 = setOf(ByteVector("01"))),
            "fc" to base.copy(unknown = listOf(DataEntry(ByteVector("fc"), ByteVector.empty))),
            "fd" to base.copy(unknown = listOf(DataEntry(ByteVector("fd"), ByteVector.empty))),
        )
        for ((type, changed) in cases) {
            val result = sign(psbtOf(listOf(a), listOf(changed)))
            val message = (result as Either.Left).value.message
            assertTrue(type, message.contains("PSBT input field 0x$type"))
        }
    }

    @Test
    fun multiInputWithoutPreviousTransactionsIsRefusedWithNothingSigned() {
        val (a, b) = listOf(coin(0), coin(1))
        val result = sign(psbtOf(listOf(a, b), listOf(input(a, 0, withPrevTx = false), input(b, 1, withPrevTx = false))))

        assertTrue("expected a refusal: $result", result is Either.Left)
        val refusals = (result as Either.Left).value.inputs
        assertEquals(listOf(0, 1), refusals.map { it.inputIndex })
        assertTrue(refusals.all { it is InputSigningRefusal.MissingPreviousTransaction })
    }

    @Test
    fun signaturesAreWithheldWhenOnlySomeInputsCarryThePreviousTransaction() {
        // Input 0 could be signed on its own. Releasing it would be the first round of the attack.
        val (a, b) = listOf(coin(0), coin(1))
        val result = sign(psbtOf(listOf(a, b), listOf(input(a, 0, withPrevTx = true), input(b, 1, withPrevTx = false))))

        assertTrue("the whole attempt must be held back: $result", result is Either.Left)
        val refusals = (result as Either.Left).value.inputs
        assertEquals(listOf(1), refusals.map { it.inputIndex })
        assertTrue(refusals.single() is InputSigningRefusal.MissingPreviousTransaction)
    }

    @Test
    fun noSigningCallTakesAnOverride() {
        // "Sign Anyway" is gone, and the network comes with the wallet's key: the signing entry
        // points take no flag at all
        // signParsedPsbt is internal, so its JVM name carries the module's; generated methods (default
        // arguments, lambdas) are left out
        val names = setOf("signPsbt", "signParsedPsbt")
        val entryPoints = PsbtSigner::class.java.declaredMethods.filter { !it.isSynthetic && it.name.substringBefore('$') in names }
        assertEquals("both signing entry points found: $entryPoints", names, entryPoints.map { it.name.substringBefore('$') }.toSet())
        for (method in entryPoints) {
            assertEquals(method.toString(), 0, method.parameterTypes.count { it == java.lang.Boolean.TYPE })
        }
        // The door the app uses takes the PSBT's bytes and the wallet's key, and nothing else
        val door = Signer::class.java.declaredMethods.filter { it.name == "sign" || it.name == "review" }
        assertEquals(2, door.size)
        for (method in door) {
            assertEquals(method.toString(), listOf(ByteArray::class.java, WalletKey::class.java), method.parameterTypes.toList())
        }
    }

    // ========== Inputs passed off as someone else's ==========

    private val attackerScript = Script.pay2wpkh(DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey)

    /** A coin of ours presented as someone else's: a witness UTXO that lies about script and amount. */
    private fun disguisedAsForeign(): Input = Input.WitnessInput.PartiallySignedWitnessInput(
        TxOut(Satoshi(546), attackerScript), null, null, emptyMap(), emptyMap(),
        null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    /** A coin of ours presented with no UTXO data at all; its amount counts as 0 in the fee shown. */
    private fun withoutUtxoData(): Input = Input.PartiallySignedInputWithoutUtxo(
        null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    private fun refusal(result: Either<SigningRefusal, Psbt>) = (result as? Either.Left)?.value

    /**
     * The BIP-143 fee attack in two rounds over one unsigned transaction. Coins A and B are ours,
     * 1,000,000 sat each, and the outputs total 995,000 sat. Round 1 presents A in full and B
     * disguised as someone else's; round 2 the reverse. A disguised input used to be skipped and the
     * previous-transaction rule only looked at the inputs being signed, so each round signed its one
     * input while the screen showed a fee of about 5,500 sat (5,000 with no UTXO data). Together the
     * two signatures make a valid transaction that pays 1,005,000 sat in fees. Now a disguised input
     * is not this wallet's coin, or not native segwit, and either refuses the whole round.
     */
    @Test
    fun twoRoundsThatEachDisguiseTheOtherCoinYieldNoCombinableSignatures() {
        val (a, b) = listOf(coin(0, amount = 1_000_000), coin(1, amount = 1_000_000))
        val txOuts = listOf(TxOut(Satoshi(600_000), attackerScript), TxOut(Satoshi(395_000), Script.pay2wpkh(key(9).publicKey)))
        fun round(vararg inputs: Input) = psbt(listOf(a, b), inputs.toList(), txOuts)

        for ((disguise, disguised) in listOf("lying witness UTXO" to disguisedAsForeign(), "no UTXO data" to withoutUtxoData())) {
            val round1 = sign(round(input(a, 0, withPrevTx = true), disguised))
            val round2 = sign(round(disguised, input(b, 1, withPrevTx = true)))

            // Each round is refused whole for its disguised input, so neither yields a signature
            assertTrue("[$disguise] round 1: $round1", round1 is Either.Left)
            assertTrue("[$disguise] round 2: $round2", round2 is Either.Left)
            if (disguised is Input.WitnessInput) {
                assertEquals(listOf(InputSigningRefusal.NotThisWallet(1)), refusal(round1)?.inputs)
                assertEquals(listOf(InputSigningRefusal.NotThisWallet(0)), refusal(round2)?.inputs)
            } else {
                assertEquals(SigningRefusal(PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL), refusal(round1))
                assertEquals(SigningRefusal(PsbtAnalyzer.UNSUPPORTED_INPUT_REFUSAL), refusal(round2))
            }
        }
    }

    @Test
    fun aForeignInputRefusesTheWholeTransactionEvenWithItsPreviousTransaction() {
        // A payjoin or coinjoin: the other party's input proves its amount, so the fee is known,
        // but it is not this wallet's coin. Permafrost signs a transaction only when every input is
        // its own.
        val ours = coin(0)
        val foreignPrevTx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32("01".repeat(32))), 0L), ByteVector.empty, 0xffffffffL)),
            listOf(TxOut(Satoshi(30_000), attackerScript)),
            0
        )
        val foreign = Input.WitnessInput.PartiallySignedWitnessInput(
            foreignPrevTx.txOut[0], foreignPrevTx, null, emptyMap(), emptyMap(),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val psbt = psbt(
            listOf(ours, foreignPrevTx),
            listOf(input(ours, 0, withPrevTx = true), foreign),
            listOf(TxOut(Satoshi(79_000), attackerScript))
        )

        val result = sign(psbt)

        assertEquals(listOf(InputSigningRefusal.NotThisWallet(1)), refusal(result)?.inputs)
    }
}
