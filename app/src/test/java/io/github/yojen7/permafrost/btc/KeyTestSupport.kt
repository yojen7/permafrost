// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: the extended-key decoders and version bytes only tests use, taken out of DeterministicWallet and Base58Check; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.DeterministicWallet.ExtendedPrivateKey
import io.github.yojen7.permafrost.btc.DeterministicWallet.ExtendedPublicKey
import io.github.yojen7.permafrost.btc.crypto.Pack
import io.github.yojen7.permafrost.btc.io.ByteArrayInput

// p2pkh, p2sh-of-p2wpkh and p2wpkh; mainnet, then testnet
val DeterministicWallet.xprv: Int get() = 0x0488ade4
val DeterministicWallet.yprv: Int get() = 0x049d7878
val DeterministicWallet.ypub: Int get() = 0x049d7cb2
val DeterministicWallet.zprv: Int get() = 0x04b2430c
val DeterministicWallet.zpub: Int get() = 0x04b24746
val DeterministicWallet.tprv: Int get() = 0x04358394
val DeterministicWallet.uprv: Int get() = 0x044a4e28
val DeterministicWallet.upub: Int get() = 0x044a5262
val DeterministicWallet.vprv: Int get() = 0x045f18bc
val DeterministicWallet.vpub: Int get() = 0x045f1cf6

/** Returns (prefix, data) for a four-byte prefix. @throws IllegalArgumentException if the checksum does not verify. */
fun Base58Check.decodeWithIntPrefix(encoded: String): Pair<Int, ByteArray> {
    val raw = Base58.decode(encoded)
    val versionAndHash = raw.dropLast(4).toByteArray()
    require(raw.takeLast(4).toByteArray().contentEquals(checksum(versionAndHash))) { "invalid Base58Check data $encoded" }
    return Pair(Pack.int32BE(versionAndHash.take(4).toByteArray()), versionAndHash.drop(4).toByteArray())
}

fun ExtendedPrivateKey.Companion.decode(input: String, parentPath: KeyPath = KeyPath.empty): Pair<Int, ExtendedPrivateKey> {
    val (prefix, bin) = Base58Check.decodeWithIntPrefix(input)
    val w = DeterministicWallet
    require(prefix in setOf(w.xprv, w.yprv, w.zprv, w.tprv, w.uprv, w.vprv)) { "invalid prefix" }
    // Serialized extended keys are 78 bytes long, including the 4 bytes prefix.
    require(bin.size == 74) { "invalid extended key length" }
    val bis = ByteArrayInput(bin)
    val depth = bis.read()
    val parent = Pack.int32BE(bis).toLong() and 0xffffffff
    val childNumber = Pack.int32BE(bis).toLong() and 0xffffffff
    val chaincode = ByteArray(32)
    bis.read(chaincode, 0)
    require(bis.read() == 0)
    val secretKeyBytes = ByteArray(32)
    bis.read(secretKeyBytes, 0)
    return Pair(prefix, ExtendedPrivateKey(secretKeyBytes.byteVector32(), chaincode.byteVector32(), depth, parentPath.derive(childNumber), parent))
}

fun ExtendedPublicKey.Companion.decode(input: String, parentPath: KeyPath = KeyPath.empty): Pair<Int, ExtendedPublicKey> {
    val (prefix, bin) = Base58Check.decodeWithIntPrefix(input)
    val w = DeterministicWallet
    require(prefix in setOf(w.xpub, w.ypub, w.zpub, w.tpub, w.upub, w.vpub)) { "invalid prefix" }
    require(bin.size == 74) { "invalid extended key length" }
    val bis = ByteArrayInput(bin)
    val depth = bis.read()
    val parent = Pack.int32BE(bis).toLong() and 0xffffffff
    val childNumber = Pack.int32BE(bis).toLong() and 0xffffffff
    val chaincode = ByteArray(32)
    bis.read(chaincode, 0)
    val publicKeyBytes = ByteArray(33)
    bis.read(publicKeyBytes, 0)
    return Pair(prefix, ExtendedPublicKey(publicKeyBytes.byteVector(), chaincode.byteVector32(), depth, parentPath.derive(childNumber), parent))
}
