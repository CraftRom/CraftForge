package com.craftforge.app.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.craftforge.app.R
import com.craftforge.app.ui.screens.TweaksRoute

/** Розділи нижньої панелі. [graph] об'єднує всі екрани розділу, [route] — його головний екран. */
enum class AppDestinations(
    val graph: String,
    val route: String,
    @param:StringRes val label: Int,
    val icon: ImageVector
) {
    HOME("home", "home/main", R.string.nav_home, Icons.Default.Home),
    TWEAKS("tweaks", TweaksRoute.MAIN.path, R.string.nav_tweaks, Icons.Default.Settings)
}

const val DETAILS_ROUTE = "home/details"
const val UPDATE_ROUTE = "home/update"
const val APPEARANCE_ROUTE = "home/appearance"
val TweaksRoute.path: String get() = "tweaks/${name.lowercase()}"
