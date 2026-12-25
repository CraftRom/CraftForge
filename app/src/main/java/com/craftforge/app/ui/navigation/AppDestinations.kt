package com.craftforge.app.ui.navigation

import com.craftforge.app.ui.screens.TweaksRoute

const val HOME_ROUTE = "home/main"
const val DETAILS_ROUTE = "home/details"
const val UPDATE_ROUTE = "home/update"
const val SEARCH_ROUTE = "home/search"
const val BACKUP_ROUTE = "home/backup"
const val APPEARANCE_ROUTE = "home/appearance"
val TweaksRoute.path: String get() = "${if (isSystem) "system" else "tweaks"}/${name.lowercase()}"
