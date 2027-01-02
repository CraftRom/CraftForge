package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.LongTasks
import com.craftforge.app.service.TweaksService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.BackgroundAccess
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakTrial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** @param isSystem екран належить розділу «Система», а не «Твіки». */
enum class TweaksRoute(val needsRoot: Boolean = true, val isSystem: Boolean = false) {
    MAIN(needsRoot = false), PROFILES, SCHEMES, RECOMMENDED, AUTO, CPU_CONFIG, TASKS_CONFIG, GPU_CONFIG, IO_CONFIG, NET_CONFIG, SUPPORT,
    MEASURE(needsRoot = false),
    SYSTEM(needsRoot = false, isSystem = true), ACCESS(isSystem = true), HIDDEN(needsRoot = false, isSystem = true),
    HIDDEN_ROOT(isSystem = true), APPS(needsRoot = false, isSystem = true), APP_USAGE(needsRoot = false, isSystem = true), BATTERY(needsRoot = false, isSystem = true),
    APP_POWER(needsRoot = false, isSystem = true), REFRESH_RATE(needsRoot = false, isSystem = true), BOOT_LOG(needsRoot = false, isSystem = true),
    MODES(needsRoot = false, isSystem = true), WAKE(needsRoot = false, isSystem = true),
    DNS(needsRoot = false, isSystem = true), GRANTS(needsRoot = false, isSystem = true),
    NET_BLOCKS(needsRoot = false, isSystem = true), DENSITY(needsRoot = false, isSystem = true),
    NIGHTS(needsRoot = false, isSystem = true)
}

private val NO_REVERTS = MutableStateFlow(0)

