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
 * their own; this one restates its LICENSE (Apache-2.0) and NOTICE. Changed for Permafrost: native
 * segwit only, the one script type the app makes.
 */
package io.github.yojen7.permafrost.domain.bitcoin.carried

/** A wallet's address script type: native segwit (P2WPKH, `bc1q…`), the only one Permafrost has. */
enum class ScriptType { P2WPKH }
