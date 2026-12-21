package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.bitcoin.Bip322Fixture
import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.Base58Check
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.ScriptWitness
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.signerCheckVectors
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.btc.decodeWithIntPrefix
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.b64Decode
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.b64Encode
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.escape
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katMaster
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.lockTimeSequencePsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.psbtKeyOrderSummary
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.psbtWithUnknownEntries
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.readPsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.sha256Hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.unhex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.writePsbtBytes
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.feature.transaction.components.feeWarnings
import io.github.yojen7.permafrost.feature.transaction.components.formatAmount
import io.github.yojen7.permafrost.feature.transaction.components.formatFeeRate
import io.github.yojen7.permafrost.feature.transaction.components.formatVirtualSize
import io.github.yojen7.permafrost.feature.transaction.components.isSelfSend
import io.github.yojen7.permafrost.feature.transaction.components.lockTimeText
import io.github.yojen7.permafrost.feature.transaction.components.reviewSummary
import io.github.yojen7.permafrost.feature.transaction.components.sendingTotal
import io.github.yojen7.permafrost.feature.transaction.components.text
import io.github.yojen7.permafrost.feature.transaction.components.feeNote
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

/**
 * The PSBT parsing and review equivalence corpus: parse success/failure, global xpub
 * recovery, unknown-field preservation, wire serialization round-trips, output classification,
 * address rendering, totals, fees, fee warnings, lock-time labels and virtual sizes.
 */
class EquivalenceCorpusParsingReviewTest {

    private fun summarizeParsed(id: String, psbt: Psbt, written: ByteArray): String {
        val inputs = psbt.inputs.joinToString(",") { inp ->
            "w=${inp.witnessUtxo != null}:nw=${inp.nonWitnessUtxo != null}:fin=${inp.scriptSig != null || inp.scriptWitness != null}:ps=${inp.partialSigs.size}:dp=${inp.derivationPaths.size}:u=${inp.unknown.size}"
        }
        val outputs = psbt.outputs.joinToString(",") { out ->
            "dp=${out.derivationPaths.size}:u=${out.unknown.size}"
        }
        return listOf(
            "PARSE_OK",
            id,
            psbt.global.tx.txid.toString(),
            psbt.global.tx.version.toString(),
            psbt.global.tx.lockTime.toString(),
            psbt.global.extendedPublicKeys.size.toString(),
            psbt.global.unknown.size.toString(),
            inputs,
            outputs,
            written.size.toString(),
            sha256Hex(written),
            psbtKeyOrderSummary(written),
        ).joinToString("\t")
    }

    private fun withMismatchedGlobalXpub(baseBytes: ByteArray, master: DeterministicWallet.ExtendedPrivateKey): ByteArray {
        val acc = master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey
        val (prefix, payload) = Base58Check.decodeWithIntPrefix(acc.encode(DeterministicWallet.tpub))
        val fpBytes = unhex(BitcoinUtils.computeFingerprintHex(master))
        val hardened = 0x80000000L
        val path = listOf(48 + hardened, 1 + hardened, hardened, 2 + hardened)
        val key = byteArrayOf(0x01) + ByteBuffer.allocate(4).putInt(prefix).array() + payload
        val value = fpBytes + path.flatMap { idx -> (0 until 4).map { shift -> (idx shr (8 * shift)).toByte() } }
        return baseBytes.copyOfRange(0, 5) +
            byteArrayOf(key.size.toByte()) + key + byteArrayOf(value.size.toByte()) + value +
            baseBytes.copyOfRange(5, baseBytes.size)
    }

