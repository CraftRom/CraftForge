package com.craftforge.app.ui.screens

import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AppControls
import com.craftforge.app.util.AppSize
import com.craftforge.app.util.AppUsageStats
import com.craftforge.app.util.AppUse
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.ForegroundApp
import com.craftforge.app.util.UsageReport
import kotlinx.coroutines.launch

internal enum class UsageSort(@param:StringRes val title: Int, val value: (AppUse) -> Long) {
    SCREEN(R.string.usage_sort_screen, { it.screenMs }),
    BACKGROUND(R.string.usage_sort_background, { it.traffic.backgroundBytes }),
    TRAFFIC(R.string.usage_sort_traffic, { it.traffic.totalBytes })
}

private sealed interface UsageState {
    data object Loading : UsageState
    data object Refused : UsageState
    data class Ready(val report: UsageReport) : UsageState
}

@Composable
fun AppUsageScreen(isRooted: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val styles = infoCardStyles()
    val scope = rememberCoroutineScope()
    val stats = remember { AppUsageStats.open(app) }
    val controls = remember { AppControls.open(app) }
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val canControl = isRooted || shizuku == ShizukuState.READY
    var hasAccess by remember { mutableStateOf(ForegroundApp.hasAccess(app)) }
    var isWeek by rememberSaveable { mutableStateOf(false) }
    var visits by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<UsageState>(UsageState.Loading) }
    LifecycleResumeEffect(Unit) {
        hasAccess = ForegroundApp.hasAccess(app)
        visits++
        onPauseOrDispose { }
    }
    LaunchedEffect(hasAccess, isWeek, visits) {
        // Перший показ екрана рахувати двічі нема потреби.
        if (!hasAccess || visits == 0) return@LaunchedEffect
        state = CrashLog.loadOrNull("AppUsage") { stats.report(if (isWeek) BatteryHistory.KEEP_MS else BatteryHistory.DAY_MS) }?.let(UsageState::Ready) ?: UsageState.Refused
    }

    ConfigScreenLayout(title = stringResource(R.string.usage_title), styles = styles, onBack = onBack) {
        if (!hasAccess) {
            StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(stringResource(R.string.auto_access), stringResource(R.string.usage_needs_access), styles, AppIcons.Measure) {
                    scope.launch {
                        if (grantUsageAccess(app)) hasAccess = true else openUsageAccess(context)
                    }
                }
            }
            return@ConfigScreenLayout
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            listOf(false to R.string.battery_day, true to R.string.battery_week).forEachIndexed { index, (week, title) ->
                SegmentedButton(isWeek == week, { isWeek = week }, SegmentedButtonDefaults.itemShape(index, 2)) { Text(stringResource(title)) }
            }
        }
        when (val now = state) {
            UsageState.Loading -> LoadingCards(styles)
            UsageState.Refused -> StyledBlockCard(title = "", styles = styles) {
                SettingsRow(stringResource(R.string.power_refused), stringResource(R.string.usage_refused_text), styles = styles)
            }
            is UsageState.Ready -> AppUsageList(now.report, styles, controls.takeIf { canControl })
        }
    }
}

