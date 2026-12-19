package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.WalletKey

/**
 * [master] as the signing core is handed a wallet's key, for a test that has no wallet state: it
 * is never wiped and always open. The account path is the network's first account; a test that
 * signs for another gives the gate its own scope.
 */
internal fun walletKey(master: DeterministicWallet.ExtendedPrivateKey, isTestnet: Boolean = false): WalletKey =
    object : WalletKey {
        override val network = if (isTestnet) Network.TESTNET else Network.MAINNET
        override val accountPath = KeyPath(if (isTestnet) "m/84'/1'/0'" else "m/84'/0'/0'")
        override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? = use(master)
        override val isOpen = true
    }

/** What the wallet at [accountPath] signs, as `Signer` works it out from a key's account path. */
internal fun singleSigScope(accountPath: String): SingleSigSigningScope = Signer.scopeOf(KeyPath(accountPath))

internal fun ByteVector.isZeroed() = size() > 0 && toByteArray().all { it == 0.toByte() }

/** [signer] (bitcoin-kmp's by default), with every signature it hands back kept in [made]. */
internal fun recording(
    made: MutableList<ByteVector>,
    signer: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
): (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index ->
    signer(unsigned, key, index).also { result -> result.right?.let { made += it.sig } }
}
