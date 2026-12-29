package com.craftforge.app.ui.navigation

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.craftforge.app.ui.components.TrialBanner
import com.craftforge.app.ui.screens.AppearanceScreen
import com.craftforge.app.ui.screens.BackupScreen
import com.craftforge.app.ui.screens.DeviceDetailScreen
import com.craftforge.app.ui.screens.HomeScreen
import com.craftforge.app.ui.screens.SearchScreen
import com.craftforge.app.ui.screens.TweakPage
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.screens.UpdateScreen
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.TweakTrial
import kotlinx.coroutines.flow.first

private val SCREEN_SHIFT = 30.dp

@Composable
fun CraftForgeApp(
    deviceInfo: DeviceDetailViewModel,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
    navController: NavHostController = rememberNavController(),
    openHistory: Boolean = false,
    onHistoryOpened: () -> Unit = {}
) {
    val entry by navController.currentBackStackEntryAsState()

    WatchDevice(deviceInfo, navController, entry?.destination?.route)

    LaunchedEffect(openHistory, entry != null) {
        // Граф ще не готовий, поки немає жодного екрана.
        if (!openHistory || entry == null) return@LaunchedEffect
        navController.navigate(TweaksRoute.BATTERY.path) { launchSingleTop = true }
        onHistoryOpened()
    }

    val shift = with(LocalDensity.current) { SCREEN_SHIFT.roundToPx() }
    val transitions = remember(shift) { ScreenTransitions(shift) }
    val trial = TweakTrial.default
    val pending = trial?.pending?.collectAsStateWithLifecycle()?.value
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
        bottomBar = { TrialBanner(pending, onKeep = { trial?.keep() }, onRevert = { trial?.revert() }) }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = HOME_ROUTE,
            modifier = Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding).imePadding().wrapContentWidth().widthIn(max = 840.dp),
            enterTransition = { transitions.enterForward },
            exitTransition = { transitions.exitForward },
            popEnterTransition = { transitions.enterBack },
            popExitTransition = { transitions.exitBack },
            predictivePopEnterTransition = { transitions.enterGesture },
            predictivePopExitTransition = { edge -> transitions.exitGesture(edge) }
        ) {
            composable(HOME_ROUTE) {
                HomeScreen(
                    live = deviceInfo.live,
                    onDetails = dropUnlessResumed { navController.navigate(DETAILS_ROUTE) },
                    onTweaks = dropUnlessResumed { navController.navigate(TweaksRoute.MAIN.path) },
                    onSystem = dropUnlessResumed { navController.navigate(TweaksRoute.SYSTEM.path) },
                    onAppearance = dropUnlessResumed { navController.navigate(APPEARANCE_ROUTE) },
                    onProfiles = dropUnlessResumed { navController.navigate(TweaksRoute.PROFILES.path) },
                    onAdvice = dropUnlessResumed { navController.navigate(TweaksRoute.RECOMMENDED.path) },
                    onAccess = dropUnlessResumed { navController.navigate(TweaksRoute.ACCESS.path) },
                    onUpdate = dropUnlessResumed { navController.navigate(UPDATE_ROUTE) },
                    onSearch = dropUnlessResumed { navController.navigate(SEARCH_ROUTE) },
                    onBackup = dropUnlessResumed { navController.navigate(BACKUP_ROUTE) }
                )
            }
            composable(DETAILS_ROUTE) { DeviceDetailScreen(deviceInfo, onBack = navController.back()) }
            composable(SEARCH_ROUTE) { page -> SearchScreen({ if (page.isResumed) navController.navigate(it.path) }, navController.back()) }
            composable(BACKUP_ROUTE) { BackupScreen(onBack = navController.back()) }
            composable(UPDATE_ROUTE) { UpdateScreen(onBack = navController.back()) }
            composable(APPEARANCE_ROUTE) { AppearanceScreen(appearance, onAppearance, onBack = navController.back()) }
            TweaksRoute.entries.forEach { route ->
                composable(route.path) { page ->
                    TweakPage(route, onNavigate = { if (page.isResumed) navController.navigate(it.path) }, onBack = navController.back())
                }
            }
        }
    }
}

/**
 * Показники опитуємо лише для екранів, де їх видно, і тільки після переходу: перші дані заповнюють
 * увесь екран, і посеред анімації це був би помітний ривок.
 */
@Composable
private fun WatchDevice(deviceInfo: DeviceDetailViewModel, navController: NavHostController, route: String?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(route, lifecycle) {
        if (route != HOME_ROUTE && route != DETAILS_ROUTE) return@LaunchedEffect
        navController.visibleEntries.first { it.size <= 1 }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { deviceInfo.observe(detailed = route == DETAILS_ROUTE) }
    }
}

private val NavBackStackEntry.isResumed: Boolean get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

/** Друге натискання під час переходу закрило б і попередній екран. */
@Composable
private fun NavHostController.back(): () -> Unit = dropUnlessResumed { popBackStack() }
