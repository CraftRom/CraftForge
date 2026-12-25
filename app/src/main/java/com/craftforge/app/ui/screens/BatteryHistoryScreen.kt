package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.ui.components.BatteryChart
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatterySample
import com.craftforge.app.util.Drain
import com.craftforge.app.util.ProfileDrain
import com.craftforge.app.util.RootManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val REFRESH_MS = 60_000L

/** Прочитане разом: інакше графік на мить показав би старі дані в новому проміжку. */
internal data class BatteryPeriod(val samples: List<BatterySample>, val drain: List<ProfileDrain>, val from: Long, val to: Long)

private fun load(history: BatteryHistory, periodMs: Long): BatteryPeriod {
    val now = System.currentTimeMillis()
    val samples = history.list(now - periodMs).filter { it.timeMs <= now }
    // Останній відомий стан триває досі, якщо служба працює.
    val current = samples.lastOrNull()?.takeIf { BatteryHistoryService.isRunning }?.copy(timeMs = now, isStart = false)
    val from = maxOf(now - periodMs, samples.firstOrNull()?.timeMs ?: 0L).coerceAtMost(now - 1)
    return BatteryPeriod(samples + listOfNotNull(current), BatteryHistory.drain(samples), from, now)
}

@Composable
fun BatteryHistoryScreen(onBack: () -> Unit) {
    val styles = infoCardStyles()
    val app = LocalContext.current.applicationContext
    val history = remember { BatteryHistory.get(app) }
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var isWeek by rememberSaveable { mutableStateOf(false) }
    val isRecording by BatteryHistoryService.running.collectAsStateWithLifecycle()
    val isRooted by produceState(RootManager.rootState) { value = withContext(Dispatchers.IO) { RootManager.hasRoot() } }
    var period by remember { mutableStateOf<BatteryPeriod?>(null) }
    val periodMs = if (isWeek) BatteryHistory.KEEP_MS else BatteryHistory.DAY_MS

    LaunchedEffect(periodMs, isRecording) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                period = withContext(Dispatchers.IO) { load(history, periodMs) }
                delay(REFRESH_MS)
            }
        }
    }

    var isClearing by rememberSaveable { mutableStateOf(false) }
    if (isClearing) {
        ConfirmDialog(R.string.battery_clear, stringResource(R.string.clear_text), R.string.profile_delete, { isClearing = false }) {
            isClearing = false
            scope.launch {
                period = withContext(Dispatchers.IO) {
                    history.clear()
                    load(history, periodMs)
                }
            }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.battery_history), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf(false to R.string.battery_day, true to R.string.battery_week).forEachIndexed { index, (week, title) ->
                    SegmentedButton(isWeek == week, { isWeek = week }, SegmentedButtonDefaults.itemShape(index, 2)) { Text(stringResource(title)) }
                }
            }
            StyledBlockCard(title = "", styles = styles) {
                SettingsSwitchRow(
                    title = stringResource(R.string.battery_record), subtitle = stringResource(R.string.battery_record_text),
                    checked = isRecording, styles = styles,
                    onCheckedChange = { on ->
                        if (!on) {
                            BatteryHistoryService.disable(app)
                        } else if (!BatteryHistoryService.enable(app)) {
                            Toast.makeText(app, R.string.start_failed_title, Toast.LENGTH_LONG).show()
                        }
                    }
                )
                if (isRecording) BackgroundLimitRow(isRooted == true, styles)
            }
            period?.let { BatteryPeriodCards(it, styles) } ?: LoadingCards(styles)
            if (period?.samples?.isNotEmpty() == true) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.battery_clear),
                        subtitle = stringResource(R.string.battery_clear_text),
                        icon = AppIcons.Delete,
                        styles = styles
                    ) { isClearing = true }
                }
            }
        }
    }
}

@Composable
internal fun BatteryPeriodCards(period: BatteryPeriod, styles: InfoCardStyles = infoCardStyles()) {
    if (period.samples.size < 2) {
        return StyledBlockCard(title = "", styles = styles) {
            SettingsRow(stringResource(R.string.battery_empty), stringResource(R.string.battery_empty_text), styles = styles)
        }
    }
    StyledBlockCard(title = stringResource(R.string.battery_level), styles = styles) {
        BatteryChart(period.samples, period.from, period.to, styles)
    }
    if (period.drain.isEmpty()) return
    val context = LocalContext.current
    StyledBlockCard(title = stringResource(R.string.battery_drain), styles = styles) {
        period.drain.forEachIndexed { index, item ->
            if (index > 0) SettingsDivider(styles)
            SettingsRow(
                title = context.profileTitle(item.profile),
                subtitle = "${stringResource(R.string.battery_drain_on)}: ${text(item.screenOn)}\n${stringResource(R.string.battery_drain_off)}: ${text(item.screenOff)}",
                modifier = Modifier.semantics(mergeDescendants = true) {},
                styles = styles
            )
        }
    }
}

@Composable
private fun text(drain: Drain): String {
    val perHour = drain.perHour ?: return stringResource(R.string.battery_drain_little)
    val minutes = drain.timeMs / 60_000
    val duration = if (minutes >= 60) stringResource(R.string.value_duration_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
    else stringResource(R.string.value_duration_minutes, minutes.toInt())
    return stringResource(R.string.battery_drain_value, "%.1f".format(perHour), duration)
}
