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

import io.github.yojen7.permafrost.secp256k1.Secp256k1

    public operator fun PrivateKey.unaryMinus(): PrivateKey = PrivateKey(Secp256k1.privKeyNegate(value.toByteArray()))

    public operator fun PrivateKey.minus(that: PrivateKey): PrivateKey = plus(-that)

    public operator fun PrivateKey.times(that: PrivateKey): PrivateKey =
        PrivateKey(Secp256k1.privKeyTweakMul(value.toByteArray(), that.value.toByteArray()))

    public fun PrivateKey.tweak(tweak: ByteVector32): PrivateKey {
        val key = if (publicKey().isEven()) this else -this
        return key + PrivateKey(tweak)
    }

    public fun PrivateKey.xOnlyPublicKey(): XonlyPublicKey = XonlyPublicKey(publicKey())

    public fun PublicKey.xOnly(): XonlyPublicKey = XonlyPublicKey(this)

    public operator fun PublicKey.unaryMinus(): PublicKey {
        val pub = Secp256k1.pubKeyNegate(value.toByteArray())
        return PublicKey(PublicKey.compress(pub))
    }

    public operator fun PublicKey.minus(that: PublicKey): PublicKey = plus(-that)

    public operator fun PublicKey.times(that: PrivateKey): PublicKey {
        val pub = Secp256k1.pubKeyTweakMul(value.toByteArray(), that.value.toByteArray())
        return PublicKey(PublicKey.compress(pub))
    }

    /**
     * @return the uncompressed public key, which can be used for legacy addresses.
     */
    public fun PublicKey.toUncompressedBin(): ByteArray = Secp256k1.pubkeyParse(value.toByteArray())

    /**
     * @param chainHash chain hash (i.e. hash of the genesis block of the chain we're on)
     * @return the BIP86 address for this key (i.e. the p2tr address for this key with an explicit absence of scripts).
     */
    public fun PublicKey.p2trAddress(chainHash: BlockHash): String = xOnly().p2trAddress(chainHash)

    public fun XonlyPublicKey.tweak(tapTweak: TaprootTweak): ByteVector32 {
        val toHash = when (tapTweak) {
            is TaprootTweak.KeyPathTweak -> value.toByteArray()
            is TaprootTweak.ScriptPathTweak -> value.toByteArray() + tapTweak.merkleRoot.toByteArray()
        }
        return Crypto.taggedHash(toHash, "TapTweak")
    }

    /**
     * Tweak this key with an optional merkle root.
     *
     * @param tapTweak taproot tweak
     * @return an (x-only pubkey, parity) pair
     */
    public fun XonlyPublicKey.outputKey(tapTweak: TaprootTweak): Pair<XonlyPublicKey, Boolean> = this + PrivateKey(tweak(tapTweak)).publicKey()

    /** Tweak this key with the merkle root of the given script tree. */
    public fun XonlyPublicKey.outputKey(scriptTree: ScriptTree): Pair<XonlyPublicKey, Boolean> = outputKey(scriptTree.hash())

    /** Tweak this key with the merkle root provided. */
    public fun XonlyPublicKey.outputKey(merkleRoot: ByteVector32): Pair<XonlyPublicKey, Boolean> = outputKey(TaprootTweak.ScriptPathTweak(merkleRoot))

    /**
     * @param chainHash chain hash (i.e. hash of the genesis block of the chain we're on)
     * @return the BIP86 address for this key (i.e. the p2tr address for this key with an explicit absence of scripts).
     */
    public fun XonlyPublicKey.p2trAddress(chainHash: BlockHash): String {
        val (outputKey, _) = outputKey(TaprootTweak.KeyPathTweak)
        return Bech32.encodeWitnessAddress(Bech32.hrp(chainHash), 1, outputKey.value.toByteArray())
    }

    /**
     * add a public key to this x-only key
     * @param that public key
     * @return a (key, parity) pair where `key` is the x-only-pubkey for `this` + `that` and `parity` is true if `this` + `that` is odd
     */
    public operator fun XonlyPublicKey.plus(that: PublicKey): Pair<XonlyPublicKey, Boolean> {
        val pub = publicKey + that
        return Pair(XonlyPublicKey(pub), pub.isOdd())
    }
