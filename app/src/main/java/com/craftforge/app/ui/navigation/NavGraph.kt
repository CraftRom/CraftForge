package com.craftforge.app.ui.navigation

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import com.craftforge.app.ui.components.TrialBanner
import com.craftforge.app.ui.screens.AppearanceScreen
import com.craftforge.app.ui.screens.DeviceDetailScreen
import com.craftforge.app.ui.screens.HomeScreen
import com.craftforge.app.ui.screens.TweakPage
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.screens.UpdateScreen
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.TweakTrial

@Composable
fun CraftForgeApp(
    deviceInfo: DeviceDetailViewModel,
    appearance: Appearance,
    onAppearance: (Appearance) -> Unit,
    navController: NavHostController = rememberNavController()
) {
    val entry by navController.currentBackStackEntryAsState()
    val tab = AppDestinations.entries.find { it.graph == entry?.destination?.parent?.route } ?: AppDestinations.HOME

    WatchDevice(deviceInfo, entry?.destination?.route)

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            AppDestinations.entries.forEach { destination ->
                item(
                    icon = { Icon(destination.icon, contentDescription = null) },
                    label = { Text(stringResource(destination.label)) },
                    selected = tab == destination,
                    onClick = { navController.openTab(destination, isCurrent = tab == destination) }
                )
            }
        }
    ) {
        val trial = TweakTrial.default
        val pending = trial?.pending?.collectAsStateWithLifecycle()?.value
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = { TrialBanner(pending, onKeep = { trial?.keep() }, onRevert = { trial?.revert() }) }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = AppDestinations.HOME.graph,
                modifier = Modifier.padding(innerPadding),
                enterTransition = { enterForward() },
                exitTransition = { exitForward() },
                popEnterTransition = { enterBack() },
                popExitTransition = { exitBack() }
            ) {
                navigation(startDestination = AppDestinations.HOME.route, route = AppDestinations.HOME.graph) {
                    composable(AppDestinations.HOME.route) {
                        HomeScreen(
                            live = deviceInfo.live,
                            onDetails = dropUnlessResumed { navController.navigate(DETAILS_ROUTE) },
                            onTweaks = dropUnlessResumed { navController.navigate(TweaksRoute.MAIN.path) },
                            onSystem = dropUnlessResumed { navController.navigate(TweaksRoute.SYSTEM.path) },
                            onAppearance = dropUnlessResumed { navController.navigate(APPEARANCE_ROUTE) },
                            onProfiles = dropUnlessResumed { navController.navigate(TweaksRoute.PROFILES.path) },
                            onAccess = dropUnlessResumed { navController.navigate(TweaksRoute.ACCESS.path) },
                            onUpdate = dropUnlessResumed { navController.navigate(UPDATE_ROUTE) }
                        )
                    }
                    composable(DETAILS_ROUTE) { DeviceDetailScreen(deviceInfo, onBack = navController.back()) }
                    composable(UPDATE_ROUTE) { UpdateScreen(onBack = navController.back()) }
                    composable(APPEARANCE_ROUTE) { AppearanceScreen(appearance, onAppearance, onBack = navController.back()) }
                }
                listOf(AppDestinations.TWEAKS, AppDestinations.SYSTEM).forEach { section ->
                    navigation(startDestination = section.route, route = section.graph) {
                        TweaksRoute.entries.filter { it.isSystem == (section == AppDestinations.SYSTEM) }.forEach { route ->
                            composable(route.path) { page ->
                                TweakPage(route, onNavigate = { if (page.isResumed) navController.navigate(it.path) }, onBack = navController.back())
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Показники опитуємо лише для екранів, де їх видно. */
@Composable
private fun WatchDevice(deviceInfo: DeviceDetailViewModel, route: String?) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(route, lifecycle) {
        if (route != AppDestinations.HOME.route && route != DETAILS_ROUTE) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { deviceInfo.observe(detailed = route == DETAILS_ROUTE) }
    }
}

private val NavBackStackEntry.isResumed: Boolean get() = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

/** Друге натискання під час переходу закрило б і попередній екран. */
@Composable
private fun NavHostController.back(): () -> Unit = dropUnlessResumed { popBackStack() }

/** Кожен розділ пам'ятає свій екран; повторне натискання повертає до його початку. */
internal fun NavHostController.openTab(tab: AppDestinations, isCurrent: Boolean) {
    if (isCurrent && popBackStack(tab.route, inclusive = false)) return
    navigate(tab.graph) {
        popUpTo(graph.findStartDestination().id) { saveState = !isCurrent }
        launchSingleTop = true
        restoreState = !isCurrent
    }
}
