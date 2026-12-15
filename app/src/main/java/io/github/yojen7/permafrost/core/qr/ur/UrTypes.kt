package io.github.yojen7.permafrost.core.qr.ur

/**
 * The UR registry types Permafrost writes, each named here and nowhere else. What it reads when
 * scanning is the scanner's own list (ScanPayloadClassifier), which accepts more than is written.
 */
object UrTypes {
    /**
     * The signed PSBT's type: one CBOR byte string. `crypto-psbt` (BCR-2020-006) is what every
     * Sparrow reads; its newer name is `psbt`, same CBOR, and changing this line is the whole move.
     */
    const val SIGNED_PSBT = "crypto-psbt"

    /** An output descriptor as tagged keys, BCR-2020-010 (ExportFormat.CRYPTO_OUTPUT). */
    const val CRYPTO_OUTPUT = "crypto-output"

    /** An output descriptor as text with its keys beside it, BCR-2023-010 (ExportFormat.OUTPUT_DESCRIPTOR). */
    const val OUTPUT_DESCRIPTOR = "output-descriptor"
}
