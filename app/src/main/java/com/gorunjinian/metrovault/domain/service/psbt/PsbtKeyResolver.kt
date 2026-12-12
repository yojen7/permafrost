package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.PrivateKey
import com.gorunjinian.vaultovich.PublicKey

/**
 * Resolves the signing private key for a PSBT input, independent of the act of signing.
 *
 * Only the input's BIP-174 `PSBT_IN_BIP32_DERIVATION` entries are read: an entry under this seed's
 * fingerprint whose path derives exactly the public key it names. Nothing is guessed. There is no
 * sweep of other purposes or accounts for a key the path doesn't derive, and no search of the
 * wallet's addresses for an input that names no key: such an input isn't signed. Whether the key
 * found may sign is then [SingleSigSigningScope]'s decision.
 */
internal object PsbtKeyResolver {

    /** A private key resolved for an input, the public key it derives to, and its path below the master key. */
    data class ResolvedKey(
        val privateKey: PrivateKey,
        val publicKey: PublicKey,
        val keyPath: KeyPath,
    )

    /**
     * The keys the entries of [input]'s derivation map name under [walletFingerprint], each whose
     * path derives exactly the public key it names, on the wallet's network, in the PSBT's order.
     * Taproot derivations (BIP-371) are not read: Permafrost signs no Taproot input. Empty when no
     * entry is this seed's.
     */
    fun resolveFromDerivationPaths(
        input: Input,
        masterPrivateKey: DeterministicWallet.ExtendedPrivateKey,
        walletFingerprint: Long,
        isTestnet: Boolean,
    ): List<ResolvedKey> = input.derivationPaths.mapNotNull { (publicKey, keyPathWithMaster) ->
        if (keyPathWithMaster.masterKeyFingerprint != walletFingerprint) return@mapNotNull null
        val keyPath = keyPathWithMaster.keyPath
        if (!isOnWalletNetwork(keyPath, isTestnet)) return@mapNotNull null
        val signingPrivateKey = runCatching { masterPrivateKey.derivePrivateKey(keyPath).privateKey }.getOrNull()
            ?: return@mapNotNull null
        if (signingPrivateKey.publicKey() == publicKey) ResolvedKey(signingPrivateKey, publicKey, keyPath) else null
    }

    /**
     * False when [path]'s coin type (its second element) is the *other* network's: 0' on a testnet
     * wallet, 1' on a mainnet one. A transaction carries no network tag, so a testnet wallet that
     * signed for the same seed's m/84'/0'/… key would hand out a valid mainnet signature while every
     * address on screen reads tb1…. Such a key is not used.
     */
    private fun isOnWalletNetwork(path: KeyPath, isTestnet: Boolean): Boolean {
        val otherCoinType = DeterministicWallet.hardened(if (isTestnet) 0L else 1L)
        return path.path.getOrNull(1) != otherCoinType
    }
}
