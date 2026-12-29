package com.craftforge.app.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.WakeReport
import com.craftforge.app.util.WakeSource
import com.craftforge.app.util.WakeStats

@Composable
fun WakeScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val hasAccess = isRooted || shizuku == ShizukuState.READY
    var report by remember { mutableStateOf<WakeReport?>(null) }
    var isLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(hasAccess) {
        if (!hasAccess) return@LaunchedEffect
        report = CrashLog.loadOrNull("WakeStats") { WakeStats.open(app).read() }
        isLoaded = true
    }
    ConfigScreenLayout(title = stringResource(R.string.wake_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            FadeSwitch(Triple(hasAccess, isLoaded, report), key = { Triple(it.first, it.second, it.third == null) }) { (hasAccess, isLoaded, now) ->
                when {
                    !hasAccess -> StyledBlockCard(title = "", styles = styles) {
                        SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.wake_needs_access), styles, AppIcons.Shizuku, onClick = onAccess)
                    }
                    !isLoaded -> LoadingCards(styles)
                    now == null -> StyledBlockCard(title = "", styles = styles) {
                        SettingsRow(stringResource(R.string.power_refused), stringResource(R.string.power_refused_text), styles = styles)
                    }
                    else -> WakeCards(now, styles)
                }
            }
        }
    }
}

@Composable
internal fun WakeCards(report: WakeReport, styles: InfoCardStyles = infoCardStyles()) {
    StyledBlockCard(title = stringResource(R.string.wake_summary), styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val off = report.screenOffMs
            val awake = report.awakeMs
            if (off != null && awake != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StateValue(R.string.wake_screen_off, duration(off), styles)
                val percent = if (off > 0) (awake * 100 / off).toInt().coerceIn(0, 100) else 0
                StateValue(R.string.wake_awake, stringResource(R.string.wake_awake_share, duration(awake), percent), styles)
            }
            Text(stringResource(R.string.wake_hint), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
        }
    }
    WakeList(R.string.wake_apps, report.apps, styles)
    WakeList(R.string.wake_reasons, report.reasons, styles)
    WakeList(R.string.wake_kernel, report.kernel, styles)
}

@Composable
private fun WakeList(@StringRes title: Int, sources: List<WakeSource>, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(title), styles = styles) {
    if (sources.isEmpty()) SettingsRow(stringResource(R.string.wake_empty), "", styles = styles)
    sources.forEachIndexed { index, source ->
        if (index > 0) SettingsDivider(styles)
        val time = if (source.timeMs < 60_000) stringResource(R.string.wake_seconds, source.timeMs / 1000) else duration(source.timeMs)
        val row = stringResource(R.string.wake_row, time, source.count)
        SettingsRow(source.name ?: stringResource(R.string.power_android), (listOf(row) + source.details).joinToString("\n"), styles = styles)
    }
}
