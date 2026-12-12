@file:Suppress("DEPRECATION")

package com.gorunjinian.metrovault.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.gorunjinian.metrovault.core.util.KeepAwake
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.content.edit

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

    private val _wipeOnFailedAttempts = preference { getBoolean(KEY_WIPE_ON_FAILED_ATTEMPTS, false) }
    val wipeOnFailedAttempts: StateFlow<Boolean> = _wipeOnFailedAttempts.asStateFlow()

    // Minutes the screen stays on without a touch while unlocked (see KeepAwake)
    private val _keepAwakeMinutes = preference {
        KeepAwake.sanitize(getInt(KEY_KEEP_AWAKE_MINUTES, KeepAwake.DEFAULT_MINUTES))
    }
    val keepAwakeMinutes: StateFlow<Int> = _keepAwakeMinutes.asStateFlow()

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

    fun setWipeOnFailedAttempts(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_WIPE_ON_FAILED_ATTEMPTS, enabled) }
        _wipeOnFailedAttempts.value = enabled
    }

    fun setKeepAwakeMinutes(minutes: Int) {
        val value = KeepAwake.sanitize(minutes)
        prefs.edit { putInt(KEY_KEEP_AWAKE_MINUTES, value) }
        _keepAwakeMinutes.value = value
    }

    companion object {
        /** EncryptedSharedPreferences file name; the security wipe clears it by name. */
        internal const val PREFS_NAME = "metrovault_settings"
        private const val KEY_WIPE_ON_FAILED_ATTEMPTS = "wipe_on_failed_attempts"
        private const val KEY_KEEP_AWAKE_MINUTES = "keep_awake_minutes"
    }
}
