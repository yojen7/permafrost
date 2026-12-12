package com.gorunjinian.metrovault.feature.auth

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gorunjinian.metrovault.app.AppVault
import com.gorunjinian.metrovault.core.storage.UnsupportedReason
import com.gorunjinian.metrovault.core.storage.Vault
import com.gorunjinian.metrovault.core.storage.Vault.SetupResult
import com.gorunjinian.metrovault.core.storage.Vault.UnlockResult
import com.gorunjinian.metrovault.core.ui.components.wipe
import com.gorunjinian.metrovault.domain.Wallet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The shortest app password setup takes, for every one of the three. */
const val MIN_PASSWORD_LENGTH = 8

/**
 * What is wrong with the passwords typed at setup, or null. [decoy] and [duress] are null when not
 * set, else the password and its confirmation. The passwords must all differ: this compares what
 * was just typed, nothing stored.
 */
fun setupPasswordError(
    main: String,
    mainConfirm: String,
    decoy: Pair<String, String>?,
    duress: Pair<String, String>?
): String? {
    if (main.length < MIN_PASSWORD_LENGTH) return "Password must be at least $MIN_PASSWORD_LENGTH characters"
    if (main != mainConfirm) return "Passwords do not match"
    for ((label, pair) in listOf("Decoy" to decoy, "Duress" to duress)) {
        val (password, confirm) = pair ?: continue
        if (password.length < MIN_PASSWORD_LENGTH) return "$label password must be at least $MIN_PASSWORD_LENGTH characters"
        if (password != confirm) return "$label passwords do not match"
    }
    val all = listOfNotNull(main, decoy?.first, duress?.first)
    if (all.distinct().size != all.size) return "The passwords must all be different"
    return null
}

/**
 * ViewModel for authentication screens (UnlockScreen, SetupPasswordScreen).
 * Centralizes auth-related state management and business logic.
 */
