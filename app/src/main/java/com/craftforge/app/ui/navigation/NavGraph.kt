package com.craftforge.app.ui.navigation

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.compose.*
import androidx.navigation.compose.NavHost
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.ui.components.TrialBanner
import com.craftforge.app.ui.screens.*
import com.craftforge.app.util.TweakTrial

@Composable
fun CraftForgeApp() {
    val navController = rememberNavController()
    val currentBackStack by navController.currentBackStackEntryAsState()
    val currentDestination = AppDestinations.entries.find {
        it.route == currentBackStack?.destination?.route
    } ?: AppDestinations.HOME

    NavigationSuiteScaffold(
        navigationSuiteItems = {
            AppDestinations.entries.forEach { destination ->
                item(
                    icon = { Icon(destination.icon, contentDescription = null) },
                    label = { Text(stringResource(destination.label)) },
                    selected = currentDestination == destination,
                    onClick = {
                        if (currentDestination != destination) {
                            navController.navigate(destination.route) {
                                popUpTo(AppDestinations.HOME.route)
                                launchSingleTop = true
                            }
                        }
                    }
                )
            }
        }
    ) {
        val trial = TweakTrial.default
        val pending = trial?.pending?.collectAsStateWithLifecycle()?.value
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            bottomBar = { TrialBanner(pending, onKeep = { trial?.keep() }, onRevert = { trial?.revert() }) }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = AppDestinations.HOME.route,
                modifier = Modifier.padding(innerPadding)
            ) {
                composable(AppDestinations.HOME.route) { HomeScreen() }
                composable(AppDestinations.TWEAKS.route) { TweaksScreen() }
            }
        }
    }
}
