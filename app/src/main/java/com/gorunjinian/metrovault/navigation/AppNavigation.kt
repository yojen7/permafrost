package com.gorunjinian.metrovault.navigation

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.createGraph
import androidx.navigation.NavType
import kotlinx.coroutines.launch
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.gorunjinian.metrovault.core.storage.UnsupportedReason
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.feature.auth.KeyLostScreen
import com.gorunjinian.metrovault.feature.auth.SetupPasswordScreen
import com.gorunjinian.metrovault.feature.auth.UnlockScreen
import com.gorunjinian.metrovault.feature.auth.UnsupportedScreen
import com.gorunjinian.metrovault.feature.home.HomeScreen
import com.gorunjinian.metrovault.feature.settings.AboutScreen
import com.gorunjinian.metrovault.feature.transaction.ScanPSBTScreen
import com.gorunjinian.metrovault.feature.wallet.create.CompleteMnemonicScreen
import com.gorunjinian.metrovault.feature.wallet.create.ImportWalletScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressDetailScreen
import com.gorunjinian.metrovault.feature.wallet.details.AddressesScreen
import com.gorunjinian.metrovault.feature.wallet.details.DescriptorsScreen
import com.gorunjinian.metrovault.feature.wallet.details.WalletDetailsScreen
import com.gorunjinian.metrovault.feature.wallet.details.DifferentAccountsScreen
import com.gorunjinian.metrovault.feature.settings.SecuritySettingsScreen
import com.gorunjinian.metrovault.feature.settings.AdvancedSettingsScreen
import java.net.URLDecoder
import java.net.URLEncoder

// Optimized animation parameters for smoother performance
private const val ANIMATION_DURATION = 250
private const val INITIAL_OFFSET_X = 0.08f // 8% horizontal offset for subtler movement

// Back navigation transitions, hoisted because they feed two separate NavHost parameters.
// Navigation 2.10.0 routes the predictive back gesture through predictivePopEnterTransition /
// predictivePopExitTransition instead of popEnterTransition / popExitTransition; their defaults
// (fadeIn(spring) + scaleOut(0.7f)) are not our slide, so the gesture stopped matching the app
// bar back arrow. Passing the same lambdas to both pairs keeps the two paths identical.
private val backEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)) +
    slideInHorizontally(
        initialOffsetX = { -(it * INITIAL_OFFSET_X).toInt() },
        animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)
    )
}

private val backExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    fadeOut(animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)) +
    slideOutHorizontally(
        targetOffsetX = { (it * INITIAL_OFFSET_X).toInt() },
        animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)
    )
}

sealed class Screen(val route: String) {
    object SetupPassword : Screen("setup_password")
    object Unlock : Screen("unlock")
    /** The vault's key is gone: nothing can open it any more. */
    object KeyLost : Screen("key_lost")
    /** This device can't hold a vault, and why. */
    object Unsupported : Screen("unsupported?reason={reason}") {
        fun createRoute(reason: UnsupportedReason): String = "unsupported?reason=${reason.name}"
    }
    object Home : Screen("home")
    object ImportWallet : Screen("import_wallet")
    object WalletDetails : Screen("wallet_details")
    object Addresses : Screen("addresses?startTab={startTab}") {
        fun createRoute(startTab: Int = 0): String {
            return "addresses?startTab=$startTab"
        }
    }
    object AddressDetail : Screen("address_detail?address={address}&index={index}&isChange={isChange}") {
        fun createRoute(address: String, index: Int, isChange: Boolean): String {
            return "address_detail?address=${encodeNavArg(address)}&index=$index&isChange=$isChange"
        }
    }
    object ScanPSBT : Screen("scan_psbt")
    object CompleteMnemonic : Screen("complete_mnemonic")
    object About : Screen("about")
    object SettingsSecurity : Screen("settings_security")
    object SettingsAdvanced : Screen("settings_advanced")
    object DifferentAccounts : Screen("different_accounts")
    object Descriptors : Screen("descriptors")
}

