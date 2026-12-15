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

import kotlin.jvm.JvmField

/** This is the double hash of a serialized block header. */
public data class BlockHash(@JvmField val value: ByteVector32) {
    public constructor(hash: ByteArray) : this(hash.byteVector32())
    public constructor(hash: String) : this(ByteVector32(hash))
    public constructor(blockId: BlockId) : this(blockId.value.reversed())

    override fun toString(): String = value.toString()
}

/** This contains the same data as [BlockHash], but encoded with the opposite endianness. */
public data class BlockId(@JvmField val value: ByteVector32) {
    public constructor(blockId: ByteArray) : this(blockId.byteVector32())
    public constructor(blockId: String) : this(ByteVector32(blockId))
    public constructor(hash: BlockHash) : this(hash.value.reversed())

    override fun toString(): String = value.toString()
}

public data class Block(@JvmField val hash: BlockHash) {
    @JvmField
    public val blockId: BlockId = BlockId(hash)

    public companion object {
        @JvmField
        public val LivenetGenesisBlock: Block = Block(BlockHash("6fe28c0ab6f1b372c1a6a246ae63f74f931e8365e15a089c68d6190000000000"))

        @JvmField
        public val Testnet3GenesisBlock: Block = Block(BlockHash("43497fd7f826957108f4a30fd9cec3aeba79972084e90ead01ea330900000000"))

        @JvmField
        public val Testnet4GenesisBlock: Block = Block(BlockHash("43f08bdab050e35b567c864b91f47f50ae725ae2de53bcfbbaf284da00000000"))

        @JvmField
        public val RegtestGenesisBlock: Block = Block(BlockHash("06226e46111a0b59caaf126043eb5bbf28c34f3a5e332a1fc7b2b73cf188910f"))

        @JvmField
        public val SignetGenesisBlock: Block = Block(BlockHash("f61eee3b63a380a477a063af32b2bbc97c9ff9f01f2c4225e973988108000000"))
    }
}
