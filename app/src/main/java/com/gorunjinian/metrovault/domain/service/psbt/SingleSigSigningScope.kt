package com.gorunjinian.metrovault.domain.service.psbt

import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressService
import com.gorunjinian.vaultovich.DeterministicWallet
import com.gorunjinian.vaultovich.Input
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.PrivateKey
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.vaultovich.utils.Either

/**
 * What a single-sig wallet signs: its own coins. A coin of the wallet is paid to one key on its
 * own receive or change branch, `account/0/i` or `account/1/i` below [accountPath], in the
 * single-key script of the wallet's address type ([scriptType]) for that key.
 *
 * Only an input's BIP-174 `PSBT_IN_BIP32_DERIVATION` entries say which key it needs. Nothing is
 * guessed: there is no sweep of other purposes or accounts for a key the path doesn't derive, and
 * no search of the wallet's addresses for an input that names no key. One seed can hold several
 * wallets (accounts) and be a key of a multisig setup elsewhere, and a transaction names none of
 * them, so a key being the seed's does not make an input the open wallet's.
 */
class SingleSigSigningScope(
    private val accountPath: KeyPath,
    private val scriptType: ScriptType,
) {
    private val addressService = AddressService()

    /**
     * The key that signs input [inputIndex], or why none may. The input must name exactly one key
     * under this seed's [fingerprint]; that key's path must be on the wallet's branches and derive,
     * from [master], the key named; and the input's coin must be paid to that key in the wallet's
     * script. Which network the path is for is the signing gate's check (`SigningGate`).
     */
    internal fun signingKey(
        inputIndex: Int,
        input: Input,
        master: DeterministicWallet.ExtendedPrivateKey,
        fingerprint: Long,
    ): Either<InputSigningRefusal, PrivateKey> {
        val ours = input.derivationPaths.filterValues { it.masterKeyFingerprint == fingerprint }
        val (publicKey, origin) = when (ours.size) {
            0 -> return Either.Left(InputSigningRefusal.NotThisWallet(inputIndex))
            1 -> ours.entries.single().toPair()
            else -> return Either.Left(InputSigningRefusal.SeveralKeys(inputIndex))
        }
        val keyPath = origin.keyPath
        if (!onWalletBranches(keyPath)) {
            return Either.Left(InputSigningRefusal.OutsideWallet(inputIndex, keyPath.toString(), accountPath.toString()))
        }
        val privateKey = runCatching { master.derivePrivateKey(keyPath).privateKey }.getOrNull()
        val scriptPubKey = PsbtUtils.getInputScriptPubKey(input)
        if (privateKey == null || privateKey.publicKey() != publicKey ||
            scriptPubKey != addressService.createScriptPubKey(publicKey, scriptType)
        ) {
            return Either.Left(InputSigningRefusal.KeyMismatch(inputIndex, keyPath.toString()))
        }
        return Either.Right(privateKey)
    }

    /**
     * Whether [keyPath] is `accountPath/branch/index` with branch 0 (receive) or 1 (change) and an
     * unhardened index, where the wallet keeps its addresses. The index is not bounded: a coin at a
     * deep index is still the wallet's own.
     */
    private fun onWalletBranches(keyPath: KeyPath): Boolean {
        val account = accountPath.path
        val path = keyPath.path
        if (path.size != account.size + 2 || path.subList(0, account.size) != account) return false
        val branch = path[account.size]
        return (branch == 0L || branch == 1L) && !DeterministicWallet.isHardened(path[account.size + 1])
    }
}
