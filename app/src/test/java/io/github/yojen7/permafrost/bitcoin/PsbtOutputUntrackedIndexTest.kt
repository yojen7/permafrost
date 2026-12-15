package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.PsbtOutput
import io.github.yojen7.permafrost.data.model.PsbtOutputOwnership
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressCheckResult
import io.github.yojen7.permafrost.domain.service.psbt.PsbtOutputClassifier
import io.github.yojen7.permafrost.domain.service.psbt.SingleSigSigningScope
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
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
import io.github.yojen7.permafrost.domain.bitcoin.carried.OutputOwnership
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An output that provably pays the wallet, but at an address index past the app's gap scan (2,000
 * and up): shown as a payment flagged in red with its address ("CHANGE #2000") and an "Untracked"
 * note, with wording that says it is the wallet's. "NOT YOURS" and "does not pay this wallet" would
 * be wrong for a real derivation. The signing gate refuses it (OutputRefusalGateTest).
 */
class PsbtOutputUntrackedIndexTest {

    private val notFound = AddressCheckResult(false, null, null, null)

    /** One output, with [verdict], which the scan doesn't find. */
    private fun classifyOne(verdict: OutputOwnership): PsbtOutputOwnership {
        val script = ByteVector(byteArrayOf(0x00, 0x14) + ByteArray(20))
        return PsbtOutputClassifier.classifyScripts(listOf(script), { verdict }, { asked -> asked.associateWith { notFound } }).single()
    }

    @Test
    fun oursAtOrPastTheIndexLimitIsUntrackedNotChange() {
        assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000), classifyOne(OutputOwnership.Ours(branch = 1, index = 2_000)))
        assertEquals(PsbtOutputOwnership.UntrackedIndex(isChange = false, index = 2_000), classifyOne(OutputOwnership.Ours(branch = 0, index = 2_000)))
        assertEquals(PsbtOutputOwnership.Ours(isChange = true, index = 1_999), classifyOne(OutputOwnership.Ours(branch = 1, index = 1_999)))
        assertEquals(PsbtOutputOwnership.Ours(isChange = false, index = 1_999), classifyOne(OutputOwnership.Ours(branch = 0, index = 1_999)))
        // A script that does not derive from the wallet is still NOT YOURS
        assertEquals(PsbtOutputOwnership.ClaimMismatch, classifyOne(OutputOwnership.Mismatch))
    }

    @Test
    fun changeAtTheLastUnhardenedIndexIsUntracked() {
        val master = DeterministicWallet.generate(
            io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
                "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
                ""
            )
        )
        val fingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey)
        val accountPath = KeyPath("m/84'/0'/0'")
        val accountKey = master.derivePrivateKey(accountPath).extendedPublicKey
        val far = DeterministicWallet.hardenedKeyIndex - 1  // the deepest unhardened index, 2^31 - 1
        val farKey: PublicKey = accountKey.derivePublicKey(listOf(1L, far)).publicKey
        val stranger: PublicKey = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey

        // Correct change, truthfully declared, at m/84'/0'/0'/1/2147483647
        val outputs = listOf(
            Script.pay2wpkh(stranger) to emptyMap<PublicKey, KeyPathWithMaster>(),
            Script.pay2wpkh(farKey) to mapOf(farKey to KeyPathWithMaster(fingerprint, accountPath.append(listOf(1L, far)))),
        )
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffeL)),
            outputs.map { (script, _) -> TxOut(Satoshi(10_000), script) },
            0
        )
        val input = Input.PartiallySignedInputWithoutUtxo(
            null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val psbt = Psbt(
            Global(0, tx, emptyList(), emptyList()),
            listOf(input),
            outputs.map { (_, claims) -> Output.WitnessOutput(null, null, claims, null, emptyMap(), emptyList()) }
        )

        val result = PsbtOutputClassifier.classify(psbt, master, SingleSigSigningScope(accountPath, ScriptType.P2WPKH))

        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.UntrackedIndex(isChange = true, index = far)), result)
    }

    @Test
    fun theReviewCountsItAsSentAndFlagsItAsUntracked() {
        val shown = OutputWithType.of(PsbtOutput("bc1q…", 900_000), PsbtOutputOwnership.UntrackedIndex(isChange = true, index = 2_000))

        assertFalse("left out of Sending", shown.isOurAddress)
        assertEquals("CHANGE #2000", shown.addressLabel)
        assertTrue(shown.untrackedIndex)
        assertFalse("not the NOT YOURS flag", shown.claimMismatch)
    }
}
