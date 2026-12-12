@file:Suppress("DEPRECATION")

package com.gorunjinian.metrovault.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.content.edit
import com.gorunjinian.metrovault.data.model.QuickShortcut

/**
 * Repository for user preferences.
 * Marked as @Stable for Compose: identity doesn't change, prevents unnecessary recomposition.
 * 
 * Note: EncryptedSharedPreferences is deprecated but still functional.
 * Migration to DataStore + Tink is planned for a future release.
 */
@Stable
class UserPreferencesRepository(context: Context) {

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    // Every preference flow registers its re-reader here so [reload] can
    // refresh all of them without the class having to list its defaults twice.
    private val readers = mutableListOf<() -> Unit>()

    private fun <T> preference(read: SharedPreferences.() -> T): MutableStateFlow<T> {
        val flow = MutableStateFlow(prefs.read())
        readers += { flow.value = prefs.read() }
        return flow
    }

    private val _themeMode = preference { getString(KEY_THEME_MODE, THEME_SYSTEM) ?: THEME_SYSTEM }
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _autoOpenSingleWalletMain = preference { AutoOpenPreference.readMain(this) }
    val autoOpenSingleWalletMain: StateFlow<Boolean> = _autoOpenSingleWalletMain.asStateFlow()

    private val _autoOpenSingleWalletDecoy = preference { AutoOpenPreference.readDecoy(this) }
    val autoOpenSingleWalletDecoy: StateFlow<Boolean> = _autoOpenSingleWalletDecoy.asStateFlow()

    init {
        // Older releases wrote the two auto-open settings separately
        AutoOpenPreference.migrate(prefs)
    }

    private val _wipeOnFailedAttempts = preference { getBoolean(KEY_WIPE_ON_FAILED_ATTEMPTS, false) }
    val wipeOnFailedAttempts: StateFlow<Boolean> = _wipeOnFailedAttempts.asStateFlow()

    private val _autoExpandSingleWallet = preference { getBoolean(KEY_AUTO_EXPAND_SINGLE_WALLET, false) }
    val autoExpandSingleWallet: StateFlow<Boolean> = _autoExpandSingleWallet.asStateFlow()

    private val _quickShortcuts = preference {
        QuickShortcut.fromStorageString(getString(KEY_QUICK_SHORTCUTS, null))
    }
    val quickShortcuts: StateFlow<List<QuickShortcut>> = _quickShortcuts.asStateFlow()

    private val _customUnlockTitle = preference { getBoolean(KEY_CUSTOM_UNLOCK_TITLE, false) }
    val customUnlockTitle: StateFlow<Boolean> = _customUnlockTitle.asStateFlow()

    private val _blackThemeEnabled = preference { getBoolean(KEY_BLACK_THEME_ENABLED, false) }
    val blackThemeEnabled: StateFlow<Boolean> = _blackThemeEnabled.asStateFlow()

    private val _tapToCopyEnabled = preference { getBoolean(KEY_TAP_TO_COPY_ENABLED, false) }
    val tapToCopyEnabled: StateFlow<Boolean> = _tapToCopyEnabled.asStateFlow()

    /**
     * Whether the unlock screen opens the fingerprint prompt by itself instead of waiting for the
     * fingerprint button. Off by default: fingerprint opens only one vault, so the user normally
     * chooses between it and the password field. Never honoured for the duress target.
     */
    /**
     * Re-reads every preference from storage, discarding in-memory state.
     *
     * Called after a security wipe: the backing file has been cleared through
     * the shared SharedPreferences instance, but the StateFlows above still
     * hold the pre-wipe values (wipe-on-failed-login, ...)
     * and must not outlive the data they described.
     */
    fun reload() {
        readers.forEach { it() }
    }

    fun setThemeMode(mode: String) {
        if (mode in listOf(THEME_LIGHT, THEME_DARK, THEME_SYSTEM)) {
            prefs.edit { putString(KEY_THEME_MODE, mode) }
            _themeMode.value = mode
        }
    }

    fun setAutoOpenSingleWalletMain(enabled: Boolean) =
        setAutoOpenSingleWallet(main = enabled, decoy = _autoOpenSingleWalletDecoy.value)

    fun setAutoOpenSingleWalletDecoy(enabled: Boolean) =
        setAutoOpenSingleWallet(main = _autoOpenSingleWalletMain.value, decoy = enabled)

    // Both settings in one write, whichever changed (see AutoOpenPreference)
    private fun setAutoOpenSingleWallet(main: Boolean, decoy: Boolean) {
        prefs.edit { AutoOpenPreference.write(this, main, decoy) }
        _autoOpenSingleWalletMain.value = main
        _autoOpenSingleWalletDecoy.value = decoy
    }

    fun setWipeOnFailedAttempts(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_WIPE_ON_FAILED_ATTEMPTS, enabled) }
        _wipeOnFailedAttempts.value = enabled
    }

    fun setAutoExpandSingleWallet(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_EXPAND_SINGLE_WALLET, enabled) }
        _autoExpandSingleWallet.value = enabled
    }

    /**
     * Sets the quick shortcuts for the expanded wallet card.
     * Must be exactly 3 shortcuts.
     */
    fun setQuickShortcuts(shortcuts: List<QuickShortcut>) {
        if (shortcuts.size != 3) return
        prefs.edit { putString(KEY_QUICK_SHORTCUTS, QuickShortcut.toStorageString(shortcuts)) }
        _quickShortcuts.value = shortcuts
    }

    fun setCustomUnlockTitle(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_CUSTOM_UNLOCK_TITLE, enabled) }
        _customUnlockTitle.value = enabled
    }

    fun setBlackThemeEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_BLACK_THEME_ENABLED, enabled) }
        _blackThemeEnabled.value = enabled
    }

    fun setTapToCopyEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_TAP_TO_COPY_ENABLED, enabled) }
        _tapToCopyEnabled.value = enabled
    }

    companion object {
        /** EncryptedSharedPreferences file name; the security wipe clears it by name. */
        internal const val PREFS_NAME = "metrovault_settings"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_WIPE_ON_FAILED_ATTEMPTS = "wipe_on_failed_attempts"
        private const val KEY_AUTO_EXPAND_SINGLE_WALLET = "auto_expand_single_wallet"
        private const val KEY_QUICK_SHORTCUTS = "quick_shortcuts"
        private const val KEY_CUSTOM_UNLOCK_TITLE = "custom_unlock_title"
        private const val KEY_BLACK_THEME_ENABLED = "black_theme_enabled"
        private const val KEY_TAP_TO_COPY_ENABLED = "tap_to_copy_enabled"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"
        const val THEME_SYSTEM = "system"
    }
}
