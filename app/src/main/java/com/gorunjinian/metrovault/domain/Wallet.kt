package com.gorunjinian.metrovault.domain

import android.content.Context
import androidx.compose.runtime.Stable
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletState
import com.gorunjinian.metrovault.app.AppVault
import com.gorunjinian.metrovault.core.storage.ChangeResult
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressCheckResult
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.domain.service.bitcoin.KeyEncodingService
import com.gorunjinian.metrovault.domain.service.psbt.MessageSigningShape
import com.gorunjinian.metrovault.domain.service.psbt.PsbtAnalyzer
import com.gorunjinian.metrovault.domain.service.psbt.PsbtOutputClassifier
import com.gorunjinian.metrovault.domain.service.psbt.PsbtUtils
import com.gorunjinian.metrovault.domain.service.psbt.SilentPaymentFieldGate
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.data.repository.WalletListStore
import com.gorunjinian.metrovault.data.repository.WalletRepository
import com.gorunjinian.metrovault.domain.manager.PassphraseManager
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.manager.WalletAccountManager
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.OutputOwnership
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.SingleSigAccount
import com.gorunjinian.vaultovich.verifyOutput
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Main Wallet Manager for the application.
 * Coordinates between the UI, the open vault session ([Sessions]) and the BitcoinService.
 *
 * Every storage call goes through the open session, taken once per call; there is no notion here
 * of which vault is open. When the session ends, everything this holds in memory goes.
 *
 * Marked as @Stable for Compose: although this class contains mutable internal state,
 * it's a singleton whose identity doesn't change, so Compose shouldn't recompose just
 * because this instance is passed as a parameter.
 */
@Stable
class Wallet(private val sessions: Sessions) : WalletPassphrases {

    private val bitcoinService = BitcoinService()

    private val walletStates = ConcurrentHashMap<String, WalletState>()
    private val walletList = WalletListStore()
    val wallets: StateFlow<List<WalletMetadata>> = walletList.wallets

    // Managers for better separation of concerns
    private val passphraseManager = PassphraseManager(sessions, bitcoinService)
    private val accountManager = WalletAccountManager(sessions, walletList)
    private val signingService = WalletSigningService(bitcoinService)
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

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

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

    /** Locks: ends the session, which zeroes its keys, and drops everything held in memory. */
    fun clearSession() {
        sessions.close()
    }

    /** Emergency wipe - clears all sensitive data immediately. */
    fun emergencyWipe() {
        passphraseManager.clearAll()
        clearSession()
    }

    /**
     * Whether [password] is the open vault's, checked against the open session only (PBKDF2, on a
     * background thread). Nothing is counted.
     */
    suspend fun checkPassword(password: String): Boolean = withContext(Dispatchers.Default) {
        sessions.current()?.checkPassword(password) == true
    }

    /** Changes the open vault's password; the system credential prompt confirms the new one. */
    suspend fun changePassword(old: String, new: String): ChangeResult = withContext(Dispatchers.IO) {
        sessions.current()?.changePassword(old, new) ?: ChangeResult.Failed
    }

