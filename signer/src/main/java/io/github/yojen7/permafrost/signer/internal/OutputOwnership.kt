// Copyright 2026 gorunjinian
// SPDX-License-Identifier: Apache-2.0
// Carried from vaultovich 0.3.1 (bd8101a62a47ffdd480355fa4b8dd8e0163ea8f1), OutputOwnership.kt; see NOTICE.
// Changed for Permafrost: bitcoin-kmp's types; single-sig P2WPKH receive and change branches only;
// no reason given for a mismatch; the path check is [addressPath], unhardened indices only.

package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PublicKey
import io.github.yojen7.permafrost.btc.Script
import io.github.yojen7.permafrost.btc.byteVector
import io.github.yojen7.permafrost.btc.psbt.Psbt

internal data class SingleSigAccount(
    val masterFingerprint: Long,
    val accountPath: KeyPath,
    val accountKey: DeterministicWallet.ExtendedPublicKey,
)

internal sealed interface OutputOwnership {
    data class Ours(val branch: Long, val index: Long) : OutputOwnership {
        val isChange: Boolean get() = branch == 1L
    }

    /** No derivation entry names the account: a payment to show. */
    data object External : OutputOwnership

    /** An entry claims the account but its key or script doesn't check out: hostile, never change. */
    data object Mismatch : OutputOwnership
}

/**
 * Whether output [outputIndex] pays [account]. Derivation entries come from the untrusted host, so a
 * matching fingerprint proves nothing: an entry counts only if its path is on the account's branches
 * ([addressPath]), the account xpub derives its key there, and the output's script is that key's
 * P2WPKH script, byte for byte.
 */
internal fun Psbt.verifyOutput(outputIndex: Int, account: SingleSigAccount): OutputOwnership {
    val output = outputs.getOrNull(outputIndex) ?: return OutputOwnership.Mismatch
    val script = global.tx.txOut[outputIndex].publicKeyScript
    val claims = output.derivationPaths.filterValues { it.masterKeyFingerprint == account.masterFingerprint }
    if (claims.isEmpty()) return OutputOwnership.External
    for ((claimedKey, derivation) in claims) {
        val (branch, index) = addressPath(derivation.keyPath.path, account.accountPath.path) ?: continue
        val derived = runCatching { account.accountKey.derivePublicKey(listOf(branch, index)).publicKey }.getOrNull() ?: continue
        if (derived == claimedKey && p2wpkhScript(derived) == script) {
            return OutputOwnership.Ours(branch, index)
        }
    }
    return OutputOwnership.Mismatch
}

/** The scriptPubKey the wallet makes for [key]: P2WPKH. */
internal fun p2wpkhScript(key: PublicKey): ByteVector = Script.write(Script.pay2wpkh(key)).byteVector()

/**
 * `(branch, index)` when [path] is `prefix/branch/index` with branch 0 (receive) or 1 (change) and
 * index 0 to 2^31 − 1, else null. bitcoin-kmp already reads path elements as unsigned 32-bit (BIP-32);
 * the range is checked anyway, so a sign-extended or out-of-range Long can't name an address.
 */
internal fun addressPath(path: List<Long>, prefix: List<Long>): Pair<Long, Long>? {
    if (path.size != prefix.size + 2 || path.subList(0, prefix.size) != prefix) return null
    val branch = path[prefix.size]
    val index = path[prefix.size + 1]
    if (branch !in 0L..1L || index !in 0L until DeterministicWallet.hardenedKeyIndex) return null
    return branch to index
}
