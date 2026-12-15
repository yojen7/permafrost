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

import fr.acinq.bitcoin.DeterministicWallet.hardened
import fr.acinq.bitcoin.DeterministicWallet.hardenedKeyIndex
import fr.acinq.bitcoin.crypto.Pack
import fr.acinq.bitcoin.io.ByteArrayInput
import fr.acinq.bitcoin.io.ByteArrayOutput
import fr.acinq.bitcoin.io.Output
import kotlin.jvm.JvmField
import kotlin.jvm.JvmStatic

/**
 * see https://github.com/bitcoin/bips/blob/master/bip-0032.mediawiki
 */
public object DeterministicWallet {
    public const val hardenedKeyIndex: Long = 0x80000000L

    /** Child numbers are unsigned 32-bit integers: values outside that range would be silently truncated when serialized. */
    internal fun isValidChildNumber(index: Long): Boolean = index in 0..0xFFFFFFFFL

    @JvmStatic
    public fun hardened(index: Long): Long {
        require(index in 0 until hardenedKeyIndex) { "hardened index must be between 0 and 2^31 - 1" }
        return hardenedKeyIndex + index
    }

    @JvmStatic
    public fun isHardened(index: Long): Boolean = index >= hardenedKeyIndex

    internal data class PrivateDerivationBuffers(
        val data: ByteArray,
        val hmacKey: ByteArray?,
        val i: ByteArray?,
        val il: ByteArray?,
        val parent: ByteArray?,
        val childSecret: ByteArray?,
        val childChain: ByteArray?,
    )

