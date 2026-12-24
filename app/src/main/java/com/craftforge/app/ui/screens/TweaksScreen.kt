package com.craftforge.app.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoMode
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.DiagnosticsReport
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.TweakTrial
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.util.BackgroundAccess
import kotlinx.coroutines.flow.MutableStateFlow
import java.text.DateFormat
import java.util.Date
import com.craftforge.app.service.TweaksService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class TweaksRoute(val needsRoot: Boolean = true) {
    MAIN(needsRoot = false), PROFILES, AUTO, CPU_CONFIG, GPU_CONFIG, IO_CONFIG, NET_CONFIG, HIDDEN(needsRoot = false), HIDDEN_ROOT, SUPPORT,
    MEASURE(needsRoot = false), BATTERY(needsRoot = false), ACCESS, APPS(needsRoot = false)
}

private val NO_REVERTS = MutableStateFlow(0)

/** Один екран розділу твіків. Перевірка root і скасування ризикованих змін для всіх однакові. */
@Composable
fun TweakPage(route: TweaksRoute, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    var rootState by remember { mutableStateOf(RootManager.rootState) }
    val isRooted = rootState == true

    LaunchedEffect(route) {
        // Саме надані права, а не наявність файлу su: інакше після відмови екрани були б порожні.
        // Відкриття екрана, якому потрібен root, — це і є прохання перевірити ще раз.
        val retryNow = route.needsRoot && rootState == false
        rootState = withContext(Dispatchers.IO) { RootManager.hasRoot(retryNow) }
        if (rootState == true) withContext(Dispatchers.IO) { runCatching { KernelControlEngine.warmUpBackgroundScan() } }
    }

    if (route.needsRoot && rootState == null) return RootCheckScreen(onBack)

    // Після скасування екран має перечитати значення, які повернулися.
    val reverts by (TweakTrial.default?.reverts ?: NO_REVERTS).collectAsStateWithLifecycle()
    key(reverts) {
        when (route) {
            TweaksRoute.MAIN -> MainTweaksMenu(isRooted, onNavigate)
            TweaksRoute.PROFILES -> ProfilesScreen(isRooted, onBack)
            TweaksRoute.AUTO -> AutoProfilesScreen(isRooted, onBack)
            TweaksRoute.CPU_CONFIG -> CpuConfigScreen(isRooted, onBack)
            TweaksRoute.GPU_CONFIG -> GpuConfigScreen(isRooted, onBack)
            TweaksRoute.IO_CONFIG -> IoConfigScreen(isRooted, onBack)
            TweaksRoute.NET_CONFIG -> NetConfigScreen(isRooted, onBack)
            TweaksRoute.HIDDEN -> HiddenSettingsScreen(onBack)
            TweaksRoute.HIDDEN_ROOT -> HiddenRootSettingsScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.SUPPORT -> SupportScreen(isRooted, onBack)
            TweaksRoute.MEASURE -> MeasureScreen(onBack)
            TweaksRoute.BATTERY -> BatteryHistoryScreen(onBack)
            TweaksRoute.ACCESS -> AccessScreen(isRooted, onBack)
            TweaksRoute.APPS -> SystemAppsScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
        }
    }
}

/** Доки менеджер root чекає на відповідь, не стверджуємо, що доступу немає. */
@Composable
private fun RootCheckScreen(onBack: () -> Unit) {
    val styles = infoCardStyles()
    ConfigScreenLayout(title = stringResource(R.string.tweaks_title), styles = styles, onBack = onBack) {
        StyledBlockCard(title = "", styles = styles) {
            SettingsRow(
                title = stringResource(R.string.root_check_title),
                subtitle = stringResource(R.string.root_check_text),
                styles = styles
            )
        }
    }
}

/** Видно лише тоді, коли система справді обмежує роботу у фоні. */
@Composable
private fun BackgroundLimitRow(isRooted: Boolean, styles: InfoCardStyles) {
    val context = LocalContext.current
    val access = remember(context) { BackgroundAccess(context) }
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val isPrivileged = isRooted || shizuku == ShizukuState.READY
    val scope = rememberCoroutineScope()
    var isLimited by remember { mutableStateOf(false) }
    LifecycleResumeEffect(isPrivileged) {
        val check = scope.launch { isLimited = withContext(Dispatchers.IO) { access.isLimited(isPrivileged) } }
        onPauseOrDispose { check.cancel() }
    }
    if (!isLimited) return
    SettingsDivider(styles)
    SettingsNavigationRow(
        title = stringResource(R.string.background_limited),
        subtitle = stringResource(if (isPrivileged) R.string.background_limited_root else R.string.background_limited_text),
        icon = Icons.Default.BatteryAlert,
        styles = styles
    ) {
        scope.launch {
            isLimited = withContext(Dispatchers.IO) {
                if (isPrivileged) access.allow()
                access.isLimited(isPrivileged)
            }
            if (isLimited) access.openSettings(context)
        }
    }
}

