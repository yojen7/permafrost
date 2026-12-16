package io.github.yojen7.permafrost.equivalence

import android.hardware.biometrics.BiometricPrompt
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.OutPoint
import io.github.yojen7.permafrost.btc.Satoshi
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.Transaction
import io.github.yojen7.permafrost.btc.TxId
import io.github.yojen7.permafrost.btc.TxIn
import io.github.yojen7.permafrost.btc.TxOut
import io.github.yojen7.permafrost.btc.psbt.DataEntry
import io.github.yojen7.permafrost.btc.psbt.Global
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.KeyPathWithMaster
import io.github.yojen7.permafrost.btc.psbt.Output
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.core.storage.DeviceKey
import io.github.yojen7.permafrost.core.storage.KeyLostException
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.storage.FakeDeviceKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared loader, independent wire-format inspectors and deterministic throwaway fixtures for the
 * Stage 0 (R-001) equivalence corpus.
 *
 * Every golden file lookup fails explicitly if the resource is missing or empty; no test may
 * silently skip when a golden file is absent.
 */
internal object EquivalenceCorpusSupport {

    private val GOLDEN_DIR: Path = Paths.get("src/test/resources/equivalence")

    fun goldenPath(name: String): Path = GOLDEN_DIR.resolve(name)

    fun requireGoldenLines(name: String): List<String> {
        val path = goldenPath(name)
        assertTrue("missing equivalence corpus golden file: $path", Files.isRegularFile(path))
        val lines = Files.readAllLines(path, Charsets.UTF_8)
            .filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue("empty equivalence corpus golden file: $path", lines.isNotEmpty())
        return lines
    }

    fun requireGoldenBytes(name: String): ByteArray {
        val path = goldenPath(name)
        assertTrue("missing equivalence corpus binary golden file: $path", Files.isRegularFile(path))
        val bytes = Files.readAllBytes(path)
        assertTrue("empty equivalence corpus binary golden file: $path", bytes.isNotEmpty())
        return bytes
    }

