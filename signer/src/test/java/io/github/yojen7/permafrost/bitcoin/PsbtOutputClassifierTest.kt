package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.AddressCheckResult
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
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
import io.github.yojen7.permafrost.signer.internal.OutputOwnership
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptElt
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the review screen decides which outputs are the wallet's: `Psbt.verifyOutput` (carried)
 * first, then the gap scan, once, for everything it does not prove ours. The decision table on
 * given verdicts and scan results ([PsbtOutputClassifier.classifyScripts]), then end to end on
 * real PSBTs ([PsbtOutputClassifier.classify], as `Signer.review` calls it).
 */
class PsbtOutputClassifierTest {

    private val notFound: AddressCheckResult? = null
    private fun found(isChange: Boolean) = AddressCheckResult(3, isChange)

    /** An output script; the decision table never looks into it. */
    private fun script(n: Int) = ByteVector(byteArrayOf(0x00, 0x14) + ByteArray(20) { n.toByte() })

    /** The scan, finding [result] (when it is one) for every script it is given. */
    private fun scanFinding(result: AddressCheckResult?): (Set<ByteVector>) -> Map<ByteVector, AddressCheckResult> =
        { scripts -> if (result == null) emptyMap() else scripts.associateWith { result } }

    /** One output, with [verdict] (none: the check threw) and what the scan finds for it. */
    private fun classifyOne(verdict: OutputOwnership?, scanResult: AddressCheckResult?): PsbtOutputOwnership =
        PsbtOutputClassifier.classifyScripts(listOf(script(1)), { verdict ?: error("no verdict") }, scanFinding(scanResult)).single()

    // ========== Decision table ==========

    @Test
    fun provenOursSkipsTheScan() {
        var scanned = false
        val result = PsbtOutputClassifier.classifyScripts(
            listOf(script(1)),
            { OutputOwnership.Ours(branch = 1, index = 7) },
            { scanned = true; emptyMap() }
        )
        assertEquals(listOf(PsbtOutputOwnership.Ours(isChange = true, index = 7)), result)
        assertTrue("an Ours verdict is proof; the scan must not run", !scanned)
    }

    @Test
    fun externalFallsBackToTheScan() {
        // Coordinators leave derivation entries off outputs they don't recognize as the wallet's
        assertEquals(PsbtOutputOwnership.Ours(isChange = false, index = 3), classifyOne(OutputOwnership.External, found(false)))
        assertEquals(PsbtOutputOwnership.External, classifyOne(OutputOwnership.External, notFound))
    }

    @Test
    fun mismatchTheScanCannotPlaceIsFlagged() {
        assertEquals(PsbtOutputOwnership.ClaimMismatch, classifyOne(OutputOwnership.Mismatch, notFound))
    }

