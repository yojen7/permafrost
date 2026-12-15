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
 * src/main/kotlin/com/gorunjinian/vaultovich/OutputOwnership.kt. vaultovich's files carry no
 * header of their own; this one restates its LICENSE (Apache-2.0) and NOTICE. Changed for
 * Permafrost: on bitcoin-kmp's types; single-signature native segwit (P2WPKH) accounts only, with
 * their receive and change branches; no reason given for a mismatch, which the app doesn't show;
 * the path check is a function of its own ([addressPath]), which takes an index from 0 to 2^31 − 1
 * only.
 */
package io.github.yojen7.permafrost.domain.bitcoin.carried

import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.psbt.Psbt

/*
 * Deciding whether a PSBT output belongs to this wallet.
 *
 * A signing device must decide which outputs are "ours" (change it can hide or summarize) and
 * which are payments it must show. The PSBT carries `PSBT_OUT_BIP32_DERIVATION` entries for that
 * purpose, but they are written by the untrusted host: a matching fingerprint proves nothing. The
 * only sound test is to derive the key ourselves from the account xpub we hold, rebuild the script
 * the account would produce at that path, and compare it byte-for-byte with the output's actual
 * scriptPubKey. That is what [verifyOutput] does; it is the same approach as Ledger's wallet
 * policies and Trezor's change detection.
 */

/** A single-signature native segwit (P2WPKH) account this device controls, by its account xpub. */
data class SingleSigAccount(
    /** Fingerprint of the master key, as it appears in PSBT derivation entries. */
    val masterFingerprint: Long,
    /** Path from the master key to [accountKey], e.g. `m/84'/0'/0'`. */
    val accountPath: KeyPath,
    /** Public account key at [accountPath]. */
    val accountKey: DeterministicWallet.ExtendedPublicKey,
)

sealed interface OutputOwnership {
    /** The output script is exactly what the account produces at `branch/index`. */
    data class Ours(val branch: Long, val index: Long) : OutputOwnership {
        val isChange: Boolean get() = branch == 1L
    }

    /** No derivation entry references the account: a payment to someone else. Show it. */
    data object External : OutputOwnership

    /**
     * A derivation entry claims the account but the key or script does not check out. Treat as
     * hostile: show the output in full and never label it as change.
     */
    data object Mismatch : OutputOwnership
}

/**
 * Decide whether output [outputIndex] belongs to [account].
 *
 * Every derivation entry carrying the account's fingerprint is checked: its path must be
 * `accountPath/branch/index` with branch 0 (receive) or 1 (change) and an unhardened index, the
 * key must be what the account xpub derives there, and the output script must be the P2WPKH
 * script of that key. The first entry that passes makes the output [OutputOwnership.Ours].
 * Entries with other fingerprints are ignored.
 */
fun Psbt.verifyOutput(outputIndex: Int, account: SingleSigAccount): OutputOwnership {
    val output = outputs.getOrNull(outputIndex) ?: return OutputOwnership.Mismatch
    val script = global.tx.txOut[outputIndex].publicKeyScript
    val claims = output.derivationPaths.filterValues { it.masterKeyFingerprint == account.masterFingerprint }
    if (claims.isEmpty()) return OutputOwnership.External
    for ((claimedKey, derivation) in claims) {
        val (branch, index) = addressPath(derivation.keyPath.path, account.accountPath.path) ?: continue
        val derived = runCatching { account.accountKey.derivePublicKey(listOf(branch, index)).publicKey }.getOrNull() ?: continue
        if (derived == claimedKey && Script.write(Script.pay2wpkh(derived)).byteVector() == script) {
            return OutputOwnership.Ours(branch, index)
        }
    }
    return OutputOwnership.Mismatch
}

/**
 * The branch and address index [path] names below [prefix], the account's path: when it is
 * `prefix/branch/index`, with branch 0 (receive) or 1 (change) and an unhardened index, 0 to
 * 2^31 − 1; null for any other path.
 *
 * A path element is an unsigned 32-bit number (BIP-32, BIP-174). bitcoin-kmp reads it as one and
 * holds it in a Long from 0 to 2^32 − 1, so an index past 2^31 − 1 is hardened and none is
 * negative; the range is checked here all the same, so that no other reading (a sign-extended
 * element, a Long past 2^32 − 1) can name an address.
 */
internal fun addressPath(path: List<Long>, prefix: List<Long>): Pair<Long, Long>? {
    if (path.size != prefix.size + 2 || path.subList(0, prefix.size) != prefix) return null
    val branch = path[prefix.size]
    val index = path[prefix.size + 1]
    if (branch !in 0L..1L || index !in 0L until DeterministicWallet.hardenedKeyIndex) return null
    return branch to index
}