@Composable
fun MainTweaksMenu(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit) {
    val context = LocalContext.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()

    val runInBg by TweaksService.running.collectAsStateWithLifecycle()
    var savedCount by remember { mutableIntStateOf(TweakPrefs.savedCount(prefs)) }
    val scope = rememberCoroutineScope()
    var isExporting by remember { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var runOnBoot by remember { mutableStateOf(prefs.getBoolean("run_on_boot", false)) }

    var isTrialEnabled by remember { mutableStateOf(TweakTrial.default?.isEnabled != false) }
    var crashes by remember { mutableStateOf<List<CrashLog.Crash>>(emptyList()) }
    var showCrashes by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { crashes = withContext(Dispatchers.IO) { CrashLog.open(context).list() } }

    if (showCrashes && crashes.isNotEmpty()) {
        CrashDialog(crashes, onDismiss = { showCrashes = false }) {
            showCrashes = false
            crashes = emptyList()
            scope.launch(Dispatchers.IO) { CrashLog.clear(context) }
        }
    }

    if (showResetDialog) {
        ResetTweaksDialog(
            onDismiss = { showResetDialog = false },
            onConfirm = {
                savedCount = 0
                showResetDialog = false
                val app = context.applicationContext
                tweakScope.launch {
                    val summary = withContext(Dispatchers.IO) { TweakApplier.switchTo(prefs, emptyMap(), AutoProfiles.get(app)) }
                    Toast.makeText(app, if (summary.rebootNeeded) R.string.tweaks_reset_done else R.string.tweaks_reset_restored, Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            item {
                Text(
                    text = stringResource(R.string.tweaks_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = styles.titleTextColor,
                    modifier = Modifier.padding(16.dp).semantics { heading() }
                )
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_service_section)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_run_background), subtitle = stringResource(R.string.tweaks_run_background_subtitle), checked = runInBg, styles = styles,
                        onCheckedChange = {
                            if (it) TweaksService.start(context) else TweaksService.stop(context)
                        }
                    )
                    SettingsDivider(styles)
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_apply_boot), subtitle = stringResource(R.string.tweaks_apply_boot_subtitle), checked = runOnBoot, styles = styles,
                        onCheckedChange = {
                            runOnBoot = it
                            prefs.edit().putBoolean("run_on_boot", it).apply()
                        }
                    )
                    if (runInBg || runOnBoot) BackgroundLimitRow(isRooted, styles)
                    SettingsDivider(styles)
                    SettingsSwitchRow(
                        title = stringResource(R.string.trial_setting), subtitle = stringResource(R.string.trial_setting_subtitle), checked = isTrialEnabled, styles = styles,
                        onCheckedChange = {
                            isTrialEnabled = it
                            TweakTrial.default?.isEnabled = it
                        }
                    )
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_kernel_profiles)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.profiles_title),
                        subtitle = stringResource(R.string.profiles_subtitle),
                        icon = Icons.Default.Tune,
                        styles = styles
                    ) { onNavigate(TweaksRoute.PROFILES) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.auto_title),
                        subtitle = stringResource(R.string.auto_subtitle),
                        icon = Icons.Default.AutoMode,
                        styles = styles
                    ) { onNavigate(TweaksRoute.AUTO) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_cpu_config),
                        subtitle = stringResource(R.string.tweaks_cpu_config_subtitle),
                        icon = Icons.Default.Memory,
                        styles = styles
                    ) { onNavigate(TweaksRoute.CPU_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_gpu_config),
                        subtitle = stringResource(R.string.tweaks_gpu_config_subtitle),
                        icon = Icons.Default.SportsEsports,
                        styles = styles
                    ) { onNavigate(TweaksRoute.GPU_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_io_config),
                        subtitle = stringResource(R.string.tweaks_io_config_subtitle),
                        icon = Icons.Default.Storage,
                        styles = styles
                    ) { onNavigate(TweaksRoute.IO_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_net_config),
                        subtitle = stringResource(R.string.tweaks_net_config_subtitle),
                        icon = Icons.Default.NetworkCheck,
                        styles = styles
                    ) { onNavigate(TweaksRoute.NET_CONFIG) }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.results_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.measure_title),
                        subtitle = stringResource(R.string.measure_subtitle),
                        icon = Icons.Default.Speed,
                        styles = styles
                    ) { onNavigate(TweaksRoute.MEASURE) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.battery_history),
                        subtitle = stringResource(R.string.battery_history_subtitle),
                        icon = Icons.Default.BatteryStd,
                        styles = styles
                    ) { onNavigate(TweaksRoute.BATTERY) }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_hidden_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_hidden),
                        subtitle = stringResource(R.string.tweaks_hidden_subtitle),
                        icon = Icons.Default.VisibilityOff,
                        styles = styles
                    ) { onNavigate(TweaksRoute.HIDDEN) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_hidden_root),
                        subtitle = stringResource(R.string.tweaks_hidden_root_subtitle),
                        icon = Icons.Default.AdminPanelSettings,
                        styles = styles
                    ) { onNavigate(TweaksRoute.HIDDEN_ROOT) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.apps_title),
                        subtitle = stringResource(R.string.apps_subtitle),
                        icon = Icons.Default.Apps,
                        styles = styles
                    ) { onNavigate(TweaksRoute.APPS) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.access_title),
                        subtitle = stringResource(R.string.access_subtitle),
                        icon = Icons.Default.Terminal,
                        styles = styles
                    ) { onNavigate(TweaksRoute.ACCESS) }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_saved_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_reset),
                        subtitle = if (savedCount > 0) stringResource(R.string.tweaks_reset_count, savedCount) else stringResource(R.string.tweaks_reset_empty),
                        icon = Icons.Default.RestartAlt,
                        styles = styles,
                        enabled = savedCount > 0
                    ) { showResetDialog = true }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.diagnostics_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.support_title),
                        subtitle = stringResource(R.string.support_subtitle),
                        icon = Icons.Default.Checklist,
                        styles = styles
                    ) { onNavigate(TweaksRoute.SUPPORT) }
                    SettingsDivider(styles)
                    if (crashes.isNotEmpty()) {
                        SettingsNavigationRow(
                            title = stringResource(R.string.crash_title),
                            subtitle = stringResource(R.string.crash_subtitle, crashes.size, crashTime(crashes.first())),
                            icon = Icons.Default.BugReport,
                            styles = styles
                        ) { showCrashes = true }
                        SettingsDivider(styles)
                    }
                    SettingsNavigationRow(
                        title = stringResource(R.string.diagnostics_export),
                        subtitle = stringResource(if (isExporting) R.string.diagnostics_collecting else R.string.diagnostics_export_subtitle),
                        icon = Icons.Default.Share,
                        styles = styles,
                        enabled = !isExporting
                    ) {
                        isExporting = true
                        scope.launch {
                            runCatching { context.startActivity(DiagnosticsReport.shareIntent(context)) }.onFailure {
                                if (it is CancellationException) throw it
                                Toast.makeText(context, R.string.diagnostics_failed, Toast.LENGTH_LONG).show()
                            }
                            isExporting = false
                        }
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

private fun crashTime(crash: CrashLog.Crash): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(crash.timeMs))

@Composable
private fun CrashDialog(crashes: List<CrashLog.Crash>, onDismiss: () -> Unit, onClear: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            SelectionContainer {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.crash_note))
                    crashes.forEach { crash ->
                        Text(crashTime(crash), Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleSmall)
                        Text(crash.text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
        dismissButton = { TextButton(onClick = onClear) { Text(stringResource(R.string.crash_clear)) } }
    )
}

@Composable
private fun ResetTweaksDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tweaks_reset_dialog_title)) },
        text = { Text(stringResource(R.string.tweaks_reset_dialog_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.tweaks_reset_action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

@Composable
fun ConfigScreenLayout(title: String, styles: InfoCardStyles, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(imageVector = Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = styles.titleTextColor)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = styles.titleTextColor,
                    modifier = Modifier.semantics { heading() }
                )
            }
            content()
        }
    }
}
