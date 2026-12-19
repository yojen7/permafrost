// Copyright 2026 gorunjinian
// SPDX-License-Identifier: Apache-2.0
// Carried from vaultovich 0.3.1 (bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1): `MnemonicCode.VALID_WORD_COUNTS`; see NOTICE.

package io.github.yojen7.permafrost.domain.bitcoin.carried

object Bip39 {

    /** BIP-39: ENT is 128 to 256 bits in 32-bit steps. */
    val VALID_WORD_COUNTS: Set<Int> = setOf(12, 15, 18, 21, 24)
}