@Composable
fun AppNavigation(
    userPreferencesRepository: UserPreferencesRepository,
    startRoute: String
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val wallet = remember { Wallet.getInstance(context) }
    val sessionViewModel: AppSessionViewModel = viewModel()

    val scope = rememberCoroutineScope()

    // The first screen, from the vault's status (SettingsViewModel's bootstrap read it off the main
    // thread, and with no vault it also cleared what was left on disk). Saved, so a recreation keeps
    // it; every later move is made imperatively
    val startDestination = rememberSaveable { startRoute }

    /** Moves to [route] with nothing under it. */
    fun restartAt(route: String) {
        navController.navigate(route) {
            popUpTo(0) { inclusive = true }
        }
    }

    /**
     * While no session is open: to the screen for the vault's status (Unlock, or setup when no
     * vault is left), unless the app is on it already.
     */
    suspend fun moveForStatus() {
        val target = sessionViewModel.routeAfterSessionEnd()
        // Setup follows a wipe; this instance feeds every settings screen, so its cached values go too
        if (target == Screen.SetupPassword.route) userPreferencesRepository.reload()
        moveAfterSessionEnd(target, navController.currentDestination?.route)?.let { restartAt(it) }
    }

    // Post-unlock decisions live in AppSessionViewModel; this collector turns its
    // events into NavController calls (the moves after a session ends are made below)
    LaunchedEffect(Unit) {
        sessionViewModel.navigationEvents.collect { event ->
            when (event) {
                AppSessionViewModel.NavigationEvent.ToHome -> {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Unlock.route) { inclusive = true }
                    }
                }
            }
        }
    }

    // Every destination of the app. The graph built from these is set on the controller below,
    // ahead of the NavHost, so that the session gate knows the screen on display from the first
    // composition on.
    val destinations: NavGraphBuilder.() -> Unit = {
        composable(Screen.SetupPassword.route) {
            SetupPasswordScreen(
                onPasswordSet = {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.SetupPassword.route) { inclusive = true }
                    }
                },
                // The vault was written but the app was locked meanwhile: unlock it
                onInterrupted = { restartAt(Screen.Unlock.route) },
                onUnsupported = { reason -> restartAt(Screen.Unsupported.createRoute(reason)) },
                // A vault is there already, which setup refused to replace
                onReroute = { scope.launch { moveForStatus() } }
            )
        }

        composable(Screen.Unlock.route) {
            UnlockScreen(
                onUnlockSuccess = sessionViewModel::onUnlockSuccess,
                onDataWiped = {
                    // The last allowed wrong password wiped everything: setup
                    userPreferencesRepository.reload()
                    restartAt(Screen.SetupPassword.route)
                },
                onKeyLost = { restartAt(Screen.KeyLost.route) },
                // Nothing opened and the vault may be gone (a duress unlock cut short by a lock)
                onReroute = { scope.launch { moveForStatus() } }
            )
        }

        composable(Screen.KeyLost.route) {
            KeyLostScreen(
                onStartOver = {
                    scope.launch {
                        val route = sessionViewModel.startOver()
                        userPreferencesRepository.reload()
                        restartAt(route)
                    }
                }
            )
        }

        composable(
            route = Screen.Unsupported.route,
            arguments = listOf(navArgument("reason") {
                type = NavType.StringType
                defaultValue = UnsupportedReason.NO_STRONGBOX.name
            })
        ) { backStackEntry ->
            val reason = backStackEntry.arguments?.getString("reason")
                ?.let { name -> UnsupportedReason.entries.firstOrNull { it.name == name } }
                ?: UnsupportedReason.NO_STRONGBOX
            UnsupportedScreen(
                reason = reason,
                // Back from the system settings, say, with a screen lock set now
                onResumed = {
                    scope.launch {
                        val route = sessionViewModel.routeAfterSessionEnd()
                        if (route != Screen.Unsupported.createRoute(reason)) restartAt(route)
                    }
                }
            )
        }

        composable(Screen.Home.route) {
            // Wipe wallet keys from memory when returning to Home (security)
            LaunchedEffect(Unit) {
                sessionViewModel.onHomeOpened()
            }
            
            HomeScreen(
                navController = navController,
                wallet = wallet,
                userPreferencesRepository = userPreferencesRepository,
                onCompleteMnemonic = { navController.navigate(Screen.CompleteMnemonic.route) },
                onSecuritySettings = { navController.navigate(Screen.SettingsSecurity.route) },
                onAdvancedSettings = { navController.navigate(Screen.SettingsAdvanced.route) },
                onAbout = { navController.navigate(Screen.About.route) }
            )
        }

        composable(Screen.ImportWallet.route) {
            ImportWalletScreen(
                onBack = { navController.navigateUp() },
                onWalletImported = {
                    scope.launch {
                        wallet.refreshWallets()
                        navController.navigate(Screen.Home.route) {
                            popUpTo(Screen.Home.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(Screen.WalletDetails.route) {
            WalletDetailsScreen(
                wallet = wallet,
                userPreferencesRepository = userPreferencesRepository,
                onOpenFeature = { feature -> navController.openWalletFeature(wallet, feature) },
                onLock = { navController.navigateToUnlockAfterManualLock() },
                onBack = {
                    if (navController.previousBackStackEntry != null) {
                        navController.popBackStack()
                    } else {
                        navController.navigate(Screen.Home.route) {
                            popUpTo(Screen.Home.route) { inclusive = true }
                        }
                    }
                }
            )
        }

        composable(
            route = Screen.Addresses.route,
            arguments = listOf(
                navArgument("startTab") { 
                    type = NavType.IntType 
                    defaultValue = 0
                }
            )
        ) { backStackEntry ->
            val startTab = backStackEntry.arguments?.getInt("startTab") ?: 0
            // Observe returnTab as state so it properly reacts when coming back from AddressDetail
            val returnTab by backStackEntry.savedStateHandle.getStateFlow("returnTab", startTab).collectAsState()
            
            AddressesScreen(
                wallet = wallet,
                initialTabIndex = returnTab,
                onBack = { navController.navigateBackOr(Screen.Home) },
                onAddressSelected = { address, index, isChange ->
                    // Set the return tab BEFORE navigating so predictive back animation works
                    backStackEntry.savedStateHandle["returnTab"] = if (isChange) 1 else 0
                    navController.navigate(Screen.AddressDetail.createRoute(address, index, isChange))
                }
            )
        }

        composable(
            route = Screen.AddressDetail.route,
            arguments = listOf(
                navArgument("address") { type = NavType.StringType },
                navArgument("index") { type = NavType.IntType },
                navArgument("isChange") { type = NavType.BoolType }
            )
        ) { backStackEntry ->
            val address = backStackEntry.decodedStringArg("address") ?: ""
            val index = backStackEntry.arguments?.getInt("index") ?: 0
            val isChange = backStackEntry.arguments?.getBoolean("isChange") ?: false
            
            AddressDetailScreen(
                wallet = wallet,
                address = address,
                addressIndex = index,
                isChange = isChange,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.ScanPSBT.route) {
            ScanPSBTScreen(
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }

        composable(Screen.Descriptors.route) {
            DescriptorsScreen(
                wallet = wallet,
                onBack = { navController.navigateBackOr(Screen.WalletDetails) }
            )
        }

        composable(Screen.DifferentAccounts.route) {
            DifferentAccountsScreen(
                wallet = wallet,
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }

        composable(Screen.CompleteMnemonic.route) {
            CompleteMnemonicScreen(
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }

        composable(Screen.About.route) {
            AboutScreen(
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }

        composable(Screen.SettingsSecurity.route) {
            SecuritySettingsScreen(
                wallet = wallet,
                userPreferencesRepository = userPreferencesRepository,
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }

        composable(Screen.SettingsAdvanced.route) {
            AdvancedSettingsScreen(
                wallet = wallet,
                userPreferencesRepository = userPreferencesRepository,
                onBack = { navController.navigateBackOr(Screen.Home) }
            )
        }


    }

    // The controller set up as NavHost sets it up, but before the session gate reads it. After the
    // activity is recreated (a rotation, say), setting the graph is what restores the saved back
    // stack: done here, the gate sees the restored screen in this very composition and keeps it
    // out, where it would otherwise learn of it a frame late, after the NavHost had composed it.
    // NavHost repeats these calls with the same arguments, which changes nothing.
    val graph = remember(navController, startDestination) {
        navController.createGraph(startDestination = startDestination, builder = destinations)
    }
    navController.setViewModelStore(checkNotNull(LocalViewModelStoreOwner.current).viewModelStore)
    navController.graph = graph
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        navController.setLifecycleOwner(lifecycleOwner)
        onDispose {}
    }

    // Recomposes this on every change of destination. The state trails the controller by a frame
    // and starts out null, so the destination itself is taken from the controller.
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    LaunchedEffect(currentBackStackEntry) {
    }
    val route = currentBackStackEntry.let { tracked ->
        (navController.currentBackStackEntry ?: tracked)?.destination?.route
    }

    // Session gate. Every pause ends the session (MainActivity.onPause), but a screen keeps
    // what it has composed: the seed words typed into the import wizard, a passphrase. Without a session only the screens that open one stay composed; any other
    // screen leaves the composition at the next recomposition. On an emulator (Android 16)
    // that came before the window was drawn again in every trial, after power, Home and app
    // switches alike, so the old screen was not shown after the lock.
    val sessionActive by sessionViewModel.isSessionActive.collectAsState()
    val showNavHost = showsNavHost(sessionActive, route)

    // The move to Unlock, or to setup when no vault is left (a duress session has just ended), or
    // to the lost-key and unsupported screens. It runs whenever the session ends, and whenever the gate closes or opens while
    // there is none; a run that finds the app on the right screen already (at startup, or just
    // after its own move) moves nothing. After the gate has closed it runs once the NavHost has
    // left the composition, so the NavHost comes back on that screen with no transition and
    // never animates away from the old one. A lock from inside the app opens Unlock itself and
    // leaves the gate open, which is why the end of the session is a trigger too: when that lock
    // ends a duress session, the app still has to land on setup, with the session's residue wiped.
    LaunchedEffect(sessionActive, showNavHost) {
        if (sessionActive) return@LaunchedEffect
        moveForStatus()
    }

    if (!showNavHost) {
        Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        return
    }

    NavHost(
        navController = navController,
        graph = graph,
        // Forward navigation: simplified for better performance
        enterTransition = {
            fadeIn(animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)) +
            slideInHorizontally(
                initialOffsetX = { (it * INITIAL_OFFSET_X).toInt() },
                animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)
            )
        },
        // Forward navigation: simplified exit
        exitTransition = {
            fadeOut(animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)) +
            slideOutHorizontally(
                targetOffsetX = { -(it * INITIAL_OFFSET_X).toInt() },
                animationSpec = tween(ANIMATION_DURATION, easing = FastOutSlowInEasing)
            )
        },
        // Back navigation (app bar back arrow, navigateUp, popBackStack)
        popEnterTransition = backEnter,
        popExitTransition = backExit,
        // Back navigation (predictive back gesture) - same animation, driven by gesture progress
        predictivePopEnterTransition = { backEnter.invoke(this) },
        predictivePopExitTransition = { backExit.invoke(this) }
    )
}

/** Lock from inside the app (the lock buttons on Home and Wallet Details). */
fun NavHostController.navigateToUnlockAfterManualLock() {
    navigate(Screen.Unlock.route) {
        popUpTo(0) { inclusive = true }
    }
}

/** Pop the back stack, or navigate to [fallback] when there is nothing to pop. */
private fun NavHostController.navigateBackOr(fallback: Screen) {
    if (!popBackStack()) {
        navigate(fallback.route)
    }
}

private fun encodeNavArg(value: String): String = URLEncoder.encode(value, "UTF-8")

private fun NavBackStackEntry.decodedStringArg(key: String): String? =
    arguments?.getString(key)?.let { URLDecoder.decode(it, "UTF-8") }