    public class ExtendedPrivateKey private constructor(
        private val secret: ByteArray,
        private val chain: ByteArray,
        @JvmField val depth: Int,
        @JvmField val path: KeyPath,
        @JvmField val parent: Long,
        @Suppress("UNUSED_PARAMETER") marker: Unit,
    ) {
        @JvmField
        public val secretkeybytes: ByteVector32 = ByteVector32(secret)

        @JvmField
        public val chaincode: ByteVector32 = ByteVector32(chain)

        public constructor(
            secretkeybytes: ByteVector32,
            chaincode: ByteVector32,
            depth: Int,
            path: KeyPath,
            parent: Long,
        ) : this(secretkeybytes.toByteArray(), chaincode.toByteArray(), depth, path, parent, Unit)

        init {
            try {
                require(Crypto.isPrivKeyValid(secret)) { "private key is invalid" }
                require(depth in 0..255) { "depth must be between 0 and 255" }
                require(depth != 0 || parent == 0L) { "zero depth with non-zero parent fingerprint" }
                require(depth != 0 || path.lastChildNumber == 0L) { "zero depth with non-zero child number" }
            } catch (e: Throwable) {
                secret.fill(0)
                chain.fill(0)
                throw e
            }
        }

        val privateKey: PrivateKey get() = PrivateKey(secretkeybytes)
        val publicKey: PublicKey by lazy {
            val key = this.privateKey
            try {
                key.publicKey()
            } finally {
                key.wipe()
            }
        }
        private val extendedPublicKeyCache = lazy {
            ExtendedPublicKey(publicKey.value, ByteVector32(chaincode.toByteArray()), depth = depth, path = path, parent = parent)
        }
        @Volatile private var extendedPublicKeyPublished = false
        val extendedPublicKey: ExtendedPublicKey get() = extendedPublicKeyCache.value

        /** Publishes an extended public key whose chain code must outlive this private key. */
        fun publishExtendedPublicKey(): ExtendedPublicKey {
            extendedPublicKeyPublished = true
            return extendedPublicKeyCache.value
        }

        /** Zeroes this key's secret and chain code, including an unpublished cached chain copy. */
        public fun wipe() {
            secret.fill(0)
            chain.fill(0)
            if (extendedPublicKeyCache.isInitialized() && !extendedPublicKeyPublished) {
                extendedPublicKeyCache.value.chaincode.map { bytes, offset, size -> bytes.fill(0, offset, offset + size) }
            }
        }

        /**
         * @param index  index of the child key
         * @return the derived private key at the specified index
         */
        public fun derivePrivateKey(index: Long): ExtendedPrivateKey = derivePrivateKey(index) { }

        internal fun derivePrivateKey(index: Long, onFinally: (PrivateDerivationBuffers) -> Unit): ExtendedPrivateKey =
            derivePrivateKey(index, { a, b -> fr.acinq.secp256k1.Secp256k1.privKeyTweakAdd(a, b) }, onFinally)

        internal fun derivePrivateKey(
            index: Long,
            tweakAdd: (ByteArray, ByteArray) -> ByteArray,
            onFinally: (PrivateDerivationBuffers) -> Unit,
        ): ExtendedPrivateKey {
            require(depth < 255) { "cannot derive a key beyond depth 255" }
            require(isValidChildNumber(index)) { "child number must be between 0 and 2^32 - 1" }
            val data = ByteArray(37)
            var hmacKey: ByteArray? = null
            var i: ByteArray? = null
            var il: ByteArray? = null
            var parentSecret: ByteArray? = null
            var childSecret: ByteArray? = null
            var childChain: ByteArray? = null
            return try {
                if (isHardened(index)) {
                    secret.copyInto(data, 1)
                } else {
                    publicKey.value.toByteArray().copyInto(data)
                }
                Pack.writeInt32BE(index.toInt(), data, 33)
                hmacKey = chaincode.toByteArray()
                i = Crypto.hmac512(hmacKey!!, data)
                il = i!!.copyOfRange(0, 32)
                require(Crypto.isPrivKeyValid(il!!)) { "cannot generate child private key: IL is invalid" }
                parentSecret = secret.copyOf()
                childSecret = tweakAdd(il!!, parentSecret!!)
                childChain = i!!.copyOfRange(32, 64)
                require(Crypto.isPrivKeyValid(childSecret!!)) { "cannot generate child private key: resulting private key is invalid" }
                fromOwned(childSecret!!, childChain!!, depth + 1, path.derive(index), fingerprint()).also {
                    childSecret = null
                    childChain = null
                }
            } finally {
                data.fill(0)
                hmacKey?.fill(0)
                i?.fill(0)
                il?.fill(0)
                parentSecret?.fill(0)
                childSecret?.fill(0)
                childChain?.fill(0)
                onFinally(PrivateDerivationBuffers(data, hmacKey, i, il, parentSecret, childSecret, childChain))
            }
        }

        public fun derivePrivateKey(chain: List<Long>): ExtendedPrivateKey = derivePrivateKey(chain) { }

        internal fun derivePrivateKey(chain: List<Long>, onIntermediate: (ExtendedPrivateKey) -> Unit): ExtendedPrivateKey {
            var current = this
            var owned = false
            var completed = false
            return try {
                for (index in chain) {
                    val next = current.derivePrivateKey(index)
                    if (owned) {
                        current.wipe()
                        onIntermediate(current)
                    }
                    current = next
                    owned = true
                }
                completed = true
                current
            } finally {
                if (owned && !completed) current.wipe()
            }
        }

        public fun derivePrivateKey(keyPath: KeyPath): ExtendedPrivateKey = derivePrivateKey(keyPath.path)

        public fun derivePrivateKey(keyPath: String): ExtendedPrivateKey = derivePrivateKey(KeyPath.fromPath(keyPath))

        public fun encode(testnet: Boolean): String = this.encode(if (testnet) tprv else xprv)

        public fun encode(prefix: Int): String {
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

        public fun fingerprint(): Long = Pack.int32BE(Crypto.hash160(publicKey.value)).toLong() and 0xFFFFFFFFL

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ExtendedPrivateKey) return false
            if (depth != other.depth || path != other.path || parent != other.parent) return false
            var difference = 0
            for (i in 0 until 32) {
                difference = difference or (secret[i].toInt() xor other.secret[i].toInt())
                difference = difference or (chain[i].toInt() xor other.chain[i].toInt())
            }
            return difference == 0
        }

        override fun hashCode(): Int = 31 * (31 * (31 * (31 * secretkeybytes.hashCode() + chaincode.hashCode()) + depth) + path.hashCode()) + parent.hashCode()

        /**
         * We avoid accidentally logging extended private keys.
         * You should use an explicit method if you want to convert the extended private key to a string representation.
         */
        override fun toString(): String = "<extended_private_key>"

