package io.github.yojen7.permafrost.signer.internal

import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.signer.WalletConstants
import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.psbt.Input
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.utils.Either

/**
 * What a single-sig wallet signs: its own coins, each paid to one key at `account/0/i` or
 * `account/1/i` below [accountPath], as P2WPKH.
 *
 * Only an input's `PSBT_IN_BIP32_DERIVATION` entries (BIP-174) say which key it needs. Nothing is
 * guessed: no sweep of other purposes or accounts, and no address search for an input that names no
 * key. One seed can hold several wallets and be a key of a multisig elsewhere, so a key being the
 * seed's does not make an input the open wallet's.
 */
internal class SingleSigSigningScope(private val accountPath: KeyPath) {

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
     * [WalletConstants.SINGLE_SIG_ADDRESS_GAP] receive and change addresses of [account].
     */
    internal fun place(scripts: Set<ByteVector>, account: SingleSigAccount): Map<ByteVector, AddressCheckResult> =
        findScripts(scripts, account.accountKey)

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
        // On the wallet's branches; the index is unhardened but not bounded: a coin at a deep index is still the wallet's own.
        if (addressPath(keyPath.path, accountPath.path) == null) {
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
                scriptPubKey != p2wpkhScript(publicKey)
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
}

/**
 * Finds each of [scripts] among the output scripts of the wallet's first [scanRange] receive
 * and change addresses, comparing bytes, in one pass that stops once all are found.
 *
 * Ownership is asked of scripts only. The app has no way to ask it of an address as text, and
 * none is to come back: the tests' own helper (`checkAddressBelongsToWallet`, in the test
 * sources) decodes the address to its script and calls this.
 */
internal fun findScripts(
    scripts: Set<ByteVector>,
    accountPublicKey: DeterministicWallet.ExtendedPublicKey,
    scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP
): Map<ByteVector, AddressCheckResult> {
    val found = HashMap<ByteVector, AddressCheckResult>()
    if (scripts.isEmpty()) return found
    for (changeIndex in 0L..1L) {
        val branch = runCatching { accountPublicKey.derivePublicKey(changeIndex) }.getOrNull() ?: continue
        for (index in 0 until scanRange) {
            // Derivation fails for about one index in 2^127; such an index has no script
            val script = runCatching {
                p2wpkhScript(branch.derivePublicKey(index.toLong()).publicKey)
            }.getOrNull() ?: continue
            if (script in scripts && script !in found) {
                found[script] = AddressCheckResult(
                    belongs = true,
                    derivationPath = "${accountPublicKey.path}/$changeIndex/$index",
                    index = index,
                    isChange = changeIndex == 1L
                )
                if (found.size == scripts.size) return found
            }
        }
    }
    return found
}

internal data class AddressCheckResult(
    val belongs: Boolean,
    val derivationPath: String?,
    val index: Int?,
    val isChange: Boolean?
)
