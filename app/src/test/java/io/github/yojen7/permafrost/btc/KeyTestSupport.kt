// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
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

    public fun PublicKey.toUncompressedBin(): ByteArray = Secp256k1.pubkeyParse(value.toByteArray())

    public fun PublicKey.p2trAddress(chainHash: BlockHash): String = xOnly().p2trAddress(chainHash)

    public fun XonlyPublicKey.tweak(tapTweak: TaprootTweak): ByteVector32 {
        val toHash = when (tapTweak) {
            is TaprootTweak.KeyPathTweak -> value.toByteArray()
            is TaprootTweak.ScriptPathTweak -> value.toByteArray() + tapTweak.merkleRoot.toByteArray()
        }
        return Crypto.taggedHash(toHash, "TapTweak")
    }

    public fun XonlyPublicKey.outputKey(tapTweak: TaprootTweak): Pair<XonlyPublicKey, Boolean> = this + PrivateKey(tweak(tapTweak)).publicKey()

    public fun XonlyPublicKey.outputKey(scriptTree: ScriptTree): Pair<XonlyPublicKey, Boolean> = outputKey(scriptTree.hash())

    public fun XonlyPublicKey.outputKey(merkleRoot: ByteVector32): Pair<XonlyPublicKey, Boolean> = outputKey(TaprootTweak.ScriptPathTweak(merkleRoot))

    public fun XonlyPublicKey.p2trAddress(chainHash: BlockHash): String {
        val (outputKey, _) = outputKey(TaprootTweak.KeyPathTweak)
        return Bech32.encodeWitnessAddress(Bech32.hrp(chainHash), 1, outputKey.value.toByteArray())
    }

    /** Returns (key, parity): the x-only key of this + [that], and true if the sum is odd. */
    public operator fun XonlyPublicKey.plus(that: PublicKey): Pair<XonlyPublicKey, Boolean> {
        val pub = publicKey + that
        return Pair(XonlyPublicKey(pub), pub.isOdd())
    }
