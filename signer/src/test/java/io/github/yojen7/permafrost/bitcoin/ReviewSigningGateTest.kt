package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the review shows before Sign, with the KAT kit's PSBTs ([KatKit],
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

    private val master = Kat06.master
    private val kat01 = Kat06.read(KatKit.case("kat-01").unsignedPsbt)
    private val kat06 = Kat06.psbt

    /** kat-06's input 0 as the kit signed it: the key at m/84'/1'/0'/0/0 and Core's low-R signature. */
    private val kat06Signed = Kat06.read(KatKit.case("kat-06").signedPsbt!!).inputs[0].partialSigs

    private val mainnet = "m/84'/0'/0'"
    private val testnet = "m/84'/1'/0'"

    /** What the review shows for [psbt] on the wallet at [accountPath]: the gate's refusal, or null. */
    private fun review(psbt: Psbt, accountPath: String): SigningRefusal? =
        SigningGate.check(psbt, walletKey(master, accountPath == testnet), scope = singleSigScope(accountPath)).left

    private fun sign(psbt: Psbt, accountPath: String) =
        PsbtSigner.signParsedPsbt(psbt, walletKey(master, accountPath == testnet), scope = singleSigScope(accountPath))

    @Test
    fun theTestnetWalletIsOfferedKat06AndSignsItWithTheKitsSignature() {
        assertEquals(null, review(kat06, testnet))
        val signed = (sign(kat06, testnet) as Either.Right).value
        assertEquals(kat06Signed, signed.inputs[0].partialSigs)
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
