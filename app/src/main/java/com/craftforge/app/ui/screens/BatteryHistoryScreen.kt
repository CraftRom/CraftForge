package com.craftforge.app.ui.screens

import android.text.format.DateUtils
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.service.StartFailure
import com.craftforge.app.ui.components.BatteryChart
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.SettingsSwitchRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AlertLimits
import com.craftforge.app.util.AppUsageStats
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.BatteryPeriod
import com.craftforge.app.util.ChargeLimiter
import com.craftforge.app.util.Comparison
import com.craftforge.app.util.Coverage
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.CurrentState
import com.craftforge.app.util.Drain
import com.craftforge.app.util.DrainDifference
import com.craftforge.app.util.Night
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.ScreenUse
import com.craftforge.app.widget.Refresh
import com.craftforge.app.widget.WidgetUpdates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

private const val REFRESH_MS = 60_000L
private const val MIN_SHOWN_MS = 60_000L

/** Кілька хвилин на витрату за годину не впливають, тож пояснювати їх нічого. */
private const val MIN_PENDING_MS = 10 * 60_000L
internal const val START_TIMEOUT_MS = 10_000L
private val CHARGE_LEVELS = listOf(70, 80, 85, 90, 95, 100)
private val LIMIT_LEVELS = listOf(60, 70, 75, 80, 85, 90)
private val HEAT_LEVELS = listOf(38, 40, 42, 45, 48)

