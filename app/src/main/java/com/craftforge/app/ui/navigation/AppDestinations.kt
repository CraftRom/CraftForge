package com.craftforge.app.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import com.craftforge.app.R
import com.craftforge.app.ui.screens.TweaksRoute
import com.craftforge.app.ui.theme.AppIcons

/** Розділи нижньої панелі. [graph] об'єднує всі екрани розділу, [route] — його головний екран. */
enum class AppDestinations(
    val graph: String,
    val route: String,
    @param:StringRes val label: Int,
    val icon: ImageVector
) {
    HOME("home", "home/main", R.string.nav_home, AppIcons.Home),
    TWEAKS("tweaks", TweaksRoute.MAIN.path, R.string.nav_tweaks, AppIcons.Tweaks),
    SYSTEM("system", TweaksRoute.SYSTEM.path, R.string.nav_system, AppIcons.System)
}

const val DETAILS_ROUTE = "home/details"
const val UPDATE_ROUTE = "home/update"
const val APPEARANCE_ROUTE = "home/appearance"
val TweaksRoute.path: String get() = "${if (isSystem) "system" else "tweaks"}/${name.lowercase()}"
