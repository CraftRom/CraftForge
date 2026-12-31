package com.craftforge.app.ui.screens

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.craftforge.app.R
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.ui.components.FadeSwitch
import com.craftforge.app.ui.components.LeftToRight
import com.craftforge.app.ui.components.LevelBar
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.components.ShareBar
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.BatteryHistory
import com.craftforge.app.util.CrashLog
import com.craftforge.app.util.Night
import com.craftforge.app.util.NightExcess
import com.craftforge.app.util.NightProfile
import com.craftforge.app.util.NightStats
import com.craftforge.app.util.NightTrend
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val GROW_MS = 700
private const val MIN_SHOWN_MS = 60_000L

private enum class NightOrder(@param:StringRes val title: Int) { NEWEST(R.string.nights_newest), HIGHEST(R.string.nights_highest) }

@Composable
fun NightsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val styles = infoCardStyles()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var nights by remember { mutableStateOf<List<Night>?>(null) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            nights = CrashLog.loadOrNull("Nights") { BatteryHistory.get(app).period(BatteryHistory.KEEP_MS, BatteryHistoryService.isLastSampleCurrent).nights } ?: nights.orEmpty()
        }
    }
    ConfigScreenLayout(title = stringResource(R.string.battery_nights), styles = styles, onBack = onBack) {
        FadeSwitch(nights, key = { it == null }) { found -> if (found == null) LoadingCards(styles) else NightsList(found, styles) }
    }
}

/** @param nights найновіші спершу. */
@Composable
internal fun NightsList(nights: List<Night>, styles: InfoCardStyles = infoCardStyles()) {
    val stats = remember(nights) { NightStats.of(nights) }
    if (stats == null) {
        StyledBlockCard(title = "", styles = styles) { SettingsRow(stringResource(R.string.nights_empty), stringResource(R.string.nights_empty_text), styles = styles) }
        return
    }
    var order by rememberSaveable { mutableStateOf(NightOrder.NEWEST) }
    val shown = remember(nights, order) { if (order == NightOrder.NEWEST) nights else nights.sortedByDescending { it.perHour } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "summary") { SummaryCard(stats, nights.size, styles) }
        if (nights.size > 1) item(key = "chart") {
            StyledBlockCard(title = stringResource(R.string.nights_chart), styles = styles) { LeftToRight { NightsChart(nights, stats.average, styles) } }
        }
        stats.trend?.let { item(key = "trend") { TrendCard(it, styles) } }
        if (stats.profiles.isNotEmpty()) item(key = "profiles") { ProfilesCard(stats.profiles, styles) }
        item(key = "how") { StyledBlockCard(title = "", styles = styles) { HowToCompare(styles) } }
        item(key = "list") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    stringResource(R.string.nights_all), Modifier.padding(start = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.titleSmall, color = styles.accentColor
                )
                if (nights.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NightOrder.entries.forEach { item -> FilterChip(order == item, { order = item }, { Text(stringResource(item.title)) }) }
                }
            }
        }
        items(shown, key = { it.from }) { night ->
            Column(Modifier.animateItem()) {
                StyledBlockCard(title = "", styles = styles) { NightRow(night, stats.worst.perHour, styles, stats.excess(night)) }
            }
        }
    }
}

@Composable
private fun SummaryCard(stats: NightStats, count: Int, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.nights_summary), styles = styles) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(stringResource(R.string.widget_per_hour, "%.1f".format(stats.average)), style = MaterialTheme.typography.headlineMedium, color = styles.titleTextColor)
            Text(stringResource(R.string.nights_average_note, count.toString()), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateValue(R.string.nights_per_night, "%.1f%%".format(stats.perNight), styles)
            stats.sleepPercent?.let { StateValue(R.string.battery_night_sleep, "$it%", styles) }
            // З однієї ночі найкращої не вибрати.
            if (count > 1) {
                StateValue(R.string.nights_best, "${rate(stats.best)} · ${day(stats.best)}", styles)
                StateValue(R.string.nights_worst, "${rate(stats.worst)} · ${day(stats.worst)}", styles)
            }
        }
    }
}

