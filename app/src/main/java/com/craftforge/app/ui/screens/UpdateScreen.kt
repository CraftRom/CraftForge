package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.BuildConfig
import com.craftforge.app.R
import com.craftforge.app.ui.components.SmoothProgress
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsBadgeRow
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.update.NoteLine
import com.craftforge.app.update.Release
import com.craftforge.app.update.UpdateProblem
import com.craftforge.app.update.UpdateState
import com.craftforge.app.update.UpdateStep
import com.craftforge.app.update.Updater
import com.craftforge.app.update.parseNotes
import java.text.DateFormat
import java.util.Date

private fun time(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))

internal fun openPage(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
        .onFailure { Toast.makeText(context.applicationContext, R.string.common_unavailable, Toast.LENGTH_LONG).show() }
}

@StringRes
private fun UpdateProblem.text() = when (this) {
    UpdateProblem.NETWORK -> R.string.update_error_network
    UpdateProblem.LIMIT -> R.string.update_error_limit
    UpdateProblem.SERVER -> R.string.update_error_server
    UpdateProblem.DAMAGED -> R.string.update_error_damaged
    UpdateProblem.OTHER_KEY -> R.string.update_error_key
    UpdateProblem.WRONG_APP -> R.string.update_error_app
    UpdateProblem.INSTALL -> R.string.update_error_install
}

@Composable
fun UpdateScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val updater = remember { Updater.get(context) }
    val state by updater.state.collectAsStateWithLifecycle()
    var isAutomatic by remember { mutableStateOf(updater.isAutomatic) }
    val styles = infoCardStyles()
    ConfigScreenLayout(title = stringResource(R.string.update_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            UpdateCards(
                state, styles,
                onCheck = { updater.check() },
                onCancel = updater::cancel,
                onOpenInstaller = { updater.openInstaller() },
                onInstall = { release ->
                    if (updater.canInstall()) updater.downloadAndInstall(release) else askToInstall(context)
                }
            )
            DiagnosticsCard(styles)
            StyledBlockCard(title = stringResource(R.string.update_more), styles = styles) {
                SettingsSwitchRow(
                    title = stringResource(R.string.update_auto),
                    subtitle = stringResource(R.string.update_auto_text),
                    checked = isAutomatic,
                    styles = styles
                ) {
                    isAutomatic = it
                    updater.isAutomatic = it
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.update_all), stringResource(R.string.update_all_text), styles, AppIcons.History) {
                    openPage(context, "${Updater.PROJECT_PAGE}/releases")
                }
                SettingsDivider(styles)
                SettingsNavigationRow(stringResource(R.string.update_source), Updater.PROJECT_PAGE.removePrefix("https://"), styles, AppIcons.Code) {
                    openPage(context, Updater.PROJECT_PAGE)
                }
            }
        }
    }
}

internal fun askToInstall(context: Context) {
    Toast.makeText(context.applicationContext, R.string.update_allow_install, Toast.LENGTH_LONG).show()
    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())) }
}

