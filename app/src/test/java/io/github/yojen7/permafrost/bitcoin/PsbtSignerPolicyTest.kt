package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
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
import io.github.yojen7.permafrost.btc.ScriptFlags
import io.github.yojen7.permafrost.btc.correctlySpends
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * The previous-transaction rule for segwit v0 inputs as Permafrost applies it on top of
 * the strict default signing policy (`SignPolicy`, carried from vaultovich).
 *
 * The BIP-143 fee attack needs two or more inputs and two signing rounds, so a single-input
 * transaction signs without `PSBT_IN_NON_WITNESS_UTXO`. A multi-input transaction that omits it
 * for any input is refused with nothing signed: releasing the inputs that *could* be signed would
 * hand out the first round of the attack. Permafrost has no override.
 */
class PsbtSignerPolicyTest {

    private val seed = io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
        ""
    )
    private val master = DeterministicWallet.generate(seed)
    private val accountPath = KeyPath("m/84'/1'/0'")
    private val accountKey = master.derivePrivateKey(accountPath)
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)

    private fun key(index: Int) = master.derivePrivateKey(KeyPath("m/84'/1'/0'/0/$index"))

    /** A P2WPKH coin of this wallet together with the transaction that created it. */
    private class Coin(val prevTx: Transaction, val txOut: TxOut) {
        val outPoint: OutPoint get() = OutPoint(prevTx, 0L)
    }

    private fun coin(index: Int, amount: Long = 50_000): Coin {
        val txOut = TxOut(Satoshi(amount), Script.pay2wpkh(key(index).publicKey))
        val prevTx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(txOut),
            0
        )
        return Coin(prevTx, txOut)
    }

    private fun input(coin: Coin, index: Int, withPrevTx: Boolean, sighash: Int? = null) =
        Input.WitnessInput.PartiallySignedWitnessInput(
            coin.txOut, if (withPrevTx) coin.prevTx else null, sighash, emptyMap(),
            mapOf(key(index).publicKey to KeyPathWithMaster(fingerprint, KeyPath("m/84'/1'/0'/0/$index"))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )

    private fun psbtOf(coins: List<Coin>, inputs: List<Input>): Psbt {
        val txIns = coins.map { TxIn(it.outPoint, ByteVector.empty, 0xfffffffeL) }
        val total = coins.sumOf { it.txOut.amount.toLong() }
        val tx = Transaction(2, txIns, listOf(TxOut(Satoshi(total - 1_000), Script.pay2wpkh(key(9).publicKey))), 0)
        val output = Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, listOf(output))
    }

    private fun sign(psbt: Psbt) = PsbtSigner.signParsedPsbt(
        psbt, walletKey(master, true), scope = SingleSigSigningScope(accountPath, ScriptType.P2WPKH),
    )

    @Test
    fun singleInputSignsWithoutThePreviousTransaction() {
        val a = coin(0)
        val result = sign(psbtOf(listOf(a), listOf(input(a, 0, withPrevTx = false))))

        assertTrue("a single-input spend needs no previous transaction: $result", result is Either.Right)
        assertTrue((result as Either.Right).value.inputs[0].partialSigs.isNotEmpty())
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
    fun multiInputWithPreviousTransactionsSigns() {
        val (a, b) = listOf(coin(0), coin(1))
        val result = sign(psbtOf(listOf(a, b), listOf(input(a, 0, withPrevTx = true), input(b, 1, withPrevTx = true))))

        assertTrue("$result", result is Either.Right)
        assertTrue((result as Either.Right).value.inputs.all { it.partialSigs.isNotEmpty() })
    }

    @Test
    fun noSigningCallTakesAnOverride() {
        // "Sign Anyway" is gone, and the network comes with the wallet's key: the signing entry
        // points take no flag at all
        // signParsedPsbt is internal, so its JVM name carries the module; lambdas are left out
        val entryPoint = Regex("(signPsbt|signParsedPsbt)(\\\$app_\\w+)?")
        val entryPoints = PsbtSigner::class.java.declaredMethods.filter { entryPoint.matches(it.name) }
        assertTrue("signing entry points found", entryPoints.isNotEmpty())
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
        val tx = Transaction(
            2,
            listOf(a, b).map { TxIn(it.outPoint, ByteVector.empty, 0xfffffffeL) },
            listOf(TxOut(Satoshi(600_000), attackerScript), TxOut(Satoshi(395_000), Script.pay2wpkh(key(9).publicKey))),
            0
        )
        val outputs = tx.txOut.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        fun round(vararg inputs: Input) = Psbt(Global(0, tx, emptyList(), emptyList()), inputs.toList(), outputs)

        for ((disguise, disguised) in listOf("lying witness UTXO" to disguisedAsForeign(), "no UTXO data" to withoutUtxoData())) {
            val round1 = sign(round(input(a, 0, withPrevTx = true), disguised))
            val round2 = sign(round(disguised, input(b, 1, withPrevTx = true)))

            val sigA = (round1 as? Either.Right)?.value?.inputs?.get(0)?.partialSigs?.get(key(0).publicKey)
            val sigB = (round2 as? Either.Right)?.value?.inputs?.get(1)?.partialSigs?.get(key(1).publicKey)
            if (sigA != null && sigB != null) {
                val combined = tx
                    .updateWitness(0, Script.witnessPay2wpkh(key(0).publicKey, sigA))
                    .updateWitness(1, Script.witnessPay2wpkh(key(1).publicKey, sigB))
                val spendsBoth = runCatching {
                    combined.correctlySpends(
                        mapOf(a.outPoint to a.txOut, b.outPoint to b.txOut),
                        ScriptFlags.STANDARD_SCRIPT_VERIFY_FLAGS
                    )
                }.isSuccess
                assertFalse("[$disguise] the rounds' signatures make a valid transaction paying 1,005,000 sat in fees", spendsBoth)
            }
            // Each round is refused whole for its disguised input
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
        val txIns = listOf(TxIn(ours.outPoint, ByteVector.empty, 0xfffffffeL), TxIn(OutPoint(foreignPrevTx, 0L), ByteVector.empty, 0xfffffffeL))
        val tx = Transaction(2, txIns, listOf(TxOut(Satoshi(79_000), attackerScript)), 0)
        val psbt = Psbt(
            Global(0, tx, emptyList(), emptyList()),
            listOf(input(ours, 0, withPrevTx = true), foreign),
            listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()))
        )

        val result = sign(psbt)

        assertEquals(listOf(InputSigningRefusal.NotThisWallet(1)), refusal(result)?.inputs)
    }
}
