package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.provider.Settings
import android.text.format.DateFormat
import android.util.LruCache
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.TweaksService
import com.craftforge.app.service.releaseAutoProfile
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.Privileged
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.AutoRules
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.ForegroundApp
import com.craftforge.app.util.HeatLatch
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val LOW_LEVELS = listOf(10, 15, 20, 30, 40, 50)
private val HOT_LEVELS = listOf(38, 40, 42, 45, 48)

@get:StringRes
internal val AutoTrigger.label: Int
    get() = when (this) {
        AutoTrigger.HOT -> R.string.auto_hot
        AutoTrigger.SCREEN_OFF -> R.string.auto_screen
        AutoTrigger.APP -> R.string.auto_app
        AutoTrigger.LOW_BATTERY -> R.string.auto_low
        AutoTrigger.TIME -> R.string.auto_time
        AutoTrigger.CHARGING -> R.string.auto_charging
        AutoTrigger.COMPARISON -> R.string.compare_title
    }

/** Щопівгодини, як їх показує годинник телефона. */
private fun times(context: Context, vararg known: Int): Map<String, Int> {
    val format = DateFormat.getTimeFormat(context)
    return ((0 until 24 * 60 step 30) + known.toList()).distinct().sorted()
        .associateBy { format.format(Calendar.getInstance().apply { set(2024, Calendar.JANUARY, 1, it / 60, it % 60, 0) }.time) }
}

/** Назва профілю за посиланням із [TweakProfiles]. */
internal fun Context.profileTitle(ref: String): String = when (ref) {
    TweakProfiles.STOCK -> getString(R.string.profile_stock)
    TweakProfiles.ECONOMY -> getString(R.string.profile_economy)
    TweakProfiles.CUSTOM -> getString(R.string.profile_custom)
    else -> TweakProfiles.nameOf(ref).orEmpty()
}

/** Пояснює, чому діють не ті твіки, які вибрав користувач. */
@Composable
fun AutoActiveCard(active: AutoProfiles.Active, styles: InfoCardStyles) {
    val profile = LocalContext.current.profileTitle(active.choice.profile)
    StyledBlockCard(title = "", styles = styles) {
        SettingsRow(
            title = "$profile · " + stringResource(R.string.auto_active_now, stringResource(active.choice.trigger.label)),
            subtitle = stringResource(R.string.auto_active_subtitle),
            icon = AppIcons.AutoProfiles,
            styles = styles
        )
    }
}

@Composable
fun AutoProfilesScreen(isRooted: Boolean, onBack: () -> Unit) {
    val styles = infoCardStyles()
    ConfigScreenLayout(title = stringResource(R.string.auto_title), styles = styles, onBack = onBack) {
        if (isRooted) AutoProfilesContent(styles) else RootRequiredCard(styles)
    }
}

