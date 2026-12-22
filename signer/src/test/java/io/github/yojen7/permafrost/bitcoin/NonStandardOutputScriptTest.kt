package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
import io.github.yojen7.permafrost.signer.chainHash
import io.github.yojen7.permafrost.btc.Bitcoin
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.signer.internal.SingleSigAccount
import io.github.yojen7.permafrost.signer.internal.p2wpkhScript
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.pay2sh
import io.github.yojen7.permafrost.btc.pay2wsh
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
    private val mainnet = chainHash(false)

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
            Template.P2WPKH -> p2wpkhScript(key).toByteArray()
            Template.P2PKH -> Script.write(Script.pay2pkh(key))
            Template.P2SH_P2WPKH -> Script.write(Script.pay2sh(Script.pay2wpkh(key)))
        }
    }

    /** BIP-86's output script for this seed's m/86'/0'/0'/1/0: Permafrost pays these, but makes none of its own. */
    private val bip86Script = ByteVector("5120882d74e5d0572d5a816cef0041a96b6c1de832f6f9676d9605c44d5e9a97d3dc").toByteArray()

    private fun shown(script: ByteArray) = PsbtUtils.extractAddressFromOutput(TxOut(Satoshi(1), script), mainnet)

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** Each case: the standard script, and the same script with a wider push. */
    private val cases: List<Triple<String, ByteArray, ByteArray>> by lazy {
        val p2wpkh = walletScript("m/84'/0'/0'", Template.P2WPKH)
        val p2wsh = Script.write(Script.pay2wsh(ByteArray(10) { 7 }))
        val p2pkh = walletScript("m/44'/0'/0'", Template.P2PKH)
        val p2sh = walletScript("m/49'/0'/0'", Template.P2SH_P2WPKH)
        listOf(
            Triple("P2WPKH, OP_PUSHDATA1", p2wpkh, widenPush(p2wpkh, 1)),
            Triple("P2WPKH, OP_PUSHDATA2", p2wpkh, widenPush(p2wpkh, 1, 0x4d)),
            Triple("P2WPKH, OP_PUSHDATA4", p2wpkh, widenPush(p2wpkh, 1, 0x4e)),
            Triple("P2WSH", p2wsh, widenPush(p2wsh, 1)),
            Triple("P2TR", bip86Script, widenPush(bip86Script, 1)),
            Triple("P2PKH", p2pkh, widenPush(p2pkh, 2)),
            Triple("P2SH", p2sh, widenPush(p2sh, 1)),
        )
    }

    @Test
    fun standardScriptsAreShownWithTheirAddress() {
        // The seed's first change address of each type; BIP-84 publishes the P2WPKH one
        for ((path, template, address) in listOf(
            Triple("m/84'/0'/0'", Template.P2WPKH, "bc1q8c6fshw2dlwun7ekn9qwf37cu2rn755upcp6el"),
            Triple("m/44'/0'/0'", Template.P2PKH, "1J3J6EvPrv8q6AC3VCjWV45Uf3nssNMRtH"),
            Triple("m/49'/0'/0'", Template.P2SH_P2WPKH, "34K56kSjgUCUSD8GTtuF7c9Zzwokbs6uZ7"),
        )) {
            assertEquals(path, address, shown(walletScript(path, template)))
        }
        // A Taproot output, which a transaction may pay: BIP-86's address for it
        assertEquals("bc1p3qkhfews2uk44qtvauqyr2ttdsw7svhkl9nkm9s9c3x4ax5h60wqwruhk7", shown(bip86Script))
    }

    @Test
    fun aPayToAnchorOutputIsNotShownAsAnAddress() {
        // A 2-byte witness program of version 1, which anyone can spend: its bech32m encoding
        // (bc1pfeessrawgf, tb1pfees9rn5nz) reads like a Taproot address, and is never shown
        val anchor = byteArrayOf(0x51, 0x02, 0x4e, 0x73)
        assertEquals("Non-standard script: 51024e73", shown(anchor))
        assertEquals(
            "Non-standard script: 51024e73",
            PsbtUtils.extractAddressFromOutput(TxOut(Satoshi(1), anchor), chainHash(true))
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
    private val account = SingleSigAccount(master.fingerprint(), accountPath, accountKey("m/84'/0'/0'"))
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

    /**
     * Whose each output is, as `Signer.review` works it out. The review counts every output that is
     * not the wallet's as sent (the app's sendingTotal, ReviewTotalsTest), so this decides "Sending".
     */
    private fun review(psbt: Psbt): List<PsbtOutputOwnership> =
        PsbtOutputClassifier.classify(psbt, walletKey(master), SingleSigSigningScope(accountPath))!!

    @Test
    fun theWalletsRealChangeIsChange() {
        val ownership = review(psbt(walletScript("m/84'/0'/0'", Template.P2WPKH), claim = false))
        assertEquals(listOf(PsbtOutputOwnership.Ours(isChange = true, index = 0), PsbtOutputOwnership.External), ownership)
    }

    @Test
    fun aWidenedCopyOfTheChangeScriptIsNotChangeAndCountsAsSent() {
        val widened = widenPush(walletScript("m/84'/0'/0'", Template.P2WPKH), 1)

        val unclaimed = review(psbt(widened, claim = false))
        assertEquals(listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), unclaimed)

        // The change derivation entry does not derive this script: verifyOutput says Mismatch, and
        // the scan must not overrule it with the standard script's address
        val claimed = review(psbt(widened, claim = true))
        assertEquals(listOf(PsbtOutputOwnership.ClaimMismatch, PsbtOutputOwnership.External), claimed)
    }

    @Test
    fun anotherProgramWithTheChangeKeysHashIsNotChangeAndCountsAsSent() {
        val change = walletScript("m/84'/0'/0'", Template.P2WPKH)
        val hash = change.copyOfRange(2, 22)
        for ((label, script) in listOf(
            "v1, 40 bytes" to byteArrayOf(0x51, 0x28) + ByteArray(40) { 9 },
            "v16, 2 bytes" to byteArrayOf(0x60, 0x02, 0x75, 0x1e),
            "v1 with the change key's hash" to byteArrayOf(0x51, 0x14) + hash,
            "v16 with the change key's hash" to byteArrayOf(0x60, 0x14) + hash,
            "v0 with the change key's hash and a byte (21 bytes)" to byteArrayOf(0x00, 0x15) + hash + byteArrayOf(0x00),
            "the change script and a trailing byte" to change + byteArrayOf(0x00),
            "the change key's hash under OP_1NEGATE" to byteArrayOf(0x4f, 0x14) + hash,
        )) {
            assertEquals(label, listOf(PsbtOutputOwnership.External, PsbtOutputOwnership.External), review(psbt(script, claim = false)))
        }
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
