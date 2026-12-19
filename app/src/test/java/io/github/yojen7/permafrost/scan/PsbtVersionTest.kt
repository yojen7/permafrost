package io.github.yojen7.permafrost.scan

import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.Signed
import io.github.yojen7.permafrost.bitcoin.walletKey
import io.github.yojen7.permafrost.bitcoin.Kat06
import io.github.yojen7.permafrost.domain.service.scan.InvalidKind
import io.github.yojen7.permafrost.domain.service.scan.ScanPayloadClassifier
import io.github.yojen7.permafrost.domain.service.scan.ScannedPayload
import io.github.yojen7.permafrost.btc.psbt.ParseFailure
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * A PSBT of version 2 (BIP-370), which Bitcoin Core 32.1 writes by default (createpsbt,
 * walletcreatefundedpsbt and converttopsbt take psbt_version=2 unless told otherwise). bitcoin-kmp
 * reads version 0 only, so Permafrost reads no such PSBT and signs none; the scan says which
 * version it is and how to export one it reads, instead of calling it damaged.
 */
class PsbtVersionTest {

    private val v2 = PsbtV2.of(Kat06.psbt)

    @Test
    fun `kat-06 written as version 2 is well formed up to the version, which bitcoin-kmp refuses`() {
        // bitcoin-kmp reads the global map and stops at its version field: the copy is well formed
        val read = Psbt.read(v2)
        assertEquals(ParseFailure.UnsupportedPsbtVersion(2), (read as Either.Left).value)
        assertEquals(2L, Signer.unreadVersion(v2))
        assertNull(Signer.unreadVersion(Psbt.write(Kat06.psbt).toByteArray()))
    }

    @Test
    fun `the scan names a version 2 PSBT and says how to export one Permafrost reads`() {
        val expected = "This is a version 2 PSBT. Permafrost reads version 0 only: export it as version 0 " +
            "(in Bitcoin Core, psbt_version=0)."
        for (text in listOf(Base64.getEncoder().encodeToString(v2), v2.joinToString("") { "%02x".format(it) })) {
            assertEquals(ScannedPayload.Invalid(InvalidKind.PSBT, expected), ScanPayloadClassifier.classifyText(text))
        }
    }

    @Test
    fun `a version 2 PSBT is never read, so never signed`() {
        assertNull(Signer.read(v2))
        val key = walletKey(Kat06.master, true)
        val unreadable = "This transaction couldn't be checked, so no signed transaction was released. Export it from Sparrow again and scan it once more."
        assertEquals(Signed.Refused(SigningRefusal(unreadable)), Signer.sign(v2, key))
        assertEquals(Review.Unreadable(SigningRefusal(Signer.CANNOT_REVIEW)), Signer.review(v2, key))
    }

    @Test
    fun `version 0 still reads, with or without its version field, and damage is still called damage`() {
        val v0 = Psbt.write(Kat06.psbt).toByteArray()
        assertTrue(ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(v0)) is ScannedPayload.Psbt)
        // Version 0 written out in the field, as some coordinators do
        val explicit = PsbtV2.withGlobal(v0, byteArrayOf(0xfb.toByte()) to byteArrayOf(0, 0, 0, 0))
        assertTrue(ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(explicit)) is ScannedPayload.Psbt)

        val damaged = "This PSBT couldn't be read: it's damaged, or in a form Permafrost doesn't read. Export it from Sparrow again and scan it once more."
        // A version field of the wrong size is a damaged PSBT, not one of another version
        val badField = PsbtV2.withGlobal(v0, byteArrayOf(0xfb.toByte()) to byteArrayOf(2, 0, 0))
        val truncated = v0.copyOf(v0.size - 20)
        for (bytes in listOf(badField, truncated)) {
            assertNull(Signer.unreadVersion(bytes))
            assertEquals(
                ScannedPayload.Invalid(InvalidKind.PSBT, damaged),
                ScanPayloadClassifier.classifyText(Base64.getEncoder().encodeToString(bytes))
            )
        }
    }
}