@Composable
private fun AutoProfilesContent(styles: InfoCardStyles) {
    val context = LocalContext.current
    val app = context.applicationContext
    val auto = remember { AutoProfiles.get(app) }
    val store = remember { TweakProfiles.open(app) }
    val rules by auto.rules.collectAsStateWithLifecycle()
    val active by auto.active.collectAsStateWithLifecycle()
    var runsOnBoot by remember { mutableStateOf(TweakPrefs.open(app).getBoolean(BootGuard.KEY_RUN_ON_BOOT, false)) }
    var hasAccess by remember { mutableStateOf(ForegroundApp.hasAccess(app)) }
    var isAdding by rememberSaveable { mutableStateOf(false) }

    // Доступ змінюють у налаштуваннях системи, тож після повернення перевіряємо ще раз.
    LifecycleResumeEffect(Unit) {
        hasAccess = ForegroundApp.hasAccess(app)
        onPauseOrDispose { }
    }

    val builtIn = listOf(TweakProfiles.STOCK, TweakProfiles.ECONOMY).map { it to context.profileTitle(it) }
    val profiles = builtIn + remember { store.list() }.map { profile ->
        // Однойменний із вбудованим профіль у списку було б не відрізнити.
        TweakProfiles.refOf(profile.name) to if (builtIn.any { it.second == profile.name }) "${profile.name} *" else profile.name
    }

    // Без служби умов ніхто не перевіряє, тож і перемикач тоді вимкнено.
    val isRunning by TweaksService.running.collectAsStateWithLifecycle()
    val isWatching = rules.enabled && isRunning

    fun change(new: AutoRules) = auto.setRules(new)

    fun enable(on: Boolean) {
        change(rules.copy(enabled = on))
        if (TweaksService.isRunning) return
        if (on) startTweaksService(app) else tweakScope.launch { releaseAutoProfile(app) }
    }

    if (isAdding) {
        AppPicker(excluded = rules.apps.keys, onDismiss = { isAdding = false }) { packageName ->
            isAdding = false
            val first = (profiles.getOrNull(builtIn.size) ?: builtIn.last()).first
            change(rules.copy(apps = rules.apps + (packageName to first)))
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        active?.let { AutoActiveCard(it, styles) }
        StyledBlockCard(title = "", styles = styles) {
            SettingsSwitchRow(
                title = stringResource(R.string.auto_enable),
                subtitle = stringResource(R.string.auto_enable_subtitle),
                checked = isWatching,
                styles = styles,
                onCheckedChange = ::enable
            )
            if (isWatching && !runsOnBoot) {
                SettingsDivider(styles)
                SettingsNavigationRow(
                    title = stringResource(R.string.auto_boot_hint),
                    subtitle = stringResource(R.string.auto_boot_hint_subtitle),
                    icon = AppIcons.Reset,
                    styles = styles
                ) {
                    BootGuard(TweakPrefs.open(app)).setRunOnBoot(true, TweaksService.bootCount(app))
                    runsOnBoot = true
                }
            }
        }

        StyledBlockCard(title = stringResource(R.string.auto_conditions), styles = styles) {
            ProfileChoice(stringResource(R.string.auto_charging), stringResource(R.string.auto_charging_subtitle), rules.charging, profiles, styles) {
                change(rules.copy(charging = it))
            }
            SettingsDivider(styles)
            ProfileChoice(stringResource(R.string.auto_screen), stringResource(R.string.auto_screen_subtitle), rules.screenOff, profiles, styles) {
                change(rules.copy(screenOff = it))
            }
            SettingsDivider(styles)
            ProfileChoice(stringResource(R.string.auto_low), stringResource(R.string.auto_low_subtitle, rules.lowLevel), rules.lowBattery, profiles, styles) {
                change(rules.copy(lowBattery = it))
            }
            if (rules.lowBattery != null) {
                SettingsDivider(styles)
                SettingsDropdownRow(
                    title = stringResource(R.string.auto_level),
                    subtitle = stringResource(R.string.auto_level_subtitle),
                    currentValue = "${rules.lowLevel}%",
                    availableValues = LOW_LEVELS.map { "$it%" },
                    isRooted = true,
                    styles = styles
                ) { change(rules.copy(lowLevel = it.removeSuffix("%").toInt())) }
            }
            SettingsDivider(styles)
            ProfileChoice(
                stringResource(R.string.auto_hot),
                stringResource(R.string.auto_hot_subtitle, rules.hotLevel, rules.hotLevel - HeatLatch.COOL_DOWN_C),
                rules.hot, profiles, styles
            ) { change(rules.copy(hot = it)) }
            if (rules.hot != null) {
                SettingsDivider(styles)
                SettingsDropdownRow(
                    title = stringResource(R.string.auto_hot_level),
                    subtitle = stringResource(R.string.auto_hot_level_subtitle),
                    currentValue = "${rules.hotLevel}°C",
                    availableValues = HOT_LEVELS.map { "$it°C" },
                    isRooted = true,
                    styles = styles
                ) { change(rules.copy(hotLevel = it.removeSuffix("°C").toInt())) }
            }
            val times = remember(rules.timeFrom, rules.timeTo) { times(context, rules.timeFrom, rules.timeTo) }
            fun text(minute: Int) = times.entries.first { it.value == minute }.key
            SettingsDivider(styles)
            ProfileChoice(
                stringResource(R.string.auto_time),
                if (rules.timeFrom == rules.timeTo) stringResource(R.string.auto_time_always)
                else stringResource(R.string.auto_time_subtitle, text(rules.timeFrom), text(rules.timeTo)),
                rules.time, profiles, styles
            ) { change(rules.copy(time = it)) }
            if (rules.time != null) {
                SettingsDivider(styles)
                SettingsDropdownRow(stringResource(R.string.auto_time_from), "", text(rules.timeFrom), times.keys.toList(), isRooted = true, styles = styles) {
                    change(rules.copy(timeFrom = times.getValue(it)))
                }
                SettingsDivider(styles)
                SettingsDropdownRow(stringResource(R.string.auto_time_to), "", text(rules.timeTo), times.keys.toList(), isRooted = true, styles = styles) {
                    change(rules.copy(timeTo = times.getValue(it)))
                }
            }
        }

        StyledBlockCard(title = stringResource(R.string.auto_apps), styles = styles) {
            if (!hasAccess) {
                SettingsNavigationRow(
                    title = stringResource(R.string.auto_access),
                    subtitle = stringResource(R.string.auto_access_subtitle),
                    icon = AppIcons.Lock,
                    styles = styles
                ) {
                    tweakScope.launch {
                        // Із root чи Shizuku дозвіл можна видати одразу, без пошуку в налаштуваннях.
                        hasAccess = grantUsageAccess(app)
                        if (!hasAccess) openUsageAccess(context)
                    }
                }
                SettingsDivider(styles)
            }
            rules.apps.forEach { (packageName, profile) ->
                val missing = stringResource(R.string.auto_app_missing)
                val name = remember(packageName) { appName(app, packageName) }
                ProfileChoice(name ?: packageName, if (name == null) missing else packageName, profile, profiles, styles, noneText = R.string.auto_remove) {
                    change(rules.copy(apps = if (it == null) rules.apps - packageName else rules.apps + (packageName to it)))
                }
                SettingsDivider(styles)
            }
            SettingsNavigationRow(
                title = stringResource(R.string.auto_app_add),
                subtitle = stringResource(R.string.auto_app_add_subtitle),
                icon = AppIcons.Add,
                styles = styles
            ) { isAdding = true }
        }

        Text(
            stringResource(R.string.auto_order),
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            styles.mutedTextColor,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

/** Вибір профілю; видалений профіль показуємо як невибраний. */
@Composable
private fun ProfileChoice(
    title: String,
    subtitle: String,
    selected: String?,
    profiles: List<Pair<String, String>>,
    styles: InfoCardStyles,
    @StringRes noneText: Int = R.string.auto_none,
    onSelect: (String?) -> Unit
) {
    val none = stringResource(noneText)
    SettingsDropdownRow(
        title = title,
        subtitle = subtitle,
        currentValue = profiles.firstOrNull { it.first == selected }?.second ?: stringResource(R.string.auto_none),
        availableValues = listOf(none) + profiles.map { it.second },
        isRooted = true,
        styles = styles
    ) { value -> onSelect(profiles.firstOrNull { it.second == value }?.first) }
}

internal suspend fun grantUsageAccess(app: Context): Boolean = withContext(Dispatchers.IO) {
    if (Privileged.level() != PrivilegeLevel.NONE) Privileged.exec("cmd appops set ${app.packageName} GET_USAGE_STATS allow")
    ForegroundApp.hasAccess(app)
}

internal fun openUsageAccess(context: Context) {
    // Одразу сторінка CraftForge, а де її немає — загальний список.
    runCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, "package:${context.packageName}".toUri())) }
        .recoverCatching { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
}

internal fun appName(context: Context, packageName: String): String? = runCatching {
    val packages = context.packageManager
    packages.getApplicationInfo(packageName, 0).loadLabel(packages).toString()
}.getOrNull()

private data class AppEntry(val packageName: String, val name: String)

private fun installedApps(context: Context): List<AppEntry> {
    val packages: PackageManager = context.packageManager
    return packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        .map { AppEntry(it.activityInfo.packageName, it.loadLabel(packages).toString()) }
        .filter { it.packageName != context.packageName }
        .distinctBy { it.packageName }
        .sortedBy { it.name.lowercase() }
}

@Composable
internal fun AppPicker(excluded: Set<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val app = LocalContext.current.applicationContext
    var query by rememberSaveable { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    LaunchedEffect(Unit) { apps = CrashLog.loadOrNull("Apps") { installedApps(app) }.orEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.auto_app_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.auto_app_search)) }, singleLine = true)
                val found = apps
                if (found == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    val shown = found.filter { it.packageName !in excluded && (it.name.contains(query.trim(), true) || it.packageName.contains(query.trim(), true)) }
                    if (shown.isEmpty()) Text(stringResource(R.string.search_empty), style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(shown, key = { it.packageName }) { entry ->
                            Row(
                                Modifier
                                    .animateItem()
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { onPick(entry.packageName) }
                                    .heightIn(min = 56.dp)
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AppIcon(entry.packageName)
                                Text(entry.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } }
    )
}

/** Довгі списки прокручують туди й назад: малювати ті самі значки щоразу заново дорого. */
private val icons = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

@Composable
internal fun AppIcon(packageName: String) {
    val packages = LocalContext.current.packageManager
    val icon by produceState(icons[packageName], packageName) {
        value = icons[packageName] ?: withContext(Dispatchers.IO) {
            runCatching { packages.getApplicationIcon(packageName).toBitmap(96, 96) }.getOrNull()?.also { icons.put(packageName, it) }
        }
    }
    Box(Modifier.size(36.dp)) { icon?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize()) } }
}
