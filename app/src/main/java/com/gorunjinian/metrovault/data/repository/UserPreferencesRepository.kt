package com.gorunjinian.metrovault.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.core.content.edit
import com.gorunjinian.metrovault.core.util.KeepAwake
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's one setting: how long the screen stays on while unlocked. It is not secret and is the
 * same in every session, so it lives in a plain preferences file, outside the vault.
 * Marked as @Stable for Compose: identity doesn't change, prevents unnecessary recomposition.
 */
@Stable
class UserPreferencesRepository(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Minutes the screen stays on without a touch while unlocked (see KeepAwake)
    private val _keepAwakeMinutes = MutableStateFlow(readKeepAwake())
    val keepAwakeMinutes: StateFlow<Int> = _keepAwakeMinutes.asStateFlow()

    private fun readKeepAwake() =
        KeepAwake.sanitize(prefs.getInt(KEY_KEEP_AWAKE_MINUTES, KeepAwake.DEFAULT_MINUTES))

    /**
     * Re-reads the setting, discarding the in-memory value. Called after a wipe, which cleared the
     * file through the same cached SharedPreferences instance.
     */
    fun reload() {
        _keepAwakeMinutes.value = readKeepAwake()
    }

    fun setKeepAwakeMinutes(minutes: Int) {
        val value = KeepAwake.sanitize(minutes)
        prefs.edit { putInt(KEY_KEEP_AWAKE_MINUTES, value) }
        _keepAwakeMinutes.value = value
    }

    companion object {
        /** shared_prefs/settings.xml */
        const val PREFS_NAME = "settings"
        private const val KEY_KEEP_AWAKE_MINUTES = "keep_awake_minutes"
    }
}
