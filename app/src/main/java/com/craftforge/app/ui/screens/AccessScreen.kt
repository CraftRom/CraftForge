package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.RootProblem
import com.craftforge.app.util.RootTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SHIZUKU_PAGE = "https://shizuku.rikka.app/download/"
private const val SHIZUKU_MANUAL = "https://shizuku.rikka.app/guide/setup/"

private val ANY = setOf(PrivilegeLevel.SHELL, PrivilegeLevel.ROOT)
private val ROOT_ONLY = setOf(PrivilegeLevel.ROOT)

/** Що дає кожен вид доступу. */
private val ABILITIES = listOf(
    R.string.access_can_apps to ANY,
    R.string.access_can_background to ANY,
    R.string.access_can_flags to ANY,
    R.string.access_can_control to ANY,
    R.string.access_can_failures to ANY,
    R.string.access_can_trim to ANY,
    R.string.access_can_kernel to ROOT_ONLY,
    R.string.access_can_screens to ROOT_ONLY
)

private val STEPS = listOf(
    R.string.shizuku_step_1, R.string.shizuku_step_2, R.string.shizuku_step_3, R.string.shizuku_step_4,
    R.string.shizuku_step_5, R.string.shizuku_step_6
)

@StringRes
private fun ShizukuState.text() = when (this) {
    ShizukuState.MISSING -> R.string.shizuku_missing
    ShizukuState.STOPPED -> R.string.shizuku_stopped
    ShizukuState.NEEDS_PERMISSION -> R.string.shizuku_needs_permission
    ShizukuState.DENIED -> R.string.shizuku_denied
    ShizukuState.READY -> R.string.shizuku_ready
}

@StringRes
private fun RootProblem.text() = when (this) {
    RootProblem.NONE -> R.string.access_no_root_text
    RootProblem.NO_ANSWER -> R.string.access_no_answer
    RootProblem.REFUSED -> R.string.access_refused
    RootProblem.HIDDEN -> R.string.access_hidden
}

private fun openApp(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
}

@Composable
fun AccessScreen(isRooted: Boolean, onRetry: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    var tool by remember { mutableStateOf<RootTool?>(null) }
    LaunchedEffect(isRooted) { tool = if (isRooted) withContext(Dispatchers.IO) { RootTool.detect(context) } else null }
    val manager = remember { RootTool.managerPackage(context) }
    LifecycleResumeEffect(Unit) {
        ShizukuAccess.refresh()
        onPauseOrDispose { }
    }
    ConfigScreenLayout(title = stringResource(R.string.access_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            val problem = if (isRooted) RootProblem.NONE else RootProblem.of(RootManager.suFailures, manager != null)
            val openManager = manager?.let { context.packageManager.getLaunchIntentForPackage(it) }?.let { intent -> { openApp(context, intent) } }
            AccessCards(isRooted, tool, shizuku, ShizukuAccess.uid, styles, problem, onRetry, openManager) {
                val launch = context.packageManager.getLaunchIntentForPackage(ShizukuAccess.managerPackage(context) ?: ShizukuAccess.PACKAGE)
                when {
                    shizuku == ShizukuState.NEEDS_PERMISSION -> ShizukuAccess.requestPermission()
                    launch != null -> runCatching { context.startActivity(launch) }.onFailure { openPage(context, SHIZUKU_PAGE) }
                    else -> openPage(context, SHIZUKU_PAGE)
                }
            }
            if (shizuku != ShizukuState.READY && remember { ShizukuAccess.cannotAuthorize(context) }) {
                TextCard(R.string.shizuku_android17, listOf(R.string.shizuku_android17_text), styles)
            }
            PermissionsCard(isRooted, styles)
            ShizukuGuide(styles)
        }
    }
}

