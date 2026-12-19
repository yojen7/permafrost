package io.github.yojen7.permafrost.scan

import io.github.yojen7.permafrost.core.qr.AssembledQR
import io.github.yojen7.permafrost.core.qr.QRFrameAssembler
import io.github.yojen7.permafrost.core.qr.UrTestFrames
import io.github.yojen7.permafrost.core.qr.ur.Ur
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.signer.MESSAGE_SIGNING_REFUSAL
import io.github.yojen7.permafrost.btc.Base58Check
import io.github.yojen7.permafrost.bitcoin.Bip322Fixture
import io.github.yojen7.permafrost.btc.Block
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.psbt.DataEntry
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
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.zpub
import io.github.yojen7.permafrost.btc.decodeWithIntPrefix
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Base64
import java.util.Random

/**
 * The Sign PSBT scanner takes a PSBT from every transport it reads (base64 or hex text, and
 * `ur:crypto-psbt`, `ur:psbt` or `ur:bytes`), reports a damaged PSBT as one, and refuses
 * everything else without saying what it held.
 */
class ScanPayloadClassifierTest {

    // BIP-39 / BIP-84 test vector seed.
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")
    private val master = DeterministicWallet.generate(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(words, ""))
    private val fingerprint = master.fingerprint()
    private val fingerprintHex = "73c5da0a"
    private val mainnet = Block.LivenetGenesisBlock.hash

    private fun key(path: String) = master.derivePrivateKey(KeyPath(path))
    private val receiveKey = key("m/84'/0'/0'/0/0")
    private val mainnetAddress = receiveKey.publicKey.p2wpkhAddress(mainnet)
    private val accountKey = key("m/84'/0'/0'")
    private val accountZpub = accountKey.extendedPublicKey.encode(DeterministicWallet.zpub)

    // ==================== Helpers ====================

    private fun text(content: String) = ScanPayloadClassifier.classifyText(content)

    /** Full pipeline: frames through the assembler, then the classifier. */
    private fun scan(vararg frames: String): ScannedPayload {
        val assembler = QRFrameAssembler()
        frames.forEach { frame ->
            val result = assembler.receive(frame)
            if (result is QRFrameAssembler.FrameResult.Complete) return ScanPayloadClassifier.classify(result.payload)
        }
        throw AssertionError("frames did not complete")
    }

    /** [data] as a single-part UR of [type]. */
    private fun ur(type: String, data: ByteArray) = UrTestFrames.single(type, UrTestFrames.byteString(data))

    private inline fun <reified T : ScannedPayload> ScannedPayload.expect(): T {
        assertTrue("expected ${T::class.simpleName}, got $this", this is T)
        return this as T
    }