/** Один екран розділу твіків. Перевірка root і скасування ризикованих змін для всіх однакові. */
@Composable
fun TweakPage(route: TweaksRoute, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    var rootState by remember { mutableStateOf(RootManager.rootState) }
    var retries by remember { mutableIntStateOf(0) }
    val isRooted = rootState == true

    LaunchedEffect(route, retries) {
        // Саме надані права, а не наявність файлу su: інакше після відмови екрани були б порожні.
        // Відкриття екрана, якому потрібен root, — це і є прохання перевірити ще раз.
        val retryNow = route.needsRoot && (rootState == false || retries > 0)
        rootState = withContext(Dispatchers.IO) { RootManager.hasRoot(retryNow) }
        if (rootState == true) withContext(Dispatchers.IO) { runCatching { KernelControlEngine.warmUpBackgroundScan() } }
    }

    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    LaunchedEffect(shizuku) {
        // Shizuku могла запуститися з root, поки екран уже відкрито.
        if (shizuku == ShizukuState.READY && withContext(Dispatchers.IO) { RootManager.adoptShizukuRoot() }) rootState = true
    }

    if (route.needsRoot && rootState == null) return RootCheckScreen(onBack)

    // Після скасування екран має перечитати значення, які повернулися.
    val reverts by (TweakTrial.default?.reverts ?: NO_REVERTS).collectAsStateWithLifecycle()
    key(reverts) {
        when (route) {
            TweaksRoute.MAIN -> MainTweaksMenu(isRooted, onNavigate, onBack)
            TweaksRoute.SYSTEM -> SystemMenu(onNavigate, onBack)
            TweaksRoute.PROFILES -> ProfilesScreen(isRooted, onBack)
            TweaksRoute.SCHEMES -> SchemesScreen(isRooted, onBack)
            TweaksRoute.AUTO -> AutoProfilesScreen(isRooted, onBack)
            TweaksRoute.CPU_CONFIG -> CpuConfigScreen(isRooted, onNavigate, onBack)
            TweaksRoute.TASKS_CONFIG -> TasksConfigScreen(isRooted, onNavigate, onBack)
            TweaksRoute.GPU_CONFIG -> GpuConfigScreen(isRooted, onBack)
            TweaksRoute.IO_CONFIG -> IoConfigScreen(isRooted, onNavigate, onBack)
            TweaksRoute.NET_CONFIG -> NetConfigScreen(isRooted, onBack)
            TweaksRoute.HIDDEN -> HiddenSettingsScreen(onBack)
            TweaksRoute.HIDDEN_ROOT -> HiddenRootSettingsScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.SUPPORT -> SupportScreen(isRooted, onBack)
            TweaksRoute.MEASURE -> MeasureScreen(isRooted, onBack)
            TweaksRoute.BATTERY -> BatteryHistoryScreen(onNights = { onNavigate(TweaksRoute.NIGHTS) }, onBack)
            TweaksRoute.NIGHTS -> NightsScreen(onBack)
            TweaksRoute.ACCESS -> AccessScreen(isRooted, onRetry = { rootState = null; retries++ }, onBack)
            TweaksRoute.RECOMMENDED -> RecommendationsScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.APP_USAGE -> AppUsageScreen(isRooted, onBack)
            TweaksRoute.MODES -> SystemModesScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.DNS -> PrivateDnsScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.NET_BLOCKS -> NetBlocksScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.DENSITY -> ScreenDensityScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.GRANTS -> AppAccessScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.WAKE -> WakeScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.APP_POWER -> AppPowerScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.REFRESH_RATE -> RefreshRateScreen(isRooted, onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
            TweaksRoute.BOOT_LOG -> BootLogScreen(onAccess = { onNavigate(TweaksRoute.ACCESS) }, onBack)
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
internal fun BackgroundLimitRow(isRooted: Boolean, styles: InfoCardStyles) {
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
        icon = AppIcons.BatteryLimit,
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
fun MainTweaksMenu(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()

    val runInBg by TweaksService.running.collectAsStateWithLifecycle()
    val savedCount by rememberFromPrefs(prefs) { TweakPrefs.savedCount(prefs) }
    val improvements = rememberImprovements(isRooted)
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    var runOnBoot by remember { mutableStateOf(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)) }

    var isTrialEnabled by remember { mutableStateOf(TweakTrial.default?.isEnabled != false) }

    if (showResetDialog) {
        ResetTweaksDialog(
            onDismiss = { showResetDialog = false },
            onConfirm = {
                showResetDialog = false
                val app = context.applicationContext
                tweakScope.launch {
                    val summary = LongTasks.run(app, R.string.profile_applying) {
                        withContext(Dispatchers.IO) { TweakApplier.switchTo(prefs, emptyMap(), AutoProfiles.get(app)) }
                    }
                    Toast.makeText(app, if (summary.rebootNeeded) R.string.tweaks_reset_done else R.string.tweaks_reset_restored, Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    ConfigScreenLayout(title = stringResource(R.string.tweaks_title), styles = styles, onBack = onBack) {
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.profiles_title_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.profiles_title),
                        subtitle = stringResource(R.string.profiles_subtitle),
                        icon = AppIcons.Profiles,
                        styles = styles
                    ) { onNavigate(TweaksRoute.PROFILES) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.schemes_title),
                        subtitle = stringResource(R.string.schemes_subtitle),
                        icon = AppIcons.Memory,
                        styles = styles
                    ) { onNavigate(TweaksRoute.SCHEMES) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.advice_title),
                        subtitle = stringResource(R.string.advice_subtitle),
                        icon = AppIcons.Check,
                        styles = styles
                    ) { onNavigate(TweaksRoute.RECOMMENDED) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.auto_title),
                        subtitle = stringResource(R.string.auto_subtitle),
                        icon = AppIcons.AutoProfiles,
                        styles = styles
                    ) { onNavigate(TweaksRoute.AUTO) }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_kernel_profiles)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_cpu_config),
                        subtitle = improvementCount(improvements, TweaksRoute.CPU_CONFIG) ?: stringResource(R.string.tweaks_cpu_config_subtitle),
                        icon = AppIcons.Cpu,
                        styles = styles
                    ) { onNavigate(TweaksRoute.CPU_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tasks_title),
                        subtitle = improvementCount(improvements, TweaksRoute.TASKS_CONFIG) ?: stringResource(R.string.tasks_subtitle),
                        icon = AppIcons.Tasks,
                        styles = styles
                    ) { onNavigate(TweaksRoute.TASKS_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_gpu_config),
                        subtitle = stringResource(R.string.tweaks_gpu_config_subtitle),
                        icon = AppIcons.Gpu,
                        styles = styles
                    ) { onNavigate(TweaksRoute.GPU_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_io_config),
                        subtitle = improvementCount(improvements, TweaksRoute.IO_CONFIG) ?: stringResource(R.string.tweaks_io_config_subtitle),
                        icon = AppIcons.Storage,
                        styles = styles
                    ) { onNavigate(TweaksRoute.IO_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_net_config),
                        subtitle = stringResource(R.string.tweaks_net_config_subtitle),
                        icon = AppIcons.Network,
                        styles = styles
                    ) { onNavigate(TweaksRoute.NET_CONFIG) }
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.support_title),
                        subtitle = stringResource(R.string.support_subtitle),
                        icon = AppIcons.Support,
                        styles = styles
                    ) { onNavigate(TweaksRoute.SUPPORT) }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.tweaks_service_section)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_run_background), subtitle = stringResource(R.string.tweaks_run_background_subtitle), checked = runInBg, styles = styles,
                        onCheckedChange = {
                            if (it) startTweaksService(context) else TweaksService.stop(context)
                        }
                    )
                    SettingsDivider(styles)
                    SettingsSwitchRow(
                        title = stringResource(R.string.tweaks_apply_boot), subtitle = stringResource(R.string.tweaks_apply_boot_subtitle), checked = runOnBoot, styles = styles,
                        onCheckedChange = {
                            runOnBoot = it
                            BootGuard(prefs).setRunOnBoot(it, TweaksService.bootCount(context))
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
                    SettingsDivider(styles)
                    SettingsNavigationRow(
                        title = stringResource(R.string.tweaks_reset),
                        subtitle = if (savedCount > 0) stringResource(R.string.tweaks_reset_count, savedCount) else stringResource(R.string.tweaks_reset_empty),
                        icon = AppIcons.Reset,
                        styles = styles,
                        enabled = savedCount > 0
                    ) { showResetDialog = true }
                }
            }

            item {
                StyledBlockCard(styles = styles, title = stringResource(R.string.results_section)) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.measure_title),
                        subtitle = stringResource(R.string.measure_subtitle),
                        icon = AppIcons.Measure,
                        styles = styles
                    ) { onNavigate(TweaksRoute.MEASURE) }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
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

/** Замість порожнього екрана, коли ядро не дає жодного з потрібних вузлів. */
@Composable
internal fun NothingSupportedCard(styles: InfoCardStyles) = StyledBlockCard(title = "", styles = styles) {
    SettingsRow(stringResource(R.string.tweaks_nothing), stringResource(R.string.tweaks_nothing_text), styles = styles)
}

@Composable
fun ConfigScreenLayout(title: String, styles: InfoCardStyles, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                    Icon(imageVector = AppIcons.Back, contentDescription = stringResource(R.string.common_back), tint = styles.titleTextColor)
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
