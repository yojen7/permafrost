package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.OutputSigningRefusal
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
import io.github.yojen7.permafrost.btc.OP_1
import io.github.yojen7.permafrost.btc.OP_2
import io.github.yojen7.permafrost.btc.OP_PUSHDATA
import io.github.yojen7.permafrost.btc.OP_RETURN
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.createMultiSigMofN
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/**
 * No signature for a transaction with an output whose script only looks like an address's: a
 * standard template written with a longer push than it needs, such as
 * `OP_0 OP_PUSHDATA1 0x14 <hash160>`. It is not a witness program, so anyone can spend it, and the
 * address it resembles is not where its coins go. No honest wallet pays such a script. It is one of
 * the outputs that are not an address (`OutputAddressRule`; the rest are in `OutputAddressRuleTest`).
 */
class PsbtSignerLookalikeOutputTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val accountPath = KeyPath("m/84'/0'/0'")
    private val accountKey = master.derivePrivateKey(accountPath)
    private val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
    private val other = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey
    private val payee = Script.write(Script.pay2wpkh(other))

    private fun key(branch: Long, index: Long) = master.derivePrivateKey(accountPath.append(listOf(branch, index)))
    private val change = Script.write(Script.pay2wpkh(key(1, 0).publicKey))

    /**
     * [script] with its direct push at [at] (a length byte below 0x4c) rewritten with [opcode]:
     * OP_PUSHDATA1 (`4c n`), OP_PUSHDATA2 (`4d n 00`) or OP_PUSHDATA4 (`4e n 00 00 00`).
     */
    private fun widenPush(script: ByteArray, at: Int, opcode: Int = 0x4c): ByteArray {
        val length = script[at]
        val prefix = when (opcode) {
            0x4c -> byteArrayOf(0x4c, length)
            0x4d -> byteArrayOf(0x4d, length, 0)
            0x4e -> byteArrayOf(0x4e, length, 0, 0, 0)
            else -> error("not a pushdata opcode")
        }
        return script.copyOfRange(0, at) + prefix + script.copyOfRange(at + 1, script.size)
    }

    private val prevTx = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
        listOf(TxOut(Satoshi(100_000), Script.pay2wpkh(key(0, 0).publicKey))),
        0
    )

    private fun input(withPrevTx: Boolean = true) = Input.WitnessInput.PartiallySignedWitnessInput(
        prevTx.txOut[0], if (withPrevTx) prevTx else null, null, emptyMap(),
        mapOf(key(0, 0).publicKey to KeyPathWithMaster(fingerprint, accountPath.append(listOf(0L, 0L)))),
        null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    private fun psbt(vararg scripts: ByteArray, input: Input = input()): Psbt {
        val txOuts = scripts.mapIndexed { i, script -> TxOut(Satoshi(if (i == 0) 10_000L else 1_000L), script) }
        val tx = Transaction(2, listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffdL)), txOuts, 0)
        val outputs = txOuts.map { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) }
        return Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), outputs)
    }

    private fun sign(psbt: Psbt) = PsbtSigner.signParsedPsbt(
        psbt, walletKey(master, false), scope = SingleSigSigningScope(accountPath, ScriptType.P2WPKH),
    )

    private fun refusals(psbt: Psbt): List<OutputSigningRefusal> {
        val result = sign(psbt)
        assertTrue("a signature was released: $result", result is Either.Left)
        val refusal = (result as Either.Left).value
        assertTrue("refused for its inputs: $refusal", refusal.inputs.isEmpty())
        return refusal.outputs
    }

    @Test
    fun aWidenedCopyOfTheWalletsChangeScriptIsNotSigned() {
        val refusal = refusals(psbt(payee, widenPush(change, 1))).single()

        assertEquals(OutputSigningRefusal.AddressLookalike(1), refusal)
        assertEquals(
            "Output #1: This output pays a script that looks like an address but is not one, so its coins would " +
                "not go to that address: anyone could take them, or they could be lost. Permafrost pays only the " +
                "five standard address types (P2PKH, P2SH, P2WPKH, P2WSH and P2TR), so it refused.",
            refusal.message
        )
    }

    @Test
    fun everyAddressTemplateWithAWiderPushIsRefused() {
        val p2wsh = Script.write(Script.pay2wsh(ByteArray(10) { 7 }))
        val p2tr = Script.write(listOf(OP_1, OP_PUSHDATA(XonlyPublicKey(other).value)))
        val p2pkh = Script.write(Script.pay2pkh(other))
        val p2sh = Script.write(Script.pay2sh(Script.pay2wpkh(other)))
        for ((label, script) in listOf(
            "P2WPKH, OP_PUSHDATA2" to widenPush(payee, 1, 0x4d),
            "P2WPKH, OP_PUSHDATA4" to widenPush(payee, 1, 0x4e),
            "P2WSH" to widenPush(p2wsh, 1),
            "P2TR" to widenPush(p2tr, 1),
            "P2PKH" to widenPush(p2pkh, 2),
            "P2SH" to widenPush(p2sh, 1),
        )) {
            assertEquals(label, listOf(OutputSigningRefusal.AddressLookalike(0)), refusals(psbt(script, change)))
        }
    }

    @Test
    fun aPayToAnchorOutputIsRefused() {
        // OP_1 <0x4e73>: the pay-to-anchor output that coordinators add for fee bumping. Anyone can
        // spend it, by design, so it is not an address whose owner can protect the coins
        val anchor = byteArrayOf(0x51, 0x02, 0x4e, 0x73)

        assertEquals(listOf(OutputSigningRefusal.TaprootWrongLength(2, 2)), refusals(psbt(payee, change, anchor)))
    }

    @Test
    fun aPayToAnchorWrittenWithAWiderPushIsRefused() {
        val refusal = refusals(psbt(payee, widenPush(byteArrayOf(0x51, 0x02, 0x4e, 0x73), 1))).single()

        assertEquals(OutputSigningRefusal.AddressLookalike(1), refusal)
    }

    @Test
    fun aVersion2WitnessProgramOf32BytesIsRefused() {
        // The shape of BIP-360's P2MR output: no soft fork gives it rules yet, so anyone can spend it
        val v2 = Script.write(listOf(OP_2, OP_PUSHDATA(ByteArray(32) { 9 })))

        assertEquals(listOf(OutputSigningRefusal.FutureSegwitVersion(2, 2)), refusals(psbt(payee, change, v2)))
    }

    @Test
    fun theRefusalStandsWithoutThePreviousTransaction() {
        val refusals = refusals(psbt(payee, widenPush(change, 1), input = input(withPrevTx = false)))
        assertEquals(listOf(OutputSigningRefusal.AddressLookalike(1)), refusals)
    }

    @Test
    fun standardOutputsStillSign() {
        val result = sign(psbt(payee, change))

        assertTrue("$result", result is Either.Right)
        assertTrue((result as Either.Right).value.inputs[0].partialSigs.isNotEmpty())
    }

    @Test
    fun scriptsWithoutAnAddressAreRefused() {
        val opReturn = Script.write(listOf(OP_RETURN, OP_PUSHDATA("data".toByteArray())))
        val bareMultisig = Script.write(Script.createMultiSigMofN(1, listOf(other)))

        assertEquals(
            listOf(OutputSigningRefusal.DataOutput(2), OutputSigningRefusal.NoAddress(3)),
            refusals(psbt(payee, change, opReturn, bareMultisig))
        )
    }
}