private fun load(history: BatteryHistory, periodMs: Long) = history.period(periodMs, BatteryHistoryService.isLastSampleCurrent)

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
    val alertPrefs = remember { BatteryHistoryService.prefs(app) }
    val isWanted by rememberFromPrefs(alertPrefs) { BatteryHistoryService.isEnabled(app) }
    val startFailure by BatteryHistoryService.startFailure.collectAsStateWithLifecycle()
    val limits by rememberFromPrefs(alertPrefs) { BatteryHistoryService.limits(alertPrefs) }
    val chargeLimit by rememberFromPrefs(alertPrefs) { BatteryHistoryService.chargeLimit(alertPrefs) }
    val isLimitRejected by BatteryHistoryService.limitRejected.collectAsStateWithLifecycle()
    val isLimitUnrestored by BatteryHistoryService.limitUnrestored.collectAsStateWithLifecycle()
    var canLimit by remember { mutableStateOf(false) }
    LaunchedEffect(isRooted) { if (isRooted == true) canLimit = withContext(Dispatchers.IO) { ChargeLimiter.get(app).isSupported() } }
    var period by remember { mutableStateOf<BatteryPeriod?>(null) }
    val periodMs = if (isWeek) BatteryHistory.KEEP_MS else BatteryHistory.DAY_MS

    var use by remember(periodMs) { mutableStateOf<ScreenUse?>(null) }
    LaunchedEffect(periodMs) {
        // Події за тиждень читаються довго, тож не щохвилини, а лише коли відкрито екран.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { use = CrashLog.loadOrNull("ScreenUse") { AppUsageStats.open(app).screen(periodMs) } }
    }

    LaunchedEffect(periodMs, isRecording) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // Після невдалого читання лишається попередня картина, а за мить буде нова спроба.
                CrashLog.loadOrNull("BatteryHistory") { load(history, periodMs) }?.let { period = it }
                delay(REFRESH_MS)
            }
        }
    }

    var isClearing by rememberSaveable { mutableStateOf(false) }
    if (isClearing) {
        ConfirmDialog(R.string.battery_clear, stringResource(R.string.clear_text), R.string.profile_delete, { isClearing = false }) {
            isClearing = false
            scope.launch {
                CrashLog.loadOrNull("BatteryHistory") {
                    history.clear()
                    WidgetUpdates.refresh(app, Refresh.CLEARED)
                    load(history, periodMs)
                }?.let { period = it }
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
                RecordRows(isWanted, isRecording, startFailure, styles) { on -> if (on) BatteryHistoryService.enable(app) else BatteryHistoryService.disable(app) }
                if (isWanted || limits.isAny || chargeLimit > 0) BackgroundLimitRow(isRooted == true, styles)
            }
            // Незавершене відновлення показуємо й тоді, коли root уже відкликано.
            if (canLimit || isLimitUnrestored) {
                val limitText = when {
                    isLimitRejected -> R.string.charge_limit_rejected
                    isLimitUnrestored -> R.string.charge_limit_unrestored
                    else -> R.string.charge_limit_text
                }
                StyledBlockCard(title = "", styles = styles) {
                    AlertRow(R.string.charge_limit, limitText, chargeLimit, LIMIT_LEVELS, "%", styles) {
                        if (!BatteryHistoryService.setChargeLimit(app, it)) Toast.makeText(app, R.string.start_failed_title, Toast.LENGTH_LONG).show()
                    }
                }
            }
            StyledBlockCard(title = stringResource(R.string.battery_alerts), styles = styles) {
                fun set(new: AlertLimits) {
                    if (!BatteryHistoryService.setLimits(app, new)) Toast.makeText(app, R.string.start_failed_title, Toast.LENGTH_LONG).show()
                }
                AlertRow(R.string.battery_alert_charged, R.string.battery_alert_charged_text, limits.chargePercent, CHARGE_LEVELS, "%", styles) { set(limits.copy(chargePercent = it)) }
                SettingsDivider(styles)
                AlertRow(R.string.battery_alert_hot, R.string.battery_alert_hot_text, limits.temperatureC, HEAT_LEVELS, "°C", styles) { set(limits.copy(temperatureC = it)) }
            }
            period?.let { BatteryPeriodCards(it, styles, use) } ?: LoadingCards(styles)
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

/** Перемикач показує вибір користувача, а підпис — чи справді триває запис. */
@Composable
internal fun RecordRows(isWanted: Boolean, isRecording: Boolean, failure: StartFailure?, styles: InfoCardStyles, onChange: (Boolean) -> Unit) {
    val isStarting = isWanted && !isRecording && failure == null
    // Прошивка може відкинути запуск мовчки, без жодної помилки.
    var isSilent by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(isStarting, attempt) {
        isSilent = false
        if (isStarting) {
            delay(START_TIMEOUT_MS)
            isSilent = true
        }
    }
    val isBlocked = isWanted && !isRecording && (failure != null || isSilent)
    val description = stringResource(R.string.battery_record_text)
    val state = when {
        !isWanted -> null
        isRecording -> R.string.battery_state_running
        isBlocked -> R.string.battery_state_blocked
        else -> R.string.battery_state_starting
    }
    SettingsSwitchRow(
        title = stringResource(R.string.battery_record), subtitle = listOfNotNull(state?.let { stringResource(it) }, description).joinToString(" "),
        checked = isWanted, styles = styles, onCheckedChange = onChange
    )
    if (!isBlocked) return
    SettingsDivider(styles)
    SettingsNavigationRow(
        title = stringResource(R.string.battery_start_retry),
        subtitle = when (failure) {
            StartFailure.Background -> stringResource(R.string.battery_blocked_background)
            StartFailure.Denied -> stringResource(R.string.battery_blocked_denied)
            StartFailure.Stopped -> stringResource(R.string.battery_blocked_stopped)
            is StartFailure.Other -> stringResource(R.string.battery_blocked_other, failure.error)
            null -> stringResource(R.string.battery_blocked_silent)
        },
        icon = AppIcons.Refresh,
        styles = styles
    ) {
        isSilent = false
        attempt++
        onChange(true)
    }
}

@Composable
private fun AlertRow(
    @StringRes title: Int, @StringRes subtitle: Int, value: Int, levels: List<Int>, unit: String, styles: InfoCardStyles, onChange: (Int) -> Unit
) {
    val off = stringResource(R.string.battery_alert_off)
    SettingsDropdownRow(
        title = stringResource(title), subtitle = stringResource(subtitle),
        currentValue = if (value > 0) "$value$unit" else off,
        availableValues = listOf(off) + levels.map { "$it$unit" },
        isRooted = true, styles = styles
    ) { onChange(it.removeSuffix(unit).toIntOrNull() ?: 0) }
}

@Composable
internal fun BatteryPeriodCards(period: BatteryPeriod, styles: InfoCardStyles = infoCardStyles(), use: ScreenUse? = null) {
    if (period.samples.size < 2) {
        // Ці дані веде сам Android, тож вони є й без нашого запису.
        use?.let { ScreenUseCard(it, styles) }
        return StyledBlockCard(title = "", styles = styles) {
            SettingsRow(stringResource(R.string.battery_empty), stringResource(R.string.battery_empty_text), styles = styles)
        }
    }
    period.current?.let { CurrentStateCard(it, styles) }
    StyledBlockCard(title = stringResource(R.string.battery_level), styles = styles) { BatteryChart(period.samples, period.from, period.to, styles) }
    use?.let { ScreenUseCard(it, styles) }
    CoverageCard(period.coverage, styles)
    if (period.nights.isNotEmpty()) NightsCard(period.nights, styles)
    if (period.drain.isEmpty()) return
    val context = LocalContext.current
    StyledBlockCard(title = stringResource(R.string.battery_drain), styles = styles) {
        // Одна шкала на всі смуги, інакше порівнювати профілі було б неможливо.
        val top = period.drain.flatMap { listOfNotNull(it.screenOn.perHour, it.screenOff.perHour) }.maxOrNull() ?: 0.0
        period.drain.forEachIndexed { index, item ->
            if (index > 0) SettingsDivider(styles)
            Column(
                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(context.profileTitle(item.profile), style = MaterialTheme.typography.bodyLarge, color = styles.titleTextColor)
                DrainBar(R.string.battery_drain_on, item.screenOn, top, styles)
                DrainBar(R.string.battery_drain_off, item.screenOff, top, styles)
            }
        }
    }
    if (period.drain.size > 1) ComparisonCard(BatteryHistory.compare(period.drain), styles)
}

/** Частки проміжку однією смугою, а під нею — ті самі частки словами: колір не має бути єдиною підказкою. */
@Composable
private fun CoverageCard(coverage: Coverage, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.battery_coverage), styles = styles) {
    val parts = listOf(
        Triple(R.string.battery_on_battery, coverage.recordedMs - coverage.chargingMs, styles.accentColor),
        Triple(R.string.battery_charging, coverage.chargingMs, MaterialTheme.colorScheme.tertiary),
        Triple(R.string.battery_coverage_missing, coverage.missingMs, styles.mutedTextColor.copy(alpha = 0.4f))
    ).filter { it.second >= MIN_SHOWN_MS }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.battery_coverage_recorded, coverage.percentText()), style = MaterialTheme.typography.titleMedium, color = styles.titleTextColor)
        if (parts.isNotEmpty()) Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(4.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            val total = parts.sumOf { it.second }.toFloat()
            // Кілька хвилин із доби інакше були б тонші за піксель.
            parts.forEach { (_, timeMs, color) -> Box(Modifier.weight((timeMs / total).coerceAtLeast(0.01f)).fillMaxHeight().background(color)) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            parts.forEach { (label, timeMs, color) ->
                Row(
                    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(8.dp).background(color, CircleShape))
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor)
                    Text(duration(timeMs), style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor)
                }
            }
        }
        if (coverage.breaks > 0) Text(
            stringResource(R.string.battery_coverage_breaks, coverage.breaks, duration(coverage.longestBreakMs)),
            style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
        )
    }
}

