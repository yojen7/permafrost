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

package fr.acinq.bitcoin

import fr.acinq.secp256k1.Hex
import fr.acinq.secp256k1.Secp256k1
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

/**
 * A bitcoin private key. The key owns its bytes; [wipe] zeroes them in place.
 * A private key is valid if it is not 0 and less than the secp256k1 curve order when interpreted as an integer (most significant byte first).
 * The probability of choosing a 32-byte string uniformly at random which is an invalid private key is negligible, so this condition is not checked by default.
 * However, if you receive a private key from an external, untrusted source, you should call `isValid()` before actually using it.
 */
public class PrivateKey private constructor(private val owned: ByteArray, @Suppress("UNUSED_PARAMETER") marker: Unit) {
    @JvmField
    public val value: ByteVector32 = ByteVector32(owned)

    public constructor(data: ByteArray) : this(normalize(data), Unit)
    public constructor(data: ByteVector32) : this(data.toByteArray(), Unit)
    public constructor(data: ByteVector) : this(data.toByteArray(), Unit)

    /** Zeroes this key's secret. Cached public keys and caller-owned copies are independent. */
    public fun wipe(): Unit = owned.fill(0)

    /**
     * A private key is valid if it is not 0 and less than the secp256k1 curve order when interpreted as an integer (most significant byte first).
     * The probability of choosing a 32-byte string uniformly at random which is an invalid private key is negligible.
     */
    public fun isValid(): Boolean {
        val input = value.toByteArray()
        return try {
            Crypto.isPrivKeyValid(input)
        } finally {
            input.fill(0)
        }
    }

    public operator fun plus(that: PrivateKey): PrivateKey {
        val left = value.toByteArray()
        val right = that.value.toByteArray()
        var sum: ByteArray? = null
        return try {
            sum = Secp256k1.privKeyTweakAdd(left, right)
            fromOwned(sum!!).also { sum = null }
        } finally {
            left.fill(0)
            right.fill(0)
            sum?.fill(0)
        }
    }

    public fun publicKey(): PublicKey {
        val input = value.toByteArray()
        return try {
            PublicKey(PublicKey.compress(Secp256k1.pubkeyCreate(input)))
        } finally {
            input.fill(0)
        }
    }

    public fun compress(): ByteArray = value.toByteArray() + 1.toByte()

    public fun toBase58(prefix: Byte): String {
        val data = compress()
        return try {
            Base58Check.encode(prefix, data)
        } finally {
            data.fill(0)
        }
    }

    public fun toHex(): String = value.toHex()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PrivateKey) return false
        var difference = 0
        for (i in 0 until 32) difference = difference or (owned[i].toInt() xor other.owned[i].toInt())
        return difference == 0
    }

    override fun hashCode(): Int = value.hashCode()

    /**
     * We avoid accidentally logging private keys.
     * You should use an explicit method if you want to convert the private key to a string representation.
     */
    override fun toString(): String = "<private_key>"

    public companion object {
        private fun normalize(data: ByteArray): ByteArray = when {
            data.size == 32 -> data.copyOf()
            data.size == 33 && data.last() == 1.toByte() -> data.copyOf(32)
            else -> throw RuntimeException("invalid private key length")
        }

        internal fun fromOwned(data: ByteArray): PrivateKey = PrivateKey(data, Unit)

        @JvmStatic
        public fun isCompressed(data: ByteArray): Boolean {
            return when {
                data.size == 32 -> false
                data.size == 33 && data.last() == 1.toByte() -> true
                else -> throw IllegalArgumentException("invalid private key")
            }
        }

        @JvmStatic
        public fun fromBase58(value: String, prefix: Byte): Pair<PrivateKey, Boolean> {
            require(setOf(Base58.Prefix.SecretKey, Base58.Prefix.SecretKeyTestnet).contains(prefix)) { "invalid base 58 prefix for a private key" }
            val (prefix1, data) = Base58Check.decode(value)
            return try {
                require(prefix1 == prefix) { "prefix $prefix1 does not match expected prefix $prefix" }
                Pair(PrivateKey(data), isCompressed(data))
            } finally {
                data.fill(0)
            }
        }

        @JvmStatic
        public fun fromHex(hex: String): PrivateKey {
            val data = Hex.decode(hex)
            return try {
                PrivateKey(data)
            } finally {
                data.fill(0)
            }
        }
    }
}