        public companion object {
            internal fun fromOwned(secret: ByteArray, chain: ByteArray, depth: Int, path: KeyPath, parent: Long): ExtendedPrivateKey =
                ExtendedPrivateKey(secret, chain, depth, path, parent, Unit)

            @JvmStatic
            public fun decode(input: String, parentPath: KeyPath = KeyPath.empty): Pair<Int, ExtendedPrivateKey> {
                val (prefix, bin) = Base58Check.decodeWithIntPrefix(input)
                val secretKeyBytes = ByteArray(32)
                val chaincode = ByteArray(32)
                return try {
                    require(prefix == xprv || prefix == yprv || prefix == zprv || prefix == tprv || prefix == uprv || prefix == vprv) { "invalid prefix" }
                    // Serialized extended keys are 78 bytes long, including the 4 bytes prefix.
                    require(bin.size == 74) { "invalid extended key length" }
                    val bis = ByteArrayInput(bin)
                    val depth = bis.read()
                    val parent = Pack.int32BE(bis).toLong() and 0xffffffff
                    val childNumber = Pack.int32BE(bis).toLong() and 0xffffffff
                    bis.read(chaincode, 0)
                    require(bis.read() == 0)
                    bis.read(secretKeyBytes, 0)
                    Pair(prefix, ExtendedPrivateKey(secretKeyBytes.byteVector32(), chaincode.byteVector32(), depth, parentPath.derive(childNumber), parent))
                } finally {
                    bin.fill(0)
                    secretKeyBytes.fill(0)
                    chaincode.fill(0)
                }
            }
        }
    }

    public data class ExtendedPublicKey(
        @JvmField val publickeybytes: ByteVector,
        @JvmField val chaincode: ByteVector32,
        @JvmField val depth: Int,
        @JvmField val path: KeyPath,
        @JvmField val parent: Long
    ) {
        init {
            require(publickeybytes.size() == 33)
            require(Crypto.isPubKeyValid(publickeybytes.toByteArray())) { "public key is invalid" }
            require(depth in 0..255) { "depth must be between 0 and 255" }
            require(depth != 0 || parent == 0L) { "zero depth with non-zero parent fingerprint" }
            require(depth != 0 || path.lastChildNumber == 0L) { "zero depth with non-zero child number" }
        }

        val publicKey: PublicKey get() = PublicKey(publickeybytes)

        /**
         * @param index  index of the child key
         * @return the derived public key at the specified index
         */
        public fun derivePublicKey(index: Long): ExtendedPublicKey {
            require(depth < 255) { "cannot derive a key beyond depth 255" }
            require(isValidChildNumber(index)) { "child number must be between 0 and 2^32 - 1" }
            require(!isHardened(index)) { "Cannot derive public keys from public hardened keys" }
            val data = ByteArray(37)
            var hmacKey: ByteArray? = null
            var i: ByteArray? = null
            var il: ByteArray? = null
            var temporary: PrivateKey? = null
            var childChain: ByteArray? = null
            return try {
                publickeybytes.toByteArray().copyInto(data)
                Pack.writeInt32BE(index.toInt(), data, 33)
                hmacKey = chaincode.toByteArray()
                i = Crypto.hmac512(hmacKey!!, data)
                il = i!!.copyOfRange(0, 32)
                require(Crypto.isPrivKeyValid(il!!)) { "cannot generate child public key: IL is invalid" }
                temporary = PrivateKey.fromOwned(il!!).also { il = null }
                val ki = temporary!!.publicKey() + publicKey
                require(Crypto.isPubKeyValid(ki.value.toByteArray())) { "cannot generate child public key: resulting public key is invalid" }
                childChain = i!!.copyOfRange(32, 64)
                ExtendedPublicKey(ki.value, ByteVector32(childChain!!), depth + 1, path.derive(index), fingerprint()).also {
                    childChain = null
                }
            } finally {
                data.fill(0)
                hmacKey?.fill(0)
                i?.fill(0)
                il?.fill(0)
                temporary?.wipe()
                childChain?.fill(0)
            }
        }

        public fun derivePublicKey(chain: List<Long>): ExtendedPublicKey = chain.fold(this) { k, i -> k.derivePublicKey(i) }

        public fun derivePublicKey(keyPath: KeyPath): ExtendedPublicKey = derivePublicKey(keyPath.path)

        public fun derivePublicKey(keyPath: String): ExtendedPublicKey = derivePublicKey(KeyPath.fromPath(keyPath))

        public fun fingerprint(): Long = Pack.int32BE(Crypto.hash160(publickeybytes)).toLong() and 0xFFFFFFFFL

        public fun encode(prefix: Int): String {
            val out = ByteArrayOutput()
            this.write(out)
            val buffer = out.toByteArray()
            return Base58Check.encode(prefix, buffer)
        }

        public fun encode(testnet: Boolean): String = encode(if (testnet) tpub else xpub)

        public fun write(out: Output) {
            out.write(depth)
            Pack.writeInt32BE(parent.toInt(), out)
            Pack.writeInt32BE(path.lastChildNumber.toInt(), out)
            out.write(chaincode.toByteArray())
            out.write(publickeybytes.toByteArray())
        }

        public companion object {
            @JvmStatic
            public fun decode(input: String, parentPath: KeyPath = KeyPath.empty): Pair<Int, ExtendedPublicKey> {
                val (prefix, bin) = Base58Check.decodeWithIntPrefix(input)
                require(prefix == xpub || prefix == ypub || prefix == zpub || prefix == tpub || prefix == upub || prefix == vpub) { "invalid prefix" }
                // Serialized extended keys are 78 bytes long, including the 4 bytes prefix.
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
        }
    }

    internal data class MasterDerivationBuffers(
        val hmacKey: ByteArray,
        val i: ByteArray?,
        val secret: ByteArray?,
        val chain: ByteArray?,
    )

    /**
     * @param seed random seed
     * @return a "master" private key
     */
    @JvmStatic
    public fun generate(seed: ByteArray): ExtendedPrivateKey = generate(seed) { }

    internal fun generate(seed: ByteArray, onFinally: (MasterDerivationBuffers) -> Unit): ExtendedPrivateKey {
        val hmacKey = "Bitcoin seed".encodeToByteArray()
        var i: ByteArray? = null
        var secret: ByteArray? = null
        var chain: ByteArray? = null
        return try {
            i = Crypto.hmac512(hmacKey, seed)
            secret = i!!.copyOfRange(0, 32)
            chain = i!!.copyOfRange(32, 64)
            ExtendedPrivateKey.fromOwned(secret!!, chain!!, 0, KeyPath.empty, 0L).also {
                secret = null
                chain = null
            }
        } finally {
            hmacKey.fill(0)
            i?.fill(0)
            secret?.fill(0)
            chain?.fill(0)
            onFinally(MasterDerivationBuffers(hmacKey, i, secret, chain))
        }
    }

    /**
     * @param seed random seed
     * @return a "master" private key
     */
    @JvmStatic
    public fun generate(seed: ByteVector): ExtendedPrivateKey {
        val bytes = seed.toByteArray()
        return try {
            generate(bytes)
        } finally {
            bytes.fill(0)
        }
    }
    
    // p2pkh mainnet
    public const val xprv: Int = 0x0488ade4
    public const val xpub: Int = 0x0488b21e

    // p2sh-of-p2wpkh mainnet
    public const val yprv: Int = 0x049d7878
    public const val ypub: Int = 0x049d7cb2

    // p2wpkh mainnet
    public const val zprv: Int = 0x04b2430c
    public const val zpub: Int = 0x04b24746

    // p2pkh testnet
    public const val tprv: Int = 0x04358394
    public const val tpub: Int = 0x043587cf

    // p2sh-of-p2wpkh testnet
    public const val uprv: Int = 0x044a4e28
    public const val upub: Int = 0x044a5262

    // p2wpkh testnet
    public const val vprv: Int = 0x045f18bc
    public const val vpub: Int = 0x045f1cf6
}