/** Округлюємо вниз: «100%» поруч із проміжком без даних суперечило б саме собі. */
internal fun Coverage.percentText(): String {
    val total = recordedMs + missingMs
    val percent = when {
        total <= 0 -> 0
        missingMs < MIN_SHOWN_MS -> 100
        else -> (recordedMs * 100 / total).toInt()
    }
    return if (percent == 0 && recordedMs >= MIN_SHOWN_MS) "<1%" else "$percent%"
}

/** Одна шкала на всі ночі: довша смуга означає гіршу ніч. Подробиці — дрібніше, бо головне тут витрата. */
@Composable
private fun NightsCard(nights: List<Night>, styles: InfoCardStyles) {
    var isExplained by rememberSaveable { mutableStateOf(false) }
    StyledBlockCard(title = stringResource(R.string.battery_nights), styles = styles) {
        if (nights.size > 1) {
            val average = nights.sumOf { it.perHour * (it.to - it.from) } / nights.sumOf { it.to - it.from }
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.battery_nights_average), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor)
                Text(stringResource(R.string.widget_per_hour, "%.1f".format(average)), style = MaterialTheme.typography.titleMedium, color = styles.titleTextColor)
            }
            SettingsDivider(styles)
        }
        val top = nights.maxOf { it.perHour }
        nights.forEach { night ->
            NightRow(night, top, styles)
            SettingsDivider(styles)
        }
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button) { isExplained = !isExplained }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.battery_nights_how), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor)
            Icon(AppIcons.Dropdown, null, Modifier.size(24.dp).rotate(if (isExplained) 180f else 0f), tint = styles.mutedTextColor)
        }
        if (isExplained) Text(
            stringResource(R.string.battery_nights_text), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
        )
    }
}

@Composable
private fun NightRow(night: Night, top: Double, styles: InfoCardStyles) {
    val context = LocalContext.current
    val day = DateUtils.formatDateTime(
        context, night.to, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR
    )
    fun time(at: Long) = DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_TIME)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.battery_night_of, day), style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
                Text("${time(night.from)} – ${time(night.to)} · ${duration(night.to - night.from)}", style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.widget_per_hour, "%.1f".format(night.perHour)), style = MaterialTheme.typography.titleLarge, color = styles.titleTextColor)
                Text("± ${"%.1f".format(maxOf(night.error, 0.1))}%", style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
            }
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(styles.mutedTextColor.copy(alpha = 0.2f))) {
            if (top > 0) Box(Modifier.fillMaxWidth((night.perHour / top).toFloat().coerceIn(0.01f, 1f)).fillMaxHeight().background(styles.accentColor, CircleShape))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateValue(R.string.battery_night_charge, "${night.startPercent}% → ${night.endPercent}%", styles)
            StateValue(R.string.battery_night_sleep, night.sleepMs?.let { "${it * 100 / (night.to - night.from)}%" } ?: stringResource(R.string.common_unknown), styles)
            if (night.screenOnMs >= MIN_SHOWN_MS) StateValue(R.string.battery_screen_on, duration(night.screenOnMs), styles)
            StateValue(R.string.battery_night_profile, night.profile?.let(context::profileTitle) ?: stringResource(R.string.battery_night_profiles), styles)
        }
    }
}

