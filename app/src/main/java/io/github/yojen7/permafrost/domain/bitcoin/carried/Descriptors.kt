/*
 * Copyright 2014 ACINQ SAS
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
 * `DescriptorExtensions.getUnifiedDescriptor` (src/main/kotlin/com/gorunjinian/vaultovich/
 * DescriptorExtensions.kt) and `Descriptor.formatFingerprint` (Descriptor.kt, a fork of ACINQ's
 * bitcoin-kmp Descriptor.kt). vaultovich's files carry no header of their own; this one restates
 * its LICENSE (Apache-2.0) and NOTICE. Changed for Permafrost: native segwit (`wpkh`) only; the
 * account key is an extended public key, encoded here as an xpub or tpub; bitcoin-kmp's checksum.
 */
package io.github.yojen7.permafrost.domain.bitcoin.carried

import io.github.yojen7.permafrost.btc.Descriptor
import io.github.yojen7.permafrost.btc.DeterministicWallet

/** The account's output descriptor (BIP-380 to BIP-389), in the multipath form Sparrow and Bitcoin Core read. */
object Descriptors {

    /** BIP-380: the key origin fingerprint is exactly 8 lowercase hex characters. */
    fun formatFingerprint(fingerprint: Long): String = (fingerprint and 0xFFFFFFFFL).toString(16).padStart(8, '0')

    /**
     * The `wpkh()` descriptor of the account at [accountPath] (such as `m/84'/0'/0'`, written
     * `84h/0h/0h`) of the seed with master [fingerprint], its receive and change branches written as
     * `<0;1>` with a wildcard child, and its checksum. [accountKey] is written as an xpub, or a tpub
     * on [testnet]: descriptors define no other form, and a public key is all there is to write.
     */
    fun wpkh(fingerprint: Long, accountPath: String, accountKey: DeterministicWallet.ExtendedPublicKey, testnet: Boolean): String {
        val path = accountPath.removePrefix("m/").replace("'", "h")
        val key = accountKey.encode(if (testnet) DeterministicWallet.tpub else DeterministicWallet.xpub)
        val descriptor = "wpkh([${formatFingerprint(fingerprint)}/$path]$key/<0;1>/*)"
        // bitcoin-kmp returns "" for a character outside the descriptor character set; no "desc#"
        // with an empty checksum is ever exported
        val checksum = Descriptor.checksum(descriptor)
        check(checksum.isNotEmpty()) { "descriptor contains an invalid character" }
        return "$descriptor#$checksum"
    }
}
