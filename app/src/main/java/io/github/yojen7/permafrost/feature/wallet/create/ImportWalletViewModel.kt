package io.github.yojen7.permafrost.feature.wallet.create

import android.app.Application
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.core.run.delay
import io.github.yojen7.permafrost.core.run.ensureActive
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationError
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules
import java.util.Locale

/**
 * The import wizard: the options, the seed words, the passphrase. A plain class, owned by the
 * import screen, which calls [close] when it leaves the stack.
 *
 * Secrets, none of them ever a `String`:
 * - The seed words are in [seed], as `CharArray`s, zeroed on Back from the words, after an import
 *   and on [close]. The validation, the fingerprint and the import take the entropy they encode
 *   ([SeedWords.entropy]), a new array each time, zeroed here when its work is done.
 * - No passphrase is kept. The screen hands over a way to copy its field ([passphraseChanged]),
 *   which is used once the typing pauses, not for every key. The rules are checked on the copy
 *   itself, the fingerprint is derived from it, and it is zeroed then. An import copies both
 *   fields: the confirmation is zeroed once compared, the passphrase once the import's work is
 *   done.
 *
 * Everything started here runs in this object's own scope, which [close] cancels: an import that
 * ends after the screen has gone (the app was left, and the session ended) calls nothing.
 *
 * @param fingerprintOf the master fingerprint of an entropy and a passphrase, or null; reads both
 * @param create creates the wallet (the entropy, the account-0 path of the network, the
 *   passphrase, the account number) and adds it to the wallet list; reads the arrays, which are
 *   zeroed here once it returns
 * @param scope where the fingerprint and the import run, on the main thread; made on first use
 */