    private fun ScannedPayload.expectInvalid(kind: InvalidKind) {
        val invalid = expect<ScannedPayload.Invalid>()
        assertEquals(kind, invalid.kind)
        assertTrue(invalid.reason.isNotBlank())
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    /** A one-input P2WPKH spend whose input names this seed's key, as a coordinator builds it. */
    private fun spendPsbt(withDerivation: Boolean = true): ByteArray {
        val inputKey = key("m/84'/1'/0'/0/0")
        val txOut = TxOut(Satoshi(50_000), Script.pay2wpkh(inputKey.publicKey))
        val prevTx = Transaction(
            2,
            listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector.empty, 0xffffffffL)),
            listOf(txOut),
            0
        )
        val tx = Transaction(
            2,
            listOf(TxIn(OutPoint(prevTx, 0L), ByteVector.empty, 0xfffffffeL)),
            listOf(TxOut(Satoshi(49_000), Script.pay2wpkh(key("m/84'/1'/0'/1/0").publicKey))),
            0
        )
        val derivations = if (withDerivation) {
            mapOf(inputKey.publicKey to KeyPathWithMaster(fingerprint, KeyPath("m/84'/1'/0'/0/0")))
        } else {
            emptyMap()
        }
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            txOut, prevTx, null, emptyMap(), derivations,
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val output = Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())
        return Psbt.write(Psbt(Global(0, tx, emptyList(), emptyList()), listOf(input), listOf(output))).toByteArray()
    }

    /** A BIP-322 message-signing PSBT for this seed's first receive address. */
    private fun messagePsbt(): ByteArray {
        val outputScript = Script.write(Script.pay2wpkh(receiveKey.publicKey)).byteVector()
        val toSpend = Bip322Fixture.toSpend(outputScript, "Hello World")
        val input = Input.WitnessInput.PartiallySignedWitnessInput(
            toSpend.txOut[0], null, SigHash.SIGHASH_ALL, emptyMap(),
            mapOf(receiveKey.publicKey to KeyPathWithMaster(fingerprint, KeyPath("m/84'/0'/0'/0/0"))),
            null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList()
        )
        val output = Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())
        val messageEntry = DataEntry(
            ByteVector(byteArrayOf(Bip322Fixture.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE)),
            ByteVector("Hello World".encodeToByteArray())
        )
        val psbt = Psbt(Global(0, Bip322Fixture.toSign(toSpend), emptyList(), listOf(messageEntry)), listOf(input), listOf(output))
        return Psbt.write(psbt).toByteArray()
    }

    private fun rawTransaction(): Transaction = Transaction(
        2,
        listOf(TxIn(OutPoint(TxId(ByteVector32.One), 1L), ByteVector.empty, 0xfffffffdL)),
        listOf(TxOut(Satoshi(12_345), Script.pay2wpkh(receiveKey.publicKey))),
        0
    )

    /**
     * This seed as a `ur:crypto-bip39`, and its BIP-84 account key as a `ur:crypto-hdkey` with
     * origin m/84'/0'/0' and the receive and change branches as children, as bcur-kotlin 1.1.0's
     * registry wrote them (checked against it in commit 7d6c630e, while it was on the classpath).
     */
    private val seedUr = "ur:crypto-bip39/oeadlkiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtiohsidhsjtiejljtihhsidjlkpjyaoidihjtioonferd"
    private val accountKeyUr = "ur:crypto-hdkey/olaowkaxhdclaojoknidzcpssajtptrpfrcecfkkamykjtvtcsbtbdtkcfiyvyoetneeykwfnbnyndaahdcxgegunbpyclrhuomdlnnsglmooyhscfglaxrtwsfhykadgeswmowkeosskoghmhztahtaadehoeadaeaoaeamtaaddyoeadlncsghykaeykaeykaocyjksktnbkattaaddyoyadlslraewkadwklawkclrybwld"

    // ==================== PSBTs ====================

    @Test
    fun base64PsbtIsKeptAsScanned() {
        val bytes = spendPsbt()
        val psbt = text(Base64.getEncoder().encodeToString(bytes)).expect<ScannedPayload.Psbt>()

        assertArrayEquals(bytes, psbt.bytes)
    }

    @Test
    fun hexPsbtIsReencodedAsBase64() {
        val bytes = spendPsbt()
        val psbt = text(bytes.hex()).expect<ScannedPayload.Psbt>()

        assertArrayEquals(bytes, psbt.bytes)
    }

    @Test
    fun aPsbtIsTakenFromEveryUrTypeThatCarriesOne() {
        val bytes = spendPsbt()
        val expected = ScannedPayload.Psbt(bytes)

        assertEquals(expected, scan(ur("crypto-psbt", bytes)))
        assertEquals(expected, scan(ur("psbt", bytes)))
        assertEquals(expected, scan(ur("bytes", bytes)))
    }

    @Test
    fun aPsbtWithoutDerivationsIsStillAPsbt() {
        // Which inputs are the wallet's is decided at signing, not here
        text(Base64.getEncoder().encodeToString(spendPsbt(withDerivation = false))).expect<ScannedPayload.Psbt>()
    }

    /**
     * [psbt] with a global xpub entry for [account] recorded at [path], written byte by byte as
     * a coordinator would, whether or not its depth and child number agree with the path.
     */
    private fun withGlobalXpub(psbt: ByteArray, account: DeterministicWallet.ExtendedPrivateKey, path: List<Long>): ByteArray {
        val (prefix, payload) = Base58Check.decodeWithIntPrefix(
            account.extendedPublicKey.encode(DeterministicWallet.tpub)
        )
        val key = byteArrayOf(0x01) + ByteBuffer.allocate(4).putInt(prefix).array() + payload
        val value = fingerprintHex.hexToByteArray() +
            path.flatMap { index -> (0 until 4).map { shift -> (index shr (8 * shift)).toByte() } }
        return psbt.copyOfRange(0, 5) +
            byteArrayOf(key.size.toByte()) + key + byteArrayOf(value.size.toByte()) + value +
            psbt.copyOfRange(5, psbt.size)
    }

    @Test
    fun psbtWhoseGlobalXpubDisagreesWithItsPathIsStillRead() {
        // As a coordinator wrote one: a depth-3 key recorded at the 4-level m/48'/1'/0'/2'
        val hardened = 0x80000000L
        val bytes = withGlobalXpub(
            spendPsbt(), key("m/84'/1'/0'"), listOf(48 + hardened, 1 + hardened, hardened, 2 + hardened)
        )
        assertTrue("bitcoin-kmp must refuse it, or this tests nothing", Psbt.read(bytes) is Either.Left)

        val psbt = text(Base64.getEncoder().encodeToString(bytes)).expect<ScannedPayload.Psbt>()
        // Signing reads the original again, as leniently
        assertArrayEquals(bytes, psbt.bytes)
    }

    @Test
    fun damagedPsbtIsReportedAsPsbt() {
        val damaged = spendPsbt().copyOf(40)
        text(Base64.getEncoder().encodeToString(damaged)).expectInvalid(InvalidKind.PSBT)
        scan(ur("crypto-psbt", damaged)).expectInvalid(InvalidKind.PSBT)
        // Without the magic it isn't a PSBT at all
        scan(ur("crypto-psbt", "not a psbt".toByteArray())).expectInvalid(InvalidKind.NOT_A_PSBT)
    }

    private fun ScannedPayload.expectDamagedEncoding(case: String) {
        val invalid = expect<ScannedPayload.Invalid>()
        assertEquals(case, InvalidKind.PSBT, invalid.kind)
        assertEquals(case, "This transaction's QR code is damaged. Show it again in Sparrow and scan it once more.", invalid.reason)
    }

    @Test
    fun aCharacterOutsideBase64IsDamageNotSkipped() {
        val base64 = Base64.getEncoder().encodeToString(spendPsbt())
        // An extra character: the lenient MIME decoder skipped it and read the PSBT as if intact
        for (bad in listOf('!', '*', '.', '-', '_', '\u00a0', '\u00e9', '\u0000')) {
            text(base64.substring(0, 40) + bad + base64.substring(40)).expectDamagedEncoding("inserted U+%04X".format(bad.code))
        }
        // One character changed into another outside base64
        for (bad in listOf('!', '-', '\u00a0')) {
            text(base64.substring(0, 40) + bad + base64.substring(41)).expectDamagedEncoding("replaced by U+%04X".format(bad.code))
        }
        // Padding in the middle
        text(base64.substring(0, 40) + "=" + base64.substring(40)).expectDamagedEncoding("padding")
    }

    @Test
    fun aWrappedBase64PsbtStillReads() {
        val bytes = spendPsbt()
        val base64 = Base64.getEncoder().encodeToString(bytes)
        val wrapped = listOf(
            Base64.getMimeEncoder().encodeToString(bytes),                       // 76 columns, CRLF
            base64.chunked(64).joinToString("\n"),                               // 64 columns, LF
            "  " + base64.chunked(40).joinToString("\n\t") + "\n",                 // indented, a final newline
            base64.chunked(10).joinToString(" "),                                // spaces
        )
        for (scanned in wrapped) {
            assertTrue(scanned, scanned.lines().size > 1 || ' ' in scanned)
            assertEquals(scanned, base64, Base64.getEncoder().encodeToString(text(scanned).expect<ScannedPayload.Psbt>().bytes))
        }
    }

    /**
     * 15 bytes whose global map declares a negative key length. The library rejects them, and the
     * retry without global xpubs looped forever inside the scan session, so one QR code froze
     * every scanner in the app.
     */
    @Test(timeout = 10_000)
    fun psbtWithANegativeLengthIsReportedInsteadOfHangingTheScanner() {
        text("cHNidP//9/////////8B").expectInvalid(InvalidKind.PSBT)
    }

    @Test
    fun bip322MessagePsbtIsRefused() {
        // Permafrost signs no messages
        assertEquals(
            ScannedPayload.Invalid(InvalidKind.PSBT, MESSAGE_SIGNING_REFUSAL),
            scan(ur("crypto-psbt", messagePsbt()))
        )
    }

    // ==================== Everything else is refused ====================

    /** Asserts [payload] is refused as no PSBT, with a reason that doesn't quote [scanned]. */
    private fun assertNotAPsbt(payload: ScannedPayload, scanned: String) {
        payload.expectInvalid(InvalidKind.NOT_A_PSBT)
        val reason = (payload as ScannedPayload.Invalid).reason
        assertFalse("the refusal quotes the scan: $reason", scanned.isNotBlank() && reason.contains(scanned.trim()))
    }

    @Test
    fun textThatIsNoPsbtIsRefusedWithoutBeingQuoted() {
        val seed = words.joinToString(" ")
        val mainnetAddress = receiveKey.publicKey.p2wpkhAddress(mainnet)
        val rawTransactionHex = Transaction.write(rawTransaction()).joinToString("") { "%02x".format(it) }
        for (scanned in listOf(
            seed, seed.uppercase(), "hello world", "   ", mainnetAddress, "bitcoin:$mainnetAddress?amount=0.1",
            accountZpub, "wpkh([$fingerprintHex/84'/0'/0']$accountZpub/<0;1>/*)",
            // A Standard SeedQR: four digits a word
            "0000".repeat(11) + "0003", rawTransactionHex,
        )) {
            assertNotAPsbt(text(scanned), scanned)
            assertEquals(ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, ScanPayloadClassifier.NOT_A_PSBT), text(scanned))
        }
    }

    @Test
    fun aBBQrOrAP1nAnimationIsNotRead() {
        // Their frames are plain QRs to the assembler, and none of them is a PSBT
        val base64 = Base64.getEncoder().encodeToString(spendPsbt())
        assertNotAPsbt(scan("B\$ZP0100" + "A".repeat(40)), "")
        assertNotAPsbt(scan("p1/2 ${base64.take(20)}"), "")
    }

    @Test
    fun urTypesThatCarryNoPsbtAreRefused() {
        val customType = "secret-label-" + "a".repeat(120)
        for ((type, frame) in listOf(
            "crypto-bip39" to seedUr,
            "crypto-hdkey" to accountKeyUr,
            "crypto-sskr" to ur("crypto-sskr", byteArrayOf(1, 2, 3)),
            customType to ur(customType, byteArrayOf(1, 2, 3)),
        )) {
            val refused = scan(frame).expect<ScannedPayload.Invalid>()
            assertEquals(ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, ScanPayloadClassifier.NOT_A_PSBT), refused)
            assertFalse("refusal must not quote UR type: ${refused.reason}", refused.reason.contains(type))
            assertFalse("refusal must not quote ur: prefix: ${refused.reason}", refused.reason.contains("ur:"))
            assertFalse(refused.reason, refused.reason.contains("abandon"))
        }
        // Unreadable PSBT UR type also uses a fixed refusal without echoing the scanned type
        val unreadable = scan(UrTestFrames.single("crypto-psbt", byteArrayOf(0x00))).expect<ScannedPayload.Invalid>()
        assertEquals(InvalidKind.UNREADABLE, unreadable.kind)
        assertFalse("unreadable refusal must not quote UR type: ${unreadable.reason}", unreadable.reason.contains("crypto-psbt"))

        // ur:bytes that isn't a PSBT, such as a raw transaction, is refused too
        scan(ur("bytes", Transaction.write(rawTransaction()))).expectInvalid(InvalidKind.NOT_A_PSBT)
        scan(ur("bytes", words.joinToString(" ").toByteArray())).expectInvalid(InvalidKind.NOT_A_PSBT)
    }

    // ==================== Robustness ====================

    @Test
    fun damagedPayloadsNeverThrow() {
        val random = Random(99)
        val psbt = spendPsbt()
        repeat(2_000) {
            val bytes = psbt.copyOf(if (random.nextInt(4) == 0) 5 + random.nextInt(psbt.size - 5) else psbt.size)
            repeat(1 + random.nextInt(6)) {
                if (bytes.size > 5) bytes[5 + random.nextInt(bytes.size - 5)] = random.nextInt(256).toByte()
            }
            text(Base64.getEncoder().encodeToString(bytes))
            ScanPayloadClassifier.classify(AssembledQR.Ur(Ur("crypto-psbt", UrTestFrames.byteString(bytes))))
        }
    }

    /** A UR whose CBOR is not one byte string says what every unreadable QR says (Q-D4). */
    @Test
    fun anUnreadableUrGetsTheFixedUnreadableText() {
        val ur = AssembledQR.Ur(Ur("crypto-psbt", byteArrayOf(0x01)))
        assertEquals(
            ScannedPayload.Invalid(InvalidKind.UNREADABLE, "This QR code couldn't be read. Hold the camera steady on it and scan it again."),
            ScanPayloadClassifier.classify(ur),
        )
        assertEquals("This QR code couldn't be read. Hold the camera steady on it and scan it again.", ScanPayloadClassifier.UNREADABLE_QR)
    }
}
