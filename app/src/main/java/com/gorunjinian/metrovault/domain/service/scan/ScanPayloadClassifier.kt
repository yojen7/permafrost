package com.gorunjinian.metrovault.domain.service.scan

import com.gorunjinian.bcur.UR
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.core.qr.AssembledQR
import com.gorunjinian.metrovault.domain.service.psbt.PsbtUtils
import com.gorunjinian.vaultovich.Bip322
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.utils.Either
import java.util.Base64

/**
 * Decides whether an assembled scan is a PSBT to sign, from its content alone: base64 or hex text
 * in a plain QR, or a `ur:crypto-psbt`, `ur:psbt` or `ur:bytes` holding one. Everything else is
 * refused. No wallet is consulted and nothing is signed or stored.
 *
 * Every path is defensive: malformed input becomes [ScannedPayload.Invalid], never an exception.
 */
object ScanPayloadClassifier {

    /** Classify a scan from [com.gorunjinian.metrovault.core.qr.QRFrameAssembler]. */
    fun classify(assembled: AssembledQR): ScannedPayload = when (assembled) {
        is AssembledQR.Text -> classifyText(assembled.text)
        is AssembledQR.Ur -> classifyUr(assembled.ur)
    }

    /** A PSBT written out as base64 or hex, or a refusal. */
    fun classifyText(text: String): ScannedPayload {
        val trimmed = text.trim()
        val bytes = when {
            trimmed.startsWith(PSBT_BASE64_PREFIX) ->
                runCatching { Base64.getMimeDecoder().decode(trimmed) }.getOrNull()
            trimmed.startsWith(PSBT_HEX_PREFIX, ignoreCase = true) -> hexToBytes(trimmed)
            else -> return notAPsbt()
        } ?: return ScannedPayload.Invalid(InvalidKind.PSBT, "This PSBT's encoding is damaged.")
        return classifyPsbtBytes(bytes)
    }

    private fun classifyUr(ur: UR): ScannedPayload {
        val type = ur.type.lowercase()
        if (type !in PSBT_UR_TYPES) {
            return ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, "This QR code holds a ur:$type, not a transaction to sign.")
        }
        return try {
            classifyPsbtBytes(ur.toBytes())
        } catch (_: Throwable) {
            // bcur's CBOR parser recurses without a depth limit: deep nesting overflows the stack
            ScannedPayload.Invalid(InvalidKind.UNREADABLE, "The ur:$type QR code couldn't be decoded.")
        }
    }

    private fun classifyPsbtBytes(bytes: ByteArray): ScannedPayload {
        if (!bytes.hasPsbtMagic()) return notAPsbt()
        val psbt = readAsSigned(bytes) ?: return ScannedPayload.Invalid(
            InvalidKind.PSBT,
            "This PSBT couldn't be read. It may be damaged or of an unsupported version."
        )

        // Permafrost signs no messages: a BIP-322 message-signing PSBT is refused here, and one
        // without the field by MessageSigningShape before signing
        val isMessageRequest = psbt.global.unknown.any {
            it.key.size() == 1 && it.key[0] == Bip322.PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE
        }
        if (isMessageRequest) return ScannedPayload.Invalid(InvalidKind.PSBT, MESSAGE_SIGNING_UNSUPPORTED)
        return ScannedPayload.Psbt(Base64.getEncoder().encodeToString(bytes))
    }

    /**
     * Reads a PSBT the way signing does (`PsbtUtils.parsePsbt`): one whose global xpubs fail
     * vaultovich's strict check is read again without them, since signing never uses them. Some
     * coordinators write those xpubs with metadata that disagrees with their path, such as a
     * depth-3 key recorded at a 4-level path. The scan keeps the original bytes.
     */
    private fun readAsSigned(bytes: ByteArray): Psbt? {
        val read = Psbt.read(bytes)
        if (read is Either.Right) return read.value
        AppLog.w(TAG) { "PSBT rejected: ${(read as Either.Left).value::class.simpleName}; retrying without global xpubs" }
        val stripped = PsbtUtils.stripGlobalXpubs(bytes) ?: return null
        return (Psbt.read(stripped) as? Either.Right)?.value
    }

    // ==================== Helpers ====================

    private fun notAPsbt() = ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, NOT_A_PSBT)

    private fun ByteArray.hasPsbtMagic(): Boolean =
        size >= PSBT_MAGIC.size && PSBT_MAGIC.indices.all { this[it] == PSBT_MAGIC[it] }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0 || !HEX.matches(hex)) return null
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    private const val TAG = "ScanPayloadClassifier"

    /** The UR types that carry a PSBT's bytes. */
    private val PSBT_UR_TYPES = setOf("crypto-psbt", "psbt", "bytes")

    private const val PSBT_BASE64_PREFIX = "cHNidP"
    private const val PSBT_HEX_PREFIX = "70736274ff"
    private val PSBT_MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())
    private val HEX = Regex("^[0-9a-fA-F]+$")

    /** What any scan but a PSBT gets. It never says what the QR held: that could be a secret. */
    const val NOT_A_PSBT = "This QR code doesn't hold a transaction to sign."

    /** Permafrost signs no messages (BIP-137, BIP-322), so a message-signing PSBT is named and refused. */
    const val MESSAGE_SIGNING_UNSUPPORTED =
        "This PSBT is a message-signing request (BIP-322). Permafrost doesn't sign messages."
}
