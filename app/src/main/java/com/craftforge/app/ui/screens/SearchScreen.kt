package com.craftforge.app.ui.screens

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.data.HiddenAccess
import com.craftforge.app.data.HiddenSettingsResolver
import com.craftforge.app.data.ResolvedHiddenSetting
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.SystemFlag
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SystemProps
import com.craftforge.app.util.kernelOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class SettingEntry(val route: TweaksRoute, @param:StringRes val title: Int, @param:StringRes val subtitle: Int)

/** Те, що є на екранах застосунку. Чи підтримує параметр саме це ядро, видно вже на його екрані. */
internal val SETTINGS = listOf(
    SettingEntry(TweaksRoute.PROFILES, R.string.profiles_title, R.string.profiles_subtitle),
    SettingEntry(TweaksRoute.AUTO, R.string.auto_title, R.string.auto_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.tweaks_cpu_config, R.string.tweaks_cpu_config_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_governor_all, R.string.cpu_governor_all_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.common_max_frequency, R.string.cpu_max_freq_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.common_min_frequency, R.string.cpu_min_freq_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_eas, R.string.cpu_eas_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_sched_boost, R.string.cpu_sched_boost_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_migrate, R.string.cpu_migrate_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_early_migrate, R.string.cpu_early_migrate_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_group_migrate, R.string.cpu_group_migrate_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_init_util, R.string.cpu_init_util_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_autogroup, R.string.cpu_autogroup_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_capacity_margin, R.string.cpu_capacity_margin_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_schedutil_rate, R.string.cpu_schedutil_rate_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.probe_down_rate, R.string.probe_down_rate_help),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_shared_rate, R.string.cpu_shared_rate_help),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_hispeed, R.string.cpu_hispeed_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_touchboost, R.string.cpu_touchboost_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.cpu_thermal, R.string.cpu_thermal_subtitle),
    SettingEntry(TweaksRoute.CPU_CONFIG, R.string.support_core_switch, R.string.cpu_core_subtitle),
    SettingEntry(TweaksRoute.SCHEMES, R.string.schemes_title, R.string.schemes_subtitle),
    SettingEntry(TweaksRoute.RECOMMENDED, R.string.advice_title, R.string.advice_subtitle),
    SettingEntry(TweaksRoute.ACCESS, R.string.perm_title, R.string.perm_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_title, R.string.tasks_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_top_min, R.string.tasks_top_min_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_fg_min, R.string.tasks_fg_min_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_bg_max, R.string.tasks_bg_max_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_fg_cpus, R.string.tasks_fg_cpus_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_bg_cpus, R.string.tasks_bg_cpus_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_sysbg_cpus, R.string.tasks_sysbg_cpus_subtitle),
    SettingEntry(TweaksRoute.TASKS_CONFIG, R.string.tasks_restricted_cpus, R.string.tasks_restricted_cpus_subtitle),
    SettingEntry(TweaksRoute.BATTERY, R.string.charge_limit, R.string.charge_limit_text),
    SettingEntry(TweaksRoute.APP_USAGE, R.string.usage_title, R.string.usage_subtitle),
    SettingEntry(TweaksRoute.APP_POWER, R.string.power_title, R.string.power_subtitle),
    SettingEntry(TweaksRoute.MODES, R.string.modes_title, R.string.modes_subtitle),
    SettingEntry(TweaksRoute.WAKE, R.string.wake_title, R.string.wake_subtitle),
    SettingEntry(TweaksRoute.REFRESH_RATE, R.string.rate_title, R.string.rate_subtitle),
    SettingEntry(TweaksRoute.BOOT_LOG, R.string.boot_title, R.string.boot_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.tweaks_gpu_config, R.string.tweaks_gpu_config_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.gpu_governor, R.string.gpu_governor_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.common_max_frequency, R.string.gpu_max_freq_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.common_min_frequency, R.string.gpu_min_freq_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.gpu_idler, R.string.gpu_idler_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.gpu_idle_timer, R.string.gpu_idle_timer_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.gpu_power_policy, R.string.gpu_power_policy_subtitle),
    SettingEntry(TweaksRoute.GPU_CONFIG, R.string.gpu_boost, R.string.gpu_boost_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.tweaks_io_config, R.string.tweaks_io_config_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_scheduler_title, R.string.io_scheduler_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_readahead_title, R.string.io_readahead_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_queue_depth_title, R.string.io_queue_depth_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_add_random_title, R.string.io_add_random_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_iostats_title, R.string.io_iostats_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.care_trim, R.string.care_trim_help),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_zram_title, R.string.io_zram_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_zram_size_title, R.string.io_zram_size_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_zram_recomp_title, R.string.io_zram_recomp_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_zram_swappiness_title, R.string.io_zram_swappiness_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_page_cluster_title, R.string.io_page_cluster_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_vfs_title, R.string.io_vfs_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_mglru_title, R.string.io_mglru_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_watermark_title, R.string.io_watermark_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_dirty_ratio_title, R.string.io_dirty_ratio_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_dirty_bg_ratio_title, R.string.io_dirty_bg_ratio_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_dirty_expire_title, R.string.io_dirty_expire_subtitle),
    SettingEntry(TweaksRoute.IO_CONFIG, R.string.io_dirty_writeback_title, R.string.io_dirty_writeback_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.tweaks_net_config, R.string.tweaks_net_config_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.net_tcp, R.string.net_tcp_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.net_tfo, R.string.net_tfo_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.net_ecn, R.string.net_ecn_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.net_window, R.string.net_window_subtitle),
    SettingEntry(TweaksRoute.NET_CONFIG, R.string.net_ipv6_off, R.string.net_ipv6_off_subtitle),
    SettingEntry(TweaksRoute.SUPPORT, R.string.support_title, R.string.support_subtitle),
    SettingEntry(TweaksRoute.MEASURE, R.string.measure_title, R.string.measure_subtitle),
    SettingEntry(TweaksRoute.BATTERY, R.string.battery_history, R.string.battery_history_subtitle),
    SettingEntry(TweaksRoute.BATTERY, R.string.battery_record, R.string.battery_record_text),
    SettingEntry(TweaksRoute.NIGHTS, R.string.battery_nights, R.string.nights_open_text),
    SettingEntry(TweaksRoute.BATTERY, R.string.battery_alert_charged, R.string.battery_alert_charged_text),
    SettingEntry(TweaksRoute.BATTERY, R.string.battery_alert_hot, R.string.battery_alert_hot_text),
    SettingEntry(TweaksRoute.MAIN, R.string.tweaks_run_background, R.string.tweaks_run_background_subtitle),
    SettingEntry(TweaksRoute.MAIN, R.string.tweaks_apply_boot, R.string.tweaks_apply_boot_subtitle),
    SettingEntry(TweaksRoute.MAIN, R.string.trial_setting, R.string.trial_setting_subtitle),
    SettingEntry(TweaksRoute.ACCESS, R.string.access_title, R.string.access_subtitle),
    SettingEntry(TweaksRoute.DNS, R.string.hidden_private_dns, R.string.dns_subtitle),
    SettingEntry(TweaksRoute.NET_BLOCKS, R.string.block_title, R.string.block_subtitle),
    SettingEntry(TweaksRoute.DENSITY, R.string.density_title, R.string.density_subtitle),
    SettingEntry(TweaksRoute.GRANTS, R.string.grants_title, R.string.grants_subtitle),
    SettingEntry(TweaksRoute.APPS, R.string.apps_title, R.string.apps_subtitle),
) + kernelOptions.filterNot { it.isRepair }.map { SettingEntry(screenOf(it.group), it.title, it.help) }

