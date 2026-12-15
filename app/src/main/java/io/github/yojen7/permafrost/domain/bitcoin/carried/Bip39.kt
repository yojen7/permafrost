/*
 * Copyright 2026 gorunjinian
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
 *
 * Carried from vaultovich 0.3.1 (commit bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1):
 * `MnemonicCode.VALID_WORD_COUNTS` (src/main/kotlin/com/gorunjinian/vaultovich/MnemonicCode.kt).
 * vaultovich's files carry no header of their own; this one restates its LICENSE (Apache-2.0) and
 * NOTICE.
 */
package io.github.yojen7.permafrost.domain.bitcoin.carried

object Bip39 {

    /** BIP-39: ENT is 128..256 bits in 32-bit steps, i.e. 12, 15, 18, 21 or 24 words. */
    val VALID_WORD_COUNTS: Set<Int> = setOf(12, 15, 18, 21, 24)
}
