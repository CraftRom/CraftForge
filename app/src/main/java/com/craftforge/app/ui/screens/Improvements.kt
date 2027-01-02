package com.craftforge.app.ui.screens

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.util.Advice
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CpuTweak
import com.craftforge.app.util.DeviceTraits
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.Recommendations
import com.craftforge.app.util.SchemeGoal
import com.craftforge.app.util.SchemeKind
import com.craftforge.app.util.Schemes
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.kernelOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * Що варто поліпшити на сторінці налаштувань ядра.
 *
 * @param isScheme є у збалансованій схемі; інакше це окрема порада.
 */
internal data class Improvement(val route: TweaksRoute, val key: String, val isScheme: Boolean)

internal object Improvements {

    /** null, доки не пораховано. Перший розрахунок робить заставка. */
    val latest = MutableStateFlow<List<Improvement>?>(null)

    /** Вибране користувачем не вважаємо помилкою: радимо лише там, де він ще нічого не вирішив. */
    suspend fun refresh(prefs: SharedPreferences, auto: AutoProfiles) = withContext(Dispatchers.IO) {
        val saved = auto.base(prefs)
        val schemes = DeviceTraits.detect()?.let { traits ->
            SchemeKind.entries.flatMap { Schemes.default.plan(saved, traits, it, SchemeGoal.BALANCED).changes }.filter { it.target != null }.map { it.key }
        }.orEmpty()
        latest.value = merge(schemes, Recommendations.default.find(prefs).map { it.advice }, saved.keys)
    }

    internal fun merge(schemes: List<String>, advice: List<Advice>, chosen: Set<String>): List<Improvement> =
        // Порада означає, що значення шкодить, тож її показуємо й тоді, коли воно вибране вручну.
        (advice.map { Improvement(routeOf(it.key), it.key, isScheme = false) } + schemes.filterNot(chosen::contains).map { Improvement(routeOf(it), it, isScheme = true) })
            .groupBy { it.key }.values.map { same -> same.firstOrNull { it.isScheme } ?: same.first() }

    /** Сторінка, на якій лежить параметр. */
    internal fun routeOf(key: String): TweaksRoute {
        kernelOptions.firstOrNull { it.key == key }?.let { return screenOf(it.group) }
        return when {
            key.startsWith("saved_uclamp_") || key.startsWith("saved_cpuset_") -> TweaksRoute.TASKS_CONFIG
            key.startsWith("cluster_") || CpuTweak.entries.any { key in it.prefKeys } -> TweaksRoute.CPU_CONFIG
            else -> TweaksRoute.IO_CONFIG
        }
    }
}

/** Знає відповідь одразу після заставки й рахує її знову після кожної зміни твіків. */
@Composable
internal fun rememberImprovements(isRooted: Boolean): List<Improvement> {
    val context = LocalContext.current
    val prefs = remember { TweakPrefs.open(context) }
    val auto = remember { AutoProfiles.get(context) }
    val saved by rememberFromPrefs(prefs) { TweakPrefs.saved(prefs) }
    val found by Improvements.latest.collectAsStateWithLifecycle()
    LaunchedEffect(isRooted, saved) { if (isRooted) NodeLoads.load { Improvements.refresh(prefs, auto) } }
    return if (isRooted) found.orEmpty() else emptyList()
}

@Composable
internal fun improvementCount(all: List<Improvement>, route: TweaksRoute): String? =
    all.count { it.route == route }.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.improvements_count, it, it) }

/** На самій сторінці — що саме можна поліпшити, з переходом туди, де це робиться однією кнопкою. */
@Composable
internal fun ImprovementsCard(route: TweaksRoute, styles: InfoCardStyles, onNavigate: (TweaksRoute) -> Unit) =
    ImprovementsCard(rememberImprovements(isRooted = true).filter { it.route == route }, styles, onNavigate)

@Composable
internal fun ImprovementsCard(items: List<Improvement>, styles: InfoCardStyles, onNavigate: (TweaksRoute) -> Unit) {
    if (items.isEmpty()) return
    StyledBlockCard(title = "", styles = styles) {
        SettingsNavigationRow(
            title = pluralStringResource(R.plurals.improvements_count, items.size, items.size),
            subtitle = items.map { stringResource(titleOf(it.key)) }.distinct().joinToString(),
            styles = styles, icon = AppIcons.Better
        ) { onNavigate(if (items.any { it.isScheme }) TweaksRoute.SCHEMES else TweaksRoute.RECOMMENDED) }
    }
}