@Composable
private fun TrendCard(trend: NightTrend, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.nights_trend), styles = styles) {
    // Стрілка показує саму витрату: вниз — це добре.
    val (icon, color, text) = when (trend.isMore) {
        true -> Triple(AppIcons.Better, MaterialTheme.colorScheme.error, R.string.nights_trend_more)
        false -> Triple(AppIcons.Worse, MaterialTheme.colorScheme.tertiary, R.string.nights_trend_less)
        null -> Triple(AppIcons.Same, styles.mutedTextColor, R.string.nights_trend_same)
    }
    SettingsRow(
        stringResource(text), stringResource(R.string.nights_trend_values, "%.1f".format(trend.recent), "%.1f".format(trend.earlier)),
        Modifier.semantics(mergeDescendants = true) {}, styles
    ) { Icon(icon, contentDescription = null, tint = color) }
}

@Composable
private fun ProfilesCard(profiles: List<NightProfile>, styles: InfoCardStyles) = StyledBlockCard(title = stringResource(R.string.nights_profiles), styles = styles) {
    val context = LocalContext.current
    val top = profiles.maxOf { it.perHour }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        profiles.forEach { item ->
            Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(context.profileTitle(item.profile), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = styles.titleTextColor)
                    Text(stringResource(R.string.widget_per_hour, "%.1f".format(item.perHour)), style = MaterialTheme.typography.labelLarge, color = styles.titleTextColor)
                }
                ShareBar(if (top > 0) (item.perHour / top).toFloat() else 0f, styles.accentColor, height = 8.dp)
                Text(stringResource(R.string.nights_profile_count, item.nights.toString()), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
            }
        }
        Text(stringResource(R.string.nights_profiles_note), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
    }
}

/** Межа шкали: кругле число, щоб підпис було легко читати. */
internal fun niceTop(value: Double): Double {
    val step = when {
        value <= 1 -> 0.5
        value <= 5 -> 1.0
        else -> 5.0
    }
    return maxOf(ceil(value / step) * step, 0.5)
}

/** Стовпець на кожен день: пропущена ніч лишає порожнє місце. Самі числа — у переліку нижче. */
@Composable
private fun NightsChart(nights: List<Night>, average: Double, styles: InfoCardStyles) {
    val days = remember(nights) { nights.map { Instant.ofEpochMilli(it.to).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() } }
    val first = days.min()
    val count = (days.max() - first + 1).toInt()
    val top = remember(nights) { niceTop(nights.maxOf { it.perHour }) }
    var chosen by remember(nights) { mutableStateOf<Night?>(null) }
    val growth = remember { Animatable(0f) }
    LaunchedEffect(growth) { growth.animateTo(1f, tween(GROW_MS, easing = FastOutSlowInEasing)) }
    val color = styles.accentColor
    val grid = styles.titleTextColor.copy(alpha = 0.08f)
    val averageColor = styles.mutedTextColor
    val night = chosen ?: nights.first()
    val description = "${stringResource(R.string.nights_chart)}, ${stringResource(R.string.battery_nights_average)} ${stringResource(R.string.widget_per_hour, "%.1f".format(average))}"
    Column(Modifier.padding(16.dp)) {
        Text(rate(night), style = MaterialTheme.typography.headlineSmall, color = styles.titleTextColor)
        Text(stringResource(R.string.battery_night_of, day(night)), style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor)
        Row(Modifier.padding(top = 12.dp)) {
            Canvas(
                Modifier.weight(1f).height(140.dp).clearAndSetSemantics { contentDescription = description }
                    .pointerInput(nights) {
                        fun pick(x: Float) {
                            val slot = first + x / size.width * count - 0.5f
                            chosen = nights[days.indices.minBy { abs(days[it] - slot) }]
                        }
                        // Вертикальний рух лишається прокруткою екрана.
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            pick(down.position.x)
                            horizontalDrag(down.id) { change -> pick(change.position.x); change.consume() }
                        }
                    }
            ) {
                fun y(value: Double) = size.height * (1 - value / top).toFloat()
                for (level in listOf(0.0, top / 2, top)) drawLine(grid, Offset(0f, y(level)), Offset(size.width, y(level)), 1.dp.toPx())
                val slot = size.width / count
                val width = (slot - 2.dp.toPx()).coerceIn(1f, 24.dp.toPx())
                nights.forEachIndexed { index, item ->
                    val height = (size.height * item.perHour / top).toFloat().coerceAtLeast(2.dp.toPx()) * growth.value
                    val bar = Offset(slot * (days[index] - first + 0.5f) - width / 2, size.height - height)
                    val corner = CornerRadius(minOf(4.dp.toPx(), width / 2, height))
                    drawPath(
                        Path().apply { addRoundRect(RoundRect(Size(width, height).toRect().translate(bar), topLeft = corner, topRight = corner)) },
                        if (item == night) color else color.copy(alpha = 0.45f)
                    )
                }
                drawLine(
                    averageColor, Offset(0f, y(average)), Offset(size.width, y(average)), 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                )
            }
            Column(Modifier.height(140.dp).padding(start = 8.dp), Arrangement.SpaceBetween, Alignment.End) {
                listOf(top, 0.0).forEach { Text("%.1f%%".format(it), color = styles.mutedTextColor, style = MaterialTheme.typography.labelSmall) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, end = 40.dp), Arrangement.SpaceBetween) {
            listOf(nights.last(), nights.first()).forEach { Text(day(it), color = styles.mutedTextColor, style = MaterialTheme.typography.labelSmall) }
        }
        Text(
            stringResource(R.string.nights_chart_hint, "%.1f".format(average)), Modifier.padding(top = 8.dp),
            style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
        )
    }
}

