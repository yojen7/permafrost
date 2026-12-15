package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.data.model.InputSigningRefusal
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.domain.service.bitcoin.KeyEncodingService
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.domain.service.bitcoin.WalletSigningService
import io.github.yojen7.permafrost.domain.service.psbt.PsbtSigner
import io.github.yojen7.permafrost.domain.service.psbt.SigningGate
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

/**
 * What the app derives and signs for the KAT kit's wallets and cases ([KatKit], made by independent
 * software), compared byte for byte: seeds, fingerprints, the descriptor export, the first
 * addresses, and the whole signed PSBT the app writes. Its ECDSA signatures follow RFC 6979 with
 * Core's low-R grinding, so each has one right answer. Also the BIP-39 values the app computes on
 * its own: the last-word candidates and the mnemonic of an entropy (BIP-39's test vectors). The
 * seeds, the master keys
 * and the last words come from the app's own BIP-39 code ([Bip39Seed], [MasterKey]), from the
 * words' indexes as the import keyboard gives them.
 *
 * Written while vaultovich was the Bitcoin library and kept unchanged when bitcoin-kmp replaced
 * it, so the swap is seen not to change a byte.
 */
class KatKnownAnswerTest {

    private val mainnet = "m/84'/0'/0'"
    private val testnet = "m/84'/1'/0'"

    private fun words(wallet: KatKit.Wallet) = wallet.mnemonic.split(" ")

    /** The words' indexes in the list, as the import keyboard's words give them. */
    private fun indexes(words: List<String>) = IntArray(words.size) { Bip39Seed.indexOf(words[it].toCharArray()) }
    private fun entropy(wallet: KatKit.Wallet) = Bip39Seed.entropy(indexes(words(wallet)))!!
    private fun seed(wallet: KatKit.Wallet) = Bip39Seed.seed(entropy(wallet), wallet.passphrase.toCharArray())
    private fun master(wallet: KatKit.Wallet): DeterministicWallet.ExtendedPrivateKey = MasterKey.of(seed(wallet)).key
    private fun possibleLastWords(words: List<String>) = Bip39Seed.lastWords(indexes(words))

    private fun psbt(base64: String): Psbt = (Psbt.read(Base64.getDecoder().decode(base64)) as Either.Right).value
    private fun written(psbt: Psbt): String = Base64.getEncoder().encodeToString(Psbt.write(psbt).toByteArray())