    fun assertMatchesGolden(name: String, actualRows: List<String>) {
        val expected = requireGoldenLines(name)
        assertEquals(
            "equivalence corpus mismatch in $name (expected ${expected.size} rows, got ${actualRows.size})",
            expected.joinToString("\n"),
            actualRows.joinToString("\n"),
        )
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun unhex(s: String): ByteArray {
        require(s.length % 2 == 0) { "odd hex length: ${s.length}" }
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = hex(sha256(bytes))

    fun doubleSha256(bytes: ByteArray): ByteArray = sha256(sha256(bytes))

    fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\r", "\\r")
        .replace("\n", "\\n")

    fun b64Encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun b64Decode(base64: String): ByteArray = Base64.getDecoder().decode(base64)

    fun readPsbt(base64: String): Psbt = (Psbt.read(b64Decode(base64)) as Either.Right).value

    fun writePsbtBytes(psbt: Psbt): ByteArray = Psbt.write(psbt).toByteArray()

    fun writePsbtBase64(psbt: Psbt): String = b64Encode(writePsbtBytes(psbt))

    /** Derives a wallet's master key from [KatKit] using the app's own BIP-39 path. */
    fun katEntropy(wallet: KatKit.Wallet): ByteArray {
        val words = wallet.mnemonic.split(" ")
        val indexes = IntArray(words.size) { Bip39Seed.indexOf(words[it].toCharArray()) }
        return try {
            checkNotNull(Bip39Seed.entropy(indexes)) { wallet.id }
        } finally {
            indexes.fill(0)
        }
    }

    fun katSeed(wallet: KatKit.Wallet): ByteArray {
        val entropy = katEntropy(wallet)
        return try {
            Bip39Seed.seed(entropy, wallet.passphrase.toCharArray())
        } finally {
            entropy.fill(0)
        }
    }

    fun katMaster(wallet: KatKit.Wallet): DeterministicWallet.ExtendedPrivateKey {
        val seed = katSeed(wallet)
        return try {
            MasterKey.of(seed).key
        } finally {
            seed.fill(0)
        }
    }

    // ==================== Independent BIP-143 preimage (witness v0 SIGHASH_ALL) ====================

    data class Bip143Parts(
        val hashPrevouts: ByteArray,
        val hashSequence: ByteArray,
        val hashOutputs: ByteArray,
        val preimage: ByteArray,
        val digest: ByteArray,
    )

    /**
     * Independent BIP-143 preimage and double-SHA256 digest for witness v0 SIGHASH_ALL, written
     * directly from BIP-143 using JVM ByteBuffer and MessageDigest without calling Transaction's
     * internal hash helpers.
     */
    fun bip143WitnessV0All(
        tx: Transaction,
        inputIndex: Int,
        scriptCode: ByteArray,
        amountSat: Long,
        sighashType: Int = SigHash.SIGHASH_ALL,
    ): Bip143Parts {
        require(sighashType == SigHash.SIGHASH_ALL) { "Stage 0 BIP-143 corpus is SIGHASH_ALL only" }

        val prevoutsBuf = ByteArrayOutputStream()
        for (txIn in tx.txIn) {
            prevoutsBuf.write(txIn.outPoint.hash.value.toByteArray())
            prevoutsBuf.write(le32(txIn.outPoint.index))
        }
        val hashPrevouts = doubleSha256(prevoutsBuf.toByteArray())

        val seqBuf = ByteArrayOutputStream()
        for (txIn in tx.txIn) {
            seqBuf.write(le32(txIn.sequence))
        }
        val hashSequence = doubleSha256(seqBuf.toByteArray())

        val outsBuf = ByteArrayOutputStream()
        for (txOut in tx.txOut) {
            outsBuf.write(le64(txOut.amount.toLong()))
            val spk = txOut.publicKeyScript.toByteArray()
            writeCompactSize(outsBuf, spk.size.toLong())
            outsBuf.write(spk)
        }
        val hashOutputs = doubleSha256(outsBuf.toByteArray())

        val out = ByteArrayOutputStream()
        out.write(le32(tx.version))
        out.write(hashPrevouts)
        out.write(hashSequence)
        val input = tx.txIn[inputIndex]
        out.write(input.outPoint.hash.value.toByteArray())
        out.write(le32(input.outPoint.index))
        writeCompactSize(out, scriptCode.size.toLong())
        out.write(scriptCode)
        out.write(le64(amountSat))
        out.write(le32(input.sequence))
        out.write(hashOutputs)
        out.write(le32(tx.lockTime))
        out.write(le32(sighashType.toLong()))

        val preimage = out.toByteArray()
        return Bip143Parts(
            hashPrevouts = hashPrevouts,
            hashSequence = hashSequence,
            hashOutputs = hashOutputs,
            preimage = preimage,
            digest = doubleSha256(preimage),
        )
    }

    private fun le32(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()

    private fun le64(value: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()

    fun writeCompactSize(out: ByteArrayOutputStream, value: Long) {
        when {
            value < 0xFD -> out.write(value.toInt())
            value <= 0xFFFF -> {
                out.write(0xFD)
                out.write((value and 0xFF).toInt())
                out.write(((value shr 8) and 0xFF).toInt())
            }
            value <= 0xFFFFFFFFL -> {
                out.write(0xFE)
                out.write(le32(value))
            }
            else -> {
                out.write(0xFF)
                out.write(le64(value))
            }
        }
    }

    // ==================== Independent PSBT map key-order summary ====================

    /**
     * Walks serialized PSBT bytes and returns the exact ordered sequence of map key types for
     * global, input and output maps: `G:00,01|I0:00,01,02,06|O0:02`. Pins R-036 serialization
     * key ordering independently of bitcoin-kmp.
     */
    fun psbtKeyOrderSummary(bytes: ByteArray): String {
        require(bytes.size >= 5 && bytes.copyOfRange(0, 5).contentEquals(byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()))) {
            "not a PSBT"
        }
        var pos = 5
        fun readVarint(): Long {
            val first = bytes[pos++].toInt() and 0xFF
            return when {
                first < 0xFD -> first.toLong()
                first == 0xFD -> {
                    val v = (bytes[pos].toInt() and 0xFF) or ((bytes[pos + 1].toInt() and 0xFF) shl 8)
                    pos += 2
                    v.toLong()
                }
                first == 0xFE -> {
                    val v = ByteBuffer.wrap(bytes, pos, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    pos += 4
                    v
                }
                else -> {
                    val v = ByteBuffer.wrap(bytes, pos, 8).order(ByteOrder.LITTLE_ENDIAN).long
                    pos += 8
                    v
                }
            }
        }
        fun readMap(): List<String> {
            val keys = ArrayList<String>()
            while (pos < bytes.size) {
                val keyLen = readVarint().toInt()
                if (keyLen == 0) break
                val keyType = bytes[pos].toInt() and 0xFF
                keys += "%02x".format(keyType)
                pos += keyLen
                val valLen = readVarint().toInt()
                pos += valLen
            }
            return keys
        }
        val sections = ArrayList<String>()
        sections += "G:" + readMap().joinToString(",")
        var i = 0
        while (pos < bytes.size) {
            sections += "M$i:" + readMap().joinToString(",")
            i++
        }
        return sections.joinToString("|")
    }

    // ==================== Deterministic synthetic PSBTs (fresh per call) ====================

    /**
     * K1 mainnet two-input P2WPKH spend with non-witness UTXOs, payment + change, version 2,
     * lockTime 0, distinct non-coinbase inputs.
     */
    fun mainnetTwoInputPsbt(): Psbt {
        val master = katMaster(KatKit.wallet("K1"))
        val accountPath = KeyPath("m/84'/0'/0'")
        val fp = BitcoinUtils.computeFingerprintLong(master.publicKey)
        val stranger = DeterministicWallet.generate(ByteArray(32) { 7 }).publicKey
        fun k(branch: Long, index: Long) = master.derivePrivateKey(accountPath.append(listOf(branch, index))).publicKey
        val prevTxs = listOf(0L, 1L).map { idx ->
            Transaction(
                2,
                listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector(byteArrayOf(idx.toByte(), 0x2a)), 0xffffffffL)),
                listOf(TxOut(Satoshi(60_000L + idx * 10_000L), Script.pay2wpkh(k(0, idx)))),
                0,
            )
        }
        val inputs = prevTxs.mapIndexed { idx, prev ->
            Input.WitnessInput.PartiallySignedWitnessInput(
                prev.txOut[0], prev, null, emptyMap(),
                mapOf(k(0, idx.toLong()) to KeyPathWithMaster(fp, accountPath.append(listOf(0L, idx.toLong())))),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList(),
            )
        }
        val tx = Transaction(
            2,
            prevTxs.map { TxIn(OutPoint(it, 0L), ByteVector.empty, 0xfffffffdL) },
            listOf(
                TxOut(Satoshi(100_000), Script.pay2wpkh(stranger)),
                TxOut(Satoshi(29_500), Script.pay2wpkh(k(1, 0))),
            ),
            0,
        )
        val outputs = listOf(
            Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()),
            Output.WitnessOutput(
                null, null,
                mapOf(k(1, 0) to KeyPathWithMaster(fp, accountPath.append(listOf(1L, 0L)))),
                null, emptyMap(), emptyList(),
            ),
        )
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    /**
     * K1 testnet two-input P2WPKH spend with version 1, non-zero nLockTime (884123), distinct
     * sequences (0xfffffffd and 0xfffffffe) and explicit SIGHASH_ALL on input 1.
     */
    fun lockTimeSequencePsbt(): Psbt {
        val master = katMaster(KatKit.wallet("K1"))
        val accountPath = KeyPath("m/84'/1'/0'")
        val fp = BitcoinUtils.computeFingerprintLong(master.publicKey)
        val stranger = DeterministicWallet.generate(ByteArray(32) { 11 }).publicKey
        fun k(branch: Long, index: Long) = master.derivePrivateKey(accountPath.append(listOf(branch, index))).publicKey
        val prevTxs = listOf(0L, 1L).map { idx ->
            Transaction(
                2,
                listOf(TxIn(OutPoint(TxId(ByteVector32.Zeroes), 0xffffffffL), ByteVector(byteArrayOf(0x55, idx.toByte())), 0xffffffffL)),
                listOf(TxOut(Satoshi(40_000L + idx * 5_000L), Script.pay2wpkh(k(0, idx)))),
                0,
            )
        }
        val inputs = prevTxs.mapIndexed { idx, prev ->
            Input.WitnessInput.PartiallySignedWitnessInput(
                prev.txOut[0], prev, if (idx == 1) SigHash.SIGHASH_ALL else null, emptyMap(),
                mapOf(k(0, idx.toLong()) to KeyPathWithMaster(fp, accountPath.append(listOf(0L, idx.toLong())))),
                null, null, emptySet(), emptySet(), emptySet(), emptySet(), null, emptyMap(), null, emptyList(),
            )
        }
        val sequences = listOf(0xfffffffdL, 0xfffffffeL)
        val tx = Transaction(
            1,
            prevTxs.mapIndexed { idx, prev -> TxIn(OutPoint(prev, 0L), ByteVector.empty, sequences[idx]) },
            listOf(
                TxOut(Satoshi(50_000), Script.pay2wpkh(stranger)),
                TxOut(Satoshi(34_400), Script.pay2wpkh(k(1, 2))),
            ),
            884_123L,
        )
        val outputs = listOf(
            Output.UnspecifiedOutput(emptyMap(), null, emptyMap(), emptyList()),
            Output.WitnessOutput(
                null, null,
                mapOf(k(1, 2) to KeyPathWithMaster(fp, accountPath.append(listOf(1L, 2L)))),
                null, emptyMap(), emptyList(),
            ),
        )
        return Psbt(Global(0, tx, emptyList(), emptyList()), inputs, outputs)
    }

    /** Builds a clean PSBT carrying benign unknown entries (0xFC) in global, input and output maps. */
    fun psbtWithUnknownEntries(): Psbt {
        val base = readPsbt(KatKit.case("kat-06").unsignedPsbt)
        val globalUnknown = listOf(DataEntry(ByteVector("fc0102"), ByteVector("cafebabe")))
        val inputUnknown = listOf(DataEntry(ByteVector("fc0304"), ByteVector("deadbeef")))
        val outputUnknown = listOf(DataEntry(ByteVector("fc0506"), ByteVector("0102030405")))
        val inp = base.inputs[0] as Input.WitnessInput.PartiallySignedWitnessInput
        val out0 = base.outputs[0] as Output.UnspecifiedOutput
        return Psbt(
            global = base.global.copy(unknown = globalUnknown),
            inputs = listOf(inp.copy(unknown = inputUnknown)),
            outputs = listOf(out0.copy(unknown = outputUnknown), base.outputs[1]),
        )
    }

    /** A deterministic [DeviceKey] seeded with a fixed throwaway 32-byte key for golden vault replay. */
    class FixedDeviceKey(initialKey: ByteArray) : DeviceKey {
        var key: ByteArray? = initialKey.copyOf()
        val begun = AtomicInteger()
        val finished = AtomicInteger()
        val aborted = AtomicInteger()
        var deletes = 0

        override fun unavailable(): DeviceKey.Unavailable? = null
        override fun state(): DeviceKey.State = if (key == null) DeviceKey.State.ABSENT else DeviceKey.State.PRESENT
        override fun create() { key = ByteArray(32) { 0x5A } }
        override fun delete() {
            deletes++
            key = null
        }

        override fun begin(): DeviceKey.Operation {
            val k = key ?: throw KeyLostException()
            begun.incrementAndGet()
            return object : DeviceKey.Operation {
                override val cryptoObject: BiometricPrompt.CryptoObject? = null
                override fun finish(input: ByteArray): ByteArray {
                    finished.incrementAndGet()
                    return FakeDeviceKey.hmac(k, input)
                }
                override fun abort() {
                    aborted.incrementAndGet()
                }
            }
        }
    }
}
