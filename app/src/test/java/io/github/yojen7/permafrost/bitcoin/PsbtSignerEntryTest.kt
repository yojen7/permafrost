package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.LegacyMnemonicCode
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.data.model.SigningRefusal
import io.github.yojen7.permafrost.data.model.SigningResult
import io.github.yojen7.permafrost.domain.service.bitcoin.WalletSigningService
import io.github.yojen7.permafrost.domain.service.psbt.PsbtSigner
import io.github.yojen7.permafrost.domain.service.psbt.SigningGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `PsbtSigner.signPsbt` itself, the entry point the app calls (F-150): the steps after the last
 * signature, which ran only on a device while the result was encoded by the platform. On the KAT
 * kit's cases ([KatKit], public test data).
 */
class PsbtSignerEntryTest {

    private val testnet = "m/84'/1'/0'"
    private val kat06 = KatKit.case("kat-06")
    private val gone = SigningRefusal("Failed to access wallet keys. Try reloading the wallet.")

    private fun master(case: KatKit.Case): DeterministicWallet.ExtendedPrivateKey {
        val wallet = KatKit.wallet(case.wallet)
        return DeterministicWallet.generate(LegacyMnemonicCode.toSeed(wallet.mnemonic.split(" "), wallet.passphrase))
    }

    private fun ByteVector.isZeroed() = size() > 0 && toByteArray().all { it == 0.toByte() }

    /** bitcoin-kmp's signer, with every signature it hands back kept in [made]. */
    private fun recording(made: MutableList<ByteVector>): (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> =
        { unsigned, key, index -> unsigned.sign(key, index).also { result -> result.right?.let { made += it.sig } } }

    private fun sign(
        psbtBase64: String = kat06.unsignedPsbt,
        accountPath: String = testnet,
        releaseRefusal: () -> SigningRefusal? = { null },
        signInput: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
    ) = PsbtSigner.signPsbt(
        psbtBase64, master(kat06), isTestnet = accountPath == testnet,
        scope = WalletSigningService.singleSigScope(accountPath), releaseRefusal = releaseRefusal, signInput = signInput,
    )

    @Test
    fun everySignedCaseOfTheKitComesBackAsTheKitsBase64() {
        // kat-03 and kat-04 carry a signed PSBT too, from when Sign Anyway signed them: refused today
        val signedCases = KatKit.cases.filter { it.expect == "sign" }
        assertEquals(listOf("kat-01", "kat-02", "kat-06", "kat-07"), signedCases.map { it.id })
        for (case in signedCases) {
            val result = PsbtSigner.signPsbt(
                case.unsignedPsbt, master(case), isTestnet = true, scope = WalletSigningService.singleSigScope(testnet),
            )
            assertEquals(case.id, Either.Right(SigningResult(case.signedPsbt!!)), result)
        }
    }

    @Test
    fun aRefusalAtTheLastReleaseCheckReleasesNothingAndZeroesTheSignatures() {
        // The check is asked twice: after the last signature, and again once the PSBT is written
        val made = ArrayList<ByteVector>()
        var asked = 0
        val result = sign(releaseRefusal = { if (++asked == 2) gone else null }, signInput = recording(made))
        assertEquals(Either.Left(gone), result)
        assertEquals(2, asked)
        assertEquals(1, made.size)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aRefusalAtTheFirstReleaseCheckReleasesNothingAndZeroesTheSignatures() {
        val made = ArrayList<ByteVector>()
        var asked = 0
        val result = sign(releaseRefusal = { asked++; gone }, signInput = recording(made))
        assertEquals(Either.Left(gone), result)
        assertEquals(1, asked)
        assertTrue(made.single().isZeroed())
    }

    @Test
    fun aReleasedSignatureIsLeftAsItIs() {
        val made = ArrayList<ByteVector>()
        assertEquals(Either.Right(SigningResult(kat06.signedPsbt!!)), sign(signInput = recording(made)))
        assertEquals(1, made.size)
        assertTrue(made.none { it.isZeroed() })
    }

    @Test
    fun textThatIsNoPsbtIsRefusedAsUnreadable() {
        for (text in listOf("", "not base64 !", "aGVsbG8=", kat06.unsignedPsbt.dropLast(8))) {
            assertEquals(text, Either.Left(SigningRefusal(PsbtSigner.UNREADABLE)), sign(text))
        }
    }

    @Test
    fun anExceptionWhileSigningIsRefusedAsUnreadableWithItsTextKeptBack() {
        val result = sign(signInput = { _, _, _ -> throw IllegalStateException("internal detail") })
        assertEquals(Either.Left(SigningRefusal("Couldn't read this PSBT, so nothing was signed.")), result)
    }

    @Test
    fun theGatesRefusalComesBackAsItIs() {
        assertEquals(Either.Left(SigningRefusal(SigningGate.TESTNET_PSBT)), sign(accountPath = "m/84'/0'/0'"))
    }
}