public data class KeyPath(@JvmField val path: List<Long>) {
    public constructor(path: String) : this(computePath(path))

    init {
        require(path.all { DeterministicWallet.isValidChildNumber(it) }) { "child numbers must be between 0 and 2^32 - 1" }
    }

    public val lastChildNumber: Long get() = if (path.isEmpty()) 0L else path.last()

    public fun derive(number: Long): KeyPath = KeyPath(path + listOf(number))

    public fun append(index: Long): KeyPath {
        return KeyPath(path + listOf(index))
    }

    public fun append(indexes: List<Long>): KeyPath {
        return KeyPath(path + indexes)
    }

    public fun append(that: KeyPath): KeyPath {
        return KeyPath(path + that.path)
    }

    override fun toString(): String = asString('\'')

    public fun asString(hardenedSuffix: Char): String = path.map { childNumberToString(it, hardenedSuffix) }.fold("m") { a, b -> "$a/$b" }

    public companion object {
        public val empty: KeyPath = KeyPath(listOf())

        @JvmStatic
        public fun computePath(path: String): List<Long> {
            fun toNumber(value: String): Long {
                val isHardened = value.endsWith('\'') || value.endsWith('h')
                // Hardened or not, a path component is an index between 0 and 2^31 - 1, as in Bitcoin Core.
                val index = (if (isHardened) value.dropLast(1) else value).toLongOrNull()
                require(index != null && index in 0 until hardenedKeyIndex) { "invalid key path component: '$value'" }
                return if (isHardened) hardened(index) else index
            }

            val path1 = path.removePrefix("m").removePrefix("/")
            return if (path1.isEmpty()) {
                listOf()
            } else {
                path1.split('/').map { toNumber(it) }
            }
        }

        @JvmStatic
        public fun fromPath(path: String): KeyPath = KeyPath(path)

        public fun childNumberToString(childNumber: Long, hardenedSuffix: Char = '\''): String = if (DeterministicWallet.isHardened(childNumber)) {
            ((childNumber - hardenedKeyIndex).toString() + hardenedSuffix)
        } else {
            childNumber.toString()
        }
    }
}