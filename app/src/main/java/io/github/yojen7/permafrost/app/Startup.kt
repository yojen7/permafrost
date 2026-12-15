package io.github.yojen7.permafrost.app

import android.content.Context
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.data.repository.UserPreferencesRepository
import io.github.yojen7.permafrost.navigation.Entry
import io.github.yojen7.permafrost.navigation.entryFor

/**
 * What the activity needs before its first screen, read off the main thread as soon as this is
 * made: the vault's status, for the screen to start at, and then the app-wide
 * [UserPreferencesRepository]. MainActivity keeps the splash screen up until both exist, which
 * makes this the one place guaranteed to run before any screen shows.
 *
 * A plain class, made by each activity in its own [scope]: an activity that is made again reads
 * the status again, and starts at the screen for what the vault is then.
 */
class Startup(context: Context, scope: Scope) {

    private val _preferences = State<UserPreferencesRepository?>(null)
    val preferences: ReadState<UserPreferencesRepository?> = _preferences

    /** The first screen, set before the repository. */
    @Volatile
    var startEntry: Entry? = null
        private set

    init {
        val application = context.applicationContext
        scope.launch(Dispatch.background) {
            // With no vault, the status also clears what a setup or a wipe cut short left on
            // disk, before the repository below reads its file
            startEntry = entryFor(AppVault.get(application).status())
            _preferences.value = UserPreferencesRepository(application)
        }
    }
}