    internal fun computeParsingRows(): List<String> {
        val rows = ArrayList<String>()
        val k1Master = katMaster(KatKit.wallet("K1"))
        try {
            // 1. KAT unsigned & signed PSBTs: parse + round-trip byte-identity
            for (case in KatKit.cases) {
                val unsignedBytes = b64Decode(case.unsignedPsbt)
                val parsed = checkNotNull(Signer.read(unsignedBytes)) { "${case.id} unsigned" }
                val written = writePsbtBytes(parsed)
                assertArrayEquals("${case.id} unsigned round-trip", unsignedBytes, written)
                rows += summarizeParsed("${case.id}-unsigned", parsed, written)
                if (case.signedPsbt != null) {
                    val signedBytes = b64Decode(case.signedPsbt)
                    val parsedSigned = checkNotNull(Signer.read(signedBytes)) { "${case.id} signed" }
                    val writtenSigned = writePsbtBytes(parsedSigned)
                    assertArrayEquals("${case.id} signed round-trip", signedBytes, writtenSigned)
                    rows += summarizeParsed("${case.id}-signed", parsedSigned, writtenSigned)
                }
            }

            // 2. Preserved unknown fields across parse -> serialize
            val unknownOriginal = writePsbtBytes(psbtWithUnknownEntries())
            val unknownParsed = checkNotNull(Signer.read(unknownOriginal))
            val unknownWritten = writePsbtBytes(unknownParsed)
            assertArrayEquals("unknown entries round-trip", unknownOriginal, unknownWritten)
            rows += summarizeParsed("unknown-entries", unknownParsed, unknownWritten)

            // 3. Input variant round-trips (finalized witness, non-witness, missing UTXO)
            val kat06 = readPsbt(KatKit.case("kat-06").unsignedPsbt)
            val wIn = kat06.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
            val variantCases = listOf(
                "variant-finalized-witness" to kat06.copy(
                    inputs = listOf(Input.WitnessInput.FinalizedWitnessInput(wIn.txOut, wIn.nonWitnessUtxo, ScriptWitness(listOf(ByteVector("0102"), ByteVector("0304"))), null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList())),
                ),
                "variant-nonwitness" to kat06.copy(
                    inputs = listOf(Input.NonWitnessInput.PartiallySignedNonWitnessInput(wIn.nonWitnessUtxo!!, 1, null, emptyMap(), wIn.derivationPaths, null, emptySet(), emptySet(), emptySet(), emptySet(), emptyList())),
                ),
                "variant-without-utxo" to kat06.copy(
                    inputs = listOf(Input.PartiallySignedInputWithoutUtxo(null, wIn.derivationPaths, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList())),
                ),
            )
            for ((name, psbt) in variantCases) {
                val orig = writePsbtBytes(psbt)
                val back = checkNotNull(Signer.read(orig)) { name }
                val rewritten = writePsbtBytes(back)
                assertArrayEquals("$name round-trip", orig, rewritten)
                rows += summarizeParsed(name, back, rewritten)
            }

            // 4. Global xpub recovery (valid xpub in kat-06, mismatched depth/path, malformed short key)
            val baseNoXpub = writePsbtBytes(kat06.copy(global = kat06.global.copy(extendedPublicKeys = emptyList())))
            val mismatchedXpub = withMismatchedGlobalXpub(baseNoXpub, k1Master)
            val recoveredMismatch = checkNotNull(Signer.read(mismatchedXpub)) { "mismatched xpub recovery" }
            val recoveredMismatchWritten = writePsbtBytes(recoveredMismatch)
            assertArrayEquals("mismatched xpub stripped cleanly", baseNoXpub, recoveredMismatchWritten)
            rows += summarizeParsed("xpub-recovery-mismatched-path", recoveredMismatch, recoveredMismatchWritten)

            val shortBadXpub = byteArrayOf(11, 0x01) + ByteArray(10) { 0x42 } + byteArrayOf(4) + unhex("deadbeef")
            val withShortBad = baseNoXpub.copyOfRange(0, 5) + shortBadXpub + baseNoXpub.copyOfRange(5, baseNoXpub.size)
            val recoveredShort = checkNotNull(Signer.read(withShortBad)) { "short xpub recovery" }
            val recoveredShortWritten = writePsbtBytes(recoveredShort)
            assertArrayEquals("short xpub stripped cleanly", baseNoXpub, recoveredShortWritten)
            rows += summarizeParsed("xpub-recovery-short-key", recoveredShort, recoveredShortWritten)

            // 5. Official BIP-174 signer check vectors parse cleanly
            signerCheckVectors.forEachIndexed { idx, vec ->
                val raw = ByteVector(vec.hex).toByteArray()
                val parsed = checkNotNull(Signer.read(raw)) { "signerCheckVector-$idx" }
                val rewritten = writePsbtBytes(parsed)
                rows += summarizeParsed("official-signer-vector-$idx", parsed, rewritten)
            }

            // 6. Parse failures & scanner text classification
            val v2Bytes = run {
                // Version 2 global entry: keylen=1, type=0xfb, vallen=4, value=0x02000000
                val v2Entry = byteArrayOf(1, 0xfb.toByte(), 4, 2, 0, 0, 0)
                baseNoXpub.copyOfRange(0, 5) + v2Entry + baseNoXpub.copyOfRange(5, baseNoXpub.size)
            }
            assertNull(Signer.read(v2Bytes))
            assertEquals(2L, Signer.unreadVersion(v2Bytes))

            val bip322MsgBytes = run {
                val recvKey = k1Master.derivePrivateKey(KeyPath("m/84'/0'/0'/0/0")).publicKey
                val toSpend = Bip322Fixture.toSpend(Script.write(Script.pay2wpkh(recvKey)).byteVector(), "Hello World")
                val fp = k1Master.fingerprint()
                val inp = Input.WitnessInput.PartiallySignedWitnessInput(
                    toSpend.txOut[0], null, 1, emptyMap(),
                    mapOf(recvKey to KeyPathWithMaster(fp, KeyPath("m/84'/0'/0'/0/0"))),
                    null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList(),
                )
                val msgEntry = DataEntry(ByteVector(byteArrayOf(Bip322Fixture.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE)), ByteVector("Hello World".encodeToByteArray()))
                writePsbtBytes(Psbt(Global(0, Bip322Fixture.toSign(toSpend), emptyList(), listOf(msgEntry)), listOf(inp), listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()))))
            }