    /** The metadata of [walletId] when it is the open vault's wallet. */
    private fun storedMetadata(walletId: String): WalletMetadata? =
        walletList.find(walletId) ?: sessions.current()?.wallet()?.metadata?.takeIf { it.id == walletId }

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
     * [WalletCreationManager.createWallet] for the security model around the stored seed and the
     * passphrase, which is never saved.
     */
    suspend fun createWallet(
        name: String,
        mnemonic: List<String>,
        derivationPath: String,
        passphrase: String = "",
        accountNumber: Int = 0
    ): WalletCreationResult = creationManager.createWallet(
        name, mnemonic, derivationPath, passphrase, accountNumber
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
            val [success, _] = walletRepository.loadWalletFull(walletId)
            if (success) {
                activeWalletId = walletId
            }
            success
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

    /** Empties the open vault (Delete All Wallets): its one wallet goes, the vault and its password stay. */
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

    /**
     * Rename an account's display name.
     * Pass empty string or default name ("Account N") to remove custom name.
     */
    suspend fun renameAccount(walletId: String, accountNumber: Int, newName: String): Boolean =
        accountManager.renameAccount(walletId, accountNumber, newName)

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
     * while a screen still asks (the session ends, Delete All Wallets): that is no wallet, not a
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
         * Signing succeeded.
         * @property signedPsbt The signed PSBT in base64 format
         */
        data class Success(
            val signedPsbt: String,
            /**
             * Inputs belonging to this wallet that MetroVault declined to sign. Non-empty means
             * the PSBT is only partially signed and the user must be told.
             */
            val refusals: List<InputSigningRefusal> = emptyList(),
        ) : PsbtSigningResult()

        /**
         * Signing failed with a specific error.
         * @property error The error type (from WalletSigningService.SigningError)
         * @property message Human-readable error message
         */
        data class Failure(
            val error: WalletSigningService.SigningError,
            val message: String,
            /** Per-input refusals, when inputs matched this wallet but signing was declined. */
            val refusals: List<InputSigningRefusal> = emptyList(),
        ) : PsbtSigningResult()
    }

    /**
     * Signs [psbtString] with the active wallet.
     *
     * A multi-input segwit v0 PSBT that omits its previous transactions is refused with
     * [InputSigningRefusal.MissingPreviousTransaction], and every signature is withheld. There is
     * no override. Single-input transactions don't need them; see `PsbtSigner.signParsedPsbt`.
     *
     * A PSBT shaped like a BIP-322 message-signing request is refused ([MessageSigningShape]),
     * labeled as one or not: Permafrost signs no messages. A PSBT with an input that isn't native
     * segwit is refused whole ([PsbtAnalyzer.unsupportedInputRefusal]): it can't be sized, and the
     * fee rate isn't guessed. The wallet signs only inputs whose derivation entries name keys of its
     * own account ([WalletSigningService.signSingleSig]); an input that needs another script, such
     * as a multisig one, is refused.
     */
    fun signPsbt(psbtString: String): PsbtSigningResult {
        val parsed = PsbtUtils.parsePsbt(psbtString)
        // Permafrost has no silent payments: a PSBT carrying any of their fields is never signed
        parsed?.let(SilentPaymentFieldGate::refusal)?.let {
            return PsbtSigningResult.Failure(WalletSigningService.SigningError.SILENT_PAYMENT_REJECTED, it)
        }
        if (parsed?.let(MessageSigningShape::matches) == true) {
            return PsbtSigningResult.Failure(WalletSigningService.SigningError.MESSAGE_SIGNING_REQUEST, MessageSigningShape.REFUSAL)
        }
        // Only native segwit inputs can be sized and evaluated; anything else is refused, not guessed
        parsed?.let(PsbtAnalyzer::unsupportedInputRefusal)?.let {
            return PsbtSigningResult.Failure(WalletSigningService.SigningError.UNSUPPORTED_INPUT, it)
        }

        if (activeWalletId?.let(::storedMetadata) == null) {
            return PsbtSigningResult.Failure(
                WalletSigningService.SigningError.NO_ACTIVE_WALLET,
                "No wallet is currently active. Please open a wallet first."
            )
        }
        val state = getActiveWalletState()
            ?: return PsbtSigningResult.Failure(
                WalletSigningService.SigningError.WALLET_NOT_LOADED,
                "Wallet is not loaded. Please open the wallet first."
            )
        val result = signingService.signSingleSig(psbtString, state, isActiveWalletTestnet())

        // Map signing service result to public API result
        return when (result) {
            is WalletSigningService.SigningResult.Success ->
                PsbtSigningResult.Success(
                    signedPsbt = result.signedPsbt,
                    refusals = result.refusals,
                )
            is WalletSigningService.SigningResult.Failure ->
                PsbtSigningResult.Failure(result.error, result.message, result.refusals)
        }
    }

