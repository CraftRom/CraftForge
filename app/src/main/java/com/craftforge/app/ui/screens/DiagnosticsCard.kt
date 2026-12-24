package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.util.DiagnosticsReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.craftforge.app.util.CrashLog
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontFamily
import java.text.DateFormat
import java.util.Date
import com.craftforge.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Усе, що допомагає повідомити про помилку: журнал збоїв і звіт. */
@Composable
internal fun DiagnosticsCard(styles: InfoCardStyles) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isExporting by remember { mutableStateOf(false) }
    var crashes by remember { mutableStateOf<List<CrashLog.Crash>>(emptyList()) }
    var showCrashes by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { crashes = withContext(Dispatchers.IO) { CrashLog.open(context).list() } }

    if (showCrashes && crashes.isNotEmpty()) {
        CrashDialog(crashes, onDismiss = { showCrashes = false }) {
            showCrashes = false
            crashes = emptyList()
            // Має завершитися, навіть якщо одразу вийти з екрана.
            tweakScope.launch(Dispatchers.IO) { CrashLog.clear(context.applicationContext) }
        }
    }

    StyledBlockCard(styles = styles, title = stringResource(R.string.diagnostics_section)) {
        if (crashes.isNotEmpty()) {
            SettingsNavigationRow(
                title = stringResource(R.string.crash_title),
                subtitle = stringResource(R.string.crash_subtitle, crashes.size, crashTime(crashes.first())),
                icon = AppIcons.Crash,
                styles = styles
            ) { showCrashes = true }
            SettingsDivider(styles)
        }
        SettingsNavigationRow(
            title = stringResource(R.string.diagnostics_export),
            subtitle = stringResource(if (isExporting) R.string.diagnostics_collecting else R.string.diagnostics_export_subtitle),
            icon = AppIcons.Share,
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