@Composable
private fun HowToCompare(styles: InfoCardStyles) {
    var isExplained by rememberSaveable { mutableStateOf(false) }
    val turn by animateFloatAsState(if (isExplained) 180f else 0f, label = "turn")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { isExplained = !isExplained }.heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.battery_nights_how), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = styles.titleTextColor)
        Icon(AppIcons.Dropdown, null, Modifier.size(24.dp).rotate(turn), tint = styles.mutedTextColor)
    }
    if (isExplained) Text(
        stringResource(R.string.battery_nights_text), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        style = MaterialTheme.typography.bodySmall, color = styles.mutedTextColor
    )
}

@Composable
private fun rate(night: Night) = stringResource(R.string.widget_per_hour, "%.1f".format(night.perHour))

@Composable
private fun day(night: Night): String = DateUtils.formatDateTime(
    LocalContext.current, night.to, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL or DateUtils.FORMAT_NO_YEAR
)

/** @param top найгірша ніч: шкала в усіх рядків спільна. Без неї смуги немає, бо порівнювати нема з чим. */
@Composable
internal fun NightRow(night: Night, top: Double?, styles: InfoCardStyles, excess: NightExcess? = null) {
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
        if (top != null && top > 0) LevelBar((night.perHour * 100 / top).roundToInt().coerceIn(1, 100), styles.accentColor)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            StateValue(R.string.battery_night_charge, "${night.startPercent}% → ${night.endPercent}%", styles)
            StateValue(R.string.battery_night_sleep, night.sleepMs?.let { "${it * 100 / (night.to - night.from)}%" } ?: stringResource(R.string.common_unknown), styles)
            if (night.screenOnMs >= MIN_SHOWN_MS) StateValue(R.string.battery_screen_on, duration(night.screenOnMs), styles)
            StateValue(R.string.battery_night_profile, night.profile?.let(context::profileTitle) ?: stringResource(R.string.battery_night_profiles), styles)
        }
        excess?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(AppIcons.Warning, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                Text(
                    stringResource(if (it == NightExcess.SLEEP) R.string.nights_excess_sleep else R.string.nights_excess),
                    style = MaterialTheme.typography.bodySmall, color = styles.titleTextColor
                )
            }
        }
    }
}
