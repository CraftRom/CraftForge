package com.craftforge.app.ui.screens

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.LeadingIconTab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.data.BYTES_IN_GB
import com.craftforge.app.data.DeviceInfoSection
import com.craftforge.app.data.LivePart
import com.craftforge.app.data.LiveSeries
import com.craftforge.app.data.LiveStats
import com.craftforge.app.ui.components.CoresCard
import com.craftforge.app.ui.components.GaugeColumn
import com.craftforge.app.ui.components.InfoSectionCard
import com.craftforge.app.ui.components.LevelRow
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.components.MetricCard
import com.craftforge.app.ui.components.fittedRange
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.ui.viewmodel.DeviceDetailViewModel
import com.craftforge.app.util.PermissionManager
import kotlinx.coroutines.launch

/** @param parts живі показники вкладки: доки її не видно, їх не читаємо. */
enum class InfoTab(@param:StringRes val title: Int, val icon: ImageVector, val parts: Set<LivePart> = emptySet()) {
    OVERVIEW(R.string.detail_tab_overview, AppIcons.Device, setOf(LivePart.MEMORY, LivePart.BATTERY)),
    SYSTEM(R.string.detail_tab_system, AppIcons.Info),
    CPU_GPU(R.string.detail_tab_cpu_gpu, AppIcons.Cpu, setOf(LivePart.CPU)),
    MEMORY(R.string.detail_tab_memory, AppIcons.Memory, setOf(LivePart.MEMORY)),
    BATTERY(R.string.detail_tab_battery, AppIcons.Battery, setOf(LivePart.BATTERY)),
    DISPLAY(R.string.detail_tab_display, AppIcons.Camera, setOf(LivePart.DISPLAY)),
    CONNECTIVITY(R.string.detail_tab_connectivity, AppIcons.Wifi, setOf(LivePart.NETWORK))
}

@Composable
fun DeviceDetailScreen(viewModel: DeviceDetailViewModel, onBack: () -> Unit) {
    AskPhonePermission()
    val styles = infoCardStyles()
    val pager = rememberPagerState { InfoTab.entries.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager, viewModel) {
        // Під час гортання видно дві вкладки, і свіжими мають бути обидві.
        snapshotFlow { pager.layoutInfo.visiblePagesInfo.map { it.index } }
            .collect { pages -> if (pages.isNotEmpty()) viewModel.show(pages.flatMap { InfoTab.entries[it].parts }.toSet()) }
    }

    ConfigScreenLayout(title = stringResource(R.string.detail_title), styles = styles, onBack = onBack) {
        PrimaryScrollableTabRow(
            selectedTabIndex = pager.currentPage,
            containerColor = MaterialTheme.colorScheme.background,
            contentColor = styles.accentColor,
            edgePadding = 8.dp
        ) {
            InfoTab.entries.forEachIndexed { index, tab ->
                LeadingIconTab(
                    selected = pager.currentPage == index,
                    onClick = { scope.launch { pager.animateScrollToPage(index) } },
                    unselectedContentColor = styles.mutedTextColor,
                    icon = { Icon(tab.icon, contentDescription = null) },
                    text = { Text(stringResource(tab.title), maxLines = 1, style = MaterialTheme.typography.labelLarge) }
                )
            }
        }
        // Дані читає лише видима сторінка: решта від щосекундних оновлень не перемальовується.
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val tab = InfoTab.entries[page]
            val sections = when (tab) {
                InfoTab.OVERVIEW -> viewModel.overviewData
                InfoTab.SYSTEM -> viewModel.systemData
                InfoTab.CPU_GPU -> viewModel.cpuGpuData
                InfoTab.MEMORY -> viewModel.memoryData
                InfoTab.BATTERY -> viewModel.batteryDetailsData
                InfoTab.DISPLAY -> viewModel.displayCameraData
                InfoTab.CONNECTIVITY -> viewModel.connectivityData
            }
            InfoPage(tab, sections.value, viewModel.live.value)
        }
    }
}

/** Без дозволу решта даних однаково доступна, тож питаємо один раз за відкриття. */
@Composable
private fun AskPhonePermission() {
    val app = LocalContext.current.applicationContext
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) Toast.makeText(app, R.string.permission_phone_denied, Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(Unit) {
        if (!asked && !PermissionManager.hasPermission(app, Manifest.permission.READ_PHONE_STATE)) {
            asked = true
            launcher.launch(Manifest.permission.READ_PHONE_STATE)
        }
    }
}