@Composable
internal fun AccessCards(
    isRooted: Boolean,
    tool: RootTool?,
    shizuku: ShizukuState,
    uid: Int?,
    styles: InfoCardStyles,
    problem: RootProblem = RootProblem.NONE,
    onRetry: () -> Unit = {},
    onManager: (() -> Unit)? = null,
    onShizuku: () -> Unit = {}
) {
    StyledBlockCard(title = stringResource(R.string.info_root_access), styles = styles) {
        SettingsRow(
            title = when {
                !isRooted -> stringResource(R.string.access_no_root)
                tool == null -> stringResource(R.string.value_root_checking)
                else -> listOf(tool.name, tool.version).filter(String::isNotBlank).joinToString(" ")
            },
            subtitle = when {
                !isRooted -> stringResource(problem.text())
                tool == null -> ""
                tool.code.isBlank() -> stringResource(R.string.access_root_by)
                else -> stringResource(R.string.access_root_by_code, tool.code)
            },
            icon = AppIcons.Root,
            styles = styles
        )
        if (!isRooted) {
            SettingsDivider(styles)
            SettingsNavigationRow(stringResource(R.string.access_retry), stringResource(R.string.access_retry_text), styles, AppIcons.Refresh, onClick = onRetry)
            if (onManager != null) {
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.access_open_manager), stringResource(R.string.access_open_manager_text), styles, AppIcons.Lock, onClick = onManager)
            }
        }
        tool?.managers?.forEach { manager ->
            SettingsDivider(styles)
            SettingsRow("${manager.name} ${manager.version}".trim(), stringResource(R.string.access_manager, manager.packageName), styles = styles)
        }
        if (tool != null && tool.name != RootTool.SHIZUKU && tool.managers.isEmpty()) {
            SettingsDivider(styles)
            SettingsRow(stringResource(R.string.access_manager_unknown), stringResource(R.string.access_manager_unknown_text), styles = styles)
        }
    }
    StyledBlockCard(title = "Shizuku", styles = styles) {
        SettingsNavigationRow(
            title = stringResource(shizuku.text()),
            subtitle = stringResource(
                when (shizuku) {
                    ShizukuState.MISSING -> R.string.shizuku_missing_text
                    ShizukuState.STOPPED -> R.string.shizuku_stopped_text
                    ShizukuState.NEEDS_PERMISSION -> R.string.shizuku_needs_permission_text
                    ShizukuState.DENIED -> R.string.shizuku_denied_text
                    ShizukuState.READY -> if (uid == 0) R.string.shizuku_ready_root else R.string.shizuku_ready_shell
                }
            ),
            icon = if (shizuku == ShizukuState.MISSING) AppIcons.Download else AppIcons.Shizuku,
            styles = styles,
            onClick = onShizuku
        )
    }
    val level = when {
        isRooted -> PrivilegeLevel.ROOT
        shizuku == ShizukuState.READY -> PrivilegeLevel.SHELL
        else -> PrivilegeLevel.NONE
    }
    StyledBlockCard(title = stringResource(R.string.access_can), styles = styles) {
        ABILITIES.forEachIndexed { index, (title, levels) ->
            if (index > 0) SettingsDivider(styles)
            val isAvailable = level in levels
            SettingsRow(
                title = stringResource(title),
                subtitle = stringResource(if (PrivilegeLevel.SHELL in levels) R.string.access_by_any else R.string.access_by_root),
                modifier = Modifier.semantics(mergeDescendants = true) {},
                styles = styles
            ) {
                Icon(
                    if (isAvailable) AppIcons.Available else AppIcons.Missing,
                    contentDescription = stringResource(if (isAvailable) R.string.common_supported else R.string.common_unavailable),
                    tint = if (isAvailable) MaterialTheme.colorScheme.tertiary else styles.mutedTextColor
                )
            }
        }
    }
}

@Composable
private fun ShizukuGuide(styles: InfoCardStyles) {
    val context = LocalContext.current
    StyledBlockCard(title = stringResource(R.string.shizuku_guide), styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            STEPS.forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${index + 1}", style = MaterialTheme.typography.titleSmall, color = styles.accentColor)
                    Text(stringResource(step), style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor)
                }
            }
            Text(stringResource(R.string.shizuku_rooted), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
        }
        SettingsDivider(styles)
        SettingsNavigationRow(
            stringResource(R.string.shizuku_manual), stringResource(R.string.shizuku_manual_text), styles, AppIcons.Guide
        ) { openPage(context, SHIZUKU_MANUAL) }
        SettingsDivider(styles)
        SettingsNavigationRow(
            stringResource(R.string.shizuku_developer), stringResource(R.string.shizuku_developer_text), styles, AppIcons.Developer
        ) {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
        }
    }
    TextCard(R.string.shizuku_xiaomi, listOf(R.string.shizuku_xiaomi_1, R.string.shizuku_xiaomi_2, R.string.shizuku_xiaomi_3), styles)
    TextCard(
        R.string.shizuku_stops,
        listOf(R.string.shizuku_stops_1, R.string.shizuku_stops_2, R.string.shizuku_stops_3, R.string.shizuku_reboot), styles
    )
}

@Composable
private fun TextCard(@StringRes title: Int, paragraphs: List<Int>, styles: InfoCardStyles) {
    StyledBlockCard(title = stringResource(title), styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            paragraphs.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor) }
        }
    }
}