/** Екран, на якому [ExtraControls] показує цю групу. */
internal fun screenOf(group: String) = when (group) {
    "Cpu" -> TweaksRoute.CPU_CONFIG
    "Tasks" -> TweaksRoute.TASKS_CONFIG
    "Io" -> TweaksRoute.IO_CONFIG
    "Net" -> TweaksRoute.NET_CONFIG
    else -> error("Unknown group: $group")
}

/** @param hidden екран системи; без нього відкриваємо [route] у самому застосунку. */
internal data class Found(val title: String, val subtitle: String, val route: TweaksRoute, val hidden: ResolvedHiddenSetting? = null)

private const val APOSTROPHES = "\u2019\u02BC\u0060"

private fun String.forSearch() = lowercase().map { if (it in APOSTROPHES) '\'' else it }.joinToString("")

/** Мають знайтися всі слова запиту; збіги в назві — перші. */
internal fun search(items: List<Found>, query: String): List<Found> {
    val words = query.forSearch().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return emptyList()
    return items.mapNotNull { item ->
        val title = item.title.forSearch()
        val all = title + " " + item.subtitle.forSearch()
        if (words.all(all::contains)) item to words.count { it !in title } else null
    }.sortedBy { it.second }.map { it.first }
}

internal fun ownSettings(resources: Resources, isRooted: Boolean): List<Found> {
    val flags = SystemFlag.availableOn(DeviceFacts.detectRom(SystemProps::get)).map { SettingEntry(TweaksRoute.HIDDEN_ROOT, it.title, it.description) }
    // Без root картка сховища стоїть у системному меню: екран твіків там закритий.
    val settings = if (isRooted) SETTINGS else SETTINGS.map { if (it.title == R.string.care_trim) it.copy(route = TweaksRoute.SYSTEM) else it }
    return (settings + flags).map { Found(resources.getString(it.title), resources.getString(it.subtitle), it.route) }
}

@Composable
fun SearchScreen(onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val resolver = remember { HiddenSettingsResolver(context) }
    var items by remember { mutableStateOf<List<Found>>(emptyList()) }
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }

    LaunchedEffect(shizuku) {
        items = withContext(Dispatchers.IO) {
            val isRooted = RootManager.hasRoot()
            ownSettings(resources, isRooted) + resolver.resolve()
                .filter { it.access == HiddenAccess.DIRECT || isRooted || (it.worksWithShell && shizuku == ShizukuState.READY) }
                .map { Found(resources.getString(it.setting.title), resources.getString(it.setting.description), TweaksRoute.HIDDEN, it) }
        }
    }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }

    ConfigScreenLayout(title = stringResource(R.string.search_title), styles = styles, onBack = onBack) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
            placeholder = { Text(stringResource(R.string.search_hint)) },
            leadingIcon = { Icon(AppIcons.Search, contentDescription = null) },
            singleLine = true
        )
        val found = remember(items, query) { search(items, query) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                when {
                    query.isBlank() -> Unit
                    found.isEmpty() -> StyledBlockCard(title = "", styles = styles) {
                        SettingsRow(stringResource(R.string.search_empty), stringResource(R.string.search_empty_text), styles = styles)
                    }
                    else -> {
                        val (system, own) = found.partition { it.hidden != null }
                        ResultCard(R.string.search_own, own, styles) { onNavigate(it.route) }
                        ResultCard(R.string.search_system, system, styles) { item -> item.hidden?.let { openHidden(context, resolver, it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultCard(@StringRes title: Int, items: List<Found>, styles: InfoCardStyles, onClick: (Found) -> Unit) {
    if (items.isEmpty()) return
    StyledBlockCard(title = stringResource(title), styles = styles) {
        items.forEachIndexed { index, item ->
            if (index > 0) SettingsDivider(styles)
            SettingsNavigationRow(item.title, item.subtitle, styles) { onClick(item) }
        }
    }
}
