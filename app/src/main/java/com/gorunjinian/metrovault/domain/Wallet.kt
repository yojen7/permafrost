package com.gorunjinian.metrovault.domain

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Stable
import com.gorunjinian.metrovault.core.logging.AppLog
import com.gorunjinian.metrovault.data.model.AddressFormat
import com.gorunjinian.metrovault.data.model.InputSigningRefusal
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.vaultovich.ScriptType
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletState
import com.gorunjinian.metrovault.core.storage.SecureStorage
import com.gorunjinian.metrovault.core.crypto.SessionKeyManager
import com.gorunjinian.metrovault.data.model.PsbtDetails
import com.gorunjinian.metrovault.data.model.PsbtOutputOwnership
import com.gorunjinian.metrovault.domain.service.bitcoin.AddressCheckResult
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.domain.service.bitcoin.KeyEncodingService
import com.gorunjinian.metrovault.domain.service.psbt.MessageSigningShape
import com.gorunjinian.metrovault.domain.service.psbt.PsbtOutputClassifier
import com.gorunjinian.metrovault.domain.service.psbt.PsbtUtils
import com.gorunjinian.metrovault.domain.service.psbt.SilentPaymentFieldGate
import com.gorunjinian.metrovault.domain.service.bitcoin.WalletSigningService
import com.gorunjinian.metrovault.data.repository.WalletListStore
import com.gorunjinian.metrovault.data.repository.WalletRepository
import com.gorunjinian.metrovault.domain.manager.PassphraseManager
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.manager.WalletAccountManager
import com.gorunjinian.metrovault.domain.manager.WalletSessionManager
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.vaultovich.KeyPath
import com.gorunjinian.vaultovich.OutputOwnership
import com.gorunjinian.vaultovich.Psbt
import com.gorunjinian.vaultovich.SingleSigAccount
import com.gorunjinian.vaultovich.verifyOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Main Wallet Manager for the application.
 * Coordinates between the UI, SecureStorage, and the BitcoinService.
 *
 * Simplified architecture:
 * - Session key derived at login (PBKDF2 + HKDF)
 * - All wallet operations use session key (<5ms each)
 * - No repeated PBKDF2 during session
 * 
 * Marked as @Stable for Compose: although this class contains mutable internal state,
 * it's a singleton whose identity doesn't change, so Compose shouldn't recompose just
 * because this instance is passed as a parameter.
 */
@Stable
class   Wallet(context: Context) : WalletPassphrases {

    private val secureStorage = SecureStorage(context)
    private val bitcoinService = BitcoinService()
    private val sessionKeyManager = SessionKeyManager.getInstance()

    private val walletStates = ConcurrentHashMap<String, WalletState>()
    private val walletList = WalletListStore()
    val wallets: StateFlow<List<WalletMetadata>> = walletList.wallets

    // Managers for better separation of concerns
    private val passphraseManager = PassphraseManager(secureStorage, bitcoinService)
    private val sessionManager = WalletSessionManager(secureStorage, passphraseManager)
    private val accountManager = WalletAccountManager(secureStorage, walletList)
    private val signingService = WalletSigningService(bitcoinService)
    private val keyEncodingService = KeyEncodingService()

    // Repository for wallet CRUD and state management, sharing the in-memory wallet state.
    // isDecoyMode is passed as a lambda since it's dynamic (depends on session state)
    private val walletRepository = WalletRepository(
        secureStorage = secureStorage,
        bitcoinService = bitcoinService,
        passphraseManager = passphraseManager,
        walletStates = walletStates,
        walletList = walletList,
        getIsDecoyMode = { isDecoyMode }
    )
    private val creationManager = WalletCreationManager(
        secureStorage, bitcoinService, passphraseManager, sessionKeyManager, walletList
    )

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private var activeWalletId: String? = null

    // isDecoyMode now delegated to sessionManager
    var isDecoyMode: Boolean
        get() = sessionManager.isDecoyMode
        private set(_) { /* no-op, managed by sessionManager */ }

    companion object {
        private const val TAG = "Wallet"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: Wallet? = null

        fun getInstance(context: Context): Wallet {
            return instance ?: synchronized(this) {
                instance ?: Wallet(context.applicationContext).also { instance = it }
            }
        }
    }

    // ==================== Session Management ====================

    /**
     * Sets the session after successful login.
     * Called by the login screen after SecureStorage.verifyPassword() succeeds.
     * Runs migration silently on background thread if needed.
     */
    suspend fun setSession(isDecoy: Boolean) {
        sessionManager.setSession(isDecoy)
    }

    /**
     * Clears the session and all sensitive data.
     */
    fun clearSession() {
        sessionManager.clearSession { unloadAllWallets() }
    }

