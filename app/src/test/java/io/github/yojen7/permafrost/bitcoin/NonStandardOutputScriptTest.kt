package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.PsbtOutputOwnership
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.domain.service.psbt.PsbtAnalyzer
import io.github.yojen7.permafrost.domain.service.psbt.PsbtOutputClassifier
import io.github.yojen7.permafrost.domain.service.psbt.PsbtUtils
import io.github.yojen7.permafrost.domain.service.psbt.SingleSigSigningScope
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.btc.Bitcoin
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
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptTest
import io.github.yojen7.permafrost.btc.TaprootTweak
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.domain.bitcoin.carried.SingleSigAccount
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.XonlyPublicKey
import io.github.yojen7.permafrost.btc.p2trAddress
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An output script written with a longer push than its template uses, such as
 * `OP_0 OP_PUSHDATA1 0x14 <20 bytes>`, has the shape of a standard script but other bytes. It is
 * not a witness program (BIP-141 takes only a direct push), so anyone can spend it. Its shape names
 * the address of the standard script (`OutputScripts.nominalAddressOf`); the review must not show it.
 */
class NonStandardOutputScriptTest {

    private val master = DeterministicWallet.generate(
        io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(
            "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "),
            ""
        )
    )
    private val mainnet = BitcoinUtils.getChainHash(false)
    private val addressService = AddressService()

    private fun accountKey(path: String) = master.derivePrivateKey(KeyPath(path)).extendedPublicKey
    private fun key(path: String, branch: Long, index: Long): PublicKey =
        accountKey(path).derivePublicKey(listOf(branch, index)).publicKey

    /** The output script types built here: Permafrost's own, and two a transaction may pay. */
    private enum class Template { P2WPKH, P2PKH, P2SH_P2WPKH }

    /**
     * The [template] output script of the key at `branch/index` of the account at [path]. Only
     * P2WPKH is a Permafrost wallet's own; a transaction may pay the others.
     */
    private fun walletScript(path: String, template: Template, branch: Long = 1, index: Long = 0): ByteArray {
        val key = key(path, branch, index)
        return when (template) {
            Template.P2WPKH -> addressService.createScriptPubKey(key, ScriptType.P2WPKH)!!.toByteArray()
            Template.P2PKH -> Script.write(Script.pay2pkh(key))
            Template.P2SH_P2WPKH -> Script.write(Script.pay2sh(Script.pay2wpkh(key)))
        }
    }

    /** The BIP-86 output script of [key]: Permafrost pays these, but makes none of its own. */
    private fun bip86Script(key: PublicKey): ByteArray =
        Script.write(ScriptTest.pay2tr(XonlyPublicKey(key), TaprootTweak.KeyPathTweak))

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

    private fun shown(script: ByteArray) = PsbtUtils.extractAddressFromOutput(TxOut(Satoshi(1), script), mainnet)

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** Each case: the standard script, and the same script with a wider push. */
    private val cases: List<Triple<String, ByteArray, ByteArray>> by lazy {
        val p2wpkh = walletScript("m/84'/0'/0'", Template.P2WPKH)
        val p2wsh = Script.write(Script.pay2wsh(ByteArray(10) { 7 }))
        val p2tr = bip86Script(key("m/86'/0'/0'", 1, 0))
        val p2pkh = walletScript("m/44'/0'/0'", Template.P2PKH)
        val p2sh = walletScript("m/49'/0'/0'", Template.P2SH_P2WPKH)
        listOf(
            Triple("P2WPKH, OP_PUSHDATA1", p2wpkh, widenPush(p2wpkh, 1)),
            Triple("P2WPKH, OP_PUSHDATA2", p2wpkh, widenPush(p2wpkh, 1, 0x4d)),
            Triple("P2WPKH, OP_PUSHDATA4", p2wpkh, widenPush(p2wpkh, 1, 0x4e)),
            Triple("P2WSH", p2wsh, widenPush(p2wsh, 1)),
            Triple("P2TR", p2tr, widenPush(p2tr, 1)),
            Triple("P2PKH", p2pkh, widenPush(p2pkh, 2)),
            Triple("P2SH", p2sh, widenPush(p2sh, 1)),
        )
    }

    @Test
    fun standardScriptsAreShownWithTheirAddress() {
        for ((path, template) in listOf(
            "m/84'/0'/0'" to Template.P2WPKH,
            "m/44'/0'/0'" to Template.P2PKH,
            "m/49'/0'/0'" to Template.P2SH_P2WPKH,
        )) {
            val key = key(path, 1, 0)
            val expected = when (template) {
                Template.P2PKH -> Bitcoin.computeP2PkhAddress(key, mainnet)
                Template.P2SH_P2WPKH -> Bitcoin.computeP2ShOfP2WpkhAddress(key, mainnet)
                Template.P2WPKH -> addressService.generateAddress(accountKey(path), 0, true, ScriptType.P2WPKH)!!.address
            }
            assertEquals(path, expected, shown(walletScript(path, template)))
        }
        // A Taproot output, which a transaction may pay
        val taprootKey = key("m/86'/0'/0'", 1, 0)
        assertEquals(XonlyPublicKey(taprootKey).p2trAddress(mainnet), shown(bip86Script(taprootKey)))
    }

    @Test
    fun aPayToAnchorOutputIsNotShownAsAnAddress() {
        // A 2-byte witness program of version 1, which anyone can spend: its bech32m encoding
        // (bc1pfeessrawgf, tb1pfees9rn5nz) reads like a Taproot address, and is never shown
        val anchor = byteArrayOf(0x51, 0x02, 0x4e, 0x73)
        assertEquals("Non-standard script: 51024e73", shown(anchor))
        assertEquals(
            "Non-standard script: 51024e73",
            PsbtUtils.extractAddressFromOutput(TxOut(Satoshi(1), anchor), BitcoinUtils.getChainHash(true))
        )
        // Nor is the same program with a wider push
        assertEquals("Non-standard script: 514c024e73", shown(widenPush(anchor, 1)))
    }

    @Test
    fun aVersion2WitnessProgramOf32BytesIsNotShownAsAnAddress() {
        // The shape of BIP-360's P2MR output, bc1zpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyysjzgfpyys9r6a40
        val v2 = byteArrayOf(0x52, 0x20) + ByteArray(32) { 9 }
        assertEquals("Non-standard script: 5220" + "09".repeat(32), shown(v2))
    }

    @Test
    fun aScriptThatOnlyLooksLikeAStandardOneIsNotShownAsItsAddress() {
        for ((label, standard, widened) in cases) {
            val asShown = shown(widened)
            assertNotEquals("$label: shown as the standard script's address", shown(standard), asShown)
            assertTrue(
                "$label: '$asShown' reads as an address",
                Bitcoin.addressToPublicKeyScript(mainnet, asShown) is Either.Left
            )
            assertTrue("$label: '$asShown' does not show the script's bytes", asShown.contains(widened.hex()))
        }
    }

    // ========== The review, as ScanPSBTViewModel builds it ==========

    private val accountPath = KeyPath("m/84'/0'/0'")
    private val account = SingleSigAccount(BitcoinUtils.computeFingerprintLong(master.publicKey), accountPath, accountKey("m/84'/0'/0'"))
    private val changeKey = key("m/84'/0'/0'", 1, 0)
    private val changeClaim = mapOf(changeKey to KeyPathWithMaster(account.masterFingerprint, accountPath.append(listOf(1L, 0L))))
    private val payment = Script.write(Script.pay2wpkh(DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey))

    /** Output 0: 89,000 sat to [changeScript]. Output 1: a 10,000 sat payment. */
    private fun psbt(changeScript: ByteArray, claim: Boolean, input: Input = noUtxoInput): Psbt {
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0L), ByteVector.empty, 0xfffffffdL)),
            listOf(TxOut(Satoshi(89_000), changeScript), TxOut(Satoshi(10_000), payment)),
            0
        )
        val change = Output.WitnessOutput(null, null, if (claim) changeClaim else emptyMap(), null, emptyMap(), emptyList())
        val other = Output.WitnessOutput(null, null, emptyMap(), null, emptyMap(), emptyList())
        return Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), listOf(change, other))
    }

    private val noUtxoInput = Input.PartiallySignedInputWithoutUtxo(
        null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
    )

    /** The review's rows and "Sending", as `Wallet.classifyPsbtOutputs` and the view model work them out. */
    private fun review(psbt: Psbt): Pair<List<PsbtOutputOwnership>, Long?> {
        val details = PsbtAnalyzer.getPsbtDetails(psbt, isTestnet = false)!!
        val ownership = PsbtOutputClassifier.classify(psbt, master, SingleSigSigningScope(accountPath, ScriptType.P2WPKH))
        val rows = details.outputs.zip(ownership) { output, owner -> OutputWithType.of(output, owner) }
        return ownership to sendingTotal(details, rows)
    }

    @Test
    fun theWalletsRealChangeIsChange() {
        val (ownership, sending) = review(psbt(walletScript("m/84'/0'/0'", Template.P2WPKH), claim = false))
        assertEquals(listOf(PsbtOutputOwnership.Ours(isChange = true, index = 0), PsbtOutputOwnership.External), ownership)
        assertEquals(10_000L, sending)
    }

    @Test
    fun aWidenedCopyOfTheChangeScriptIsNotChangeAndCountsAsSent() {
        val widened = widenPush(walletScript("m/84'/0'/0'", Template.P2WPKH), 1)

        val (unclaimed, unclaimedSending) = review(psbt(widened, claim = false))
        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), unclaimed)
        assertEquals(99_000L, unclaimedSending)

        // The change derivation entry does not derive this script: verifyOutput says Mismatch, and
        // the scan must not overrule it with the standard script's address
        val (claimed, claimedSending) = review(psbt(widened, claim = true))
        assertEquals(listOf(PsbtOutputOwnership.ClaimMismatch, PsbtOutputOwnership.External), claimed)
        assertEquals(99_000L, claimedSending)
    }

    @Test
    fun anInputSpendingAWidenedScriptIsNotShownWithTheWalletsAddress() {
        val standard = walletScript("m/84'/0'/0'", Template.P2WPKH, branch = 0)
        val spent = Input.WitnessInput.PartiallySignedWitnessInput(
            TxOut(Satoshi(100_000), widenPush(standard, 1)), null, null, emptyMap(), emptyMap(), null, null,
            emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val details = PsbtAnalyzer.getPsbtDetails(psbt(standard, claim = false, input = spent), isTestnet = false)!!

        assertNotEquals(shown(standard), details.inputs.single().address)
    }
}
