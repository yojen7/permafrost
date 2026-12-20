package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.core.qr.ur.Cbor
import io.github.yojen7.permafrost.core.qr.ur.UrEncoder
import io.github.yojen7.permafrost.core.qr.ur.UrTypes
import io.github.yojen7.permafrost.btc.DeterministicWallet

/**
 * The account's watch-only descriptor, `wpkh([fingerprint/84h/coinh/accounth]key/<0;1>/…)`, as the
 * CBOR of a UR: what `Descriptors.wpkh` writes as text, for a reader that takes keys as bytes. Like
 * it, this takes an extended public key only.
 */
object AccountExport {

    // The registry's tags of BCR-2020-010, the `ur:crypto-output` every Sparrow that reads URs reads:
    // `wpkh` (witness-public-key-hash) around the key, `404(303({…}))`
    private const val WPKH_TAG = 404L
    private const val HD_KEY_TAG = 303L
    private const val KEY_PATH_TAG = 304L
    private const val COIN_INFO_TAG = 305L
    private const val UINT32_MAX = 0xFFFF_FFFFL
    private const val HARDENED = 0x8000_0000L

    /** The single-part `ur:crypto-output` for the account, lower case. */
    fun ur(
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): String = UrEncoder.single(UrTypes.CRYPTO_OUTPUT, cbor(masterFingerprint, accountKey, testnet))

    /** The UR's CBOR: `wpkh` (tag 404) around the key ([hdKey]) under its tag. */
    fun cbor(
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): ByteArray = Cbor.tagged(WPKH_TAG, Cbor.tagged(HD_KEY_TAG, hdKey(masterFingerprint, accountKey, testnet)))

    /**
     * The account key as the map of an hdkey (BCR-2020-007):
     * - 3, the 33-byte public key, and 4, the chain code;
     * - 5, use-info: `{1: 0, 2: network}`, Bitcoin on mainnet (0) or testnet (1);
     * - 6, origin: the path from the master key as index, hardened pairs, the master fingerprint
     *   and the depth;
     * - 7, children: `<0;1>` as one pair of indexes, then the wildcard, neither hardened;
     * - 8, the parent's fingerprint, with which a reader rebuilds the very xpub the text has.
     */
    internal fun hdKey(
        masterFingerprint: Long,
        accountKey: DeterministicWallet.ExtendedPublicKey,
        testnet: Boolean,
    ): ByteArray {
        val path = accountKey.path.path
        require(masterFingerprint in 0..UINT32_MAX && accountKey.parent in 0..UINT32_MAX) { "Not a fingerprint" }
        require(path.isNotEmpty() && path.size == accountKey.depth && path.all { it in 0..UINT32_MAX }) { "Not an account path" }
        val origin = path.flatMap { listOf(Cbor.unsigned(it and (HARDENED - 1)), Cbor.bool(it >= HARDENED)) }
        val no = Cbor.bool(false)
        val children = Cbor.array(Cbor.array(Cbor.unsigned(0), no, Cbor.unsigned(1), no), Cbor.array(), no)
        return Cbor.map(
            3L to Cbor.byteString(accountKey.publickeybytes.toByteArray()),
            4L to Cbor.byteString(accountKey.chaincode.toByteArray()),
            5L to Cbor.tagged(COIN_INFO_TAG, Cbor.map(1L to Cbor.unsigned(0), 2L to Cbor.unsigned(if (testnet) 1 else 0))),
            6L to Cbor.tagged(
                KEY_PATH_TAG,
                Cbor.map(
                    1L to Cbor.array(*origin.toTypedArray()),
                    2L to Cbor.unsigned(masterFingerprint),
                    3L to Cbor.unsigned(path.size.toLong()),
                )
            ),
            7L to Cbor.tagged(KEY_PATH_TAG, Cbor.map(1L to children)),
            8L to Cbor.unsigned(accountKey.parent),
        )
    }
}
