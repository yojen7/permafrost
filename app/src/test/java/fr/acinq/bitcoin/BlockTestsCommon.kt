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

import com.gorunjinian.metrovault.vendortest.kotlintest.Test
import com.gorunjinian.metrovault.vendortest.kotlintest.assertEquals

class BlockTestsCommon {
    @Test
    fun `genesis block hashes`() {
        val hashes = listOf(
            Block.LivenetGenesisBlock to "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f",
            Block.Testnet3GenesisBlock to "000000000933ea01ad0ee984209779baaec3ced90fa3f408719526f8d77f4943",
            Block.Testnet4GenesisBlock to "00000000da84f2bafbbc53dee25a72ae507ff4914b867c565be350b0da8bf043",
            Block.RegtestGenesisBlock to "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206",
            Block.SignetGenesisBlock to "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6",
        )
        hashes.forEach { (block, id) -> assertEquals(id, block.blockId.toString()) }
    }
}
