package com.gorunjinian.metrovault.feature.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gorunjinian.metrovault.app.AppVault
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.navigation.Entry
import com.gorunjinian.metrovault.navigation.entryFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Builds the app-wide [UserPreferencesRepository] off the main thread, after reading the vault's
 * status for the first screen. MainActivity keeps the splash screen up until both exist, which
 * makes this the one place guaranteed to run before any screen shows.
 */
@Suppress("PrivatePropertyName", "PropertyName")
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val _UserPreferencesRepository = MutableStateFlow<UserPreferencesRepository?>(null)
    val UserPreferencesRepository: StateFlow<UserPreferencesRepository?> = _UserPreferencesRepository.asStateFlow()

    /** The first screen, set before the repository. */
    @Volatile
    var startEntry: Entry? = null
        private set

    init {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // With no vault, the status also clears what a setup or a wipe cut short left on
                // disk, before the repository below reads its file
                startEntry = entryFor(AppVault.get(getApplication()).status())
                _UserPreferencesRepository.value = UserPreferencesRepository(getApplication())
            }
        }
    }
}