    /** Emergency wipe - clears all sensitive data immediately. */
    fun emergencyWipe() {
        sessionManager.emergencyWipe { clearSession() }
    }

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
     * A new mnemonic from system randomness, for the throwaway wallet a duress unlock creates
     * (`AuthViewModel`) and nothing else: Permafrost makes no wallet seed for the user, who brings
     * one made elsewhere.
     */
    fun generateMnemonic(wordCount: Int): List<String> = bitcoinService.generateMnemonic(wordCount)

    /**
     * Creates a wallet from mnemonic in the current vault. See [WalletCreationManager.createWallet]
     * for the security model around the stored seed and the passphrase.
     *
     * @param savePassphraseLocally If false (the default, as in both wizards), only base seed
     *        (without passphrase) is saved, and hasPassphrase is set to require re-entry on open
     */
    suspend fun createWallet(
        name: String,
        mnemonic: List<String>,
        derivationPath: String,
        passphrase: String = "",
        savePassphraseLocally: Boolean = false,
        accountNumber: Int = 0
    ): WalletCreationResult = creationManager.createWallet(
        name, mnemonic, derivationPath, passphrase, savePassphraseLocally, accountNumber, isDecoyMode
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
            AppLog.d(TAG) { "Active wallet set" }
            true
        } else {
            AppLog.w(TAG) { "Cannot set active: wallet not loaded" }
            false
        }
    }

    /** Gets the active wallet state. */
    fun getActiveWalletState(): WalletState? = walletRepository.getActiveWalletState(activeWalletId)

    // ==================== Wallet Operations ====================

    suspend fun deleteWallet(walletId: String): Boolean = walletRepository.deleteWallet(walletId)

    suspend fun renameWallet(walletId: String, newName: String): Boolean =
        walletRepository.renameWallet(walletId, newName)

    fun swapWallets(index1: Int, index2: Int) = walletRepository.swapWallets(index1, index2)

    suspend fun saveWalletListOrder(): Boolean = walletRepository.saveWalletListOrder()

    // ==================== Account Management (delegated to WalletAccountManager) ====================

    /** Add a new account number to a wallet. Returns false if already exists. */
    suspend fun addAccountToWallet(walletId: String, accountNumber: Int): Boolean =
        accountManager.addAccount(walletId, accountNumber, isDecoyMode)

    /**
     * Remove an account from a wallet.
     * Returns false if: account doesn't exist, is currently active, or is the last account.
     */
    suspend fun removeAccountFromWallet(walletId: String, accountNumber: Int): Boolean =
        accountManager.removeAccount(walletId, accountNumber, isDecoyMode)

    /**
     * Move a persisted single-seed wallet to [format] (any of the single-sig BIP purposes) on the
     * given network, without re-importing the seed. Pass the current format to change only the
     * network, or the current network to change only the format. The master key, fingerprint,
     * seed, accounts list and custom account names are all preserved; only `derivationPath`
     * (rewritten under the new purpose and coin type at the current active account) changes. The
     * wallet is then unloaded and reloaded so `WalletState` rebuilds against the new path.
     *
     * Rejects missing-metadata calls. A call that changes nothing returns `true` without touching
     * storage.
     */
    suspend fun changeDerivation(walletId: String, format: AddressFormat, testnet: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val metadata = secureStorage.loadWalletMetadata(walletId, isDecoyMode)
                ?: return@withContext false
            val newPath = DerivationPaths.withAccountNumber(
                DerivationPaths.baseForFormat(format, testnet),
                metadata.activeAccountNumber
            )
            if (newPath == metadata.getActiveDerivationPath()) return@withContext true
            persistAndReload(metadata.copy(derivationPath = newPath))
        }

    /**
     * Persist [updated] metadata (whose `derivationPath` has been rewritten), publish the new list,
     * and reload the wallet so its `WalletState` is rebuilt against the new path. Returns the
     * reload result; `false` if the metadata write failed.
     */
    private suspend fun persistAndReload(updated: WalletMetadata): Boolean {
        if (!secureStorage.updateWalletMetadata(updated, isDecoyMode)) return false
        walletList.replace(updated)
        unloadWallet(updated.id)
        return openWallet(updated.id)
    }

    /** Switch active account. Reloads wallet with new derivation path. */
    suspend fun switchActiveAccount(walletId: String, accountNumber: Int): Boolean =
        accountManager.switchAccount(
            walletId, accountNumber, isDecoyMode,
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
        accountManager.renameAccount(walletId, accountNumber, newName, isDecoyMode)

    /** Addresses-screen start indices (receive, change) for the active wallet's active account. */
    fun getAddressStartIndices(): Pair<Int, Int> = accountManager.getAddressStartIndices(activeWalletId)

    /**
     * Persist Addresses-screen start indices for the active wallet's active account.
     * Returns false when no wallet is open or the metadata can't be saved; the screen then keeps
     * the values for the current visit only.
     */
    suspend fun setAddressStartIndices(receiveStart: Int, changeStart: Int): Boolean {
        val walletId = activeWalletId ?: return false
        return accountManager.setAddressStartIndices(
            walletId, getActiveAccountNumber(), receiveStart, changeStart, isDecoyMode
        )
    }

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

    /** Check if the active wallet is a testnet wallet */
    fun isActiveWalletTestnet(): Boolean {
        if (activeWalletId == null) return false
        return DerivationPaths.isTestnet(getActiveWalletDerivationPath())
    }

    /**
     * Result of PSBT signing operation.
     */
    sealed class PsbtSigningResult {
        /**
         * Signing succeeded.
         * @property signedPsbt The signed PSBT in base64 format
         * @property alternativePathsUsed List of alternative derivation paths used (for diagnostics)
         * @property usedAddressLookupFallback true if Stage 3 (script-derivation address
         *   lookup) fired for any input. When true, the incoming PSBT did not declare
         *   the input via PSBT_IN_BIP32_DERIVATION with a matching fingerprint and
         *   MetroVault matched it by deriving addresses from the seed. UI should
         *   surface a non-blocking warning to the user.
         * @property addressLookupInputIndices The input indices that were signed via
         *   Stage 3 fallback. Empty when `usedAddressLookupFallback` is false.
         */
        data class Success(
            val signedPsbt: String,
            val alternativePathsUsed: List<String> = emptyList(),
            val usedAddressLookupFallback: Boolean = false,
            val addressLookupInputIndices: List<Int> = emptyList(),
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
     * labeled as one or not: Permafrost signs no messages. The wallet signs only with the keys of
     * its own account ([WalletSigningService.signSingleSig]); an input that needs another script,
     * such as a multisig one, is refused.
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

        if (activeWalletId?.let { secureStorage.loadWalletMetadata(it, isDecoyMode) } == null) {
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
                    alternativePathsUsed = result.alternativePathsUsed,
                    usedAddressLookupFallback = result.usedAddressLookupFallback,
                    addressLookupInputIndices = result.addressLookupInputIndices,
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
        val metadata = activeWalletId?.let { secureStorage.loadWalletMetadata(it, isDecoyMode) }
        return metadata?.name ?: "No Wallet"
    }

    fun getActiveWalletDerivationPath(): String {
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath

        // Not loaded: the stored metadata
        val metadata = activeWalletId?.let { secureStorage.loadWalletMetadata(it, isDecoyMode) }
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
        val metadata = activeWalletId?.let { secureStorage.loadWalletMetadata(it, isDecoyMode) }
        return metadata?.masterFingerprint
    }

    fun getActiveWalletId(): String? = activeWalletId

    fun getActiveDerivationPath(): String? {
        // Try wallet state first, then fall back to the stored metadata
        val state = getActiveWalletState()
        if (state != null) return state.derivationPath
        
        // Not loaded: the stored metadata
        val metadata = activeWalletId?.let { secureStorage.loadWalletMetadata(it, isDecoyMode) }
        return metadata?.derivationPath
    }

    fun getActiveMnemonic(): List<String>? {
        return try {
            val state = getActiveWalletState() ?: return null
            val mnemonic = state.getMnemonic() ?: return null
            mnemonic.asString().split(" ")
        } catch (_: Exception) {
            AppLog.e(TAG) { "Failed to retrieve mnemonic" }
            null
        }
    }

    // ==================== Session Seed Management (delegated to PassphraseManager) ====================

    /**
     * Checks if a single-sig wallet needs passphrase re-entry: there is no session seed, and
     * either hasPassphrase=true or the stored seed lacks the passphrase.
     */
    override fun needsPassphraseInput(walletId: String): Boolean =
        passphraseManager.needsPassphraseInput(walletId, isDecoyMode)

    /**
     * Sets the session seed for a wallet by computing it from the entered passphrase.
     * Used when user re-enters passphrase after app restart, or adds one via the Passphrase
     * shortcut. A wallet already in memory still holds keys from its previous seed, so it is
     * unloaded and the next [openWallet] derives from the new one.
     */
    override suspend fun setSessionPassphrase(walletId: String, passphrase: String) {
        passphraseManager.setWalletPassphrase(walletId, passphrase, isDecoyMode)
        unloadWallet(walletId)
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
        passphraseManager.getMnemonicForWallet(walletId, isDecoyMode)

    private fun getScriptType(path: String): ScriptType = DerivationPaths.getScriptType(path)
}