    @Test
    fun mismatchThatTheScanFindsIsStillOurs() {
        // The declared path was wrong, but the script provably pays this wallet
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 3), classifyOne(OutputOwnership.Mismatch, found(true)))
    }

    @Test
    fun withoutAVerdictOnlyTheScanDecides() {
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 3), classifyOne(null, found(true)))
        assertEquals(PsbtOutputOwnership.External, classifyOne(null, null))
    }

    @Test
    fun oursAtAnIndexNoWalletScansIsNotChange() {
        // Coins sent that deep would get the CHANGE badge, stay out of "Sending", and never be
        // found by the coordinator again
        assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000), classifyOne(OutputOwnership.Ours(branch = 1, index = 2_000), notFound))
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 1_999), classifyOne(OutputOwnership.Ours(branch = 1, index = 1_999), notFound))
        assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = false, index = 2_000), classifyOne(OutputOwnership.Ours(branch = 0, index = 2_000), notFound))
        assertEquals(PsbtOutputOwnership.Ours(isChange = false, index = 1_999), classifyOne(OutputOwnership.Ours(branch = 0, index = 1_999), notFound))
    }

    @Test
    fun aThrowingVerifierFallsBackToTheScan() {
        val result = PsbtOutputClassifier.classifyScripts(listOf(script(1)), { error("boom") }, scanFinding(found(false)))
        assertEquals(listOf(PsbtOutputOwnership.Ours(isChange = false, index = 3)), result)
    }

    @Test
    fun theScanRunsOnceForEveryOutputNotProvenOurs() {
        // A payout of several outputs costs one pass over the wallet's addresses, not one each
        val scripts = (0..4).map { script(it) }
        val verdicts = listOf(OutputOwnership.Ours(branch = 1, index = 2), OutputOwnership.External, OutputOwnership.Mismatch, OutputOwnership.External)
        val scans = mutableListOf<Set<ByteVector>>()
        val result = PsbtOutputClassifier.classifyScripts(
            scripts,
            { index -> verdicts.getOrNull(index) ?: error("boom") },
            { asked -> scans += asked; mapOf(scripts[1] to found(false)) }
        )
        assertEquals("one scan, of every script not proven ours", listOf(scripts.drop(1).toSet()), scans)
        assertEquals(
            listOf(
                PsbtOutputOwnership.Ours(isChange = true, index = 2),
                PsbtOutputOwnership.Ours(isChange = false, index = 3),
                PsbtOutputOwnership.ClaimMismatch,
                PsbtOutputOwnership.External,
                PsbtOutputOwnership.External,
            ),
            result
        )
    }

    // ========== End to end with a real PSBT ==========

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val fingerprint = master.fingerprint()
    private val accountPath = KeyPath("m/84'/0'/0'")
    private val accountKey = master.derivePrivateKey(accountPath).extendedPublicKey
    private val scope = SingleSigSigningScope(accountPath)
    private fun ourKey(branch: Long, index: Long): PublicKey = accountKey.derivePublicKey(listOf(branch, index)).publicKey
    private val attackerKey = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey

    private fun psbt(vararg outputs: Pair<List<ScriptElt>, Map<PublicKey, KeyPathWithMaster>>): Psbt {
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffeL)),
            outputs.map { (script, _) -> TxOut(Satoshi(10_000), script) },
            0
        )
        val input = Input.PartiallySignedInputWithoutUtxo(
            null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        return Psbt(
            Global(0, tx, emptyList(), emptyList()),
            listOf(input),
            outputs.map { (_, claims) -> Output.WitnessOutput(null, null, claims, null, emptyMap(), emptyList()) }
        )
    }

    @Test
    fun attackerAddressLabelledAsChangeIsFlaggedAndRealChangeIsFolded() {
        val changeClaim = mapOf(ourKey(1, 4) to KeyPathWithMaster(fingerprint, accountPath.append(listOf(1L, 4L))))
        val parsed = psbt(
            Script.pay2wpkh(attackerKey) to emptyMap(),     // the payment
            Script.pay2wpkh(attackerKey) to changeClaim,    // attacker's script, labelled as our change
            Script.pay2wpkh(ourKey(1, 4)) to changeClaim,   // our real change
        )

        val result = PsbtOutputClassifier.classify(parsed, walletKey(master), scope)!!

        assertEquals(
            listOf(
                PsbtOutputOwnership.External,
                PsbtOutputOwnership.ClaimMismatch,
                PsbtOutputOwnership.Ours(isChange = true, index = 4),
            ),
            result
        )
    }

    @Test
    fun changeAtTheLastUnhardenedIndexIsShownAsAPayment() {
        // Correct change, truthfully declared, at m/84'/0'/0'/1/2147483647
        val far = DeterministicWallet.hardenedKeyIndex - 1  // the deepest unhardened index, 2^31 - 1
        val farClaim = mapOf(ourKey(1, far) to KeyPathWithMaster(fingerprint, accountPath.append(listOf(1L, far))))
        val parsed = psbt(
            Script.pay2wpkh(attackerKey) to emptyMap(),
            Script.pay2wpkh(ourKey(1, far)) to farClaim,
        )

        val result = PsbtOutputClassifier.classify(parsed, walletKey(master), scope)!!

        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.UntrackedIndex(isChange = true, index = far)), result)
    }
}
