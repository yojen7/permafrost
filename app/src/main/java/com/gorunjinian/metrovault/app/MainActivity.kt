package com.gorunjinian.metrovault.app

import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.gorunjinian.metrovault.navigation.AppNavigation
import com.gorunjinian.metrovault.core.ui.theme.MetroVaultTheme
import com.gorunjinian.metrovault.core.util.SecurityUtils
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.gorunjinian.metrovault.core.storage.SystemCredentialPrompt
import com.gorunjinian.metrovault.core.util.KeepAwake
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.feature.settings.SettingsViewModel

// ComponentActivity: Compose does all the theming, and the device credential prompt is the
// platform's (SystemCredentialPrompt), so neither appcompat nor fragments are needed.
class MainActivity : ComponentActivity() {

    private lateinit var settingsViewModel: SettingsViewModel

    // When the screen was last touched, on the elapsed-realtime clock (see keepScreenOnWhileUnlocked)
    private val lastTouch = MutableStateFlow(SystemClock.elapsedRealtime())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]

        // The platform splash screen stays up until the first frame is drawn: hold that frame
        // back until the preferences are loaded
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (settingsViewModel.UserPreferencesRepository.value == null) return false
                content.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })

        // Disable screenshots
        SecurityUtils.disableScreenshots(this)
        // No picture of the app in the app switcher either
        setRecentsScreenshotEnabled(false)
        // No other app's overlay window is shown over this one (HIDE_OVERLAY_WINDOWS)
        window.setHideOverlayWindows(true)

        keepScreenOnWhileUnlocked()

        setContent {
            val userPreferencesRepository by settingsViewModel.UserPreferencesRepository.collectAsState()

            // Nothing is drawn until the preferences and the first route are known (see above)
            val prefs = userPreferencesRepository
            val startRoute = settingsViewModel.startRoute
            if (prefs != null && startRoute != null) {
                MetroVaultTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        AppNavigation(userPreferencesRepository = prefs, startRoute = startRoute)
                    }
                }
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastTouch.value = SystemClock.elapsedRealtime()
        return super.dispatchTouchEvent(ev)
    }

    /**
     * Keeps the screen on while a session is open, until the idle time set in Settings passes
     * without a touch ([KeepAwake]). The flag goes as soon as the session ends, and comes back
     * with the next touch while it lasts.
     */
    private fun keepScreenOnWhileUnlocked() {
        lifecycleScope.launch {
            val prefs = settingsViewModel.UserPreferencesRepository.filterNotNull().first()
            val sessionStart = AppVault.get(applicationContext).sessions.isActive
                .map { active -> if (active) SystemClock.elapsedRealtime() else null }
            combine(sessionStart, prefs.keepAwakeMinutes, lastTouch) { start, minutes, touch ->
                Triple(start, minutes, touch)
            }.collectLatest { (start, minutes, touch) ->
                while (true) {
                    val remaining = KeepAwake.remainingMs(start, touch, minutes, SystemClock.elapsedRealtime())
                    setKeepScreenOn(remaining > 0)
                    if (remaining == 0L) break
                    delay(remaining.milliseconds)
                }
            }
        }
    }

    // Touches arrive many times a second; the window is only updated when the flag changes
    private var keepingScreenOn = false

    private fun setKeepScreenOn(on: Boolean) {
        if (on == keepingScreenOn) return
        keepingScreenOn = on
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onResume() {
        super.onResume()
        // The device credential prompt shows over this activity while it is resumed
        SystemCredentialPrompt.attach(this)
    }

    override fun onPause() {
        super.onPause()
        // A credential prompt still showing is cancelled: leaving the app ends an unlock
        SystemCredentialPrompt.detach(this)
        // Clear clipboard when app goes to background for security
        SecurityUtils.clearClipboard(this)
        // Lock the app and wipe all sensitive keys from memory when backgrounded
        // User will need to re-authenticate when returning to the app
        Wallet.getInstance(applicationContext).emergencyWipe()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Only clear sensitive data when the activity is actually being destroyed
        // This happens when:
        // 1. User explicitly closes the app
        // 2. System kills the process due to memory pressure
        // 3. User swipes away the app from recents
        if (isFinishing) {
            // Activity is finishing (user closed it or swiped from recents)
            Wallet.getInstance(applicationContext).emergencyWipe()
        }
        // Note: If system kills process without calling onDestroy,
        // data is automatically cleared since the process is terminated
    }
}
