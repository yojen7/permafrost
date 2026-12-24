package io.github.yojen7.permafrost.feature.auth

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import io.github.yojen7.permafrost.app.AppVault
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.UnsupportedReason
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS
import io.github.yojen7.permafrost.domain.Wallet
import java.nio.CharBuffer
import java.util.concurrent.atomic.AtomicReference

/** The shortest app password setup takes, for every one of the three. */
const val MIN_PASSWORD_LENGTH = 8

/**
 * Why setup doesn't go on: what to say, and under which of the six [field]s, counted as
 * [AuthViewModel.setupPassword] takes them; null when it is about none of them.
 */
data class SetupError(val message: String, val field: Int? = null)

/**
 * What is wrong with the passwords typed at setup, or null. [decoy] and [duress] are null when not
 * set, else the password and its confirmation. The passwords must all differ: this compares what
 * was just typed, nothing stored.
 *
 * The texts are compared with `equals`, so every one must be of the same class with equality by
 * content: all `String`, or all `CharBuffer` (which wraps a `CharArray` without copying it).
 */
fun setupPasswordError(
    main: CharSequence,
    mainConfirm: CharSequence,
    decoy: Pair<CharSequence, CharSequence>?,
    duress: Pair<CharSequence, CharSequence>?
): SetupError? {
    val pairs = listOf(main to mainConfirm, decoy, duress)
    pairs.forEachIndexed { i, pair ->
        val (password, confirm) = pair ?: return@forEachIndexed
        val label = listOf("app", "decoy", "duress")[i]
        if (!KeyDerivation.printable(password)) return SetupError(Vault.PASSWORD_CHARACTERS, 2 * i)
        if (!KeyDerivation.printable(confirm)) return SetupError(Vault.PASSWORD_CHARACTERS, 2 * i + 1)
        if (password.length < MIN_PASSWORD_LENGTH) return SetupError("Use at least $MIN_PASSWORD_LENGTH characters for the $label password.", 2 * i)
        if (password != confirm) return SetupError("The two $label passwords don't match.", 2 * i + 1)
    }
    // Said of the later of the two
    val all = pairs.map { it?.first }
    all.forEachIndexed { i, password ->
        if (password != null && all.indexOf(password) < i) return SetupError("Keep your passwords different.", 2 * i)
    }
    return null
}

/**
 * What the setup and unlock screens do, and the state they show. Each screen makes one of its own
 * and owns it: [scope] is the screen's, cancelled when the screen leaves the stack.
 *
 * It keeps no password. The screens hand over copies of what is typed (`SecureEditText.chars()`)
 * when the user acts. The confirmations are zeroed here before the call returns; the passwords go
 * to the vault as they are, which zeroes them once its PBKDF2 has read them, and are zeroed here
 * when nothing takes them (a refusal, or a screen gone before the work starts). No `String` is
 * made of any of them.
 *
 * @param loadWallets loads the wallet list of the session just opened; false when it can't
 * @param now the time in ms, on the clock of touches
 * @param onEvent where the screen goes next, called on the main thread
 */
