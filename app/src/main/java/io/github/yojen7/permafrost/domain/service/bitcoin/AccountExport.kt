package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.core.qr.ur.Cbor
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.core.qr.ur.UrTypes
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * How the export QR encodes the account's `wpkh` descriptor as a UR. Both carry the same key
 * ([AccountExport.hdKey]); they differ in the wrapping and in the registry's tag numbers.
 *
 * [DEFAULT] is the one place that chooses: changing that line is the whole switch. The plain-text
 * descriptor under the QR is the same whichever is chosen.
 */
enum class ExportFormat(
    /** The UR type, the word after `ur:`. */
    val urType: String,
    internal val hdKeyTag: Long,
    internal val keyPathTag: Long,
    internal val coinInfoTag: Long,
) {
    /**
     * `ur:crypto-output` (BCR-2020-010): the script as tags around the key, `404(303({…}))` for
     * `wpkh`. Deprecated by its authors in favour of the next, and read by every Sparrow that reads
     * URs.
     */
    CRYPTO_OUTPUT(UrTypes.CRYPTO_OUTPUT, hdKeyTag = 303, keyPathTag = 304, coinInfoTag = 305),

    /**
     * `ur:output-descriptor` (BCR-2023-010): the descriptor as text with a placeholder, and the keys
     * beside it under the newer tag numbers, `{1: "wpkh(@0)", 2: [40303({…})]}`.
     */
    OUTPUT_DESCRIPTOR(UrTypes.OUTPUT_DESCRIPTOR, hdKeyTag = 40303, keyPathTag = 40304, coinInfoTag = 40305);

    companion object {
        /** The format the app exports. */
        val DEFAULT = CRYPTO_OUTPUT
    }
}

/**
 * The account's watch-only descriptor, `wpkh([fingerprint/84h/coinh/accounth]key/<0;1>/…)`, as the
 * CBOR of a UR: what `Descriptors.wpkh` writes as text, for a reader that takes keys as bytes. Like
 * it, this takes an extended public key only.
 */
object AccountExport {

    /** `wpkh` in BCR-2020-010: witness-public-key-hash. */
    private const val WPKH_TAG = 404L
    private const val UINT32_MAX = 0xFFFF_FFFFL
    private const val HARDENED = 0x8000_0000L

    /** The single-part UR of [format] for the account, lower case. */
    fun ur(
        format: ExportFormat,
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): String = UrEncoder.single(format.urType, cbor(format, masterFingerprint, accountKey, testnet))

    /** The UR's CBOR: the key ([hdKey]) under [format]'s tag, in [format]'s wrapping. */
    fun cbor(
        format: ExportFormat,
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): ByteArray {
        val key = Cbor.tagged(format.hdKeyTag, hdKey(format, masterFingerprint, accountKey, testnet))
        return when (format) {
            ExportFormat.CRYPTO_OUTPUT -> Cbor.tagged(WPKH_TAG, key)
            ExportFormat.OUTPUT_DESCRIPTOR -> Cbor.map(1L to Cbor.text("wpkh(@0)"), 2L to Cbor.array(key))
        }
    }

    /**
     * The account key as the map of an hdkey (BCR-2020-007), the same in both formats but for the
     * tag numbers of the two maps inside it:
     * - 3, the 33-byte public key, and 4, the chain code;
     * - 5, use-info: `{1: 0, 2: network}`, Bitcoin on mainnet (0) or testnet (1);
     * - 6, origin: the path from the master key as index, hardened pairs, the master fingerprint
     *   and the depth;
     * - 7, children: `<0;1>` as one pair of indexes, then the wildcard, neither hardened;
     * - 8, the parent's fingerprint, with which a reader rebuilds the very xpub the text has.
     */
    internal fun hdKey(
        format: ExportFormat,
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): ByteArray {
        val path = accountKey.path.path
        require(masterFingerprint in 0..UINT32_MAX && accountKey.parent in 1..UINT32_MAX) { "Not a fingerprint" }
        require(path.isNotEmpty() && path.size == accountKey.depth && path.all { it in 0..UINT32_MAX }) { "Not an account path" }
        val origin = path.flatMap { listOf(Cbor.unsigned(it and (HARDENED - 1)), Cbor.bool(it >= HARDENED)) }
        val no = Cbor.bool(false)
        val children = Cbor.array(Cbor.array(Cbor.unsigned(0), no, Cbor.unsigned(1), no), Cbor.array(), no)
        return Cbor.map(
            3L to Cbor.byteString(accountKey.publickeybytes.toByteArray()),
            4L to Cbor.byteString(accountKey.chaincode.toByteArray()),
            5L to Cbor.tagged(format.coinInfoTag, Cbor.map(1L to Cbor.unsigned(0), 2L to Cbor.unsigned(if (testnet) 1 else 0))),
            6L to Cbor.tagged(
                format.keyPathTag,
                Cbor.map(
                    1L to Cbor.array(*origin.toTypedArray()),
                    2L to Cbor.unsigned(masterFingerprint),
                    3L to Cbor.unsigned(path.size.toLong()),
                )
            ),
            7L to Cbor.tagged(format.keyPathTag, Cbor.map(1L to children)),
            8L to Cbor.unsigned(accountKey.parent),
        )
    }
}
