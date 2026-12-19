package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.domain.bitcoin.carried.SingleSigAccount
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressCheckResult
import io.github.yojen7.permafrost.domain.service.bitcoin.AddressService
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * What a single-sig wallet signs: its own coins, each paid to one key at `account/0/i` or
 * `account/1/i` below [accountPath], in the wallet's script type ([scriptType]).
 *
 * Only an input's `PSBT_IN_BIP32_DERIVATION` entries (BIP-174) say which key it needs. Nothing is
 * guessed: no sweep of other purposes or accounts, and no address search for an input that names no
 * key. One seed can hold several wallets and be a key of a multisig elsewhere, so a key being the
 * seed's does not make an input the open wallet's.
 */
class SingleSigSigningScope(
    private val accountPath: KeyPath,
    private val scriptType: ScriptType,
) {
    private val addressService = AddressService()

    /** The account `Psbt.verifyOutput` checks outputs against; the review and the gate both take it here. */
    internal fun account(master: DeterministicWallet.ExtendedPrivateKey, fingerprint: Long): SingleSigAccount {
        val account = master.derivePrivateKey(accountPath)
        return try {
            SingleSigAccount(fingerprint, accountPath, account.publishExtendedPublicKey())
        } finally {
            account.wipe()
        }
    }

    /**
     * The gap scan of the review and the gate: which of [scripts] are, byte for byte, among the first
     * `WalletConstants.SINGLE_SIG_ADDRESS_GAP` receive and change addresses of [account].
     */
    internal fun place(scripts: Set<ByteVector>, account: SingleSigAccount): Map<ByteVector, AddressCheckResult> =
        addressService.findScripts(scripts, account.accountKey, scriptType)

    /**
     * The input must name exactly one key of this seed, on the wallet's branches, that [master]
     * derives there, and its coin must be paid to that key in the wallet's script. The network is
     * `SigningGate`'s check.
     */
    internal fun signingKey(
        inputIndex: Int,
        input: Input,
        master: DeterministicWallet.ExtendedPrivateKey,
        fingerprint: Long,
        publicKeyOf: (PrivateKey) -> io.github.yojen7.permafrost.btc.PublicKey = { it.publicKey() },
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
        var extended: DeterministicWallet.ExtendedPrivateKey? = null
        var privateKey: PrivateKey? = null
        var transferred = false
        return try {
            extended = master.derivePrivateKey(keyPath)
            privateKey = extended.privateKey
            val scriptPubKey = PsbtUtils.getInputScriptPubKey(input)
            if (publicKeyOf(privateKey!!) != publicKey ||
                scriptPubKey != addressService.createScriptPubKey(publicKey, scriptType)
            ) {
                return Either.Left(InputSigningRefusal.KeyMismatch(inputIndex, keyPath.toString()))
            }
            transferred = true
            Either.Right(privateKey!!)
        } catch (_: IllegalArgumentException) {
            Either.Left(InputSigningRefusal.KeyMismatch(inputIndex, keyPath.toString()))
        } catch (_: io.github.yojen7.permafrost.secp256k1.Secp256k1Exception) {
            Either.Left(InputSigningRefusal.KeyMismatch(inputIndex, keyPath.toString()))
        } finally {
            extended?.wipe()
            if (!transferred) privateKey?.wipe()
        }
    }

    /** The index is unhardened but not bounded: a coin at a deep index is still the wallet's own. */
    private fun onWalletBranches(keyPath: KeyPath): Boolean {
        val account = accountPath.path
        val path = keyPath.path
        if (path.size != account.size + 2 || path.subList(0, account.size) != account) return false
        val branch = path[account.size]
        return (branch == 0L || branch == 1L) && !DeterministicWallet.isHardened(path[account.size + 1])
    }
}
