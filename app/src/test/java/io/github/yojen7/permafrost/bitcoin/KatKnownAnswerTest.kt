package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.domain.bitcoin.carried.Descriptors
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.btc.psbt.Psbt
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

    private fun psbt(base64: String): Psbt = (Psbt.read(Base64.getDecoder().decode(base64)) as Either.Right).value
    private fun written(psbt: Psbt): String = Base64.getEncoder().encodeToString(Psbt.write(psbt).toByteArray())

    private fun sign(case: KatKit.Case, accountPath: String): Either<SigningRefusal, Psbt> {
        val wallet = KatKit.wallet(case.wallet)
        return PsbtSigner.signParsedPsbt(
            psbt(case.unsignedPsbt), walletKey(master(wallet), accountPath == testnet),
            scope = singleSigScope(accountPath),
        )
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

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
                val descriptor = Descriptors.wpkh(BitcoinUtils.computeFingerprintHex(master).toLong(16), network.accountPath, account, isTestnet)
                assertEquals("${wallet.id} ${network.accountPath}", network.descriptor, descriptor)
                for ((name, expected) in network.addresses) {
                    val isChange = name.startsWith("change")
                    val index = name.last().digitToInt()
                    val address = BitcoinService().generateAddress(account, index, isChange, isTestnet)!!
                    assertEquals("${wallet.id} $name", expected.address, address.address)
                    // The kit's key and path for it: the app shows neither, so they are derived here
                    val branch = if (isChange) 1 else 0
                    assertEquals("${wallet.id} $name", expected.path, "${network.accountPath}/$branch/$index")
                    val key = account.derivePublicKey(branch.toLong()).derivePublicKey(index.toLong())
                    assertEquals("${wallet.id} $name", expected.pubkey, key.publicKey.toHex())
                }
            }
        }
    }

    @Test
    fun everyCaseOfTheKitIsEitherSignedOrRefusedHere() {
        // A filter below that dropped a case would otherwise still pass
        assertEquals((1..7).map { "kat-0$it" }, KatKit.cases.map { it.id })
        assertEquals(listOf("kat-01", "kat-02", "kat-06", "kat-07"), KatKit.cases.filter { it.expect == "sign" }.map { it.id })
        assertEquals(listOf("K1", "K2", "K3"), KatKit.wallets.map { it.id })
    }

    @Test
    fun theTestnetWalletSignsItsCasesWithTheKitsBytes() {
        for (case in KatKit.cases.filter { it.id in setOf("kat-01", "kat-02", "kat-06", "kat-07") }) {
            val wallet = KatKit.wallet(case.wallet)
            assertEquals(case.id, null, SigningGate.check(psbt(case.unsignedPsbt), walletKey(master(wallet), true), singleSigScope(testnet)).left)
            val signed = (sign(case, testnet) as Either.Right).value
            assertEquals(case.id, case.signedPsbt, written(signed))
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
}