class AuthViewModel internal constructor(
    private val vault: Vault,
    private val loadWallets: suspend () -> Boolean,
    private val scope: Scope,
    private val now: () -> Long = SystemClock::uptimeMillis,
    private val onEvent: (AuthEvent) -> Unit,
) {
    constructor(context: Context, scope: Scope, onEvent: (AuthEvent) -> Unit) : this(
        AppVault.get(context),
        Wallet.getInstance(context.applicationContext)::loadWalletList,
        scope,
        onEvent = onEvent,
    )

    /** @property aboutPassword the error is about what was typed, and belongs under the field */
    data class UnlockUiState(
        val errorMessage: String = "",
        val aboutPassword: Boolean = false,
        val isAuthenticating: Boolean = false,
        val walletDamaged: Boolean = false,
        val confirmDelete: Boolean = false,
    )

    /** Setup's pages: a warning to confirm, the app password, then the optional passwords. */
    enum class SetupStep { WARNING, PASSWORD, EXTRA }

    data class SetupUiState(
        val step: SetupStep = SetupStep.WARNING,
        val useDecoy: Boolean = false,
        val useDuress: Boolean = false,
        val error: SetupError? = null,
        val isProcessing: Boolean = false
    )

    private val _unlockState = State(UnlockUiState())
    val unlockState: ReadState<UnlockUiState> = _unlockState
    private var damagedSession: VaultSession? = null
    private var recoveryJob: io.github.yojen7.permafrost.core.run.Job? = null

    fun requestDamagedWalletDeletion() {
        if (_unlockState.value.walletDamaged) _unlockState.update { it.copy(confirmDelete = true) }
    }

    fun cancelDamagedWalletDeletion() {
        _unlockState.update { it.copy(confirmDelete = false) }
    }

    /** Deletes only the record in the session that failed to load, after a separate confirmation. */
    fun deleteDamagedWalletConfirmed() {
        if (!_unlockState.value.confirmDelete || _unlockState.value.isAuthenticating) return
        val damaged = damagedSession ?: return
        _unlockState.update { it.copy(isAuthenticating = true, confirmDelete = false) }
        recoveryJob = scope.launch {
            val deleted = withContext(Dispatch.background) {
                vault.sessions.current() === damaged && damaged.isOpen && damaged.deleteWallet()
            }
            if (deleted && withContext(Dispatch.background) { loadWallets() }) {
                damagedSession = null
                _unlockState.value = UnlockUiState()
                onEvent(AuthEvent.UnlockSuccess)
            } else {
                closeRecovery()
                _unlockState.value = UnlockUiState(errorMessage = "Couldn't delete the wallet. Unlock and try again.")
            }
        }
    }

    /** A recovery page never leaves its open keys behind when it is removed. */
    fun closeRecovery() {
        recoveryJob?.cancel()
        recoveryJob = null
        damagedSession?.let(vault.sessions::close)
        damagedSession = null
        _unlockState.update {
            if (it.walletDamaged) it.copy(walletDamaged = false, confirmDelete = false,
                isAuthenticating = false, errorMessage = "") else it
        }
    }

    private val _setupState = State(SetupUiState())
    val setupState: ReadState<SetupUiState> = _setupState

    sealed class AuthEvent {
        object UnlockSuccess : AuthEvent()
        object SetupComplete : AuthEvent()
        /** Setup wrote the vault, but the app was locked meanwhile: unlock next. */
        object SetupInterrupted : AuthEvent()
        object DataWiped : AuthEvent()
        object KeyLost : AuthEvent()
        /**
         * Nothing opened, and the screen showing may no longer be the vault's (the vault was wiped
         * while the app was locked, say): go where the vault's status says.
         */
        object Reroute : AuthEvent()
        data class Unsupported(val reason: UnsupportedReason) : AuthEvent()
    }

    // Asked once per screen visit (this object lives as long as its screen)
    private var cameraAsked = false

    /**
     * Whether to ask for the camera now: once per visit, while it isn't granted. Only setup and the
     * unlock screen ask, while no session is open, because the system's dialog pauses the activity,
     * and a pause locks the app.
     */
    fun shouldAskForCamera(context: Context): Boolean {
        if (cameraAsked) return false
        cameraAsked = true
        return context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
    }

    /**
     * Something was typed into the password field: the error goes. The screens don't call this for
     * a change that leaves a field empty, which is also what wiping it after an attempt looks like.
     */
    fun unlockTyped() {
        _unlockState.update { it.copy(errorMessage = "") }
    }

    /** Unlock with [typed], a copy of what is in the password field; it is zeroed. */
    fun unlockWithPassword(typed: CharArray) {
        if (_unlockState.value.walletDamaged || _unlockState.value.isAuthenticating) {
            typed.fill('\u0000')
            return
        }
        // Before the prompt and the count: no vault has such a password
        val error = when {
            typed.size < MIN_PASSWORD_LENGTH -> "Type your whole password. It has at least $MIN_PASSWORD_LENGTH characters."
            !KeyDerivation.printable(typed) -> Vault.PASSWORD_CHARACTERS
            else -> null
        }
        if (error != null) {
            typed.fill('\u0000')
            _unlockState.update { it.copy(errorMessage = error, aboutPassword = true) }
            return
        }
        unlock(typed)
    }

    /**
     * The app password, then the system's screen lock prompt, then the vault opens whichever vault
     * the password is, or none. Every outcome looks the same here: which vault opened is not known.
     * The vault zeroes [password]; so does this, should the work never start.
     */
    private fun unlock(password: CharArray) {
        // Read when the user acts, on the main thread: if the app is locked
        // from here on, the unlock opens no session
        val generation = vault.sessions.generation()
        val opened = AtomicReference<VaultSession?>()
        var handedToUi = false
        scope.launch(onEnd = {
            password.fill('\u0000')
            if (!handedToUi) opened.get()?.let(vault.sessions::close)
        }) {
            if (_unlockState.value.isAuthenticating) return@launch
            _unlockState.update { it.copy(isAuthenticating = true, errorMessage = "") }
            val result = withContext(Dispatch.background) {
                vault.unlock(password, generation).also { r ->
                    if (r is UnlockResult.Opened) opened.set(r.session)
                }
            }
            val error = when (result) {
                is UnlockResult.Opened -> {
                    if (withContext(Dispatch.background) { loadWallets() }) {
                        handedToUi = true
                        onEvent(AuthEvent.UnlockSuccess)
                        return@launch
                    }
                    val damaged = withContext(Dispatch.background) {
                        result.session.isOpen && result.session.hasWallet() && result.session.metadata() == null
                    }
                    if (damaged) {
                        damagedSession = result.session
                        handedToUi = true
                        _unlockState.value = _unlockState.value.copy(
                            errorMessage = "This wallet's stored record is damaged. Delete it, then import your paper seed again.",
                            aboutPassword = false, isAuthenticating = false, walletDamaged = true, confirmDelete = false)
                        return@launch
                    }
                    "Permafrost unlocked but couldn't load the wallet. Tap Unlock to try again."
                }
                UnlockResult.Wrong -> "Wrong password. Try again."
                UnlockResult.Wiped -> {
                    onEvent(AuthEvent.DataWiped)
                    ""
                }
                UnlockResult.KeyLost -> {
                    onEvent(AuthEvent.KeyLost)
                    ""
                }
                // Nothing was tried: the prompt was cancelled
                UnlockResult.Cancelled -> ""
                // Nothing was tried either, but the prompt never came up or ended in an error
                UnlockResult.PromptFailed -> "The screen lock prompt couldn't be shown. Tap Unlock to try again."
                // Nothing opened: the app was locked meanwhile, or there is no vault any more (a wipe)
                UnlockResult.Interrupted -> {
                    onEvent(AuthEvent.Reroute)
                    ""
                }
                UnlockResult.LockedOut -> "Too many wrong screen lock attempts. Wait until the screen lock lets you try again."
                // No "try again": the next unlock wipes before any password is checked
                UnlockResult.NextUnlockWipes -> "Permafrost couldn't reset the count of wrong passwords, " +
                    "so the next unlock erases everything Permafrost stores. Restore your wallet from your " +
                    "paper seed, and its passphrase if you used one."
                // A vault still there to unlock: the count couldn't be written, or the chip failed. Anything
                // else (a wipe that recover finished, a lost key, damage) has a screen of its own
                UnlockResult.Failed -> {
                    val status = withContext(Dispatch.background) { vault.recover() }
                    if (status != Vault.Status.Ready) {
                        onEvent(AuthEvent.Reroute)
                        ""
                    } else "The phone's storage or its secure chip didn't answer. " +
                        "Free some space, restart the phone and try again."
                }
            }
            _unlockState.update { it.copy(isAuthenticating = false, errorMessage = error, aboutPassword = result == UnlockResult.Wrong) }
        }
    }

    // When setup's page on display was opened
    private var pageOpened = now()

    private fun openPage(step: SetupStep) {
        pageOpened = now()
        _setupState.update { it.copy(step = step, error = null) }
    }

    /**
     * The button of setup's page, or the keyboard's Done on its last field: on to the next page, or
     * sets up. The three pages have their button in one place, so a page that has just opened takes
     * no tap: the second of two quick ones would pass it unread, and set up without its passwords.
     *
     * @param typed copies of what is in the six fields, in the order of [setupPassword]; all zeroed
     */
    fun setupNext(typed: () -> List<CharArray>) {
        val state = _setupState.value
        if (state.isProcessing || now() - pageOpened < SECOND_TAP_MS) return
        when (state.step) {
            SetupStep.WARNING -> openPage(SetupStep.PASSWORD)
            SetupStep.PASSWORD -> {
                val copies = typed()
                val error = setupPasswordError(CharBuffer.wrap(copies[0]), CharBuffer.wrap(copies[1]), null, null)
                copies.forEach { it.fill('\u0000') }
                if (error == null) openPage(SetupStep.EXTRA) else _setupState.update { it.copy(error = error) }
            }
            SetupStep.EXTRA -> typed().let { setupPassword(it[0], it[1], it[2], it[3], it[4], it[5]) }
        }
    }

    /**
     * Back one page; nothing while setup is running. From the optional passwords everything typed and
     * switched on stays. From the app password it goes: the screen wipes its fields.
     */
    fun setupBack() {
        val state = _setupState.value
        when {
            state.isProcessing -> {}
            state.step == SetupStep.EXTRA -> openPage(SetupStep.PASSWORD)
            else -> _setupState.value = SetupUiState()
        }
    }

    /** The app is being left, which wipes every field: back to the app password, which would be empty and out of sight. */
    fun setupLeft() {
        if (_setupState.value.step == SetupStep.EXTRA) openPage(SetupStep.PASSWORD)
    }

    /** The screen wipes the decoy fields when the switch goes off. */
    fun setUseDecoy(use: Boolean) {
        _setupState.update { it.copy(useDecoy = use, error = null) }
    }

    /** The screen wipes the duress fields when the switch goes off. */
    fun setUseDuress(use: Boolean) {
        _setupState.update { it.copy(useDuress = use, error = null) }
    }

    /** Something was typed into a password field: the error goes (as [unlockTyped]). */
    fun setupTyped() {
        _setupState.update { it.copy(error = null) }
    }

    /**
     * Creates the vault with the typed passwords: one screen lock prompt for each, then the vault
     * file is written once. Decoy and duress passwords are set here or never.
     *
     * The arguments are copies of what is in the six fields, all zeroed (the passwords by the vault,
     * once it has read them). The decoy and duress ones count only while their switch is on. On an
     * error the fields keep what was typed, for another try; when setup is over, its screen goes, and
     * the fields with it.
     */
    fun setupPassword(
        main: CharArray,
        mainConfirm: CharArray,
        decoy: CharArray,
        decoyConfirm: CharArray,
        duress: CharArray,
        duressConfirm: CharArray,
    ) {
        val typed = listOf(main, mainConfirm, decoy, decoyConfirm, duress, duressConfirm)
        val state = _setupState.value
        if (state.isProcessing) {
            typed.forEach { it.fill('\u0000') }
            return
        }
        val error = setupPasswordError(
            CharBuffer.wrap(main),
            CharBuffer.wrap(mainConfirm),
            if (state.useDecoy) CharBuffer.wrap(decoy) to CharBuffer.wrap(decoyConfirm) else null,
            if (state.useDuress) CharBuffer.wrap(duress) to CharBuffer.wrap(duressConfirm) else null,
        )
        // The vault takes the passwords in use; everything else is zeroed now
        val handed = if (error == null) listOfNotNull(main, decoy.takeIf { state.useDecoy }, duress.takeIf { state.useDuress }) else emptyList()
        typed.forEach { a -> if (handed.none { it === a }) a.fill('\u0000') }
        if (error != null) {
            _setupState.update {
                // Never said of a field that is out of sight
                it.copy(error = error, step = if (error.field in 0..1) SetupStep.PASSWORD else it.step)
            }
            return
        }
        // Before the first prompt: a lock from here on opens no session
        val generation = vault.sessions.generation()
        val opened = AtomicReference<VaultSession?>()
        var handedToUi = false
        scope.launch(onEnd = {
            handed.forEach { it.fill('\u0000') }
            if (!handedToUi) opened.get()?.let(vault.sessions::close)
        }) {
            if (_setupState.value.isProcessing) return@launch
            _setupState.update { it.copy(isProcessing = true, error = null) }
            val result = withContext(Dispatch.background) {
                vault.setUp(main, decoy.takeIf { state.useDecoy }, duress.takeIf { state.useDuress }, generation).also { r ->
                    if (r is SetupResult.Done) opened.set(r.session)
                }
            }
            val message = when (result) {
                is SetupResult.Done -> {
                    withContext(Dispatch.background) { loadWallets() }
                    handedToUi = true
                    onEvent(AuthEvent.SetupComplete)
                    null
                }
                SetupResult.Interrupted -> {
                    onEvent(AuthEvent.SetupInterrupted)
                    null
                }
                // A vault is there already, untouched: to its unlock (or lost-key) screen
                SetupResult.Exists -> {
                    onEvent(AuthEvent.Reroute)
                    null
                }
                is SetupResult.Unsupported -> {
                    onEvent(AuthEvent.Unsupported(result.reason))
                    null
                }
                SetupResult.Cancelled -> "The screen lock was cancelled, so nothing was saved. Tap Set up to try again."
                SetupResult.LockedOut -> "Too many wrong screen lock attempts. Nothing was saved: wait until the screen lock lets you try again."
                SetupResult.Failed -> "Setup didn't finish, and nothing was saved. Tap Set up to try again."
            }
            _setupState.update { it.copy(isProcessing = false, error = message?.let { SetupError(it) }) }
        }
    }
}
