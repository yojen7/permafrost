package com.gorunjinian.metrovault.bitcoin

import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.SigningRefusal
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.domain.service.psbt.PsbtSigner
import com.gorunjinian.metrovault.domain.service.psbt.SigningGate
import com.gorunjinian.vaultovich.ByteVector
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.MnemonicCode
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.PublicKey
import com.gorunjinian.vaultovich.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * What the review shows before Sign, with the KAT kit's PSBTs (`audit/kat/vectors/expected.json`,
 * public test data): the review asks the signing gate ([SigningGate.check], through
 * `Wallet.signingRefusal`), and the signer asks it again, so a PSBT the review offers to sign is
 * signed and one it refuses is refused the same way.
 *
 * - kat-06: the test mnemonic (K1) on testnet, one input with its previous transaction, change.
 *   The testnet wallet signs it, with the kit's signature; the mainnet wallet of the same mnemonic
 *   refuses it as a testnet transaction.
 * - kat-01: a coin of K3, the same mnemonic with a passphrase, so another seed. Refused as not this
 *   wallet's by either wallet of K1.
 */
class ReviewSigningGateTest {

    private val master = DeterministicWallet.generate(
        MnemonicCode.toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" "), "")
    )

    private val kat01 = psbt(
        "cHNidP8BAFICAAAAAaCLmlKFhqgDp+tqClc7vwiGRkR2OP3+lUuAaOXstJL6AQAAAAD+////AfbkAQAAAAAAFgAUkRJp3i/WYFN2UrwRHGuSYXrxH6UBwgEA" +
            "TwEENYfPAwhaGFuAAAAAegcv8Y8u7ZQwLyPQITDT/I3Ml1EZYPSqUXmOCabUkgACx0Xkw1PcfEpqFCdcWkRtbZkR/lQtPLw7YrNXAykHdu4Qo3nfqVQAAIAB" +
            "AACAAAAAgAABAHECAAAAARd4GfVG7CR9R1gUiuJrZ3//S8wOiEMssyhIginGa9nsAAAAAAD9////Agw1AAAAAAAAFgAUzOLP446dE9pKrgLmd0jXyKc77BxI" +
            "6AEAAAAAABYAFJJRE8p/6wF1yDFGNLRufktZS/wesK0BAAEBH0joAQAAAAAAFgAUklETyn/rAXXIMUY0tG5+S1lL/B4BAwQBAAAAIgYDZTwi288hh/OPhoDs" +
            "+1klfvljgNxyMOyTLz/NeKFkRk0Yo3nfqVQAAIABAACAAAAAgAAAAAAAAAAAAAA="
    )

    private val kat06 = psbt(
        "cHNidP8BAHECAAAAAdsUDYv6+bs9WJ68wdTE3q/cicuMdAZyKGbHrbph1a51AQAAAAD9////AnARAQAAAAAAFgAURnX2hWtKMgNN9xKDUZGBiNnaWSWjdAAA" +
            "AAAAABYAFC80qhzwClOwVaKRoDp9RfCmmItSBMIBAE8BBDWHzwMO9LGvgAAAADyMIDfuTBYh2g00jbURY3CaYi0NKDjd5thBnFH2MBxiA7iOD74/ZGM37ZO8" +
            "DA87hD/PfSWJ5eyIR1TmQCAnqJC0EHPF2gpUAACAAQAAgAAAAIAAAQBxAgAAAAEpuARN7M26Lx4NpTYE+9yWmky1IaFXQOwU61zQMnu+TAAAAAAA/f///wIM" +
            "NQAAAAAAABYAFOqz7V9QALB+DTVO1zx+LxAWW5oUoIYBAAAAAAAWABTQxKPvCemXtumeOX5Rj+PkGhGMobCtAQABAR+ghgEAAAAAABYAFNDEo+8J6Ze26Z45" +
            "flGP4+QaEYyhAQMEAQAAACIGAuerJTe11J6XAwmq4G6eSfNs4cn+u9ROyODRzKC0+cMZGHPF2gpUAACAAQAAgAAAAIAAAAAAAAAAAAAAIgIDXUnszVTQCZ5D" +
            "Z2J3x6bUYl1hHaiKXfSb+VF6d5Gnd6UYc8XaClQAAIABAACAAAAAgAEAAAAAAAAAAA=="
    )

    /** kat-06's input 0: the key at m/84'/1'/0'/0/0 and the kit's signature for it. */
    private val kat06Key = PublicKey(ByteVector("02e7ab2537b5d49e970309aae06e9e49f36ce1c9febbd44ec8e0d1cca0b4f9c319"))
    private val kat06Signature = ByteVector(
        "3045022100e59fe1fe685269f0001f14d0dd7750d651b160658490a2c2408d4649e347f23a02205c05ea8cdf5b199e9419ff0b95a4c7b7c65c9afcf27d215547a2efbe844fef3d01"
    )

    private fun psbt(base64: String): Psbt = (Psbt.read(Base64.getDecoder().decode(base64)) as Either.Right).value

    private val mainnet = "m/84'/0'/0'"
    private val testnet = "m/84'/1'/0'"

    /** What the review shows for [psbt] on the wallet at [accountPath]: the gate's refusal, or null. */
    private fun review(psbt: Psbt, accountPath: String): SigningRefusal? =
        SigningGate.check(psbt, master, isTestnet = accountPath == testnet, scope = WalletSigningService.singleSigScope(accountPath)).left

    private fun sign(psbt: Psbt, accountPath: String) =
        PsbtSigner.signParsedPsbt(psbt, master, isTestnet = accountPath == testnet, scope = WalletSigningService.singleSigScope(accountPath))

    @Test
    fun theTestnetWalletIsOfferedKat06AndSignsItWithTheKitsSignature() {
        assertEquals(null, review(kat06, testnet))
        val signed = (sign(kat06, testnet) as Either.Right).value
        assertEquals(mapOf(kat06Key to kat06Signature), signed.inputs[0].partialSigs)
    }

    @Test
    fun theMainnetWalletRefusesKat06AsATestnetTransactionOnTheReview() {
        val refusal = review(kat06, mainnet)
        assertEquals(SigningRefusal(SigningGate.TESTNET_PSBT), refusal)
        assertTrue(refusal!!.message, refusal.message.startsWith("This transaction is for testnet"))
        assertEquals(Either.Left(refusal), sign(kat06, mainnet))
    }

    @Test
    fun eitherWalletRefusesKat01AsAnotherWalletsCoinOnTheReview() {
        for (accountPath in listOf(mainnet, testnet)) {
            val refusal = review(kat01, accountPath)
            assertEquals(accountPath, listOf(InputSigningRefusal.NotThisWallet(0)), refusal?.inputs)
            assertTrue(refusal!!.message, refusal.message.startsWith("Input #0: This coin isn't this wallet's"))
            assertEquals(accountPath, Either.Left(refusal), sign(kat01, accountPath))
        }
    }
}
