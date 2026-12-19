package io.github.yojen7.permafrost.domain

import android.content.Context
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.app.AppVault
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.domain.service.bitcoin.AccountExport
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
import io.github.yojen7.permafrost.domain.service.bitcoin.sameEntropy
import io.github.yojen7.permafrost.domain.service.bitcoin.ExportFormat
import io.github.yojen7.permafrost.domain.service.bitcoin.KeyEncodingService
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.data.repository.WalletRepository
import io.github.yojen7.permafrost.domain.manager.PassphraseManager
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.manager.WalletAccountManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The wallet the screens use, over the open vault session ([Sessions]). Every storage call goes
 * through the open session, taken once per call; there is no notion here of which vault is open.
 * When the session ends, everything this holds in memory goes.
 */
class Wallet(private val sessions: Sessions) : WalletPassphrases {

    private val bitcoinService = BitcoinService()

    private val walletStates = ConcurrentHashMap<String, WalletState>()
    private val walletList = WalletListStore()
    val wallets: ReadState<List<WalletMetadata>> = walletList.wallets

    private val passphraseManager = PassphraseManager(sessions, bitcoinService)
    private val accountManager = WalletAccountManager(sessions, walletList)
    private val keyEncodingService = KeyEncodingService()

    private val walletRepository = WalletRepository(
        sessions = sessions,
        bitcoinService = bitcoinService,
        passphraseManager = passphraseManager,
        walletStates = walletStates,
        walletList = walletList
    )
    private val creationManager = WalletCreationManager(sessions, bitcoinService, walletList)

    private val _isLoading = State(false)
    val isLoading: ReadState<Boolean> = _isLoading

    @Volatile
    private var activeWalletId: String? = null

    init {
        // However the session ends (a lock, a wipe), nothing of it stays in memory
        sessions.onClose {
            passphraseManager.clearAll()
            unloadAllWallets()
        }
    }

    companion object {
        @Volatile
        private var instance: Wallet? = null

        fun getInstance(context: Context): Wallet {
            return instance ?: synchronized(this) {
                instance ?: Wallet(AppVault.get(context).sessions).also { instance = it }
            }
        }
    }

    /** Drop cached seeds before close can wait for a write. The listener clears any late store. */
    fun emergencyWipe() {
        passphraseManager.clearAll()
        sessions.close()
    }

    /**
     * Whether [password] is the open vault's, checked against the open session only (PBKDF2, on a
     * background thread). Nothing is counted. [password] is zeroed, whatever the outcome.
     */
    suspend fun checkPassword(password: CharArray): Boolean = try {
        withContext(Dispatch.background) { sessions.current()?.checkPassword(password) == true }
    } finally {
        password.fill('\u0000')
    }

    /**
     * Changes the open vault's password; the system credential prompt confirms the new one. Both
     * arrays are zeroed, whatever the outcome.
     */
    suspend fun changePassword(old: CharArray, new: CharArray): ChangeResult = try {
        withContext(Dispatch.background) { sessions.current()?.changePassword(old, new) ?: ChangeResult.Failed }
    } finally {
        old.fill('\u0000')
        new.fill('\u0000')
    }

    /** The metadata of [walletId] when it is the open vault's wallet. */
    private fun storedMetadata(walletId: String): WalletMetadata? =
        walletList.find(walletId) ?: sessions.current()?.metadata()?.takeIf { it.id == walletId }

    suspend fun loadWalletList(): Boolean = walletRepository.loadWalletList()

    suspend fun refreshWallets(): Boolean = loadWalletList()

    /**
     * Creates the wallet of the current vault, which holds one. See
     * [WalletCreationManager.createWallet] for the security model around the stored entropy and the
     * passphrase, which is never saved. [entropy] and [passphrase] are only read; the caller zeroes
     * them.
     */
    suspend fun createWallet(
        name: String,
        entropy: ByteArray,
        derivationPath: String,
        passphrase: CharArray,
        accountNumber: Int = 0
    ): WalletCreationResult = creationManager.createWallet(
        name, entropy, derivationPath, passphrase, accountNumber
    )

