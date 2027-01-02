package com.craftforge.app.ui.screens

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.BuildConfig
import com.craftforge.app.R
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.data.LiveStats
import com.craftforge.app.service.TweaksService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.components.InfoSectionCard
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.update.Updater
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.Recommendations
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.RootProblem
import com.craftforge.app.util.RootTool
import com.craftforge.app.util.ShizukuNeeds
import com.craftforge.app.util.SystemProps
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val STATUS_REFRESH_MS = 2_000L

@Composable
fun HomeScreen(
    live: State<LiveStats>,
    onDetails: () -> Unit,
    onTweaks: () -> Unit,
    onSystem: () -> Unit,
    onAppearance: () -> Unit,
    onUpdate: () -> Unit,
    onProfiles: () -> Unit,
    onAdvice: () -> Unit,
    onAccess: () -> Unit,
    onSearch: () -> Unit,
    onBackup: () -> Unit
) {
    val styles = infoCardStyles()
    val unknown = stringResource(R.string.common_unknown)
    val context = LocalContext.current
    val status = rememberTweakStatus()
    // Після кожної зміни твіків поради рахуємо знову.
    val adviceCount by produceState<Int?>(null, status.root, status.tweakCount) {
        if (status.root != true) value = null
        else NodeLoads.load { value = runCatching { Recommendations.default.find(TweakPrefs.open(context)).size }.getOrNull() }
    }
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val update by remember { Updater.get(context) }.state.collectAsStateWithLifecycle()
    val hiddenProps by SystemProps.hidden.collectAsStateWithLifecycle()
    LaunchedEffect(status.root, shizuku) { withContext(Dispatchers.IO) { SystemProps.loadHidden() } }
    val rom = remember(hiddenProps) { DeviceFacts.detectRom(SystemProps::get) }
    val android = "Android ${Build.VERSION.RELEASE}"
    val stats = live.value
    val heat = MaterialTheme.colorScheme.tertiary

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "title") {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
                    style = MaterialTheme.typography.headlineLarge,
                    color = styles.titleTextColor,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = listOfNotNull(rom?.let { "${it.name} ${it.version}".trim() }, android).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = styles.mutedTextColor
                )
            }
        }
        item(key = "now") { NowCard(stats, styles, MaterialTheme.colorScheme.error) }
        item(key = "tweaks") {
            StyledBlockCard(title = stringResource(R.string.home_status), styles = styles) {
                SettingsNavigationRow(
                    title = stringResource(R.string.info_root_access),
                    subtitle = if (status.root == false && shizuku == ShizukuState.READY) stringResource(R.string.home_shizuku) else stringResource(rootText(status)),
                    icon = AppIcons.Root,
                    styles = styles,
                    onClick = onAccess
                )
                if (status.paused.isNotEmpty() && shizuku != ShizukuState.READY) {
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.shizuku_needed_title),
                        subtitle = stringResource(R.string.home_paused, status.paused.map { stringResource(it) }.joinToString()),
                        icon = AppIcons.Warning,
                        styles = styles,
                        onClick = onAccess
                    )
                }
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.home_profile, context.profileTitle(status.profile)),
                    subtitle = status.trigger?.let { stringResource(R.string.auto_active_now, stringResource(it)) }
                        ?: stringResource(if (status.isWatched) R.string.home_service_on else R.string.home_service_off, status.tweakCount),
                    icon = AppIcons.Profiles,
                    styles = styles,
                    onClick = onProfiles
                )
                // Постійне місце порад — у «Системних твіках»; тут лише сповіщаємо, що вони є.
                adviceCount?.takeIf { it > 0 }?.let { count ->
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.advice_title),
                        subtitle = pluralStringResource(R.plurals.advice_count, count, count),
                        icon = AppIcons.Check,
                        styles = styles,
                        onClick = onAdvice
                    )
                }
            }
        }
        item(key = "links") {
            StyledBlockCard(title = stringResource(R.string.home_sections), styles = styles) {
                SettingsNavigationRow(
                    title = stringResource(R.string.search_title),
                    subtitle = stringResource(R.string.search_hint),
                    icon = AppIcons.Search,
                    styles = styles,
                    onClick = onSearch
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.detail_title),
                    subtitle = stringResource(R.string.detail_subtitle),
                    icon = AppIcons.Device,
                    styles = styles,
                    onClick = onDetails
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.tweaks_title),
                    subtitle = stringResource(R.string.tweaks_subtitle),
                    icon = AppIcons.Tweaks,
                    styles = styles,
                    onClick = onTweaks
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.system_title),
                    subtitle = stringResource(R.string.system_subtitle),
                    icon = AppIcons.System,
                    styles = styles,
                    onClick = onSystem
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.appearance_title),
                    subtitle = stringResource(R.string.appearance_subtitle),
                    icon = AppIcons.Appearance,
                    styles = styles,
                    onClick = onAppearance
                )
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.backup_title),
                    subtitle = stringResource(R.string.backup_subtitle),
                    icon = AppIcons.Backup,
                    styles = styles,
                    onClick = onBackup
                )
                SettingsDivider(styles)
                val newer = update.newer().firstOrNull()
                SettingsNavigationRow(
                    title = stringResource(R.string.update_title),
                    subtitle = if (newer != null) stringResource(R.string.update_home_new, newer.tag) else stringResource(R.string.update_home, BuildConfig.VERSION_NAME),
                    icon = AppIcons.Update,
                    styles = styles,
                    onClick = onUpdate
                )
            }
        }
        metric(R.string.info_cpu_temp, stats.cpuTemperature, ::celsius, "", heat, styles)
        item(key = "device") {
            InfoSectionCard(
                title = stringResource(R.string.home_device),
                rows = listOf(
                    stringResource(R.string.info_codename) to Build.DEVICE,
                    stringResource(R.string.info_android_version) to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                    stringResource(R.string.home_security_patch) to (Build.VERSION.SECURITY_PATCH ?: unknown),
                    stringResource(R.string.home_board) to "${Build.BOARD} (${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL})",
                    stringResource(R.string.home_kernel) to (System.getProperty("os.version") ?: unknown)
                ),
                styles = styles
            )
        }
    }
}

