package io.github.yojen7.permafrost.data.repository

import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.manager.PassphraseManager
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import java.util.concurrent.ConcurrentHashMap

/**
 * The in-memory side of the open vault's wallet: the list the screens show and the loaded keys.
 * Every read and write goes through the open session ([Sessions.current]), taken once per call, so
 * a call that starts in one session can never land in another.
 */
class WalletRepository(
    private val sessions: Sessions,
    private val bitcoinService: BitcoinService,
    private val passphraseManager: PassphraseManager,

    // References to Wallet.kt's shared state
    private val walletStates: ConcurrentHashMap<String, WalletState>,
    private val walletList: WalletListStore
) {

    /** Loads the open vault's wallet list: its one wallet, or none. */
    suspend fun loadWalletList(): Boolean = withContext(Dispatch.background) {
        val session = sessions.current() ?: return@withContext false
        val metadata = session.metadata()
        // A nonempty body that failed to decode must never lead to the empty Home screen.
        if (metadata == null && session.hasWallet()) return@withContext false
        walletList.replaceAll(listOfNotNull(metadata))
        // The session can end while the list is read. Its close comes before the close listeners
        // that empty the list: a list put here after they ran sees it closed here, and goes
        if (!session.isOpen) {
            walletList.clear()
            return@withContext false
        }
        true
    }

    /**
     * Loads a wallet fully into memory: the seed to use (the stored one, or the session seed of a
     * wallet with a passphrase), the wallet derived from it, kept as a [WalletState].
     *
     * @return Pair of (success, loadedState or null)
     */
    suspend fun loadWalletFull(walletId: String): Pair<Boolean, WalletState?> =
        withContext(Dispatch.background) {
            try {
                val session = sessions.current() ?: return@withContext Pair(false, null)
                if (!sessions.markWalletUse(session)) return@withContext Pair(false, null)
                val metadata = session.metadata()?.takeIf { it.id == walletId }
                    ?: return@withContext Pair(false, null)

                // Use active account's derivation path
                val derivationPath = metadata.getActiveDerivationPath()

                // Which BIP39 seed: a wallet with a passphrase opens only from the session seed
                // (the entropy with the passphrase entered this visit); one without, from the
                // stored entropy alone, derived here. Either is a copy, zeroed once the master
                // key is made
                val seed = if (metadata.hasPassphrase) {
                    passphraseManager.sessionSeed(walletId)
                } else {
                    session.entropy()?.let { entropy ->
                        try {
                            Bip39Seed.seed(entropy, CharArray(0))
                        } finally {
                            entropy.fill(0)
                        }
                    }
                } ?: return@withContext Pair(false, null)
                val walletResult = try {
                    bitcoinService.walletFromSeed(seed, derivationPath)
                } finally {
                    seed.fill(0)
                } ?: return@withContext Pair(false, null)

                var handedOver = false
                try {
                    // The seed must be this wallet's: another one would show another wallet's keys
                    // and addresses under this wallet's name
                    if (!walletResult.fingerprint.equals(metadata.masterFingerprint, ignoreCase = true)) {
                        return@withContext Pair(false, null)
                    }
                    if (!session.isOpen) {
                        return@withContext Pair(false, null)
                    }

                    val walletState = WalletState(
                        name = metadata.name,
                        derivationPath = derivationPath,
                        fingerprint = walletResult.fingerprint,
                        master = walletResult.master,
                        accountPublicKey = walletResult.accountPublicKey
                    )

                    walletStates.put(walletId, walletState)?.wipe()
                    handedOver = true
                    // The session can end while the wallet is derived. Its close comes before the close
                    // listeners that empty walletStates: a state kept after they ran sees it closed here,
                    // and goes
                    if (!session.isOpen) {
                        walletStates.remove(walletId, walletState)
                        walletState.wipe()
                        return@withContext Pair(false, null)
                    }
                    Pair(true, walletState)
                } finally {
                    if (!handedOver) walletResult.wipe()
                }
            } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                Pair(false, null)
            }
        }

    /**
     * Gets the current active wallet state.
     * Returns null if no wallet is active.
     */
    fun getActiveWalletState(activeWalletId: String?): WalletState? =
        activeWalletId?.let { walletStates[it] }

    /**
     * Empties the open vault: its wallet's key and metadata go, the vault and its password stay.
     * The wallet leaves memory only once the write has succeeded.
     */
    suspend fun deleteVaultWallet(): Boolean = withContext(Dispatch.background) {
        val session = sessions.current() ?: return@withContext false
        if (!session.deleteWallet()) return@withContext false
        unloadAllWallets()
        passphraseManager.clearAll()
        true
    }

    /**
     * Renames a wallet.
     * Updates both storage and in-memory state.
     */
    suspend fun renameWallet(walletId: String, newName: String): Boolean =
        withContext(Dispatch.background) {
            try {
                val metadata = walletList.find(walletId) ?: return@withContext false

                val updated = metadata.copy(name = newName)
                if (sessions.current()?.updateMetadata(updated) == true) {
                    walletList.replace(updated)
                    walletStates[walletId]?.rename(newName)
                    true
                } else false
            } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                false
            }
        }

    /**
     * Unloads a single wallet from memory.
     * Wipes sensitive data (keys, mnemonic).
     * Clears active wallet if this was the active wallet.
     */
    fun unloadWallet(walletId: String) {
        walletStates.remove(walletId)?.wipe()
    }

    /**
     * Wipes all wallet keys from memory but keeps metadata list.
     * Use when navigating away from wallet screens (security).
     * Resets RAM to same state as fresh app launch.
     */
    fun unloadAllWalletKeys() {
        walletStates.values.forEach { it.wipe() }
        walletStates.clear()
        passphraseManager.clearAll()  // Clear all passphrase-derived seeds
    }

    /**
     * Full session wipe - clears both keys AND metadata.
     * Use for lock/logout/emergency wipe.
     */
    fun unloadAllWallets() {
        walletStates.values.forEach { it.wipe() }
        walletStates.clear()
        walletList.clear()
    }

}