    /**
     * Why the open wallet can't sign [psbtString], for the review to show before Sign is pressed;
     * null when nothing blocks it. These are gates [signPsbt] applies again.
     */
    fun signingBlockedReason(psbtString: String): String? {
        val parsed = PsbtUtils.parsePsbt(psbtString)
        parsed?.let(SilentPaymentFieldGate::refusal)?.let { return it }
        if (parsed?.let(MessageSigningShape::matches) == true) return MessageSigningShape.REFUSAL
        parsed?.let(PsbtAnalyzer::unsupportedInputRefusal)?.let { return it }
        return null
    }

    fun getPsbtDetails(psbtString: String): PsbtDetails? =
        bitcoinService.getPsbtDetails(psbtString, isActiveWalletTestnet())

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

    fun checkAddressBelongsToWallet(address: String): AddressCheckResult? {
        val isTestnet = isActiveWalletTestnet()
        val state = getActiveWalletState() ?: return null
        val accountPublicKey = state.getAccountPublicKey() ?: return null
        val scriptType = getScriptType(state.derivationPath)
        return bitcoinService.checkAddressBelongsToWallet(address, accountPublicKey, scriptType, isTestnet)
    }

    /**
     * Decides which outputs of [psbtString] pay the active wallet; see [PsbtOutputClassifier].
     * [outputAddresses] are the addresses shown for each output, in output order.
     */
    fun classifyPsbtOutputs(psbtString: String, outputAddresses: List<String>): List<PsbtOutputOwnership> {
        val verify = PsbtUtils.parsePsbt(psbtString)?.let { outputOwnershipCheck(it) }
        return PsbtOutputClassifier.classify(outputAddresses, verify, ::checkAddressBelongsToWallet)
    }

    /**
     * vaultovich's `Psbt.verifyOutput` bound to the active wallet's account, resolved in the same
     * order as [checkAddressBelongsToWallet]. Null when there is no account to verify against.
     */
    private fun outputOwnershipCheck(psbt: Psbt): ((Int) -> OutputOwnership)? {
        val state = getActiveWalletState() ?: return null
        val master = state.getMasterPrivateKey() ?: return null
        val accountKey = state.getAccountPublicKey() ?: return null
        val account = runCatching {
            SingleSigAccount(
                masterFingerprint = BitcoinUtils.computeFingerprintLong(master.publicKey),
                accountPath = KeyPath(state.derivationPath),
                accountKey = accountKey,
                scriptType = getScriptType(state.derivationPath),
            )
        }.getOrNull() ?: return null
        return { index -> psbt.verifyOutput(index, account) }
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

    fun getMasterFingerprint(): String? {
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.fingerprint
        
        // Not loaded: the stored metadata
        val metadata = activeWalletId?.let(::storedMetadata)
        return metadata?.masterFingerprint
    }

    fun getActiveWalletId(): String? = activeWalletId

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
     * next [openWallet] derives from the new seed.
     */
    override suspend fun setSessionPassphrase(walletId: String, passphrase: String): String? {
        val refusal = passphraseManager.setWalletPassphrase(walletId, passphrase)
        if (refusal == null) unloadWallet(walletId)
        return refusal
    }

    /**
     * Calculates master fingerprint from mnemonic and passphrase.
     * Used for real-time fingerprint preview in passphrase dialogs.
     */
    override fun calculateFingerprint(mnemonic: List<String>, passphrase: String): String? =
        passphraseManager.calculateFingerprint(mnemonic, passphrase)

    /**
     * Gets the mnemonic for a wallet by ID (for passphrase re-entry dialog).
     */
    override suspend fun getMnemonicForWallet(walletId: String): List<String>? =
        passphraseManager.getMnemonicForWallet(walletId)

    private fun getScriptType(path: String): ScriptType = DerivationPaths.getScriptType(path)
}
