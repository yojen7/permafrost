package com.gorunjinian.metrovault.app

import android.content.Context
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.navigation.Entry
import com.gorunjinian.metrovault.navigation.entryFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the activity needs before its first screen, read off the main thread as soon as this is
 * made: the vault's status, for the screen to start at, and then the app-wide
 * [UserPreferencesRepository]. MainActivity keeps the splash screen up until both exist, which
 * makes this the one place guaranteed to run before any screen shows.
 *
 * A plain class, made by each activity in its own [scope]: an activity that is made again reads
 * the status again, and starts at the screen for what the vault is then.
 */
class Startup(context: Context, scope: CoroutineScope) {

    private val _preferences = MutableStateFlow<UserPreferencesRepository?>(null)
    val preferences: StateFlow<UserPreferencesRepository?> = _preferences.asStateFlow()

    /** The first screen, set before the repository. */
    @Volatile
    var startEntry: Entry? = null
        private set

    init {
        val application = context.applicationContext
        scope.launch(Dispatchers.IO) {
            // With no vault, the status also clears what a setup or a wipe cut short left on
            // disk, before the repository below reads its file
            startEntry = entryFor(AppVault.get(application).status())
            _preferences.value = UserPreferencesRepository(application)
        }
    }
}
