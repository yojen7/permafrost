package io.github.yojen7.permafrost.domain.service.scan

/**
 * What a scanned QR turned out to be, decided by [ScanPayloadClassifier] from the content alone:
 * no wallet is consulted. Sign PSBT is the only screen that scans, and it takes only a PSBT.
 */
sealed interface ScannedPayload {

    /**
     * A transaction to review and sign.
     *
     * @property bytes The PSBT as it was scanned, whatever the transport: the review and the
     *   signer each read these same bytes
     */
    class Psbt(val bytes: ByteArray) : ScannedPayload {
        override fun equals(other: Any?) = other is Psbt && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
    }

    /**
     * Anything else, or a PSBT that can't be used, with a reason fit to show the user. The reason
     * never quotes the scanned content.
     */
    data class Invalid(val kind: InvalidKind, val reason: String) : ScannedPayload
}

enum class InvalidKind {
    /** A PSBT that is damaged, unreadable or a message-signing request. */
    PSBT,

    /** Content that isn't a PSBT at all, in a transport Permafrost reads. */
    NOT_A_PSBT,

    /** Frames that can't be joined into anything. */
    UNREADABLE
}
