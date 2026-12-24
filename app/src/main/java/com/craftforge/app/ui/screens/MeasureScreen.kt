package com.craftforge.app.ui.screens

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.Benchmark
import com.craftforge.app.util.Difference
import com.craftforge.app.util.Measurement
import com.craftforge.app.util.Measurements
import com.craftforge.app.util.Metric
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.Verdict
import com.craftforge.app.util.compare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt

private const val HEAT_NOTE_C = 5

@get:StringRes
private val Metric.title: Int
    get() = when (this) {
        Metric.CPU_SINGLE -> R.string.metric_cpu_single
        Metric.CPU_ALL -> R.string.metric_cpu_all
        Metric.MEMORY -> R.string.metric_memory
        Metric.STORAGE -> R.string.metric_storage
        Metric.WAKEUP -> R.string.metric_wakeup
    }

@Composable
private fun Metric.format(value: Double): String {
    val unit = when (this) {
        Metric.CPU_SINGLE, Metric.CPU_ALL -> R.string.unit_cpu
        Metric.MEMORY -> R.string.unit_memory
        Metric.STORAGE -> R.string.unit_storage
        Metric.WAKEUP -> R.string.unit_wakeup
    }
    return stringResource(unit, if (value < 100) "%.1f".format(value) else "%.0f".format(value))
}

@Composable
fun MeasureScreen(onBack: () -> Unit) {
    val styles = infoCardStyles()
    val app = LocalContext.current.applicationContext
    val store = remember { Measurements.open(app) }
    val scope = rememberCoroutineScope()
    var all by remember { mutableStateOf<List<Measurement>>(emptyList()) }
    // Робота належить екрану: якщо з нього вийти, навантаження припиниться.
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.IO) { store.list() } }

    val view = LocalView.current
    DisposableEffect(job != null) {
        view.keepScreenOn = job != null
        onDispose { view.keepScreenOn = false }
    }

    fun start() {
        progress = 0f
        job = scope.launch {
            try {
                val done = measure(app) { progress = it }
                if (done == null) toast(app, R.string.measure_changed) else all = withContext(Dispatchers.IO) { store.add(done) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(app, R.string.measure_failed)
            } catch (_: OutOfMemoryError) {
                toast(app, R.string.measure_failed)
            } finally {
                job = null
            }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.measure_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            StyledBlockCard(title = "", styles = styles) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        stringResource(if (job != null) R.string.measure_running else R.string.measure_how),
                        color = styles.mutedTextColor,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (job != null) {
                        LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(top = 16.dp), drawStopIndicator = {})
                        OutlinedButton(onClick = { job?.cancel() }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.measure_stop)) }
                    } else {
                        Button(onClick = ::start, Modifier.fillMaxWidth().padding(top = 16.dp)) {
                            Text(stringResource(if (all.isEmpty()) R.string.measure_start else R.string.measure_again))
                        }
                    }
                }
            }
            when {
                all.size == 1 -> LastResult(all.single(), styles)
                all.size > 1 -> ComparisonCards(all, styles)
            }
            if (all.isNotEmpty() && job == null) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.measure_clear),
                        subtitle = stringResource(R.string.battery_clear_text),
                        icon = Icons.Default.Delete,
                        styles = styles
                    ) {
                        all = emptyList()
                        scope.launch(Dispatchers.IO) { store.clear() }
                    }
                }
            }
        }
    }
}

private fun toast(context: Context, @StringRes text: Int) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** @return null, якщо твіки змінилися, поки тривало вимірювання: невідомо, що саме тоді виміряно. */
private suspend fun measure(context: Context, onProgress: (Float) -> Unit): Measurement? = withContext(Dispatchers.IO) {
    val prefs = TweakPrefs.open(context)
    val before = TweakPrefs.saved(prefs)
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val readings = Benchmark(context.cacheDir).run(onProgress)
    if (TweakPrefs.saved(prefs) != before) return@withContext null
    Measurement(
        timeMs = System.currentTimeMillis(),
        profile = TweakProfiles.open(context).activeRef(prefs, AutoProfiles.get(context)),
        tweakCount = before.size,
        temperatureC = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it != 0 }?.let { it / 10f },
        isCharging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
        readings = readings
    )
}

