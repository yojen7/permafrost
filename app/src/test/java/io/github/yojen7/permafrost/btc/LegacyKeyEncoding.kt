// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.crypto.Pack
import io.github.yojen7.permafrost.btc.io.ByteArrayOutput

fun PrivateKey.compress(): ByteArray = value.toByteArray() + 1.toByte()

fun PrivateKey.toBase58(prefix: Byte): String {
    val data = compress()
    return try {
        Base58Check.encode(prefix, data)
    } finally {
        data.fill(0)
    }
}

fun PrivateKey.toHex(): String = value.toHex()

fun DeterministicWallet.ExtendedPrivateKey.encode(testnet: Boolean): String =
    encode(if (testnet) DeterministicWallet.tprv else DeterministicWallet.xprv)

fun DeterministicWallet.ExtendedPrivateKey.encode(prefix: Int): String {
    val out = ByteArrayOutput()
    out.write(depth)
    Pack.writeInt32BE(parent.toInt(), out)
    Pack.writeInt32BE(path.lastChildNumber.toInt(), out)
    out.write(chaincode)
    out.write(0)
    out.write(secretkeybytes)
    val buffer = out.toByteArray()
    return try {
        Base58Check.encode(prefix, buffer)
    } finally {
        buffer.fill(0)
    }
}
