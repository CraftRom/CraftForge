package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.SystemModesService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.SettingsShell
import com.craftforge.app.util.SystemMode
import com.craftforge.app.util.SystemModes

private val LEVELS = listOf(10, 15, 20, 30, 40, 50)

@get:StringRes
private val SystemMode.title: Int
    get() = when (this) {
        SystemMode.POWER_SAVE -> R.string.modes_power_save
        SystemMode.NO_ANIMATIONS -> R.string.modes_animations
        SystemMode.DARK_THEME -> R.string.modes_dark
    }

@get:StringRes
private val SystemMode.text: Int
    get() = when (this) {
        SystemMode.POWER_SAVE -> R.string.modes_power_save_text
        SystemMode.NO_ANIMATIONS -> R.string.modes_animations_text
        SystemMode.DARK_THEME -> R.string.modes_dark_text
    }

@Composable
fun SystemModesScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val styles = infoCardStyles()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val rules by remember { SystemModes.get(app) }.rules.collectAsStateWithLifecycle()
    // Енергозбереження й анімації з наданим дозволом працюють і без Shizuku.
    val hasAccess = isRooted || shizuku == ShizukuState.READY || remember { SettingsShell.isGranted(app) }
    ConfigScreenLayout(title = stringResource(R.string.modes_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (!hasAccess) StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.modes_needs_access), styles, AppIcons.Shizuku, onClick = onAccess)
            }
            // Ввімкнене раніше має бути чим вимкнути й тоді, коли доступу вже немає.
            if (hasAccess || rules.enabled) SystemModesCards(rules, styles, { BackgroundLimitRow(isRooted, styles) }) {
                if (!SystemModesService.setRules(app, it)) Toast.makeText(app, R.string.start_failed_title, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
internal fun SystemModesCards(rules: ModeRules, styles: InfoCardStyles = infoCardStyles(), limits: @Composable () -> Unit = {}, onChange: (ModeRules) -> Unit) {
    StyledBlockCard(title = "", styles = styles) {
        SettingsSwitchRow(
            stringResource(R.string.auto_enable), stringResource(R.string.modes_enable_text), rules.isActive, styles, enabled = rules.modes.isNotEmpty()
        ) { onChange(rules.copy(enabled = it)) }
        if (rules.isActive) limits()
    }
    StyledBlockCard(title = stringResource(R.string.modes_section), styles = styles) {
        val never = stringResource(R.string.modes_never)
        SystemMode.entries.forEachIndexed { index, mode ->
            if (index > 0) SettingsDivider(styles)
            val triggers = mode.triggers.map { it to stringResource(it.label) }
            SettingsDropdownRow(
                title = stringResource(mode.title), subtitle = stringResource(mode.text),
                currentValue = triggers.firstOrNull { it.first == rules.modes[mode] }?.second ?: never,
                availableValues = listOf(never) + triggers.map { it.second }, isRooted = true, styles = styles
            ) { value ->
                val chosen = triggers.firstOrNull { it.second == value }?.first
                onChange(rules.copy(modes = if (chosen == null) rules.modes - mode else rules.modes + (mode to chosen)))
            }
        }
        if (AutoTrigger.LOW_BATTERY in rules.modes.values) {
            SettingsDivider(styles)
            SettingsDropdownRow(
                title = stringResource(R.string.auto_level), subtitle = stringResource(R.string.auto_level_subtitle), currentValue = "${rules.lowLevel}%",
                availableValues = LEVELS.map { "$it%" }, isRooted = true, styles = styles
            ) { onChange(rules.copy(lowLevel = it.removeSuffix("%").toInt())) }
        }
    }
}
