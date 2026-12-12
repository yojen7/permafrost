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
 * DescriptorExtensions.kt) and `Descriptor.formatFingerprint` and `normalizeExtendedPublicKey`
 * (Descriptor.kt, a fork of ACINQ's bitcoin-kmp Descriptor.kt). vaultovich's files carry no header
 * of their own; this one restates its LICENSE (Apache-2.0) and NOTICE. Changed for Permafrost: the
 * checksum is bitcoin-kmp's, which this refuses to leave empty; native segwit (`wpkh`) only, so the
 * Taproot, nested, legacy and multisig builders are left out; and a key must be an xpub or tpub,
 * where vaultovich also re-encoded the SLIP-132 forms.
 */
package com.gorunjinian.metrovault.domain.bitcoin.carried

import fr.acinq.bitcoin.Descriptor
import fr.acinq.bitcoin.DeterministicWallet

/**
 * Output descriptor generation (BIP-380 to BIP-389) in the multipath form Sparrow, Bitcoin Core
 * and most coordinators accept. Keys are always `xpub` / `tpub`, the only forms descriptors define.
 */
object Descriptors {

    /** BIP-380: the key origin fingerprint is exactly 8 lowercase hex characters. */
    fun formatFingerprint(fingerprint: Long): String = (fingerprint and 0xFFFFFFFFL).toString(16).padStart(8, '0')

    /**
     * Generates a unified output descriptor with multipath syntax.
     *
     * @param fingerprint Master fingerprint (4 bytes as Long)
     * @param accountPath Account derivation path (e.g., "m/84'/0'/0'")
     * @param extendedKey Account public key, an xpub or tpub
     * @param scriptType Script type for the wallet: [ScriptType.P2WPKH], the only one
     * @return Descriptor string with checksum
     */
    fun getUnifiedDescriptor(fingerprint: Long, accountPath: String, extendedKey: String, scriptType: ScriptType): String {
        require(scriptType == ScriptType.P2WPKH) { "only native segwit (wpkh) descriptors are made" }
        val key = keyExpression(fingerprint, accountPath, extendedKey)
        return withChecksum("wpkh($key/<0;1>/*)")
    }

    /**
     * The `xpub` / `tpub` [extendedKey], decoded and encoded again. A private key, or a public key in
     * any other encoding, is refused: a signing device never exports a private key.
     */
    fun normalizeExtendedPublicKey(extendedKey: String): String {
        val (prefix, key) = runCatching { DeterministicWallet.ExtendedPublicKey.decode(extendedKey) }
            .getOrElse { throw IllegalArgumentException("not a valid extended public key") }
        require(prefix == DeterministicWallet.xpub || prefix == DeterministicWallet.tpub) { "a descriptor key must be an xpub or tpub" }
        return key.encode(prefix)
    }

    /**
     * Converts derivation path notation for descriptor format.
     * Removes "m/" prefix and replaces ' with h.
     * @param path Derivation path like "m/84'/0'/0'"
     * @return Formatted path like "84h/0h/0h"
     */
    private fun formatPathForDescriptor(path: String): String =
        path.removePrefix("m/").removePrefix("m").removePrefix("/").replace("'", "h")

    /** `[fingerprint/path]xpub`, the KEY expression of BIP-380 with key origin. */
    private fun keyExpression(fingerprint: Long, path: String, extendedKey: String): String =
        "[${formatFingerprint(fingerprint)}/${formatPathForDescriptor(path)}]${normalizeExtendedPublicKey(extendedKey)}"

    private fun withChecksum(desc: String): String {
        // bitcoin-kmp returns "" for a character outside the descriptor character set; vaultovich
        // failed instead, so that no "desc#" with an empty checksum is ever exported
        val checksum = Descriptor.checksum(desc)
        require(checksum.isNotEmpty()) { "descriptor contains an invalid character" }
        return "$desc#$checksum"
    }
}