    /** Loads [walletId] and makes it the active wallet. */
    suspend fun openWallet(walletId: String, showLoading: Boolean = true): Boolean {
        if (walletStates.containsKey(walletId) && activeWalletId == walletId) {
            return true
        }

        // Loaded again even when a state of it is kept: a wallet made active again is a new state,
        // which wipes the one it replaces, so a signing key taken before is never open again
        if (showLoading) _isLoading.value = true

        return try {
            val result = walletRepository.loadWalletFull(walletId)
            val loaded = result.second
            if (result.first && loaded != null && walletStates[walletId] === loaded && sessions.current()?.isOpen == true) {
                activeWalletId = walletId
                // Re-check in case emergencyWipe ran concurrently after loadWalletFull returned
                if (walletStates[walletId] === loaded && sessions.current()?.isOpen == true) {
                    return true
                }
                activeWalletId = null
            }
            false
        } finally {
            if (showLoading) _isLoading.value = false
        }
    }

    fun getActiveWalletState(): WalletState? = walletRepository.getActiveWalletState(activeWalletId)

    /** Empties the open vault (Delete wallet, in Settings): its one wallet goes, the vault and its password stay. */
    suspend fun deleteVaultWallet(): Boolean = walletRepository.deleteVaultWallet().also { deleted ->
        if (deleted) activeWalletId = null
    }

    suspend fun renameWallet(walletId: String, newName: String): Boolean =
        walletRepository.renameWallet(walletId, newName)

    /** Add a new account number to a wallet. Returns false if already exists. */
    suspend fun addAccountToWallet(walletId: String, accountNumber: Int): Boolean =
        accountManager.addAccount(walletId, accountNumber)

    /**
     * Remove an account from a wallet.
     * Returns false if: account doesn't exist, is currently active, or is the last account.
     */
    suspend fun removeAccountFromWallet(walletId: String, accountNumber: Int): Boolean =
        accountManager.removeAccount(walletId, accountNumber)

    /** Switch active account. Reloads wallet with new derivation path. */
    suspend fun switchActiveAccount(walletId: String, accountNumber: Int): Boolean =
        accountManager.switchAccount(
            walletId, accountNumber,
            onUnloadWallet = { unloadWallet(it) },
            onOpenWallet = { openWallet(it) }
        )

    fun getActiveAccountNumber(): Int = accountManager.getActiveAccountNumber(activeWalletId)

    fun unloadWallet(walletId: String) {
        walletRepository.unloadWallet(walletId)
        if (activeWalletId == walletId) activeWalletId = null
    }

    /** Wipes every wallet's keys and keeps the list: returning Home is "done with the wallet". */
    fun unloadAllWalletKeys() {
        walletRepository.unloadAllWalletKeys()
        activeWalletId = null
    }

    /** Wipes every wallet's keys and the list, as the session ends. */
    fun unloadAllWallets() {
        walletRepository.unloadAllWallets()
        activeWalletId = null
    }

    /**
     * Whether the active wallet is a testnet wallet; false when there is none. The wallet can go
     * while a screen still asks (the session ends, Delete wallet): that is no wallet, not a
     * malformed path.
     */
    fun isActiveWalletTestnet(): Boolean {
        val path = getActiveDerivationPath() ?: return false
        return DerivationPaths.isTestnet(path)
    }

    /**
     * The open wallet's key, as the signing core takes it (`Signer`). The review of a PSBT and its
     * signing are given the same one: it is closed once this wallet's keys are wiped, its session
     * ends or another wallet or account is opened in its place, and a closed key signs nothing.
     * With no wallet open, a key that was never open.
     */
    fun signingKey(): WalletKey {
        // The session before the state: a state read after a lock is a later session's, and closed
        val session = sessions.current() ?: return NoWalletKey
        val state = getActiveWalletState() ?: return NoWalletKey
        val key = state.key()
        return object : WalletKey by key {
            // A session leaves current() before it closes and its listeners wipe the state
            override val isOpen: Boolean
                get() = key.isOpen && sessions.current() === session && getActiveWalletState() === state

            // A closed key lends nothing, so no output is judged against a wallet that has gone
            override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? =
                if (isOpen) key.withMaster(use) else null
        }
    }

    /** The key when no wallet is open: nothing is derived from it, and nothing is signed. */
    private object NoWalletKey : WalletKey {
        override val network = Network.MAINNET
        override val accountPath = KeyPath(DerivationPaths.nativeSegwit())
        override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? = null
        override val isOpen = false
    }

    fun generateAddresses(
        count: Int,
        offset: Int = 0,
        isChange: Boolean = false
    ): List<BitcoinAddress>? {
        val isTestnet = isActiveWalletTestnet()
        val state = getActiveWalletState() ?: return null
        val accountPublicKey = state.getAccountPublicKey() ?: return null
        val scriptType = getScriptType(state.derivationPath)
        return (0 until count).mapNotNull { i ->
            bitcoinService.generateAddress(accountPublicKey, offset + i, isChange, scriptType, isTestnet)
        }
    }

