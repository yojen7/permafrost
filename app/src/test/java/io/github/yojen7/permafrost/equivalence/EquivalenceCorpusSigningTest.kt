package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.SigHash
import io.github.yojen7.permafrost.btc.SigVersion
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.signer.internal.WalletSigningService
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.bip143WitnessV0All
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katMaster
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katSeed
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.lockTimeSequencePsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.mainnetTwoInputPsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.psbtKeyOrderSummary
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.readPsbt
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.sha256Hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.unhex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.writePsbtBase64
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.writePsbtBytes
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions
import io.github.yojen7.permafrost.secp256k1.loadSecp256k1JniForTest
import io.github.yojen7.permafrost.secp256k1.Secp256k1Context
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stage 0 (R-001) signing equivalence corpus: BIP-143 preimages, component hashes, final digests,
 * low-R retry sequences, compact and DER signatures, signed PSBT bytes, serialized PSBT map key
 * ordering, and seed/digest vectors.
 */
class EquivalenceCorpusSigningTest {

    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    private data class SigningCase(
        val id: String,
        val walletId: String,
        val accountPath: String,
        val isTestnet: Boolean,
        val psbt: () -> Psbt,
        val expectedKatSignedBase64: String? = null,
    )

    private fun signingCases(): List<SigningCase> = listOf(
        SigningCase("kat-01", "K3", "m/84'/1'/0'", true, { readPsbt(KatKit.case("kat-01").unsignedPsbt) }, KatKit.case("kat-01").signedPsbt),
        SigningCase("kat-02", "K3", "m/84'/1'/0'", true, { readPsbt(KatKit.case("kat-02").unsignedPsbt) }, KatKit.case("kat-02").signedPsbt),
        SigningCase("kat-06", "K1", "m/84'/1'/0'", true, { readPsbt(KatKit.case("kat-06").unsignedPsbt) }, KatKit.case("kat-06").signedPsbt),
        SigningCase("kat-07", "K2", "m/84'/1'/0'", true, { readPsbt(KatKit.case("kat-07").unsignedPsbt) }, KatKit.case("kat-07").signedPsbt),
        SigningCase("mainnet-two-input", "K1", "m/84'/0'/0'", false, ::mainnetTwoInputPsbt),
        SigningCase("locktime-v1-sequence", "K1", "m/84'/1'/0'", true, ::lockTimeSequencePsbt),
    )

    private fun counterNdata(counter: Int): ByteArray = ByteArray(32).also { data ->
        for (i in 0..3) data[i] = (counter ushr (8 * i)).toByte()
    }

    /** Runs the exact null-first, LE counter 1..k low-R grind and returns (retries, attemptFirstBytesHex, compactSig). */
    private fun traceLowR(digest: ByteArray, privKeyBytes: ByteArray): Triple<Int, String, ByteArray> {
        val ctx = Secp256k1Context.getContext()
        val firstBytes = ArrayList<String>()
        var sig = Secp256k1CFunctions.secp256k1_ecdsa_sign(ctx, digest, privKeyBytes, null)
        firstBytes += "%02x".format(sig[0].toInt() and 0xFF)
        var retries = 0
        while (sig[0] < 0) {
            retries++
            sig = Secp256k1CFunctions.secp256k1_ecdsa_sign(ctx, digest, privKeyBytes, counterNdata(retries))
            firstBytes += "%02x".format(sig[0].toInt() and 0xFF)
        }
        return Triple(retries, firstBytes.joinToString(","), sig)
    }

