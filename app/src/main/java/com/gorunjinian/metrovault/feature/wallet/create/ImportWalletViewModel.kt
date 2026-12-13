package com.gorunjinian.metrovault.feature.wallet.create

import android.app.Application
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.domain.manager.WalletCreationManager
import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The import wizard: the options, the seed words, the passphrase. A plain class, owned by the
 * import screen, which calls [close] when it leaves the stack.
 *
 * Secrets:
 * - The seed words are in [seed], as `CharArray`s, zeroed on Back from the words, after an import
 *   and on [close]. The validation and the derivation take `String`s: they get the wordlist's own
 *   ([SeedWords.strings]), so no copy of a word is made.
 * - No passphrase is kept. The screen hands over copies of its fields; each is zeroed here before
 *   the call returns. The rules and the derivation take a `String`: one is made per change of the
 *   passphrase field (for the rule check and the fingerprint) and two per import (with the
 *   confirmation), each dropped when its work is done.
 *
 * Everything started here runs in this object's own scope, which [close] cancels: an import that
 * ends after the screen has gone (the app was left, and the session ended) calls nothing.
 *
 * @param fingerprintOf the master fingerprint of the words and a passphrase, or null
 * @param create creates the wallet (the words, the account-0 path of the network, the passphrase,
 *   the account number), and on success reloads the wallet list
 * @param scope where the fingerprint and the import run, on the main thread; made on first use
 */