    private fun sign(case: KatKit.Case, accountPath: String): Either<SigningRefusal, Psbt> {
        val wallet = KatKit.wallet(case.wallet)
        return PsbtSigner.signParsedPsbt(
            psbt(case.unsignedPsbt), master(wallet), isTestnet = accountPath == testnet,
            scope = WalletSigningService.singleSigScope(accountPath),
        )
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private val groundSignatures = mapOf(
        "kat-01" to "30440220192883f0b641f39a975a45420cd4b0fc974dda7cd01f06673be4624b98f4f12b022037f7834bc98bfe838de292d3eb9fca8439f858e8a03b8fabe054dd1b5af03c6401",
        "kat-02" to "3044022058c4f9e19a6f3f8663d0a06493df375fdcbd341e633919f3a5c67dd590791cb102202139a1ccba486ddaa6ce46eff42e26bcb17cbdae816b09820cd4ad131eceaad801",
        "kat-06" to "304402204050750c44e919ee369ba75e7da97470f40a1cdda61b7110dbd2441663d7a71402205d902daac60b33c138f8e80c22d7b01d303005276bcd8fe5c4d3119cc30b011a01",
        "kat-07" to "30440220424aab774a3e9973bc05dc9163aab034cb38752fb6f2530871625fa732d217c50220236acd00c95ebb03127a09e52d23a2cc6d1a7d48dedaee8f6b5f4b94ff0a20a801",
    )

    private fun coreSignedPsbt(case: KatKit.Case): String {
        val signed = psbt(checkNotNull(case.signedPsbt))
        val inputs = signed.inputs.mapIndexed { index, input ->
            input as Input.WitnessInput.PartiallySignedWitnessInput
            val ground = groundSignatures[case.id]?.takeIf { index == 0 }?.let(::ByteVector)
            if (ground == null) input else input.copy(partialSigs = input.partialSigs.mapValues { ground })
        }
        return written(signed.copy(inputs = inputs))
    }

    @Test
    fun theSeedsAndFingerprintsAreTheKits() {
        for (wallet in KatKit.wallets) {
            assertEquals(wallet.id, wallet.seedHex, hex(seed(wallet)))
            assertEquals(wallet.id, wallet.fingerprint, BitcoinService().fingerprint(entropy(wallet), wallet.passphrase.toCharArray()))
        }
    }

    @Test
    fun theDescriptorExportAndTheFirstAddressesAreTheKits() {
        for (wallet in KatKit.wallets) {
            val master = master(wallet)
            for ((network, isTestnet) in listOf(wallet.mainnet to false, wallet.testnet to true)) {
                val account = master.derivePrivateKey(KeyPath(network.accountPath)).extendedPublicKey
                val descriptor = KeyEncodingService().getWalletDescriptor(
                    BitcoinUtils.computeFingerprintHex(master.publicKey), network.accountPath, account, ScriptType.P2WPKH, isTestnet
                )
                assertEquals("${wallet.id} ${network.accountPath}", network.descriptor, descriptor)
                for ((name, expected) in network.addresses) {
                    val isChange = name.startsWith("change")
                    val address = AddressService().generateAddress(account, name.last().digitToInt(), isChange, ScriptType.P2WPKH, isTestnet)!!
                    assertEquals("${wallet.id} $name", expected.address, address.address)
                    assertEquals("${wallet.id} $name", expected.path, address.derivationPath)
                    assertEquals("${wallet.id} $name", expected.pubkey, address.publicKey)
                }
            }
        }
    }

    @Test
    fun theTestnetWalletSignsItsCasesWithTheKitsBytes() {
        for (case in KatKit.cases.filter { it.id in setOf("kat-01", "kat-02", "kat-06", "kat-07") }) {
            val wallet = KatKit.wallet(case.wallet)
            assertEquals(case.id, null, SigningGate.check(psbt(case.unsignedPsbt), master(wallet), true, WalletSigningService.singleSigScope(testnet)).left)
            val signed = (sign(case, testnet) as Either.Right).value
            assertEquals(case.id, coreSignedPsbt(case), written(signed))
        }
    }

    @Test
    fun casesWithoutTheirPreviousTransactionsAreRefusedWithNothingSigned() {
        // kat-03 and kat-04 were Sign Anyway cases, and kat-05 lies about an amount: three inputs,
        // none with its previous transaction
        for (id in listOf("kat-03", "kat-04", "kat-05")) {
            val refusal = (sign(KatKit.case(id), testnet) as Either.Left).value
            assertEquals(id, (0..2).map { InputSigningRefusal.MissingPreviousTransaction(it) }, refusal.inputs)
            assertEquals(
                id,
                "Inputs #0 to #2: Previous transaction missing, so the fee cannot be verified. " +
                    "Re-export the PSBT with non-witness UTXOs included.",
                refusal.message
            )
        }
    }

    @Test
    fun theMainnetWalletRefusesEveryCaseAsATestnetTransaction() {
        for (case in KatKit.cases) {
            assertEquals(case.id, Either.Left(SigningRefusal(SigningGate.TESTNET_PSBT)), sign(case, mainnet))
        }
    }

    @Test
    fun theLastWordCandidatesAreTheSame() {
        assertEquals(
            ("about actual age alpha angle argue artwork attract bachelor bean behind blind bomb brand broken burger " +
                "cactus carbon cereal cheese city click coach cool coyote cricket cruise cute degree describe diesel " +
                "disagree donor drama dune edit enemy energy escape exhaust express fashion field fiscal flavor food " +
                "fringe furnace genius glue goddess grocery hand high holiday huge illness inform insect jacket kangaroo " +
                "knock lamp lemon length lobster lyrics marble mass member metal moment mouse near noise obey offer once " +
                "organ own parent phrase pill pole position process project question rail record remind render return " +
                "ritual rubber sand scout sell share shoot simple slice soap solid speed square stereo street sugar " +
                "surprise tank tent they toddler tongue trade truly turtle umbrella urge vast vendor void voyage wear " +
                "wife world wrap").split(" "),
            possibleLastWords(words(KatKit.wallet("K1")).take(11))
        )
        assertEquals(
            listOf("art", "diesel", "false", "kite", "organ", "ready", "surface", "trouble"),
            possibleLastWords(List(23) { "abandon" })
        )
    }

    /** BIP-39's test vectors (trezor/python-mnemonic vectors.json, English) for these entropies. */
    @Test
    fun anEntropyEncodesAsBip39Says() {
        val vectors = mapOf(
            "00" to listOf(
                "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
                "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon agent",
                "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon art",
            ),
            "7f" to listOf(
                "legal winner thank year wave sausage worth useful legal winner thank yellow",
                "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal will",
                "legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title",
            ),
            "80" to listOf(
                "letter advice cage absurd amount doctor acoustic avoid letter advice cage above",
                "letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic avoid letter always",
                "letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic bless",
            ),
            "ff" to listOf(
                "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo wrong",
                "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo when",
                "zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo zoo vote",
            ),
        )
        for ((byte, mnemonics) in vectors) {
            for ((size, mnemonic) in listOf(16, 24, 32).zip(mnemonics)) {
                val entropy = ByteArray(size) { byte.toInt(16).toByte() }
                assertEquals("$byte x $size", mnemonic, io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toMnemonics(entropy).joinToString(" "))
            }
        }
    }
}
