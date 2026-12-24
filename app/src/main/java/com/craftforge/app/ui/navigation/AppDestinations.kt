package com.craftforge.app.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import com.craftforge.app.R

enum class AppDestinations(
    val route: String,
    @param:StringRes val label: Int,
    val icon: ImageVector
) {
    HOME("home", R.string.nav_home, Icons.Default.Home),
    TWEAKS("tweaks", R.string.nav_tweaks, Icons.Default.Settings)
}