class ImportWalletViewModel internal constructor(
    private val fingerprintOf: (List<String>, String) -> String?,
    private val create: suspend (List<String>, String, String, Int) -> WalletCreationResult,
    scope: Lazy<CoroutineScope>,
) {
    constructor(application: Application) : this(lazy { Wallet.getInstance(application.applicationContext) })

    // The wallet is looked up on first use: the steps before the passphrase need none
    private constructor(wallet: Lazy<Wallet>) : this(
        fingerprintOf = { words, passphrase -> wallet.value.calculateFingerprint(words, passphrase) },
        create = { words, path, passphrase, account ->
            wallet.value.createWallet(WalletCreationManager.IMPORTED_WALLET_NAME, words, path, passphrase, account)
                .also { if (it is WalletCreationResult.Success) wallet.value.refreshWallets() }
        },
        scope = lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) },
    )

    private val lazyScope = scope
    private val scope by scope

    /** The wallet was imported and the wallet list reloaded. Not called after [close]. */
    var onImported: () -> Unit = {}

    /** Back on the first step: the wizard is left. */
    var onLeave: () -> Unit = {}

    /** The seed words; the screen's keyboard types into it. */
    val seed = SeedWords(12, ::seedChanged)

    // ========== UI State ==========

    data class UiState(
        // Current step (1-3)
        val currentStep: Int = 1,

        // Step 1: Configuration
        val expectedWordCount: Int = 12,
        val accountNumber: Int = 0,
        val isTestnet: Boolean = false,

        // Step 2: the words as they are now ([seed]'s own arrays), and how many letters of the next
        val mnemonicWords: List<CharArray> = emptyList(),
        val typedLength: Int = 0,
        /** All the words are in and they form a valid seed (English wordlist, checksum). */
        val isMnemonicValid: Boolean = false,

        // Step 3: Passphrase
        val useBip39Passphrase: Boolean = false,
        /** Why the passphrase as typed so far breaks the rules ([SeedTextRules]), or null. */
        val passphraseProblem: String? = null,
        /** In upper case; empty until it is computed, and while the passphrase to use is empty. */
        val realtimeFingerprint: String = "",

        // Common
        val errorMessage: String = "",
        val isImportingWallet: Boolean = false
    ) {
        val isMnemonicComplete: Boolean get() = mnemonicWords.size == expectedWordCount
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // ========== Step Navigation ==========

    /** To the next step; from the words, only once they form a valid seed. */
    fun goToNextStep() {
        val state = _uiState.value
        if (state.currentStep >= 3 || (state.currentStep == 2 && !state.isMnemonicValid)) return
        _uiState.update { it.copy(currentStep = state.currentStep + 1) }
        // The passphrase step opens with the fingerprint of the words alone
        if (state.currentStep == 2) showFingerprint(if (state.useBip39Passphrase) null else "")
    }

    /**
     * Back a step, or out of the wizard from the first. Going back from the words drops them;
     * going back from the passphrase keeps them. Nothing moves while an import runs.
     */
    fun goToPreviousStep() {
        val state = _uiState.value
        if (state.isImportingWallet) return
        when (state.currentStep) {
            1 -> onLeave()
            2 -> {
                _uiState.update { it.copy(currentStep = 1) }
                seed.wipe()
            }
            else -> {
                fingerprintJob?.cancel()
                _uiState.update { it.copy(currentStep = 2, errorMessage = "", realtimeFingerprint = "") }
            }
        }
    }

    // ========== Step 1: Configuration ==========

    fun setWordCount(count: Int) {
        _uiState.update { it.copy(expectedWordCount = count) }
        seed.expected = count
    }

    fun setAccountNumber(accountNumber: Int) {
        _uiState.update { it.copy(accountNumber = accountNumber) }
    }

    /** Toggles testnet mode: the wallet is BIP-84 on testnet (coin type 1') or mainnet. */
    fun setTestnetMode(enabled: Boolean) {
        _uiState.update { it.copy(isTestnet = enabled) }
    }

    // ========== Step 2: Mnemonic Input ==========

    /** Takes [word], a word of the wordlist, as the next seed word. */
    fun addWord(word: String) = seed.add(word)

    // After every change of the words: an invalid seed is said as soon as the last word is in, and
    // no longer the moment a word is taken out
    private fun seedChanged() {
        val valid = seed.isComplete && isValidBip39Mnemonic(seed.strings())
        _uiState.update {
            it.copy(mnemonicWords = seed.words.toList(), typedLength = seed.typedLength, isMnemonicValid = valid)
        }
    }

    // ========== Step 3: Passphrase ==========

    /** Whatever the import refused, the switch is an answer to it: the error goes. */
    fun setUseBip39Passphrase(use: Boolean) {
        _uiState.update { it.copy(useBip39Passphrase = use, passphraseProblem = null, errorMessage = "") }
        // Without a passphrase, the fingerprint of the words alone; with one, none until it is typed
        showFingerprint(if (use) null else "")
    }

    /** The passphrase field changed to [typed], a copy that is zeroed here. */
    fun passphraseChanged(typed: CharArray) {
        val passphrase = String(typed)
        typed.fill('\u0000')
        // A field emptied as the switch goes off says nothing
        if (!_uiState.value.useBip39Passphrase) return
        _uiState.update { it.copy(passphraseProblem = SeedTextRules.passphraseProblem(passphrase), errorMessage = "") }
        showFingerprint(passphrase.ifEmpty { null })
    }

    /** The confirmation field changed: what the last attempt was refused for may be fixed now. */
    fun confirmationChanged() {
        _uiState.update { it.copy(errorMessage = "") }
    }

    private var fingerprintJob: Job? = null

    /**
     * Shows the master fingerprint of the words with [passphrase], or none for null. It is
     * computed off the main thread, after a pause in typing; the one shown before goes at once, so
     * no fingerprint is ever shown next to a passphrase it does not belong to.
     */
    private fun showFingerprint(passphrase: String?) {
        fingerprintJob?.cancel()
        _uiState.update { it.copy(realtimeFingerprint = "") }
        if (passphrase == null) return
        val words = seed.strings()
        fingerprintJob = scope.launch {
            delay(FINGERPRINT_PAUSE_MS)
            val fingerprint = withContext(Dispatchers.Default) { fingerprintOf(words, passphrase) }
            _uiState.update { it.copy(realtimeFingerprint = fingerprint?.uppercase(Locale.US) ?: "") }
        }
    }

    /**
     * Imports the wallet. [passphrase] and [confirmation] are copies of the fields, zeroed here;
     * they are not read when the seed has no passphrase.
     */
    fun importWallet(passphrase: CharArray, confirmation: CharArray) {
        val state = _uiState.value
        val use = state.useBip39Passphrase
        val typed = if (use) String(passphrase) else ""
        val again = if (use) String(confirmation) else ""
        passphrase.fill('\u0000')
        confirmation.fill('\u0000')
        if (state.isImportingWallet) return

        // Validate mnemonic
        if (!state.isMnemonicValid) {
            _uiState.update { it.copy(errorMessage = "Invalid mnemonic phrase") }
            return
        }

        val passphraseError = validateBip39Passphrase(use, typed, again)
        if (passphraseError != null) {
            _uiState.update { it.copy(errorMessage = passphraseError) }
            return
        }

        _uiState.update { it.copy(errorMessage = "", isImportingWallet = true) }
        val words = seed.strings()

        scope.launch {
            val result = create(words, DerivationPaths.forNetwork(state.isTestnet), typed, state.accountNumber)
            // The screen has gone meanwhile: nothing more is shown, and nothing moves
            ensureActive()
            _uiState.update { it.copy(isImportingWallet = false) }
            when (result) {
                is WalletCreationResult.Success -> {
                    seed.wipe()
                    onImported()
                }
                is WalletCreationResult.Error -> {
                    _uiState.update { it.copy(errorMessage = result.reason.message) }
                }
            }
        }
    }

    /** The screen is gone: zeroes the words and stops the fingerprint and the import's follow-up. */
    fun close() {
        if (lazyScope.isInitialized()) scope.cancel()
        seed.wipe()
    }

    private companion object {
        /** How long typing must pause before the fingerprint is computed. */
        const val FINGERPRINT_PAUSE_MS = 150L
    }
}
