package io.github.yojen7.permafrost.domain.service.psbt

import io.github.yojen7.permafrost.data.model.InputSigningRefusal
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
     * The wallet's account, as `Psbt.verifyOutput` checks an output against it: its account key,
     * derived from [master] at [accountPath], under the seed's [fingerprint]. The review
     * ([PsbtOutputClassifier.classify]) and the signing gate ([SigningGate]) both take it from here.
     */
    internal fun account(master: DeterministicWallet.ExtendedPrivateKey, fingerprint: Long): SingleSigAccount {
        val account = master.derivePrivateKey(accountPath)
        return try {
            SingleSigAccount(fingerprint, accountPath, account.publishExtendedPublicKey())
        } finally {
            account.wipe()
        }
    }

    /**
     * The gap scan of the review ([PsbtOutputClassifier.classify]) and of the signing gate
     * ([SigningGate]): which of [scripts] are among the first `WalletConstants.SINGLE_SIG_ADDRESS_GAP`
     * receive and change addresses of [account], in the wallet's script type, compared byte for
     * byte, in one pass.
     */
    internal fun place(scripts: Set<ByteVector>, account: SingleSigAccount): Map<ByteVector, AddressCheckResult> =
        addressService.findScripts(scripts, account.accountKey, scriptType)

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
