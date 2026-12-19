// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: pruned to the calls the signer makes and moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

public interface Secp256k1 {

    /** [signature] is in compact encoding (64 bytes). */
    public fun verify(signature: ByteArray, message: ByteArray, pubkey: ByteArray): Boolean

    /**
     * Creates a normalized ECDSA signature. With no [ndata], grinds for a low R as Bitcoin Core's CKey::Sign does:
     * the first attempt has no extra data, then attempts 1, 2, ... use a little-endian 32-bit counter followed by
     * zeros. [ndata] is 32 bytes of auxiliary nonce data; supplying it makes one attempt without low-R grinding.
     */
    public fun sign(message: ByteArray, privkey: ByteArray, ndata: ByteArray? = null): ByteArray

    /** Converts to lower-S form (a bitcoin standardness rule). Returns the signature and true if the input was not normalized. */
    public fun signatureNormalize(sig: ByteArray): Pair<ByteArray, Boolean>

    public fun secKeyVerify(privkey: ByteArray): Boolean

    /** Returns the uncompressed public key (65 bytes). */
    public fun pubkeyCreate(privkey: ByteArray): ByteArray

    /** Returns the uncompressed public key (65 bytes). */
    public fun pubkeyParse(pubkey: ByteArray): ByteArray

    public fun privKeyTweakAdd(privkey: ByteArray, tweak: ByteArray): ByteArray

    /** Returns the uncompressed public key (65 bytes). */
    public fun pubKeyCombine(pubkeys: Array<ByteArray>): ByteArray

    public fun compact2der(sig: ByteArray): ByteArray

    public fun der2compact(sig: ByteArray): ByteArray

    public companion object : Secp256k1 by getSecpk256k1()
}

public class Secp256k1Exception : RuntimeException {
    public constructor() : super()
    public constructor(message: String?) : super(message)
}
