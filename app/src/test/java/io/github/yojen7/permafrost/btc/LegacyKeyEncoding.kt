/*
 * Copyright 2020 ACINQ SAS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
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
