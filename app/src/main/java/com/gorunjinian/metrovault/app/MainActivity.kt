package com.gorunjinian.metrovault.app

import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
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
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.feature.settings.SettingsViewModel

// ComponentActivity: Compose does all the theming and there is no biometric prompt, so neither
// appcompat nor fragments are needed.
class MainActivity : ComponentActivity() {

    private lateinit var settingsViewModel: SettingsViewModel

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

        enableEdgeToEdge()

        // Disable screenshots
        SecurityUtils.disableScreenshots(this)

        setContent {
            val userPreferencesRepository by settingsViewModel.UserPreferencesRepository.collectAsState()

            // Nothing is drawn until the preferences are loaded (see above)
            val prefs = userPreferencesRepository
            if (prefs != null) {
                MetroVaultTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        AppNavigation(userPreferencesRepository = prefs)
                    }
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    override fun onPause() {
        super.onPause()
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
