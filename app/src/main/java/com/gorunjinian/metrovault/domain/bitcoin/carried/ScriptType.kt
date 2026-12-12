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
 * Carried from vaultovich 0.3.1 (commit bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1),
 * src/main/kotlin/com/gorunjinian/vaultovich/ScriptType.kt. vaultovich's files carry no header of
 * their own; this one restates its LICENSE (Apache-2.0) and NOTICE. Changed for Permafrost:
 * package name only.
 */
package com.gorunjinian.metrovault.domain.bitcoin.carried

/**
 * Address script types for Bitcoin transactions.
 */
enum class ScriptType {
    P2PKH,          // Legacy (1...)
    P2SH_P2WPKH,    // Nested SegWit (3...)
    P2WPKH,         // Native SegWit (bc1...)
    P2TR            // Taproot (bc1p...)
}
