package com.gorunjinian.metrovault.app

import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.gorunjinian.metrovault.core.storage.SystemCredentialPrompt
import com.gorunjinian.metrovault.core.util.KeepAwake
import com.gorunjinian.metrovault.core.util.SecurityUtils
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.feature.settings.SettingsViewModel
import com.gorunjinian.metrovault.navigation.AppScreens
import com.gorunjinian.metrovault.navigation.AppSessionViewModel
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen
import com.gorunjinian.metrovault.navigation.ScreenStack
import com.gorunjinian.metrovault.navigation.moveAfterSessionEnd
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * The one activity: a stack of screens ([ScreenStack]) in one frame, with the session gate.
 *
 * It is not recreated when the screen turns or resizes (configChanges in the manifest). A change
 * the manifest does not list does recreate it: the system language, the font size or weight, the
 * layout direction. An activity is paused before it is destroyed, so the session has ended and
 * every secret field is wiped by then ([onPause]); the new instance restores nothing and starts
 * at the screen for the vault's status, with new views for the new configuration, and the old
 * instance's screens are dropped with it. Either way no screen state is ever saved, and nothing
 * a screen holds goes near the saved instance state.
 *
 * ComponentActivity only while Compose screens remain: they need its lifecycle and view-model
 * owners. With the last of them it becomes a plain android.app.Activity.
 */
class MainActivity : ComponentActivity() {

    private lateinit var settingsViewModel: SettingsViewModel
    private lateinit var sessionViewModel: AppSessionViewModel
    private lateinit var container: FrameLayout
    private lateinit var stack: ScreenStack

    // Set once the preferences are loaded; no screen exists before
    private var screens: AppScreens? = null
    private var preferences: UserPreferencesRepository? = null

    // When the screen was last touched, on the elapsed-realtime clock (see keepScreenOnWhileUnlocked)
    private val lastTouch = MutableStateFlow(SystemClock.elapsedRealtime())

    override fun onCreate(savedInstanceState: Bundle?) {
        // Nothing is restored: the app starts at the screen for the vault's status
        super.onCreate(null)
        settingsViewModel = ViewModelProvider(this)[SettingsViewModel::class.java]
        sessionViewModel = ViewModelProvider(this)[AppSessionViewModel::class.java]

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

        container = FrameLayout(this)
        setContentView(container)
        val sessions = AppVault.get(applicationContext).sessions
        stack = ScreenStack(
            sessionActive = { sessions.isActive.value },
            backChanged = { handleBack(stack.handlesBack) },
            display = ::display,
        )

        lifecycleScope.launch {
            val prefs = settingsViewModel.UserPreferencesRepository.filterNotNull().first()
            preferences = prefs
            val all = AppScreens(this@MainActivity, stack, prefs, sessionViewModel, ::moveForStatus)
            screens = all
            // The first screen, from the vault's status (SettingsViewModel read it off the main
            // thread, and with no vault it also cleared what was left on disk)
            stack.resetTo(all.entry(checkNotNull(settingsViewModel.startEntry)))
            // Whenever a session ends, however it ends (a pause, a lock button, a wipe): close the
            // gate, then move to the screen for the vault's status. Posted to the main thread, not
            // run inside the call that ended the session; onPause closes the gate itself, at once
            withContext(Dispatchers.Main) {
                sessions.isActive.collect { active ->
                    if (!active) {
                        stack.endSession()
                        moveForStatus()
                    }
                }
            }
        }
    }

    /** Shows [screen] in place of the last one; the stack calls this when its top screen changes. */
    private fun display(screen: Screen?) {
        container.removeAllViews()
        if (screen != null) {
            container.addView(screen.view(this))
            // A view added later is not sent the window insets until they are asked for
            container.requestApplyInsets()
        } else {
            // The gate has left nothing on display: the black window shows until the move is made
            moveForStatus()
        }
        handleBack(stack.handlesBack)
    }

    private var move: Job? = null

    /**
     * While no session is open: to the screen for the vault's status (Unlock, or setup when no
     * vault is left, or the lost-key and unsupported screens), unless the app is on it already. It
     * runs whenever the session ends and whenever the gate leaves nothing on display; a run that
     * finds the app on the right screen (at startup, or after a lock button's own move) moves
     * nothing. The status is read off the main thread, so the move comes after the gate has
     * closed: the old screen is gone by then and is never shown on the way.
     */
    private fun moveForStatus() {
        val all = screens ?: return
        move?.cancel()
        move = lifecycleScope.launch {
            val target = sessionViewModel.entryAfterSessionEnd()
            // A session opened meanwhile: its own move stands
            if (sessionViewModel.isSessionActive.value) return@launch
            // Setup follows a wipe; this instance feeds every settings screen, so its cached values go too
            if (target.route == Route.SETUP_PASSWORD) preferences?.reload()
            if (moveAfterSessionEnd(target.route, stack.top?.route) != null) stack.resetTo(all.entry(target))
        }
    }

    // Back leaves the screen on display for the one under it, unless that screen uses it itself.
    // There is no animation that follows the gesture (a plain callback, not an animation one).
    private val onBack = OnBackInvokedCallback { stack.back() }
    private var handlingBack = false

    /**
     * On the last screen the callback is off, and the system's own Back leaves the app, unless
     * that screen wants Back for itself ([Screen.wantsBack]).
     */
    private fun handleBack(handle: Boolean) {
        if (handle == handlingBack) return
        handlingBack = handle
        if (handle) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(onBack)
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
        stack.resume()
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
        // Session gate: before this returns, every screen that needed the session is off the
        // window and every dialog dismissed, so none of them is drawn when the app comes back;
        // and whatever was typed into a secret field of a screen that stays is gone
        stack.pause()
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