/** Увесь час на екрані, разом із заряджанням; у витраті за профілями — лише той, що від батареї. */
@Composable
private fun ScreenUseCard(use: ScreenUse, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.usage_total), styles = styles) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateValue(R.string.usage_screen_total, duration(use.screenMs), styles)
            StateValue(R.string.usage_unlocks, use.unlocks.toString(), styles)
            use.since?.let { StateValue(R.string.usage_since, sinceText(LocalContext.current, it), styles) }
        }
        Text(stringResource(R.string.usage_total_text), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
    }
}

@Composable
private fun ComparisonCard(comparison: Comparison?, styles: InfoCardStyles) {
    val context = LocalContext.current
    StyledBlockCard(title = stringResource(R.string.battery_compare), styles = styles) {
        if (comparison == null) return@StyledBlockCard SettingsRow(
            stringResource(R.string.battery_drain_little), stringResource(R.string.battery_compare_little), styles = styles
        )
        SettingsRow(
            stringResource(R.string.battery_compare_base, context.profileTitle(comparison.base)), stringResource(R.string.battery_compare_text), styles = styles
        )
        comparison.others.forEach {
            SettingsDivider(styles)
            SettingsRow(
                context.profileTitle(it.profile),
                listOf(R.string.battery_drain_on to it.screenOn, R.string.battery_drain_off to it.screenOff)
                    .map { (label, difference) -> "${stringResource(label)}: ${differenceText(difference)}" }.joinToString("\n"),
                styles = styles
            )
        }
    }
}

@Composable
private fun differenceText(difference: DrainDifference?): String {
    if (difference == null) return stringResource(R.string.battery_compare_no_data)
    val text = "%.1f".format(abs(difference.perHour ?: 0.0))
    // Після округлення різниця може стати нулем: «на 0,0% більше» нічого не означає.
    if (difference.perHour == null || text.none { it in '1'..'9' }) return stringResource(R.string.battery_compare_same)
    return stringResource(if (difference.perHour > 0) R.string.battery_compare_more else R.string.battery_compare_less, text)
}

/** Поточний проміжок показуємо окремо: у витраті він здавався б часом, коли заряд не зменшувався. */
@Composable
private fun CurrentStateCard(state: CurrentState, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.battery_now), styles = styles) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Великий шрифт переносить показник у новий рядок, а не ламає слово.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateValue(R.string.battery_now_power, stringResource(if (state.isCharging) R.string.battery_charging else R.string.battery_on_battery), styles)
            StateValue(R.string.battery_now_screen, stringResource(if (state.isScreenOn) R.string.battery_now_on else R.string.battery_now_off), styles)
            StateValue(R.string.battery_now_time, duration(state.timeMs), styles)
        }
        if (!state.isCharging && state.pendingMs >= MIN_PENDING_MS) Text(
            stringResource(R.string.battery_now_pending, duration(state.pendingMs)),
            style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
        )
    }
}

@Composable
internal fun StateValue(@StringRes label: Int, value: String, styles: InfoCardStyles) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
    Text(value, style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
}

@Composable
private fun DrainBar(@StringRes label: Int, drain: Drain, top: Double, styles: InfoCardStyles) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text("${stringResource(label)}: ${text(drain)}", style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
    val share = drain.perHour?.takeIf { top > 0 }?.let { (it / top).toFloat() } ?: return@Column
    Box(Modifier.fillMaxWidth(share.coerceIn(0.01f, 1f)).height(8.dp).background(styles.accentColor, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
}

@Composable
private fun text(drain: Drain): String {
    val perHour = drain.perHour ?: return stringResource(R.string.battery_drain_little)
    return stringResource(R.string.battery_drain_value, "%.1f".format(perHour), duration(drain.timeMs))
}

@Composable
internal fun duration(timeMs: Long): String {
    val minutes = timeMs / 60_000
    return if (minutes >= 60) stringResource(R.string.value_duration_hours, (minutes / 60).toInt(), (minutes % 60).toInt())
    else stringResource(R.string.value_duration_minutes, minutes.toInt())
}
