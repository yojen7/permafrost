package io.github.yojen7.permafrost.domain

import android.content.Context
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.signer.InputSigningRefusal
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.app.AppVault
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.signer.PsbtDetails
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.domain.service.bitcoin.AccountExport
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.PaperBackupResult
import io.github.yojen7.permafrost.domain.service.bitcoin.sameEntropy
import io.github.yojen7.permafrost.domain.service.bitcoin.ExportFormat
import io.github.yojen7.permafrost.domain.service.bitcoin.KeyEncodingService
import io.github.yojen7.permafrost.signer.Network
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.WalletKey
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.signer.internal.PsbtAnalyzer
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtUtils
import io.github.yojen7.permafrost.signer.internal.WalletSigningService
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.data.repository.WalletRepository
import io.github.yojen7.permafrost.domain.manager.PassphraseManager
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.manager.WalletAccountManager
import java.util.concurrent.ConcurrentHashMap

/**
 * The key of [state] ([WalletState.key]), open only while [state] is not wiped and is still the
 * wallet [active] answers: another wallet in its place closes it, wiped or not.
 */
internal fun signingKeyOf(state: WalletState, active: () -> WalletState?): WalletKey {
    val key = state.key()
    return object : WalletKey by key {
        override val isOpen: Boolean get() = key.isOpen && active() === state
    }
}

/**
 * Main Wallet Manager for the application.
 * Coordinates between the UI, the open vault session ([Sessions]) and the BitcoinService.
 *
 * Every storage call goes through the open session, taken once per call; there is no notion here
 * of which vault is open. When the session ends, everything this holds in memory goes.
 */
class Wallet(private val sessions: Sessions) : WalletPassphrases {

    private val bitcoinService = BitcoinService()

    private val walletStates = ConcurrentHashMap<String, WalletState>()
    private val walletList = WalletListStore()
    val wallets: ReadState<List<WalletMetadata>> = walletList.wallets

    // Managers for better separation of concerns
    private val passphraseManager = PassphraseManager(sessions, bitcoinService)
    private val accountManager = WalletAccountManager(sessions, walletList)
    private val signingService = WalletSigningService()
    private val keyEncodingService = KeyEncodingService()

    // Repository for wallet CRUD and state management, sharing the in-memory wallet state.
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

    // ==================== Session Management ====================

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

    // ==================== Wallet List Operations ====================

    /**
     * Loads wallet metadata list for display.
     * Fast operation (<10ms) - no decryption needed for metadata.
     * Delegates to WalletRepository.
     */
    suspend fun loadWalletList(): Boolean = walletRepository.loadWalletList()

    /**
     * Refreshes the wallet list using current session.
     */
    suspend fun refreshWallets(): Boolean = loadWalletList()

    // ==================== Wallet Creation (delegated to WalletCreationManager) ====================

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

    // ==================== Wallet Loading ====================


