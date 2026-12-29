package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.BootCause
import com.craftforge.app.util.BootLog
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.DiagnosticsReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SHOWN_LINES = 300

@get:StringRes
private val BootCause.title: Int
    get() = when (this) {
        BootCause.USER -> R.string.boot_user
        BootCause.UPDATE -> R.string.boot_update
        BootCause.POWER_ON -> R.string.boot_power_on
        BootCause.PANIC -> R.string.boot_panic
        BootCause.WATCHDOG -> R.string.boot_watchdog
        BootCause.HEAT -> R.string.boot_heat
        BootCause.LOW_BATTERY -> R.string.boot_low_battery
        BootCause.HARD_RESET -> R.string.boot_hard_reset
        BootCause.UNKNOWN -> R.string.boot_unknown
    }

@Composable
fun BootLogScreen(onAccess: () -> Unit, onBack: () -> Unit) {
    val styles = infoCardStyles()
    var report by remember { mutableStateOf<BootLog.Report?>(null) }
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    LaunchedEffect(shizuku) { report = withContext(Dispatchers.IO) { BootLog.default.read() } }
    ConfigScreenLayout(title = stringResource(R.string.boot_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            FadeSwitch(report, key = { it == null }) { shown -> if (shown == null) LoadingCards(styles) else BootLogCards(shown, styles, onAccess) }
        }
    }
}

@Composable
internal fun BootLogCards(report: BootLog.Report, styles: InfoCardStyles = infoCardStyles(), onAccess: () -> Unit = {}) {
    StyledBlockCard(title = stringResource(R.string.boot_last), styles = styles) {
        SettingsRow(stringResource(report.cause.title), report.reason ?: stringResource(R.string.boot_no_reason), styles = styles)
    }
    val events = report.events
    StyledBlockCard(title = stringResource(R.string.boot_events), styles = styles) {
        when {
            events == null -> SettingsNavigationRow(
                stringResource(R.string.hidden_use_shizuku), stringResource(R.string.boot_events_access), styles, AppIcons.Shizuku, onClick = onAccess
            )
            events.isEmpty() -> SettingsRow(stringResource(R.string.boot_events_none), stringResource(R.string.boot_events_none_text), styles = styles)
            else -> events.forEachIndexed { index, event ->
                if (index > 0) SettingsDivider(styles)
                LogRow(event.tag, event.time, "craftforge-failure.txt", styles, fromStart = true) { BootLog.default.details(event) }
            }
        }
    }
    if (events != null) StyledBlockCard(title = stringResource(R.string.boot_app_crashes), styles = styles) {
        LogRow(
            stringResource(R.string.boot_app_crashes_log), stringResource(R.string.boot_app_crashes_text), "craftforge-app-crashes.txt", styles
        ) { BootLog.default.appCrashes() }
    }
    StyledBlockCard(title = stringResource(R.string.boot_kernel), styles = styles) {
        if (!report.canReadKernel) {
            SettingsRow(stringResource(R.string.common_locked), stringResource(R.string.boot_kernel_root), styles = styles, icon = AppIcons.Lock)
            return@StyledBlockCard
        }
        if (report.hasCrashLog) {
            LogRow(stringResource(R.string.boot_crash_log), stringResource(R.string.boot_crash_log_text), "craftforge-kernel-crash.txt", styles) { BootLog.default.crash() }
            SettingsDivider(styles)
        }
        LogRow(stringResource(R.string.boot_dmesg), stringResource(R.string.boot_dmesg_text), "craftforge-kernel-log.txt", styles) { BootLog.default.kernel() }
    }
}

/** @param fromStart показати початок: у записі про збій причина стоїть першою, а в журналі — останньою. */
@Composable
private fun LogRow(title: String, subtitle: String, file: String, styles: InfoCardStyles, fromStart: Boolean = false, read: () -> String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isReading by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf<String?>(null) }
    SettingsNavigationRow(title, subtitle, styles, AppIcons.Code, enabled = !isReading) {
        isReading = true
        scope.launch {
            text = CrashLog.loadOrNull("KernelLog") { read() }.orEmpty()
            isReading = false
        }
    }
    text?.let { log ->
        AlertDialog(
            onDismissRequest = { text = null },
            title = { Text(title) },
            text = {
                // Увесь журнал — у файлі: тисячі рядків в одному Text підвісили б екран.
                val lines = remember(log) { log.lines().run { if (fromStart) take(SHOWN_LINES) else takeLast(SHOWN_LINES) } }
                if (log.isBlank()) Text(stringResource(R.string.boot_log_empty))
                else SelectionContainer {
                    LazyColumn { items(lines) { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) } }
                }
            },
            confirmButton = { TextButton(onClick = { text = null }) { Text(stringResource(R.string.common_close)) } },
            dismissButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            val intent = withContext(Dispatchers.IO) { runCatching { DiagnosticsReport.shareText(context, file, log) }.getOrNull() }
                            if (intent == null || runCatching { context.startActivity(intent) }.isFailure) {
                                Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    enabled = log.isNotBlank()
                ) { Text(stringResource(R.string.boot_share)) }
            }
        )
    }
}