@Composable
private fun label(item: Measurement): String {
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(item.timeMs))
    return LocalContext.current.profileTitle(item.profile) + " · " + time
}

@Composable
private fun LastResult(item: Measurement, styles: InfoCardStyles) {
    StyledBlockCard(title = stringResource(R.string.measure_last), styles = styles) {
        Metric.entries.forEachIndexed { index, metric ->
            val reading = item.readings[metric] ?: return@forEachIndexed
            if (index > 0) SettingsDivider(styles)
            SettingsRow(stringResource(metric.title), metric.format(reading.value), Modifier.semantics(mergeDescendants = true) {}, styles)
        }
    }
}

@Composable
internal fun ComparisonCards(all: List<Measurement>, styles: InfoCardStyles = infoCardStyles()) {
    var beforeTime by rememberSaveable(all.first().timeMs) { mutableStateOf(all[1].timeMs) }
    var afterTime by rememberSaveable(all.first().timeMs) { mutableStateOf(all[0].timeMs) }
    val before = all.firstOrNull { it.timeMs == beforeTime } ?: all[1]
    val after = all.firstOrNull { it.timeMs == afterTime } ?: all[0]
    val labels = all.map { label(it) }

    StyledBlockCard(title = stringResource(R.string.measure_result), styles = styles) {
        val hint = stringResource(R.string.measure_choose)
        SettingsDropdownRow(stringResource(R.string.measure_before), hint, label(before), labels, isRooted = true, styles = styles) { beforeTime = all[labels.indexOf(it)].timeMs }
        SettingsDivider(styles)
        SettingsDropdownRow(stringResource(R.string.measure_after), hint, label(after), labels, isRooted = true, styles = styles) { afterTime = all[labels.indexOf(it)].timeMs }
    }

    val heat = if (before.temperatureC != null && after.temperatureC != null) abs(before.temperatureC - after.temperatureC).roundToInt() else 0
    StyledBlockCard(title = "", styles = styles) {
        if (heat >= HEAT_NOTE_C) Caution(stringResource(R.string.measure_temperature, heat), styles)
        if (before.isCharging != after.isCharging) Caution(stringResource(R.string.measure_charging), styles)
        compare(before, after).forEachIndexed { index, difference ->
            if (index > 0) SettingsDivider(styles)
            DifferenceRow(difference, styles)
        }
    }
}

@Composable
private fun Caution(text: String, styles: InfoCardStyles) {
    SettingsRow(title = text, subtitle = "", icon = Icons.Default.Warning, styles = styles)
    SettingsDivider(styles)
}

@Composable
private fun DifferenceRow(item: Difference, styles: InfoCardStyles) {
    val (icon, color, verdict) = when (item.verdict) {
        Verdict.BETTER -> Triple(Icons.Default.ThumbUp, MaterialTheme.colorScheme.tertiary, R.string.measure_better)
        Verdict.WORSE -> Triple(Icons.Default.ThumbDown, MaterialTheme.colorScheme.error, R.string.measure_worse)
        Verdict.SAME -> Triple(Icons.AutoMirrored.Filled.TrendingFlat, styles.mutedTextColor, R.string.measure_same)
    }
    SettingsRow(
        title = stringResource(item.metric.title),
        subtitle = "${item.metric.format(item.before)} → ${item.metric.format(item.after)}\n${stringResource(verdict)} (${"%+.0f".format(item.change * 100)}%)",
        modifier = Modifier.semantics(mergeDescendants = true) {},
        styles = styles
    ) { Icon(icon, contentDescription = null, tint = color) }
}
