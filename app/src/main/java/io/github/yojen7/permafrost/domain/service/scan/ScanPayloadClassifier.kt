package io.github.yojen7.permafrost.domain.service.scan

import io.github.yojen7.permafrost.core.qr.AssembledQR
import io.github.yojen7.permafrost.core.qr.ur.Ur
import io.github.yojen7.permafrost.domain.service.psbt.PsbtUtils
import io.github.yojen7.permafrost.btc.psbt.Psbt
import java.util.Base64

/**
 * Decides whether an assembled scan is a PSBT to sign, from its content alone: base64 or hex text
 * in a plain QR, or a `ur:crypto-psbt`, `ur:psbt` or `ur:bytes` holding one. Everything else is
 * refused. No wallet is consulted and nothing is signed or stored.
 *
 * Every path is defensive: malformed input becomes [ScannedPayload.Invalid], never an exception.
 */
object ScanPayloadClassifier {

    /** Classify a scan from [io.github.yojen7.permafrost.core.qr.QRFrameAssembler]. */
    fun classify(assembled: AssembledQR): ScannedPayload = when (assembled) {
        is AssembledQR.Text -> classifyText(assembled.text)
        is AssembledQR.Ur -> classifyUr(assembled.ur)
    }

    /** A PSBT written out as base64 or hex, or a refusal. */
    fun classifyText(text: String): ScannedPayload {
        val trimmed = text.trim()
        val bytes = when {
            // Strict: a line-wrapped PSBT still reads, but a character outside base64 is damage,
            // not something to skip (the MIME decoder skips it)
            trimmed.startsWith(PSBT_BASE64_PREFIX) ->
                runCatching { Base64.getDecoder().decode(trimmed.filterNot { it in ASCII_WHITESPACE }) }.getOrNull()
            trimmed.startsWith(PSBT_HEX_PREFIX, ignoreCase = true) -> hexToBytes(trimmed)
            else -> return notAPsbt()
        } ?: return ScannedPayload.Invalid(InvalidKind.PSBT, "This PSBT's encoding is damaged.")
        return classifyPsbtBytes(bytes)
    }

    private fun classifyUr(ur: Ur): ScannedPayload {
        val type = ur.type
        if (type !in PSBT_UR_TYPES) {
            return ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, "This QR code holds a ur:$type, not a transaction to sign.")
        }
        // Each of these types is one CBOR byte string, and nothing else
        val bytes = ur.bytes()
            ?: return ScannedPayload.Invalid(InvalidKind.UNREADABLE, "The ur:$type QR code couldn't be decoded.")
        return classifyPsbtBytes(bytes)
    }

    private fun classifyPsbtBytes(bytes: ByteArray): ScannedPayload {
        if (!bytes.hasPsbtMagic()) return notAPsbt()
        val psbt = readAsSigned(bytes) ?: return ScannedPayload.Invalid(
            InvalidKind.PSBT,
            // A PSBT of another version is named as such, with what to do: Bitcoin Core writes
            // version 2 unless told otherwise
            PsbtUtils.unreadVersion(bytes)?.let(::versionNotRead)
                ?: "This PSBT couldn't be read. It may be damaged or of an unsupported version."
        )

        // Permafrost signs no messages: a BIP-322 message-signing PSBT is refused here, and one
        // without the field by MessageSigningShape before signing
        val isMessageRequest = psbt.global.unknown.any {
            it.key.size() == 1 && it.key[0] == PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE
        }
        if (isMessageRequest) return ScannedPayload.Invalid(InvalidKind.PSBT, MESSAGE_SIGNING_UNSUPPORTED)
        return ScannedPayload.Psbt(Base64.getEncoder().encodeToString(bytes))
    }

    /**
     * Reads a PSBT the way signing does (`PsbtUtils.parsePsbt`): one whose global xpubs fail
     * bitcoin-kmp's strict check is read again without them, since signing never uses them. Some
     * coordinators write those xpubs with metadata that disagrees with their path, such as a
     * depth-3 key recorded at a 4-level path. The scan keeps the original bytes.
     */
    private fun readAsSigned(bytes: ByteArray): Psbt? = PsbtUtils.readPsbt(bytes)

    // ==================== Helpers ====================

    private fun notAPsbt() = ScannedPayload.Invalid(InvalidKind.NOT_A_PSBT, NOT_A_PSBT)

    private fun ByteArray.hasPsbtMagic(): Boolean =
        size >= PSBT_MAGIC.size && PSBT_MAGIC.indices.all { this[it] == PSBT_MAGIC[it] }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0 || !HEX.matches(hex)) return null
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    /** The UR types that carry a PSBT's bytes. */
    private val PSBT_UR_TYPES = setOf("crypto-psbt", "psbt", "bytes")

    /** BIP-322's `PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE`: the message a message-signing PSBT commits to. */
    private const val PSBT_GLOBAL_GENERIC_SIGNED_MESSAGE: Byte = 0x09

    private const val PSBT_BASE64_PREFIX = "cHNidP"

    /** Space, tab, line feed, vertical tab, form feed and carriage return: what wraps base64 text. */
    private const val ASCII_WHITESPACE = " \t\n\u000B\u000C\r"
    private const val PSBT_HEX_PREFIX = "70736274ff"
    private val PSBT_MAGIC = byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte())
    private val HEX = Regex("^[0-9a-fA-F]+$")

    /** What any scan but a PSBT gets. It never says what the QR held: that could be a secret. */
    const val NOT_A_PSBT = "This QR code doesn't hold a transaction to sign."

    /** What a PSBT of [version] (not 0, the one bitcoin-kmp reads) gets. */
    fun versionNotRead(version: Long): String =
        "This is a version $version PSBT. Permafrost reads version 0 only: export it as version 0 " +
            "(in Bitcoin Core, psbt_version=0)."

    /** Permafrost signs no messages (BIP-137, BIP-322), so a message-signing PSBT is named and refused. */
    const val MESSAGE_SIGNING_UNSUPPORTED =
        "This PSBT is a message-signing request (BIP-322). Permafrost doesn't sign messages."
}
