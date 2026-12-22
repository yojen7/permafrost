// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import kotlin.jvm.JvmField

/** This is the double hash of a serialized block header. */
public data class BlockHash(@JvmField val value: ByteVector32) {
    public constructor(hash: String) : this(ByteVector32(hash))

    override fun toString(): String = value.toString()
}

public data class Block(@JvmField val hash: BlockHash) {
    public companion object {
        @JvmField
        public val LivenetGenesisBlock: Block = Block(BlockHash("6fe28c0ab6f1b372c1a6a246ae63f74f931e8365e15a089c68d6190000000000"))

        @JvmField
        public val Testnet4GenesisBlock: Block = Block(BlockHash("43f08bdab050e35b567c864b91f47f50ae725ae2de53bcfbbaf284da00000000"))
    }
}