@Composable
internal fun AppUsageList(report: UsageReport, styles: InfoCardStyles = infoCardStyles(), controls: AppControls? = null) {
    val context = LocalContext.current
    var chosen by rememberSaveable { mutableStateOf(UsageSort.SCREEN) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val sort = if (report.hasTraffic) chosen else UsageSort.SCREEN
    val shown = remember(report, sort) { report.apps.filter { sort.value(it) > 0 }.sortedByDescending(sort.value) }
    val top = shown.firstOrNull()?.let(sort.value) ?: 0L
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "total") {
            StyledBlockCard(title = "", styles = styles) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        StateValue(R.string.usage_screen_total, duration(report.screenMs), styles)
                        StateValue(R.string.usage_unlocks, report.unlocks.toString(), styles)
                        report.since?.let {
                            val format = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR
                            StateValue(R.string.usage_since, DateUtils.formatDateTime(context, it, format), styles)
                        }
                    }
                    if (sort == UsageSort.SCREEN) Text(stringResource(if (report.apps.any { it.drainPerHour != null }) R.string.usage_hint else R.string.usage_hint_empty), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                }
            }
        }
        if (controls != null) item(key = "optimize") {
            StyledBlockCard(title = "", styles = styles) { OptimizeRow(report.apps.filter { it.screenMs > 0 }.sortedByDescending { it.screenMs }.flatMap { it.packages }, styles) }
        }
        if (report.hasTraffic) item(key = "sort") {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
                UsageSort.entries.forEach { item -> FilterChip(sort == item, { chosen = item }, { Text(stringResource(item.title)) }) }
            }
        }
        if (shown.isEmpty()) item(key = "empty") {
            Text(stringResource(R.string.usage_empty), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor)
        }
        items(shown, key = { "app:" + it.key }) { item -> AppUsageRow(item, sort, top, styles) { selected = item.key } }
    }
    report.apps.firstOrNull { it.packages.isNotEmpty() && it.key == selected }?.let { item -> UsageDialog(item, report.hasTraffic, controls) { selected = null } }
}

@Composable
private fun AppUsageRow(item: AppUse, sort: UsageSort, top: Long, styles: InfoCardStyles, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(item.packages.isNotEmpty(), role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
) {
    AppIcon(item.packages.firstOrNull() ?: "android")
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(item.name ?: stringResource(R.string.power_android), style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
        val total = stringResource(R.string.usage_traffic_total, bytes(item.traffic.totalBytes))
        val background = stringResource(R.string.usage_traffic_background, bytes(item.traffic.backgroundBytes))
        val text = when (sort) {
            UsageSort.SCREEN -> listOfNotNull(duration(item.screenMs), item.drainPerHour?.let { stringResource(R.string.usage_drain, "%.1f".format(it)) })
            UsageSort.BACKGROUND -> listOf(background, total)
            UsageSort.TRAFFIC -> listOf(total, background)
        }
        Text(text.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
        if (top > 0) Box(
            Modifier.fillMaxWidth((sort.value(item).toFloat() / top).coerceIn(0.01f, 1f)).height(4.dp)
                .background(styles.accentColor, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
        )
    }
}

@Composable
private fun UsageDialog(item: AppUse, hasTraffic: Boolean, controls: AppControls?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val size by produceState<AppSize?>(null, item.key) { value = CrashLog.loadOrNull("AppSize") { AppUsageStats.size(context, item.packages) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(item.name.orEmpty()) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(item.packages.joinToString("\n"), style = MaterialTheme.typography.bodySmall)
                Fact(R.string.usage_sort_screen, duration(item.screenMs))
                Fact(R.string.usage_opens, item.opens.toString())
                item.lastUsedMs?.let { Fact(R.string.usage_last, DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()) }
                item.drainPerHour?.let { Fact(R.string.usage_drain_title, stringResource(R.string.usage_drain, "%.1f".format(it))) }
                if (hasTraffic) {
                    Fact(R.string.usage_sort_background, bytes(item.traffic.backgroundBytes))
                    Fact(R.string.usage_sort_traffic, bytes(item.traffic.totalBytes))
                }
                size?.let {
                    Fact(R.string.usage_size_app, bytes(it.appBytes))
                    Fact(R.string.usage_size_data, bytes(it.dataBytes))
                    Fact(R.string.usage_size_cache, bytes(it.cacheBytes))
                }
                if (controls != null) AppControlRows(item, controls)
                Text(stringResource(R.string.usage_limit_text), style = MaterialTheme.typography.bodySmall)
                TextButton({ open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${item.key}".toUri())) }) {
                    Text(stringResource(R.string.apps_info))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } }
    )
}

@Composable
private fun Fact(@StringRes label: Int, value: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun bytes(value: Long): String = Formatter.formatShortFileSize(LocalContext.current, value)
