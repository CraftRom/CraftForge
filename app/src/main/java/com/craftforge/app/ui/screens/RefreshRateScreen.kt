package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.RefreshRateService
import com.craftforge.app.shell.ShizukuAccess
import com.craftforge.app.shell.ShizukuState
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.ForegroundApp
import com.craftforge.app.util.RateRules
import com.craftforge.app.util.RefreshRates
import com.craftforge.app.util.SettingsShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun RefreshRateScreen(isRooted: Boolean, onAccess: () -> Unit, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val context = LocalContext.current
    val styles = infoCardStyles()
    val scope = rememberCoroutineScope()
    val shizuku by ShizukuAccess.state.collectAsStateWithLifecycle()
    val store = remember { RefreshRates.get(app) }
    val rules by store.rules.collectAsStateWithLifecycle()
    val rates = remember { RefreshRates.supported(app) }
    var hasUsage by remember { mutableStateOf(ForegroundApp.hasAccess(app)) }
    var isAdding by rememberSaveable { mutableStateOf(false) }
    var isProbing by remember { mutableStateOf(false) }
    var works by rememberSaveable { mutableStateOf<Boolean?>(null) }

    val worksAlone by produceState(false, shizuku) {
        value = withContext(Dispatchers.IO) { SettingsShell.isGranted(app) && store.worksWithoutShell() }
    }

    LifecycleResumeEffect(Unit) {
        hasUsage = ForegroundApp.hasAccess(app)
        onPauseOrDispose { }
    }

    fun change(new: RateRules) {
        if (!RefreshRateService.setRules(app, new)) Toast.makeText(app, R.string.start_failed_title, Toast.LENGTH_LONG).show()
    }

    if (isAdding) {
        AppPicker(excluded = rules.apps.keys, onDismiss = { isAdding = false }) { name ->
            isAdding = false
            change(RateRules(enabled = true, apps = rules.apps + (name to rates.last())))
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.rate_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (rates.size < 2) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsRow(stringResource(R.string.rate_single), stringResource(R.string.rate_single_text), styles = styles)
                }
                return@Column
            }
            if (!isRooted && shizuku != ShizukuState.READY && !worksAlone) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(stringResource(R.string.hidden_use_shizuku), stringResource(R.string.rate_needs_shizuku), styles, AppIcons.Shizuku, onClick = onAccess)
                }
                return@Column
            }
            StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(
                    title = stringResource(R.string.rate_probe),
                    subtitle = stringResource(
                        when {
                            isProbing -> R.string.rate_probing
                            works == true -> R.string.rate_works
                            works == false -> R.string.rate_ignored
                            else -> R.string.rate_probe_text
                        }
                    ),
                    styles = styles,
                    icon = AppIcons.Measure,
                    enabled = !isProbing
                ) {
                    isProbing = true
                    scope.launch {
                        try {
                            works = CrashLog.loadOrNull("RefreshRate") { store.probe(rates, { RefreshRates.current(app) }) }
                        } finally {
                            isProbing = false
                        }
                    }
                }
                // Нерухомий екран система сповільнює сама, і перевірка помилилася б.
                if (isProbing) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                SettingsDivider(styles)
                SettingsSwitchRow(
                    stringResource(R.string.rate_enable), stringResource(R.string.rate_enable_text), rules.isActive, styles, enabled = rules.apps.isNotEmpty() && !isProbing
                ) { change(rules.copy(enabled = it)) }
                if (rules.isActive) BackgroundLimitRow(isRooted, styles)
            }
            StyledBlockCard(title = stringResource(R.string.auto_apps), styles = styles) {
                if (!hasUsage) {
                    SettingsNavigationRow(stringResource(R.string.auto_access), stringResource(R.string.rate_usage_text), styles, AppIcons.Lock) {
                        scope.launch {
                            hasUsage = grantUsageAccess(app)
                            if (!hasUsage) openUsageAccess(context)
                        }
                    }
                    SettingsDivider(styles)
                }
                val remove = stringResource(R.string.auto_remove)
                rules.apps.forEach { (name, rate) ->
                    val title = remember(name) { appName(app, name) }
                    SettingsDropdownRow(
                        title = title ?: name,
                        subtitle = if (title == null) stringResource(R.string.auto_app_missing) else name,
                        currentValue = stringResource(R.string.rate_value, rate),
                        availableValues = listOf(remove) + rates.map { stringResource(R.string.rate_value, it) },
                        isRooted = true,
                        styles = styles
                    ) { value ->
                        val chosen = value.takeWhile { it.isDigit() }.toIntOrNull()
                        change(rules.copy(apps = if (chosen == null) rules.apps - name else rules.apps + (name to chosen)))
                    }
                    SettingsDivider(styles)
                }
                SettingsNavigationRow(stringResource(R.string.auto_app_add), stringResource(R.string.rate_add_text), styles, AppIcons.Add, enabled = !isProbing) { isAdding = true }
            }
        }
    }
}