    /**
     * Opens a wallet - loads it into memory for operations.
     * Fast operation (<10ms) - just AES decryption.
     * Delegates to WalletRepository for loading logic.
     */
    suspend fun openWallet(walletId: String, showLoading: Boolean = true): Boolean {
        // Already loaded and active
        if (walletStates.containsKey(walletId) && activeWalletId == walletId) {
            return true
        }

        // Loaded but not active
        if (walletStates.containsKey(walletId)) {
            return setActiveWallet(walletId)
        }

        // Need to load from storage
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

    fun setActiveWallet(walletId: String): Boolean {
        return if (walletStates.containsKey(walletId)) {
            activeWalletId = walletId
            true
        } else {
            false
        }
    }

    /** Gets the active wallet state. */
    fun getActiveWalletState(): WalletState? = walletRepository.getActiveWalletState(activeWalletId)

    // ==================== Wallet Operations ====================

    /** Empties the open vault (Delete wallet, in Settings): its one wallet goes, the vault and its password stay. */
    suspend fun deleteVaultWallet(): Boolean = walletRepository.deleteVaultWallet().also { deleted ->
        if (deleted) activeWalletId = null
    }

    suspend fun renameWallet(walletId: String, newName: String): Boolean =
        walletRepository.renameWallet(walletId, newName)

    // ==================== Account Management (delegated to WalletAccountManager) ====================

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

    /** Get active account number for active wallet. */
    fun getActiveAccountNumber(): Int = accountManager.getActiveAccountNumber(activeWalletId)

    // ==================== Memory Management ====================

    fun unloadWallet(walletId: String) {
        walletRepository.unloadWallet(walletId)
        if (activeWalletId == walletId) activeWalletId = null
    }

    /**
     * Wipe all wallet keys from memory but keep metadata list.
     * Use when navigating away from wallet screens (security).
     * Resets RAM to same state as fresh app launch: returning Home is "done with the wallet".
     * Delegates to WalletRepository.
     */
    fun unloadAllWalletKeys() {
        walletRepository.unloadAllWalletKeys()
        activeWalletId = null
    }

    /**
     * Full session wipe - clears both keys AND metadata.
     * Use for lock/logout/emergency wipe.
     * Delegates to WalletRepository.
     */
    fun unloadAllWallets() {
        walletRepository.unloadAllWallets()
        activeWalletId = null
    }

    // ==================== Bitcoin Operations ====================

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
     * Result of PSBT signing operation.
     */
    sealed class PsbtSigningResult {
        /**
         * Every input is signed.
         * @property signedPsbt The signed PSBT in base64 format
         */
        data class Success(val signedPsbt: String) : PsbtSigningResult()

        /**
         * Nothing is signed.
         * @property error The error type (from WalletSigningService.SigningError)
         * @property message Human-readable error message
         */
        data class Failure(
            val error: WalletSigningService.SigningError,
            val message: String,
            /** The inputs that stopped signing, when the reason is theirs. */
            val refusals: List<InputSigningRefusal> = emptyList(),
        ) : PsbtSigningResult()
    }

    /**
     * The open wallet's key, as the signing core takes it. The review of a PSBT and its signing
     * are given the same one: it is closed once this wallet's keys are wiped (the session ended, a
     * lock) or another wallet or account was opened in its place, and a closed key signs nothing.
     * With no wallet open, a key that was never open.
     */
    fun signingKey(): WalletKey {
        val state = getActiveWalletState() ?: return NoWalletKey
        return signingKeyOf(state, ::getActiveWalletState)
    }

    /** The key when no wallet is open: nothing is derived from it, and nothing is signed. */
    private object NoWalletKey : WalletKey {
        override val network = Network.MAINNET
        override val accountPath = KeyPath(DerivationPaths.NATIVE_SEGWIT)
        override fun <T> withMaster(use: (DeterministicWallet.ExtendedPrivateKey) -> T): T? = null
        override val isOpen = false
    }

    /**
     * Signs every input of [psbtString] with the wallet whose key is [key], the one its review
     * was given ([signingKey]), or none.
     *
     * Each input must be a coin of the wallet, and the PSBT must pass every gate of
     * `SigningGate`: no silent-payment fields, not shaped like a message-signing request, native
     * segwit inputs only, keys of this network, no output passed off as this wallet's, and the
     * previous transaction of every input when there are several. Otherwise nothing is signed and
     * the reason is returned. There is no override. A key that is no longer open is refused too:
     * the wallet that reviewed the PSBT is not there to sign it.
     */
    fun signPsbt(psbtString: String, key: WalletKey): PsbtSigningResult {
        return when (val result = signingService.signSingleSig(psbtString, key)) {
            is WalletSigningService.SigningResult.Success -> PsbtSigningResult.Success(result.signedPsbt)
            is WalletSigningService.SigningResult.Failure ->
                PsbtSigningResult.Failure(result.error, result.message, result.refusals)
        }
    }

    /**
     * Why the wallet whose key is [key] won't sign [psbtString], for the review to show before
     * Sign is pressed; null when it signs every input. It is the gate [signPsbt] applies
     * (`SigningGate`), asked with the same key, so the review and the signer can't disagree.
     */
    fun signingRefusal(psbtString: String, key: WalletKey): SigningRefusal? =
        signingService.signingRefusal(psbtString, key)

    fun getPsbtDetails(psbtString: String, key: WalletKey): PsbtDetails? =
        PsbtAnalyzer.getPsbtDetails(psbtString, key.network == Network.TESTNET)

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

    /**
     * Which outputs of [psbtString] pay the wallet whose key is [key], in output order, as the
     * review shows them ([PsbtOutputClassifier.classify]). Worked out from the key and the signing
     * scope that [signingRefusal]'s gate is given, so the review and the gate check the outputs
     * against one account key, with one scan. Null when the key is wiped or the PSBT can't be
     * read; the gate refuses it then too.
     */
    fun classifyPsbtOutputs(psbtString: String, key: WalletKey): List<PsbtOutputOwnership>? {
        val psbt = PsbtUtils.parsePsbt(psbtString) ?: return null
        return PsbtOutputClassifier.classify(psbt, key, WalletSigningService.singleSigScope(key.accountPath.toString()))
    }

    // ==================== Wallet Info ====================

    fun getActiveWalletName(): String {
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.name
        
        // Not loaded: the stored metadata
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.name ?: "No Wallet"
    }

    fun getActiveWalletDerivationPath(): String {
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath

        // Not loaded: the stored metadata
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
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.fingerprint
        
        // Not loaded: the stored metadata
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
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath
        
        // Not loaded: the stored metadata
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.derivationPath
    }

    // ==================== Session Seed Management (delegated to PassphraseManager) ====================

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