class ImportWalletViewModel internal constructor(
    private val fingerprintOf: (ByteArray, CharArray) -> String?,
    private val create: suspend (ByteArray, String, CharArray, Int) -> WalletCreationResult,
    scope: Lazy<Scope>,
) {
    constructor(application: Application) : this(lazy { Wallet.getInstance(application.applicationContext) })

    // The wallet is looked up on first use: the steps before the passphrase need none
    private constructor(wallet: Lazy<Wallet>) : this(
        fingerprintOf = { entropy, passphrase -> wallet.value.fingerprint(entropy, passphrase) },
        create = { entropy, path, passphrase, account ->
            wallet.value.createWallet(WalletCreationManager.IMPORTED_WALLET_NAME, entropy, path, passphrase, account)
        },
        scope = lazy { Scope(Dispatch.mainImmediate) },
    )

    private val lazyScope = scope
    private val scope by scope

    /** The wallet was imported, and is in the wallet list. Not called after [close]. */
    var onImported: () -> Unit = {}

    /** Back on the first step: the wizard is left. */
    var onLeave: () -> Unit = {}

    /** The seed words; the screen's keyboard types into it. */
    val seed = SeedWords(12, ::seedChanged)

    data class UiState(
        // Current step (1-3)
        val currentStep: Int = 1,

        // Step 1: Configuration
        val expectedWordCount: Int = 12,
        val highestAccount: Int = 0,
        val isTestnet: Boolean = false,

        // Step 2: the words as they are now ([seed]'s own arrays), the place of the one being changed,
        // and how many letters are typed: a change of any of them is a change of the state
        val mnemonicWords: List<CharArray> = emptyList(),
        val changing: Int? = null,
        val typedLength: Int = 0,
        /** All the words are in and they form a valid seed (English wordlist, checksum). */
        val isMnemonicValid: Boolean = false,
        /** What to say of a valid seed nobody should keep coins on ([KnownSeeds]). */
        val seedWarning: KnownSeeds.Warning? = null,
        /** The owner said to use the seed all the same. Any change of the words takes it back. */
        val seedWarningAccepted: Boolean = false,

        // Step 3: Passphrase
        val useBip39Passphrase: Boolean = false,
        /** Why the passphrase as typed breaks the rules ([SeedTextRules]), or that there is none; or null. */
        val passphraseProblem: String? = null,
        /** That the second passphrase is another than the first, or null. */
        val confirmationProblem: String? = null,
        /** In upper case; empty until it is computed, and while the passphrase to use is empty. */
        val realtimeFingerprint: String = "",

        /** Why the import was refused, when it is about neither field. */
        val errorMessage: String = "",
        val isImportingWallet: Boolean = false
    ) {
        val isMnemonicComplete: Boolean get() = changing == null && mnemonicWords.size == expectedWordCount

        /** A mainnet wallet on a seed with a warning waits for the owner's word; a testnet one doesn't. */
        val seedNeedsAcceptance: Boolean get() = seedWarning != null && !isTestnet
        val canLeaveWords: Boolean get() = isMnemonicValid && (!seedNeedsAcceptance || seedWarningAccepted)
    }

    private val _uiState = State(UiState())
    val uiState: ReadState<UiState> = _uiState

    /** To the next step; from the words, only once they form a valid seed. */
    fun goToNextStep() {
        val state = _uiState.value
        if (state.currentStep >= 3 || (state.currentStep == 2 && !state.canLeaveWords)) return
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
                _uiState.update { it.copy(currentStep = 2, confirmationProblem = null, errorMessage = "", realtimeFingerprint = "") }
            }
        }
    }

    fun setWordCount(count: Int) {
        _uiState.update { it.copy(expectedWordCount = count) }
        seed.expected = count
    }

    fun setHighestAccount(highestAccount: Int) {
        _uiState.update { it.copy(highestAccount = highestAccount) }
    }

    /** Toggles testnet mode: the wallet is BIP-84 on testnet (coin type 1') or mainnet. */
    fun setTestnetMode(enabled: Boolean) {
        _uiState.update { it.copy(isTestnet = enabled) }
    }

    // After every change of the words: an invalid seed is said as soon as the last word is in, and
    // no longer the moment a word is taken out or being changed
    private fun seedChanged() {
        val entropy = seed.entropy()
        val valid = entropy != null
        val warning = entropy?.let { KnownSeeds.warning(it) }
        entropy?.fill(0)
        _uiState.update {
            it.copy(
                mnemonicWords = seed.words.toList(), changing = seed.changing, typedLength = seed.typedLength, isMnemonicValid = valid,
                seedWarning = warning, seedWarningAccepted = false
            )
        }
    }

    /** The owner's answer to the warning on the seed. Nothing is kept of it once the wizard is left. */
    fun acceptSeedWarning(accepted: Boolean) {
        _uiState.update { it.copy(seedWarningAccepted = accepted) }
    }

    /** Whatever the import refused, the switch is an answer to it: the error goes. */
    fun setUseBip39Passphrase(use: Boolean) {
        _uiState.update { it.copy(useBip39Passphrase = use, passphraseProblem = null, confirmationProblem = null, errorMessage = "") }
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
        confirmationChanged()
        showFingerprint(read)
    }

    /** The confirmation field changed: what the last attempt was refused for may be fixed now. */
    fun confirmationChanged() {
        _uiState.update { it.copy(confirmationProblem = null, errorMessage = "") }
    }

    private var fingerprintJob: Job? = null

    /**
     * Shows the master fingerprint of the words with the passphrase [read] gives, or none for
     * null. [read] is called after a pause in typing; its copy is checked against the rules, and
     * the fingerprint of an accepted one computed off the main thread, from the copy itself, which
     * is zeroed then. None is shown for a refused passphrase, nor for an empty one while the seed
     * has a passphrase. The fingerprint shown before goes at once, so no fingerprint is ever shown
     * next to a passphrase it does not belong to.
     */
    private fun showFingerprint(read: (() -> CharArray)?) {
        fingerprintJob?.cancel()
        _uiState.update { it.copy(realtimeFingerprint = "") }
        if (read == null) return
        fingerprintJob = scope.launch {
            delay(FINGERPRINT_PAUSE_MS)
            val typed = read()
            var entropy: ByteArray? = null
            val fingerprint = try {
                val problem = SeedTextRules.passphraseProblem(typed)
                _uiState.update { it.copy(passphraseProblem = problem) }
                if (problem != null || (typed.isEmpty() && _uiState.value.useBip39Passphrase)) return@launch
                val words = seed.entropy() ?: return@launch
                entropy = words
                // withContext waits for its block even when cancelled, so the arrays are not
                // zeroed under it
                withContext(Dispatch.background) { fingerprintOf(words, typed) }
            } finally {
                typed.fill('\u0000')
                entropy?.fill(0)
            }
            _uiState.update { it.copy(realtimeFingerprint = fingerprint?.uppercase(Locale.US) ?: "") }
        }
    }

    /**
     * Imports the wallet. [passphrase] and [confirmation] give copies of the fields, zeroed here.
     * They are called only once nothing else stops the import first: not for a second tap while
     * one runs, nor for an invalid seed or a warned one not accepted, nor when the seed has no
     * passphrase.
     */
    fun importWallet(passphrase: () -> CharArray, confirmation: () -> CharArray) {
        val state = _uiState.value
        if (state.isImportingWallet) return

        // Validate mnemonic
        if (!state.isMnemonicValid) {
            _uiState.update { it.copy(errorMessage = WalletCreationError.INVALID_MNEMONIC.message) }
            return
        }
        // The words step asks this before it lets go; asked again so no other way here skips it
        if (!state.canLeaveWords) return

        val use = state.useBip39Passphrase
        val typed = if (use) passphrase() else CharArray(0)
        val again = if (use) confirmation() else CharArray(0)
        val passphraseError = try {
            validateBip39Passphrase(use, typed, again)
        } finally {
            again.fill('\u0000')
        }
        val entropy = if (passphraseError == null) seed.entropy() else null
        if (entropy == null) {
            // Refused: nothing takes the arrays
            typed.fill('\u0000')
            if (passphraseError == PASSPHRASES_DIFFER) _uiState.update { it.copy(confirmationProblem = passphraseError) }
            else if (passphraseError != null) _uiState.update { it.copy(passphraseProblem = passphraseError) }
            return
        }

        scope.launch(onEnd = {
            entropy.fill(0)
            typed.fill('\u0000')
        }) {
            if (_uiState.value.isImportingWallet) return@launch
            _uiState.update { it.copy(errorMessage = "", isImportingWallet = true) }
            val result = create(entropy, DerivationPaths.forNetwork(state.isTestnet), typed, state.highestAccount)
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

        /** The passphrase of a seed without one. */
        val NO_PASSPHRASE: () -> CharArray = { CharArray(0) }
    }
}

private const val PASSPHRASES_DIFFER = "The two passphrases don't match."

fun validateBip39Passphrase(
    usePassphrase: Boolean,
    passphrase: CharArray,
    confirmPassphrase: CharArray
): String? = when {
    !usePassphrase -> null
    passphrase.isEmpty() -> "Type the passphrase, or turn off \"This seed has a passphrase\"."
    !passphrase.contentEquals(confirmPassphrase) -> PASSPHRASES_DIFFER
    else -> SeedTextRules.passphraseProblem(passphrase)
}
