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
 * Permafrost: on bitcoin-kmp's types; single-signature native segwit (P2WPKH) accounts only, so
 * the Taproot, legacy, nested segwit and multisig checks are left out.
 */
package com.gorunjinian.metrovault.domain.bitcoin.carried

import fr.acinq.bitcoin.ByteVector
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.Script
import fr.acinq.bitcoin.psbt.Psbt

/*
 * Deciding whether a PSBT output belongs to this wallet.
 *
 * A signing device must decide which outputs are "ours" (change it can hide or summarize) and
 * which are payments it must show. The PSBT carries `PSBT_OUT_BIP32_DERIVATION` entries for that
 * purpose, but they are written by the untrusted host: a matching fingerprint proves nothing. The
 * only sound test is to derive the key ourselves from the account xpub we hold, rebuild the script
 * the account would produce at that path, and compare it byte-for-byte with the output's actual
 * scriptPubKey. That is what the function here does; it is the same approach as Ledger's wallet
 * policies and Trezor's change detection.
 */

/** A single-signature account this device controls, identified by its account-level xpub. */
data class SingleSigAccount(
    /** Fingerprint of the master key, as it appears in PSBT derivation entries. */
    val masterFingerprint: Long,
    /** Path from the master key to [accountKey], e.g. `m/84'/0'/0'`. */
    val accountPath: KeyPath,
    /** Public account key at [accountPath]. */
    val accountKey: DeterministicWallet.ExtendedPublicKey,
    /**
     * The script type this account watches. Explicit on purpose: an output paying our key with a
     * script type the wallet does not scan would be signable but invisible, i.e. lost. Only
     * [ScriptType.P2WPKH] is checked; an output of an account of another type is a
     * [OutputOwnership.Mismatch].
     */
    val scriptType: ScriptType,
    /** Child branches that count as ours (BIP-44: 0 = receive, 1 = change). */
    val branches: Set<Long> = setOf(0L, 1L),
)

sealed class OutputOwnership {
    /** The output script is exactly what the account produces at `branch/index`. */
    data class Ours(val branch: Long, val index: Long) : OutputOwnership() {
        val isChange: Boolean get() = branch == 1L
    }

    /** No derivation entry references the account: a payment to someone else. Show it. */
    data object External : OutputOwnership()

    /**
     * A derivation entry claims the account but the key or script does not check out. Treat as
     * hostile: show the output in full and never label it as change.
     */
    data class Mismatch(val reason: String) : OutputOwnership()
}

private data class Child(val branch: Long, val index: Long)

/** The `branch/index` suffix of [path] under [accountPath], or the reason it is not acceptable. */
private fun childOf(path: KeyPath, accountPath: KeyPath, branches: Set<Long>): Pair<Child?, String> {
    val prefix = accountPath.path
    return when {
        path.path.size != prefix.size + 2 -> null to "path depth is not account + 2"
        path.path.take(prefix.size) != prefix -> null to "path is not under the account"
        path.path[prefix.size] !in branches -> null to "branch ${path.path[prefix.size]} is not a receive or change branch"
        DeterministicWallet.isHardened(path.path[prefix.size + 1]) -> null to "hardened child index"
        else -> Child(path.path[prefix.size], path.path[prefix.size + 1]) to ""
    }
}

/**
 * Decide whether output [outputIndex] belongs to [account].
 *
 * Every derivation entry carrying the account's fingerprint is checked: its path must be
 * `accountPath/branch/index`, the key must be what the account xpub derives there, and the output
 * script must equal the account's script for that key. The first entry that passes makes the
 * output [OutputOwnership.Ours]. Entries with other fingerprints are ignored.
 */
fun Psbt.verifyOutput(outputIndex: Int, account: SingleSigAccount): OutputOwnership {
    val output = outputs.getOrNull(outputIndex) ?: return OutputOwnership.Mismatch("no output at index $outputIndex")
    val script = global.tx.txOut[outputIndex].publicKeyScript
    val reasons = ArrayList<String>()

    val claims = output.derivationPaths.filter { it.value.masterKeyFingerprint == account.masterFingerprint }
    if (claims.isEmpty()) return OutputOwnership.External
    for ((claimedKey, derivation) in claims) {
        val (child, why) = childOf(derivation.keyPath, account.accountPath, account.branches)
        if (child == null) { reasons += why; continue }
        val derived = runCatching { account.accountKey.derivePublicKey(listOf(child.branch, child.index)).publicKey }
            .getOrElse { reasons += "derivation failed"; continue }
        if (derived != claimedKey) { reasons += "declared key is not ours at ${child.branch}/${child.index}"; continue }
        val expected = when (account.scriptType) {
            ScriptType.P2WPKH -> Script.pay2wpkh(derived)
            else -> return OutputOwnership.Mismatch("only native segwit (P2WPKH) accounts are checked")
        }
        if (ByteVector(Script.write(expected)) != script) { reasons += "script is not our ${account.scriptType} output at ${child.branch}/${child.index}"; continue }
        return OutputOwnership.Ours(child.branch, child.index)
    }
    return OutputOwnership.Mismatch(reasons.joinToString("; "))
}
