package com.gorunjinian.metrovault.navigation

import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.gorunjinian.metrovault.core.ui.theme.MetroVaultTheme

/**
 * A screen that is still Compose, on the Views stack. Only until the port is done: each step of
 * the port replaces some of these with plain View screens, and the last step deletes this class.
 *
 * It gives a Compose screen what its navigation-compose entry gave it:
 * - view models of its own, cleared when the screen leaves the stack;
 * - `rememberSaveable` state kept while another screen covers it (in memory only);
 * - a composition that exists only while the screen is on display. The view is a ComposeView,
 *   which disposes its composition when it is detached, Compose dialogs included, and composes
 *   afresh when it is shown again;
 * - Back: a `BackHandler` of the screen gets it first.
 */
class ComposeScreen(
    route: Route,
    private val activity: ComponentActivity,
    private val content: @Composable () -> Unit,
) : Screen(route), ViewModelStoreOwner, HasDefaultViewModelProviderFactory {

    override val viewModelStore = ViewModelStore()
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = activity.defaultViewModelProviderFactory
    override val defaultViewModelCreationExtras: CreationExtras
        get() = activity.defaultViewModelCreationExtras

    private var saved: Map<String, List<Any?>>? = null
    private var saveable: SaveableStateRegistry? = null

    override fun createView(context: Context): View = ComposeView(context).apply {
        setContent {
            val registry = remember { SaveableStateRegistry(saved) { true }.also { saveable = it } }
            CompositionLocalProvider(
                LocalViewModelStoreOwner provides this@ComposeScreen,
                LocalSaveableStateRegistry provides registry,
            ) {
                MetroVaultTheme {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        content()
                    }
                }
            }
        }
    }

    override fun onHide() {
        saved = saveable?.performSave()
    }

    override fun onBack(): Boolean {
        val dispatcher = activity.onBackPressedDispatcher
        if (!dispatcher.hasEnabledCallbacks()) return false
        dispatcher.onBackPressed()
        return true
    }

    override fun onRemoved() {
        viewModelStore.clear()
        saved = null
        saveable = null
    }
}
