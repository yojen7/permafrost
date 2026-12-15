// From bcur-kotlin 1.1.0 (commit 126cbd192034c55907a1f84f9ef911ae6673bd8e), MIT License; see
// NOTICE. Changed for Permafrost in 2026: trimmed, made strict and rewritten.

package io.github.yojen7.permafrost.core.qr.ur

/**
 * A Uniform Resource (BC-UR, BCR-2020-005) as scanned: its registry [type] (lower case) and its
 * [cbor]. What the CBOR means is the reader's business.
 */
class Ur(val type: String, val cbor: ByteArray) {

    /**
     * The bytes of the one CBOR byte string this UR holds, as `crypto-psbt`, `psbt` and `bytes` do;
     * null if its CBOR is anything else, or anything more.
     */
    fun bytes(): ByteArray? = Cbor.bytesOf(cbor)
}