    fun getActiveWalletName(): String {
        val state = getActiveWalletState()
        if (state != null) return state.name
        
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.name ?: "No Wallet"
    }

    fun getActiveWalletDerivationPath(): String {
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath

        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.derivationPath ?: ""
    }

    /**
     * The open account's public descriptor in multipath form: `wpkh()` around the origin-qualified
     * account xpub, with the `<0;1>` step and a wildcard, and its checksum. Permafrost's one export.
     * Built from the account public key already in memory; null when no wallet is open or the key
     * can't be encoded.
     */
    fun getExportDescriptor(): String? {
        val state = getActiveWalletState() ?: return null
        val accountPublicKey = state.getAccountPublicKey() ?: return null
        return runCatching {
            keyEncodingService.getWalletDescriptor(
                state.fingerprint, state.derivationPath, accountPublicKey,
                getScriptType(state.derivationPath), isActiveWalletTestnet()
            )
        }.getOrNull()
    }

    /**
     * The same descriptor as the text of the export QR: a single-part UR in the app's export
     * format ([ExportFormat.DEFAULT]), lower case. Null when no wallet is open or it can't be made.
     */
    fun getExportUr(): String? {
        val state = getActiveWalletState() ?: return null
        val accountPublicKey = state.getAccountPublicKey() ?: return null
        return runCatching {
            AccountExport.ur(ExportFormat.DEFAULT, state.fingerprint.toLong(16), accountPublicKey, isActiveWalletTestnet())
        }.getOrNull()
    }

    fun getMasterFingerprint(): String? {
        val state = getActiveWalletState()
        if (state != null) return state.fingerprint
        
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.masterFingerprint
    }

    fun getActiveWalletId(): String? = activeWalletId

    /**
     * Checks whether [entered] matches the active wallet's stored entropy. Returns
     * [PaperBackupResult.UNAVAILABLE] when no session is open, no wallet is active and loaded,
     * the open session's wallet is not the active one, or the stored entropy cannot be read.
     * The stored copy is zeroed; the caller zeroes [entered].
     */
    fun matchesPaperBackup(entered: ByteArray): PaperBackupResult {
        val session = sessions.current() ?: return PaperBackupResult.UNAVAILABLE
        val walletId = activeWalletId ?: return PaperBackupResult.UNAVAILABLE
        if (getActiveWalletState() == null) return PaperBackupResult.UNAVAILABLE
        if (session.metadata()?.id != walletId) return PaperBackupResult.UNAVAILABLE
        val stored = session.entropy() ?: return PaperBackupResult.UNAVAILABLE
        return try {
            if (!session.isOpen || activeWalletId != walletId) PaperBackupResult.UNAVAILABLE
            else if (sameEntropy(entered, stored)) PaperBackupResult.MATCH
            else PaperBackupResult.MISMATCH
        } finally {
            stored.fill(0)
        }
    }

    fun getActiveDerivationPath(): String? {
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath
        
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.derivationPath
    }

    /** Whether a wallet with a passphrase has none entered this session. */
    override fun needsPassphraseInput(walletId: String): Boolean =
        passphraseManager.needsPassphraseInput(walletId)

    /**
     * Sets the session seed for a wallet from the entered passphrase, when it gives the wallet's
     * master fingerprint; returns why not otherwise, and nothing is kept
     * ([PassphraseManager.setWalletPassphrase]). A wallet already in memory is unloaded, so the
     * next [openWallet] derives from the new seed. [passphrase] is only read; the caller zeroes it.
     */
    override suspend fun setSessionPassphrase(walletId: String, passphrase: CharArray): String? {
        val refusal = passphraseManager.setWalletPassphrase(walletId, passphrase)
        if (refusal == null) unloadWallet(walletId)
        return refusal
    }

    override fun canReadKey(walletId: String): Boolean = passphraseManager.canReadKey(walletId)

    /** The master fingerprint the open vault's wallet [walletId] has with [passphrase], for the preview. */
    override fun passphraseFingerprint(walletId: String, passphrase: CharArray): String? =
        passphraseManager.fingerprint(walletId, passphrase)

    /**
     * The master fingerprint of [entropy] with [passphrase], both only read: the import wizard's
     * preview.
     */
    fun fingerprint(entropy: ByteArray, passphrase: CharArray): String? =
        bitcoinService.fingerprint(entropy, passphrase)

    private fun getScriptType(path: String): ScriptType = DerivationPaths.getScriptType(path)
}
