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
 * - No passphrase is kept. The screen hands over a way to copy its field ([passphraseChanged]),
 *   which is used once the typing pauses, not for every key; each copy is zeroed here. The rules
 *   are checked on the copy itself. The derivation takes a `String`: one is made per pause in the
 *   typing, for the fingerprint, and only of a passphrase the rules accept; it is dropped as soon
 *   as the fingerprint is shown. An import makes two (with the confirmation), dropped when its
 *   work is done.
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
        if (state.currentStep == 2) showFingerprint(if (state.useBip39Passphrase) null else NO_PASSPHRASE)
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
        showFingerprint(if (use) null else NO_PASSPHRASE)
    }

    /**
     * The passphrase field changed. [read] gives a copy of the field, which is zeroed here; it is
     * called once the typing has paused, on the main thread, and not at all when the typing goes
     * on, the screen goes or the switch goes off first. What the rules say of it is shown then.
     */
    fun passphraseChanged(read: () -> CharArray) {
        // A field emptied as the switch goes off says nothing
        if (!_uiState.value.useBip39Passphrase) return
        _uiState.update { it.copy(errorMessage = "") }
        showFingerprint(read)
    }

    /** The confirmation field changed: what the last attempt was refused for may be fixed now. */
    fun confirmationChanged() {
        _uiState.update { it.copy(errorMessage = "") }
    }

    private var fingerprintJob: Job? = null

    /**
     * Shows the master fingerprint of the words with the passphrase [read] gives, or none for
     * null. [read] is called after a pause in typing; its copy is checked against the rules, and
     * the fingerprint computed off the main thread from the one `String` made of an accepted one.
     * None is shown for a refused passphrase, nor for an empty one while the seed has a passphrase.
     * The fingerprint shown before goes at once, so no fingerprint is ever shown next to a
     * passphrase it does not belong to.
     */
    private fun showFingerprint(read: (() -> CharArray)?) {
        fingerprintJob?.cancel()
        _uiState.update { it.copy(realtimeFingerprint = "") }
        if (read == null) return
        val words = seed.strings()
        fingerprintJob = scope.launch {
            delay(FINGERPRINT_PAUSE_MS)
            val typed = read()
            val passphrase = try {
                val problem = SeedTextRules.passphraseProblem(typed)
                _uiState.update { it.copy(passphraseProblem = problem) }
                if (problem != null || (typed.isEmpty() && _uiState.value.useBip39Passphrase)) return@launch
                String(typed)
            } finally {
                typed.fill('\u0000')
            }
            val fingerprint = withContext(Dispatchers.Default) { fingerprintOf(words, passphrase) }
            _uiState.update { it.copy(realtimeFingerprint = fingerprint?.uppercase(Locale.US) ?: "") }
        }
    }

    /**
     * Imports the wallet. [passphrase] and [confirmation] give copies of the fields, zeroed here.
     * They are called only once nothing else stops the import first: not for a second tap while
     * one runs, nor for an invalid seed, nor when the seed has no passphrase.
     */
    fun importWallet(passphrase: () -> CharArray, confirmation: () -> CharArray) {
        val state = _uiState.value
        if (state.isImportingWallet) return

        // Validate mnemonic
        if (!state.isMnemonicValid) {
            _uiState.update { it.copy(errorMessage = "Invalid mnemonic phrase") }
            return
        }

        val use = state.useBip39Passphrase
        val typed = if (use) text(passphrase) else ""
        val again = if (use) text(confirmation) else ""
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

    /** The String the passphrase rules and the derivation take, of the copy [read] gives, zeroed here. */
    private fun text(read: () -> CharArray): String {
        val chars = read()
        return String(chars).also { chars.fill('\u0000') }
    }

    /** The screen is gone: zeroes the words and stops the fingerprint and the import's follow-up. */
    fun close() {
        if (lazyScope.isInitialized()) scope.cancel()
        seed.wipe()
    }

    private companion object {
        /** How long typing must pause before the fingerprint is computed. */
        const val FINGERPRINT_PAUSE_MS = 150L

        /** The passphrase of a seed without one. */
        val NO_PASSPHRASE: () -> CharArray = { CharArray(0) }
    }
}