class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val vault: Vault by lazy { AppVault.get(context) }
    private val wallet: Wallet by lazy { Wallet.getInstance(context) }

    // ========== UI State ==========

    data class UnlockUiState(
        val errorMessage: String = "",
        val isAuthenticating: Boolean = false
    )

    /** Setup: a warning to confirm, then the passwords. */
    enum class SetupStep { WARNING, PASSWORDS }

    data class SetupUiState(
        val step: SetupStep = SetupStep.WARNING,
        val useDecoy: Boolean = false,
        val useDuress: Boolean = false,
        val errorMessage: String = "",
        val isProcessing: Boolean = false
    )

    private val _unlockState = MutableStateFlow(UnlockUiState())
    val unlockState: StateFlow<UnlockUiState> = _unlockState.asStateFlow()

    private val _setupState = MutableStateFlow(SetupUiState())
    val setupState: StateFlow<SetupUiState> = _setupState.asStateFlow()

    // What is typed in the password fields. The fields edit these directly, so they are kept out
    // of the UI states: nothing can write an older value back over what the user is typing.
    val unlockPasswordField = TextFieldState()
    val setupPasswordField = TextFieldState()
    val setupConfirmField = TextFieldState()
    val decoyPasswordField = TextFieldState()
    val decoyConfirmField = TextFieldState()
    val duressPasswordField = TextFieldState()
    val duressConfirmField = TextFieldState()

    private val setupFields = listOf(
        setupPasswordField, setupConfirmField, decoyPasswordField, decoyConfirmField,
        duressPasswordField, duressConfirmField
    )

    // ========== Events ==========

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

    private val _events = MutableSharedFlow<AuthEvent>()
    val events: SharedFlow<AuthEvent> = _events.asSharedFlow()

    // Asked once per screen visit (this ViewModel lives as long as its screen; a rotation keeps it)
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

    // ========== Initialization ==========

    init {
        // Typing dismisses the error. A change that leaves a field empty doesn't count: that is
        // also what clearing the password after a failed attempt looks like, and its error has to
        // stay. Watching the length avoids copying the password on every keystroke.
        viewModelScope.launch {
            snapshotFlow { unlockPasswordField.text.length }
                .filter { it > 0 }
                .collect { _unlockState.update { it.copy(errorMessage = "") } }
        }
        viewModelScope.launch {
            snapshotFlow { setupFields.sumOf { it.text.length } }
                .filter { it > 0 }
                .collect { _setupState.update { it.copy(errorMessage = "") } }
        }
    }

    // ========== Unlock Screen Actions ==========

    /** Unlock with what is typed in the password field. */
    fun unlockWithPassword() {
        if (_unlockState.value.isAuthenticating) return
        val password = unlockPasswordField.text.toString()
        if (password.isEmpty()) {
            _unlockState.update { it.copy(errorMessage = "Password cannot be empty") }
            return
        }
        unlock(password)
    }

    /**
     * The app password, then the system's screen lock prompt, then the vault opens whichever vault
     * the password is, or none. Every outcome looks the same here: which vault opened is not known.
     */
    private fun unlock(password: String) {
        // Read when the user acts, on the main thread: if the app is locked
        // from here on, the unlock opens no session
        val generation = vault.sessions.generation()
        viewModelScope.launch {
            _unlockState.update { it.copy(isAuthenticating = true, errorMessage = "") }
            val result = withContext(Dispatchers.IO) { vault.unlock(password, generation) }
            unlockPasswordField.wipe()
            val error = when (result) {
                is UnlockResult.Opened -> {
                    if (withContext(Dispatchers.IO) { wallet.loadWalletList() }) {
                        _events.emit(AuthEvent.UnlockSuccess)
                        return@launch
                    }
                    "Failed to load wallets"
                }
                UnlockResult.Wrong -> "Incorrect password"
                UnlockResult.Wiped -> {
                    _events.emit(AuthEvent.DataWiped)
                    ""
                }
                UnlockResult.KeyLost -> {
                    _events.emit(AuthEvent.KeyLost)
                    ""
                }
                // Nothing was tried: the prompt was cancelled
                UnlockResult.Cancelled -> ""
                // Nothing was tried either, but the prompt never came up or ended in an error
                UnlockResult.PromptFailed -> "The screen lock prompt could not be shown. Try again"
                // Nothing opened: the app was locked meanwhile, or there is no vault any more. A
                // duress unlock wipes even when it is cut short, and then setup is next, not Unlock
                UnlockResult.Interrupted, UnlockResult.NoVault -> {
                    _events.emit(AuthEvent.Reroute)
                    ""
                }
                UnlockResult.LockedOut -> "Too many wrong screen lock attempts. Try again later"
                UnlockResult.Failed -> "Unlock the device and try again"
            }
            _unlockState.update { it.copy(isAuthenticating = false, errorMessage = error) }
        }
    }

    // ========== Setup Screen Actions ==========

    /** The user has read the warning and has their paper seed. */
    fun confirmWarning() {
        _setupState.update { it.copy(step = SetupStep.PASSWORDS, errorMessage = "") }
    }

    fun setUseDecoy(use: Boolean) {
        if (!use) {
            decoyPasswordField.wipe()
            decoyConfirmField.wipe()
        }
        _setupState.update { it.copy(useDecoy = use, errorMessage = "") }
    }

    fun setUseDuress(use: Boolean) {
        if (!use) {
            duressPasswordField.wipe()
            duressConfirmField.wipe()
        }
        _setupState.update { it.copy(useDuress = use, errorMessage = "") }
    }

    /**
     * Creates the vault with the typed passwords: one screen lock prompt for each, then the vault
     * file is written once. Decoy and duress passwords are set here or never.
     */
    fun setupPassword() {
        val state = _setupState.value
        if (state.isProcessing) return
        val main = setupPasswordField.text.toString()
        val decoy = if (state.useDecoy) decoyPasswordField.text.toString() to decoyConfirmField.text.toString() else null
        val duress = if (state.useDuress) duressPasswordField.text.toString() to duressConfirmField.text.toString() else null
        setupPasswordError(main, setupConfirmField.text.toString(), decoy, duress)?.let { error ->
            _setupState.update { it.copy(errorMessage = error) }
            return
        }

        // Before the first prompt: a lock from here on opens no session
        val generation = vault.sessions.generation()
        viewModelScope.launch {
            _setupState.update { it.copy(isProcessing = true, errorMessage = "") }
            val result = withContext(Dispatchers.IO) {
                vault.setUp(main, decoy?.first, duress?.first, generation)
            }
            val error = when (result) {
                is SetupResult.Done -> {
                    withContext(Dispatchers.IO) { wallet.loadWalletList() }
                    setupFields.forEach { it.wipe() }
                    _events.emit(AuthEvent.SetupComplete)
                    ""
                }
                SetupResult.Interrupted -> {
                    setupFields.forEach { it.wipe() }
                    _events.emit(AuthEvent.SetupInterrupted)
                    ""
                }
                // A vault is there already, untouched: to its unlock (or lost-key) screen
                SetupResult.Exists -> {
                    setupFields.forEach { it.wipe() }
                    _events.emit(AuthEvent.Reroute)
                    ""
                }
                is SetupResult.Unsupported -> {
                    setupFields.forEach { it.wipe() }
                    _events.emit(AuthEvent.Unsupported(result.reason))
                    ""
                }
                SetupResult.Cancelled -> "Setup was cancelled. Nothing was saved"
                SetupResult.LockedOut -> "Too many wrong screen lock attempts. Try again later. Nothing was saved"
                SetupResult.Failed -> "Setup failed. Nothing was saved"
            }
            _setupState.update { it.copy(isProcessing = false, errorMessage = error) }
        }
    }

    override fun onCleared() {
        unlockPasswordField.wipe()
        setupFields.forEach { it.wipe() }
    }
}