            val kat06B64 = KatKit.case("kat-06").unsignedPsbt
            val scanCases = listOf(
                "scan-v2-psbt" to b64Encode(v2Bytes),
                "scan-bad-magic" to "not a psbt",
                "scan-truncated-40" to b64Encode(b64Decode(kat06B64).copyOf(40)),
                "scan-negative-compactsize" to "cHNidP//9/////////8B",
                "scan-damaged-b64-bang" to (kat06B64.substring(0, 40) + "!" + kat06B64.substring(40)),
                "scan-wrapped-b64" to ("  " + kat06B64.chunked(64).joinToString("\n") + "\n"),
                "scan-hex-psbt" to hex(b64Decode(kat06B64)),
                "scan-bip322-global-msg" to b64Encode(bip322MsgBytes),
                "scan-mismatched-xpub-b64" to b64Encode(mismatchedXpub),
            )
            for ((name, text) in scanCases) {
                val res = ScanPayloadClassifier.classifyText(text)
                val summary = when (res) {
                    is ScannedPayload.Psbt -> "PSBT:${sha256Hex(res.bytes)}"
                    is ScannedPayload.Invalid -> "INVALID:${escape(res.reason)}"
                }
                rows += listOf("SCAN_CLASSIFY", name, summary).joinToString("\t")
            }
        } finally {
            k1Master.wipe()
        }
        return rows
    }

    private fun describeOwnership(o: PsbtOutputOwnership): String = when (o) {
        is PsbtOutputOwnership.Ours -> "Ours(${if (o.isChange) "change" else "receive"},${o.index})"
        PsbtOutputOwnership.External -> "External"
        PsbtOutputOwnership.ClaimMismatch -> "ClaimMismatch"
        is PsbtOutputOwnership.UntrackedIndex -> "Untracked(${if (o.isChange) "change" else "receive"},${o.index})"
    }

    private fun reviewRow(
        id: String,
        psbt: Psbt,
        master: DeterministicWallet.ExtendedPrivateKey,
        accountPath: String,
        isTestnet: Boolean,
    ): String {
        // Reviewed through the door the view model calls, by the wallet's first account on that network
        assertEquals(id, if (isTestnet) "m/84'/1'/0'" else "m/84'/0'/0'", accountPath)
        val review = checkNotNull(Signer.review(writePsbtBytes(psbt), walletKey(master, isTestnet)) as? Review.Readable) { id }
        val details = review.details
        val ownership = review.outputs
        val outRows = details.outputs.zip(ownership) { o, own -> OutputWithType.of(o, own) }
        val sending = sendingTotal(details, outRows)
        val selfSend = isSelfSend(details, sending)
        val summary = reviewSummary(details, outRows, refused = review.refusal != null)
        assertEquals(id, sending, summary.sending)
        assertEquals(id, selfSend && review.refusal == null, summary.selfSend)
        val unverified = feeNote(details) ?: "NONE"
        val lockText = lockTimeText(details.lockTime, details.inputs.map { it.sequence }) ?: "NONE"
        val warnings = feeWarnings(details, sending)
        val warningsSats = if (warnings.isEmpty()) "NONE" else warnings.joinToString(" | ") { it.text(true) }
        val warningsBtc = if (warnings.isEmpty()) "NONE" else warnings.joinToString(" | ") { it.text(false) }
        val feeRate = if (details.fee != null && details.virtualSize != null && details.virtualSize!! > 0) {
            formatFeeRate(details.fee!!, details.virtualSize!!)
        } else {
            "NONE"
        }
        val vsizeText = details.virtualSize?.let(::formatVirtualSize) ?: "NONE"
        val sendingSats = sending?.let { formatAmount(it, true) } ?: "NONE"
        val sendingBtc = sending?.let { formatAmount(it, false) } ?: "NONE"
        val inputsDesc = details.inputs.joinToString(";") { "${it.address}@${it.prevTxIndex}=${it.value}" }
        val outputsDesc = outRows.zip(ownership).joinToString(";") { (r, own) ->
            "${r.output.address}=${r.output.value}:${describeOwnership(own)}:${r.addressLabel ?: "-"}:our=${r.isOurAddress}:cm=${r.claimMismatch}:ut=${r.untrackedIndex}"
        }
        return listOf(
            "REVIEW",
            id,
            inputsDesc,
            outputsDesc,
            "$sendingSats/$sendingBtc",
            "self=$selfSend",
            "fee=${details.fee}:verified=${details.feeVerified}:inRange=${details.amountsInRange}",
            "vsize=$vsizeText:rate=$feeRate",
            "lock=${details.lockTime}:$lockText",
            "note=${escape(unverified)}",
            "warnSats=${escape(warningsSats)}",
            "warnBtc=${escape(warningsBtc)}",
            "total=${summary.total ?: "NONE"}:${summary.totalLabel}",
            "feeLabel=${summary.feeLabel}:verified=${summary.feeVerified}",
            "badges=" + summary.badges.joinToString(";") { it?.run { if (red) "!$text" else text } ?: "-" },
        ).joinToString("\t")
    }

    /** How the review shows an output paying [script]: kat-06 with its output #0 paying it, reviewed on that network. */
    private fun shown(script: ByteVector, master: DeterministicWallet.ExtendedPrivateKey, isTestnet: Boolean): String {
        val base = readPsbt(KatKit.case("kat-06").unsignedPsbt)
        val tx = base.global.tx
        val outputs = tx.txOut.toMutableList().also { it[0] = TxOut(it[0].amount, script) }
        val psbt = Psbt(base.global.copy(tx = tx.copy(txOut = outputs)), base.inputs, base.outputs)
        val review = Signer.review(writePsbtBytes(psbt), walletKey(master, isTestnet)) as Review.Readable
        return review.details.outputs[0].address
    }

    internal fun computeReviewRows(): List<String> {
        val rows = ArrayList<String>()
        val k1 = katMaster(KatKit.wallet("K1"))
        val k2 = katMaster(KatKit.wallet("K2"))
        val k3 = katMaster(KatKit.wallet("K3"))
        try {
            // 1. KAT cases review
            rows += reviewRow("kat-01", readPsbt(KatKit.case("kat-01").unsignedPsbt), k3, "m/84'/1'/0'", true)
            rows += reviewRow("kat-02", readPsbt(KatKit.case("kat-02").unsignedPsbt), k3, "m/84'/1'/0'", true)
            rows += reviewRow("kat-03", readPsbt(KatKit.case("kat-03").unsignedPsbt), k3, "m/84'/1'/0'", true)
            rows += reviewRow("kat-06", readPsbt(KatKit.case("kat-06").unsignedPsbt), k1, "m/84'/1'/0'", true)
            rows += reviewRow("kat-07", readPsbt(KatKit.case("kat-07").unsignedPsbt), k2, "m/84'/1'/0'", true)

            // 2. Self-send (all outputs ours)
            val selfSendPsbt = run {
                val base = readPsbt(KatKit.case("kat-06").unsignedPsbt)
                val tx = base.global.tx.copy(txOut = listOf(TxOut(Satoshi(99_800), Script.pay2wpkh(Kat06.key(1, 0)))))
                val out0 = Output.WitnessOutput(null, null, Kat06.claim(Kat06.key(1, 0), 1, 0), null, emptyMap(), emptyList())
                Psbt(base.global.copy(tx = tx), base.inputs, listOf(out0))
            }
            rows += reviewRow("kat06-self-send", selfSendPsbt, k1, "m/84'/1'/0'", true)

            // 3. Gap-scan undeclared change (1/5) & receive boundary (0/1999)
            rows += reviewRow("kat06-gap-change-5", Kat06.changeAt(1, 5, declared = false), k1, "m/84'/1'/0'", true)
            rows += reviewRow("kat06-gap-receive-1999", Kat06.changeAt(0, 1999, declared = false), k1, "m/84'/1'/0'", true)

            // 4. ClaimMismatch and UntrackedIndex (2000)
            rows += reviewRow("kat06-claim-mismatch", Kat06.falseChangeClaim(), k1, "m/84'/1'/0'", true)
            rows += reviewRow("kat06-untracked-2000", Kat06.changeAt(1, 2000, declared = true), k1, "m/84'/1'/0'", true)

            // 5. High-fee share (>10%) AND high-fee rate (>1,000 sats/vB) warnings
            val highFeeBoth = run {
                val base = readPsbt(KatKit.case("kat-06").unsignedPsbt)
                val wIn = base.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
                val bigIn = wIn.copy(txOut = wIn.txOut.copy(amount = Satoshi(500_000)), nonWitnessUtxo = null)
                val tx = base.global.tx.copy(txOut = listOf(TxOut(Satoshi(100_000), base.global.tx.txOut[0].publicKeyScript)))
                Psbt(base.global.copy(tx = tx), listOf(bigIn), listOf(Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList())))
            }
            rows += reviewRow("high-fee-share-and-rate", highFeeBoth, k1, "m/84'/1'/0'", true)

            // 6. Self-send high-fee share warning (ofOutputs = true)
            val selfSendHighFee = run {
                val base = readPsbt(KatKit.case("kat-06").unsignedPsbt)
                val tx = base.global.tx.copy(txOut = listOf(TxOut(Satoshi(80_000), Script.pay2wpkh(Kat06.key(1, 0)))))
                val out0 = Output.WitnessOutput(null, null, Kat06.claim(Kat06.key(1, 0), 1, 0), null, emptyMap(), emptyList())
                Psbt(base.global.copy(tx = tx), base.inputs, listOf(out0))
            }
            rows += reviewRow("self-send-high-fee", selfSendHighFee, k1, "m/84'/1'/0'", true)

            // 7. Block-height and Unix-time lockTime labels
            rows += reviewRow("locktime-block-884123", lockTimeSequencePsbt(), k1, "m/84'/1'/0'", true)
            val unixLockPsbt = readPsbt(KatKit.case("kat-06").unsignedPsbt).let { b ->
                b.copy(global = b.global.copy(tx = b.global.tx.copy(lockTime = 1_801_418_700L)))
            }
            rows += reviewRow("locktime-unix-2027", unixLockPsbt, k1, "m/84'/1'/0'", true)

            // 8. Out-of-range >21M BTC outputs
            val over21m = readPsbt(KatKit.case("kat-06").unsignedPsbt).let { b ->
                val tx = b.global.tx
                val txOuts = listOf(TxOut(Satoshi.MAX_MONEY, tx.txOut[0].publicKeyScript), TxOut(Satoshi(1), tx.txOut[0].publicKeyScript))
                Psbt(b.global.copy(tx = tx.copy(txOut = txOuts)), b.inputs, List(2) { Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()) })
            }
            rows += reviewRow("over-21m-btc", over21m, k1, "m/84'/1'/0'", true)

            // 9. Missing UTXO input -> unknown fee and null vsize
            val missingUtxo = readPsbt(KatKit.case("kat-06").unsignedPsbt).let { b ->
                b.copy(inputs = listOf(Input.PartiallySignedInputWithoutUtxo(null, emptyMap(), emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList())))
            }
            val missingDetails = checkNotNull((Signer.review(writePsbtBytes(missingUtxo), walletKey(k1, true)) as? Review.Readable)?.details)
            assertNull(missingDetails.fee)
            assertNull(missingDetails.virtualSize)
            rows += listOf(
                "REVIEW_MISSING_UTXO",
                "fee=${missingDetails.fee}",
                "verified=${missingDetails.feeVerified}",
                "vsize=${missingDetails.virtualSize}",
                "note=${escape(feeNote(missingDetails) ?: "NONE")}",
            ).joinToString("\t")

            // 10. All 5 address types + lookalikes + OP_RETURN + bare script on mainnet & testnet
            val scripts = listOf(
                "p2pkh" to "76a914" + "11".repeat(20) + "88ac",
                "p2sh" to "a914" + "22".repeat(20) + "87",
                "p2wpkh" to "0014" + "33".repeat(20),
                "p2wsh" to "0020" + "44".repeat(32),
                "p2tr" to "5120" + "55".repeat(32),
                "lookalike-taproot-20" to "5114" + "66".repeat(20),
                "lookalike-nonminimal-p2wpkh" to "004c14" + "77".repeat(20),
                "op-return" to "6a04deadbeef",
                "op-true" to "51",
            )
            for ((label, scriptHex) in scripts) {
                val bv = ByteVector(scriptHex)
                val mainText = shown(bv, k1, isTestnet = false)
                val testText = shown(bv, k1, isTestnet = true)
                rows += listOf("SCRIPT_TEXT", label, scriptHex, mainText, testText).joinToString("\t")
            }
        } finally {
            k1.wipe()
            k2.wipe()
            k3.wipe()
        }
        return rows
    }

    @Test
    fun psbtParsingXpubRecoveryAndSerializationMatchTheCorpus() {
        assertMatchesGolden("parsing-corpus.tsv", computeParsingRows())
    }

    @Test
    fun reviewClassificationTotalsFeesWarningsAndSizeMatchTheCorpus() {
        assertMatchesGolden("review-corpus.tsv", computeReviewRows())
    }
}