@Composable
fun InfoPage(tab: InfoTab, sections: List<DeviceInfoSection>, live: LiveStats) {
    val styles = infoCardStyles()
    val warning = MaterialTheme.colorScheme.error
    val heat = MaterialTheme.colorScheme.tertiary
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        when (tab) {
            InfoTab.OVERVIEW -> {
                item(key = "now") { NowCard(live, styles, warning) }
                ram(live, styles)
            }
            InfoTab.CPU_GPU -> {
                if (live.cores.isNotEmpty()) item(key = "cores") { CoresCard(live.cores, styles) }
                metric(R.string.info_cpu_temp, live.cpuTemperature, ::celsius, live.cpuSensor.orEmpty(), heat, styles)
                if (live.gpuLoad.points.isNotEmpty()) item(key = R.string.info_gpu_load) {
                    MetricCard(stringResource(R.string.info_gpu_load), percent(live.gpuLoad.points.last()), live.gpuMhz?.let { "$it MHz" }.orEmpty(), live.gpuLoad, ::percent, styles = styles)
                }
            }
            InfoTab.MEMORY -> {
                ram(live, styles)
                if (live.storageTotalBytes > 0) item(key = "storage") {
                    StyledBlockCard(title = "", styles = styles) {
                        LevelRow(stringResource(R.string.block_storage), storageNote(live), live.storagePercent, levelColor(live.storagePercent, styles, warning), styles)
                    }
                }
            }
            InfoTab.BATTERY -> {
                metric(R.string.battery_power, live.batteryPower, ::watts, live.batteryStatus, null, styles, startAtZero = true)
                metric(R.string.battery_temperature, live.batteryTemperature, ::celsius, "", heat, styles)
            }
            else -> Unit
        }
        if (sections.isEmpty()) {
            item(key = "loading") { LoadingCards(styles) }
        } else {
            items(sections, key = { it.title }) { section -> InfoSectionCard(section, styles) }
        }
    }
}

internal fun celsius(value: Float) = "%.1f°C".format(value)
private fun watts(value: Float) = "%.1f W".format(value)
private fun percent(value: Float) = "${value.toInt()}%"

@Composable
private fun storageNote(live: LiveStats) = stringResource(
    R.string.block_storage_free,
    live.storageFreeBytes.toDouble() / BYTES_IN_GB,
    live.storageTotalBytes.toDouble() / BYTES_IN_GB
)

private fun levelColor(percent: Int, styles: InfoCardStyles, warning: Color) = if (percent >= 90) warning else styles.accentColor

private fun LazyListScope.ram(live: LiveStats, styles: InfoCardStyles) {
    if (live.ramTotalMb > 0) item(key = "ram") {
        MetricCard(
            title = stringResource(R.string.block_ram),
            value = "${live.ramPercent}%",
            note = stringResource(R.string.block_ram_used, live.ramUsedMb, live.ramTotalMb),
            series = live.ram,
            format = ::percent,
            styles = styles
        )
    }
}

/** Графік зі шкалою навколо значень; якщо даних немає, картки теж немає. */
internal fun LazyListScope.metric(
    @StringRes title: Int,
    series: LiveSeries,
    format: (Float) -> String,
    note: String,
    color: Color?,
    styles: InfoCardStyles,
    startAtZero: Boolean = false
) {
    val value = series.last ?: return
    item(key = title) {
        MetricCard(stringResource(title), format(value), note, series, format, fittedRange(series.points, startAtZero), color ?: styles.accentColor, styles)
    }
}

@Composable
internal fun NowCard(live: LiveStats, styles: InfoCardStyles, warning: Color) {
    val battery = live.batteryPercent
    StyledBlockCard(title = stringResource(R.string.detail_now), styles = styles) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 16.dp)) {
            GaugeColumn(
                stringResource(R.string.detail_tab_battery),
                live.batteryTemperature.last?.let(::celsius) ?: "—",
                battery,
                when {
                    live.isCharging -> MaterialTheme.colorScheme.tertiary
                    battery != null && battery <= 15 -> warning
                    else -> styles.accentColor
                },
                Modifier.weight(1f),
                styles
            )
            GaugeColumn(
                stringResource(R.string.detail_storage),
                "${(live.storageTotalBytes - live.storageFreeBytes) / BYTES_IN_GB} / ${live.storageTotalBytes / BYTES_IN_GB} GB",
                live.storagePercent,
                levelColor(live.storagePercent, styles, warning),
                Modifier.weight(1f),
                styles
            )
            GaugeColumn(
                stringResource(R.string.detail_ram),
                "%.1f / %.1f GB".format(live.ramUsedMb / 1024f, live.ramTotalMb / 1024f),
                live.ramPercent,
                levelColor(live.ramPercent, styles, warning),
                Modifier.weight(1f),
                styles
            )
        }
    }
}