/** @param installed номер встановленої версії. */
@Composable
internal fun UpdateCards(
    state: UpdateState,
    styles: InfoCardStyles,
    installed: Int = BuildConfig.VERSION_CODE,
    isSupported: Boolean = Updater.isSupported,
    onCheck: () -> Unit = {},
    onCancel: () -> Unit = {},
    onOpenInstaller: () -> Unit = {},
    onInstall: (Release) -> Unit = {}
) {
    val context = LocalContext.current
    val newer = state.newer(installed)
    val info = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull() }

    StyledBlockCard(title = "", styles = styles) {
        Row(Modifier.padding(16.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            Image(
                painterResource(R.drawable.ic_logo), contentDescription = null,
                Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(colorResource(R.color.brand)).padding(8.dp)
            )
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = styles.titleTextColor)
                Text(stringResource(R.string.update_home, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor)
            }
        }
        SettingsDivider(styles)
        SettingsBadgeRow(stringResource(R.string.update_code), context.packageName, installed.toString(), true, styles)
        info?.let {
            SettingsDivider(styles)
            SettingsRow(stringResource(R.string.update_installed_at), time(it.lastUpdateTime), styles = styles)
        }
        SettingsDivider(styles)
        SettingsNavigationRow(
            title = stringResource(
                when {
                    state.isChecking -> R.string.update_checking
                    newer.isNotEmpty() -> R.string.update_found
                    state.releases.isNotEmpty() -> R.string.update_latest
                    else -> R.string.update_check
                }
            ),
            subtitle = if (state.checkedAt > 0) stringResource(R.string.update_checked, time(state.checkedAt)) else stringResource(R.string.update_never),
            icon = AppIcons.Refresh,
            enabled = !state.isChecking && state.step == UpdateStep.NONE,
            styles = styles,
            onClick = onCheck
        )
    }

    state.problem?.let { problem ->
        StyledBlockCard(title = "", styles = styles) {
            Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(stringResource(problem.text()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                state.details?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor) }
            }
        }
    }

    newer.firstOrNull()?.let { release ->
        StyledBlockCard(title = stringResource(R.string.update_available), styles = styles) {
            SettingsBadgeRow(
                release.tag,
                "${release.publishedAt} · ${Formatter.formatShortFileSize(context, release.size)}",
                release.versionCode.toString(), true, styles
            )
            InstallControls(state, release, isSupported, styles, onCancel, onOpenInstaller, onInstall)
        }
        newer.forEach { Notes(stringResource(R.string.update_whats_new, it.tag), it, styles) }
    }
    if (newer.isEmpty()) {
        state.releases.firstOrNull { it.versionCode == installed }?.let { Notes(stringResource(R.string.update_whats_new, it.tag), it, styles) }
    }
}

@Composable
private fun InstallControls(
    state: UpdateState, release: Release, isSupported: Boolean, styles: InfoCardStyles,
    onCancel: () -> Unit, onOpenInstaller: () -> Unit, onInstall: (Release) -> Unit
) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (state.step) {
            UpdateStep.NONE -> {
                if (!isSupported) Text(stringResource(R.string.update_unsupported), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isSupported) Button({ onInstall(release) }, ButtonDefaults.shapes()) { Text(stringResource(R.string.update_install)) }
                    OutlinedButton({ openPage(context, release.page) }, ButtonDefaults.shapes()) { Text(stringResource(R.string.update_page)) }
                }
            }
            UpdateStep.DOWNLOADING -> {
                Text(stringResource(R.string.update_downloading, (state.progress * 100).toInt()), style = MaterialTheme.typography.bodyMedium)
                SmoothProgress(state.progress, Modifier.fillMaxWidth())
                OutlinedButton(onCancel, ButtonDefaults.shapes()) { Text(stringResource(R.string.common_cancel)) }
            }
            UpdateStep.INSTALLING -> {
                Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onOpenInstaller, ButtonDefaults.shapes()) { Text(stringResource(R.string.update_open_installer)) }
                    OutlinedButton(onCancel, ButtonDefaults.shapes()) { Text(stringResource(R.string.common_cancel)) }
                }
            }
        }
    }
}

@Composable
private fun Notes(title: String, release: Release, styles: InfoCardStyles) {
    val lines = remember(release) { parseNotes(release.notes) }
    if (lines.isEmpty()) return
    StyledBlockCard(title = title, styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            lines.forEach { line ->
                when (line) {
                    is NoteLine.Heading -> Text(
                        line.text, Modifier.padding(top = 6.dp).semantics { heading() },
                        style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor
                    )
                    is NoteLine.Item -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", style = MaterialTheme.typography.bodyMedium, color = styles.accentColor)
                        Text(line.text, style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor)
                    }
                    is NoteLine.Plain -> Text(line.text, style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
                }
            }
        }
    }
}