@StringRes
private fun rootText(status: TweakStatus) = when (status.root) {
    true -> R.string.value_root_granted
    false -> if (status.problem == RootProblem.NONE) R.string.common_none else R.string.home_root_ask
    null -> R.string.value_root_checking
}

/** @param trigger умова, за якою профіль увімкнено автоматично. */
private data class TweakStatus(
    val root: Boolean? = null,
    val problem: RootProblem = RootProblem.NONE,
    val profile: String = TweakProfiles.STOCK,
    val tweakCount: Int = 0,
    val isWatched: Boolean = false,
    @param:StringRes val trigger: Int? = null,
    /** Увімкнене, що без Shizuku не діє. */
    val paused: List<Int> = emptyList()
)

private fun readStatus(context: Context): TweakStatus {
    val prefs = TweakPrefs.open(context)
    val auto = AutoProfiles.get(context)
    val count = TweakPrefs.savedCount(prefs)
    val root = RootManager.rootState
    return TweakStatus(
        root = root,
        problem = if (root == false) RootProblem.of(RootManager.suFailures, RootTool.managerPackage(context) != null) else RootProblem.NONE,
        profile = TweakProfiles.open(context).activeRef(prefs, auto),
        tweakCount = count,
        isWatched = TweaksService.isRunning && count > 0,
        trigger = auto.active.value?.choice?.trigger?.label,
        paused = ShizukuNeeds.missing(context)
    )
}

/** Профіль може змінити й плитка в шторці, тож, поки екран видно, стан перечитуємо. */
@Composable
private fun rememberTweakStatus(): TweakStatus {
    val app = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember { mutableStateOf(TweakStatus(root = RootManager.rootState)) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                status = withContext(Dispatchers.IO) { readStatus(app) }
                delay(STATUS_REFRESH_MS)
            }
        }
    }
    return status
}