    internal fun computeRows(): List<String> {
        val rows = ArrayList<String>()

        // 1. Per-input BIP-143 preimages, digests, low-R retries, compact/DER sigs, and whole signed PSBTs
        for (case in signingCases()) {
            val wallet = KatKit.wallet(case.walletId)
            val master = katMaster(wallet)
            val scope = WalletSigningService.singleSigScope(case.accountPath)
            val unsigned = case.psbt()

            val gateKeys = (SigningGate.check(unsigned, walletKey(master, case.isTestnet), scope) as Either.Right).value
            val signed = (PsbtSigner.signParsedPsbt(unsigned, walletKey(master, case.isTestnet), scope) as Either.Right).value
            val signedBytes = writePsbtBytes(signed)
            val signedB64 = writePsbtBase64(signed)
            if (case.expectedKatSignedBase64 != null) {
                assertEquals(case.id, case.expectedKatSignedBase64, signedB64)
            }
            // The entry point the app calls gives the same bytes, as base64
            assertEquals(
                case.id,
                Either.Right(io.github.yojen7.permafrost.signer.SigningResult(signedB64)),
                PsbtSigner.signPsbt(writePsbtBase64(unsigned), walletKey(master, case.isTestnet), scope),
            )

            try {
                for (i in unsigned.inputs.indices) {
                    val witnessIn = unsigned.inputs[i] as Input.WitnessInput.PartiallySignedWitnessInput
                    val privKey = gateKeys[i]
                    val pubKey = privKey.publicKey()
                    val scriptCode = Script.write(Script.pay2pkh(pubKey))
                    val amountSat = witnessIn.amount.toLong()
                    val derivationPath = witnessIn.derivationPaths.getValue(pubKey).keyPath.toString()

                    val parts = bip143WitnessV0All(unsigned.global.tx, i, scriptCode, amountSat, SigHash.SIGHASH_ALL)
                    val txDigest = unsigned.global.tx.hashForSigning(
                        i, Script.pay2pkh(pubKey), SigHash.SIGHASH_ALL, witnessIn.amount, SigVersion.SIGVERSION_WITNESS_V0,
                    )
                    assertArrayEquals("${case.id}#$i digest vs Transaction.hashForSigning", parts.digest, txDigest)
                    assertArrayEquals("${case.id}#$i digest vs Crypto.hash256(preimage)", parts.digest, Crypto.hash256(parts.preimage))

                    val privBytes = privKey.value.toByteArray()
                    val (retries, attempts, tracedCompact) = try {
                        traceLowR(parts.digest, privBytes)
                    } finally {
                        privBytes.fill(0)
                    }

                    val cryptoCompact = Crypto.sign(parts.digest, privKey).toByteArray()
                    val txCompact = unsigned.global.tx.signInputCompact(
                        i, Script.pay2pkh(pubKey), SigHash.SIGHASH_ALL, witnessIn.amount, SigVersion.SIGVERSION_WITNESS_V0, privKey,
                    ).toByteArray()
                    assertArrayEquals("${case.id}#$i traced low-R vs Crypto.sign", tracedCompact, cryptoCompact)
                    assertArrayEquals("${case.id}#$i Crypto.sign vs signInputCompact", cryptoCompact, txCompact)
                    assertTrue("${case.id}#$i low-R MSB clear", cryptoCompact[0].toInt() and 0x80 == 0)
                    assertTrue("${case.id}#$i verify", Secp256k1.verify(cryptoCompact, parts.digest, pubKey.value.toByteArray()))

                    val der = Secp256k1.compact2der(cryptoCompact)
                    assertArrayEquals("${case.id}#$i der2compact round-trip", cryptoCompact, Secp256k1.der2compact(der))
                    val expectedPartialSig = ByteVector(der + byteArrayOf(SigHash.SIGHASH_ALL.toByte()))
                    val actualPartialSig = signed.inputs[i].partialSigs.getValue(pubKey)
                    assertEquals("${case.id}#$i partialSig", expectedPartialSig, actualPartialSig)
                    assertTrue("${case.id}#$i PsbtSigner.signatureVerifies", PsbtSigner.signatureVerifies(unsigned, signed, i, privKey))

                    rows += listOf(
                        "SIG_INPUT",
                        case.id,
                        i.toString(),
                        case.walletId,
                        case.accountPath,
                        derivationPath,
                        pubKey.toHex(),
                        hex(scriptCode),
                        amountSat.toString(),
                        hex(parts.hashPrevouts),
                        hex(parts.hashSequence),
                        hex(parts.hashOutputs),
                        hex(parts.preimage),
                        hex(parts.digest),
                        retries.toString(),
                        attempts,
                        hex(cryptoCompact),
                        hex(der),
                        actualPartialSig.toHex(),
                    ).joinToString("\t")
                }
            } finally {
                gateKeys.forEach { it.wipe() }
                master.wipe()
            }

            rows += listOf(
                "SIG_PSBT",
                case.id,
                signedBytes.size.toString(),
                sha256Hex(signedBytes),
                psbtKeyOrderSummary(signedBytes),
                signedB64,
            ).joinToString("\t")
        }

        // 2. Explicit low-R retry vectors (0 retries, null-vs-zero 1 retry, 3 retries, and 5 retries)
        val lowRVectors = listOf(
            Triple("already-low", "67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530", "cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90"),
            Triple("zero-low", "096e6c8fa345a46d6a045dca75e6b57fb39e3451d6a8fdaadbec6f072b8b3932", "bcc8f3330e682d6c28d20c3609588b1938f08e4a5ec57113903b156bf040c332"),
            Triple("counter-three", "f59bf401ef6b31fd3d0afb18b4fe2bba0f5a32ee1fba4e792c31e55e1960e7b7", "0000000000000000000000000000000000000000000000000000000000000002"),
        )
        for ((name, keyHex, msgHex) in lowRVectors) {
            val key = unhex(keyHex)
            val msg = unhex(msgHex)
            val (retries, attempts, traced) = traceLowR(msg, key)
            val pub = Secp256k1.pubkeyCreate(key)
            val apiSig = Secp256k1.sign(msg, key)
            assertArrayEquals("$name Secp256k1.sign", traced, apiSig)
            assertArrayEquals("$name Crypto.sign", traced, Crypto.sign(msg, PrivateKey(key)).toByteArray())
            assertTrue("$name verify", Secp256k1.verify(apiSig, msg, pub))
            val der = Secp256k1.compact2der(apiSig)
            rows += listOf("LOWR_RETRY", name, retries.toString(), attempts, hex(apiSig), hex(der)).joinToString("\t")
        }

        // 3. Seed and digest equivalence (for R-046 digest consolidation and BIP-32/39 stability)
        val bitcoinService = BitcoinService()
        val addressService = AddressService()
        for (wallet in KatKit.wallets) {
            val seed = katSeed(wallet)
            val master = MasterKey.of(seed)
            try {
                val mainAcc = master.key.derivePrivateKey(KeyPath("m/84'/0'/0'")).extendedPublicKey
                val testAcc = master.key.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey
                val mainAddr = addressService.generateAddress(mainAcc, 0, false, ScriptType.P2WPKH, false)!!.address
                val testAddr = addressService.generateAddress(testAcc, 0, false, ScriptType.P2WPKH, true)!!.address
                val fp = bitcoinService.fingerprint(seed)!!
                val hmac = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-512", "Bitcoin seed".toByteArray(Charsets.US_ASCII), seed, 128)
                rows += listOf(
                    "SEED_DIGEST",
                    wallet.id,
                    sha256Hex(seed),
                    hex(Crypto.sha256(seed)),
                    hex(Crypto.hash256(seed)),
                    hex(Crypto.ripemd160(seed)),
                    hex(Crypto.hash160(seed)),
                    sha256Hex(hmac),
                    fp,
                    mainAcc.encode(DeterministicWallet.xpub),
                    testAcc.encode(DeterministicWallet.tpub),
                    mainAddr,
                    testAddr,
                ).joinToString("\t")
                hmac.fill(0)
            } finally {
                master.wipe()
                seed.fill(0)
            }
        }
        for (idx in listOf(0, 1, 8, 23)) {
            val vec = Bip39Vectors.english[idx]
            val derivedSeed = Bip39Seed.seed(vec.entropy, Bip39Vectors.PASSPHRASE.toCharArray())
            assertArrayEquals("BIP39 vector $idx seed", vec.seed, derivedSeed)
            val master = MasterKey.of(derivedSeed)
            try {
                val fp = BitcoinUtils.computeFingerprintHex(master.key.publicKey)
                val mainAcc = master.key.derivePrivateKey(KeyPath("m/84'/0'/0'")).extendedPublicKey
                val testAcc = master.key.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey
                val mainAddr = addressService.generateAddress(mainAcc, 0, false, ScriptType.P2WPKH, false)!!.address
                val testAddr = addressService.generateAddress(testAcc, 0, false, ScriptType.P2WPKH, true)!!.address
                val hmac = io.github.yojen7.permafrost.btc.crypto.hmac("SHA-512", "Bitcoin seed".toByteArray(Charsets.US_ASCII), derivedSeed, 128)
                rows += listOf(
                    "SEED_DIGEST",
                    "bip39-$idx",
                    sha256Hex(derivedSeed),
                    hex(Crypto.sha256(derivedSeed)),
                    hex(Crypto.hash256(derivedSeed)),
                    hex(Crypto.ripemd160(derivedSeed)),
                    hex(Crypto.hash160(derivedSeed)),
                    sha256Hex(hmac),
                    fp,
                    mainAcc.encode(DeterministicWallet.xpub),
                    testAcc.encode(DeterministicWallet.tpub),
                    mainAddr,
                    testAddr,
                ).joinToString("\t")
                hmac.fill(0)
            } finally {
                master.wipe()
                derivedSeed.fill(0)
            }
        }

        return rows
    }

    @Test
    fun signingPreimagesDigestsLowRAndSignedPsbtsMatchStage0Corpus() {
        assertMatchesGolden("signing-corpus.tsv", computeRows())
    }
}
