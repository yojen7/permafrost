// Copyright 2014 ACINQ SAS
// Copyright 2026 gorunjinian
// SPDX-License-Identifier: Apache-2.0
// Carried from vaultovich 0.3.1 (bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1): `getUnifiedDescriptor`
// (DescriptorExtensions.kt) and `Descriptor.formatFingerprint` (Descriptor.kt); see NOTICE.
// Changed for Permafrost: `wpkh` only; the account key written as an xpub or tpub; bitcoin-kmp's checksum.

package io.github.yojen7.permafrost.domain.bitcoin.carried

import io.github.yojen7.permafrost.btc.Descriptor
import io.github.yojen7.permafrost.btc.DeterministicWallet

/** The account's output descriptor (BIP-380 to BIP-389), in the multipath form Bitcoin Core reads. */
object Descriptors {

    /** BIP-380: the key origin fingerprint is exactly 8 lowercase hex characters. */
    fun formatFingerprint(fingerprint: Long): String = (fingerprint and 0xFFFFFFFFL).toString(16).padStart(8, '0')

    /** [accountKey] is written as an xpub, or a tpub on [testnet]: descriptors define no other form. */
    fun wpkh(fingerprint: Long, accountPath: String, accountKey: DeterministicWallet.ExtendedPublicKey, testnet: Boolean): String {
        val path = accountPath.removePrefix("m/").replace("'", "h")
        val key = accountKey.encode(if (testnet) DeterministicWallet.tpub else DeterministicWallet.xpub)
        val descriptor = "wpkh([${formatFingerprint(fingerprint)}/$path]$key/<0;1>/*)"
        // bitcoin-kmp gives "" for a character outside the descriptor set: never export "desc#"
        val checksum = Descriptor.checksum(descriptor)
        check(checksum.isNotEmpty()) { "descriptor contains an invalid character" }
        return "$descriptor#$checksum"
    }
}
