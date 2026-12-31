package com.craftforge.app.ui.screens

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.craftforge.app.R
import com.craftforge.app.ui.components.SmoothProgress
import com.craftforge.app.ui.theme.AppIcons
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
import com.craftforge.app.util.ProfileComparison
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.Verdict
import com.craftforge.app.util.compare
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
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
fun MeasureScreen(isRooted: Boolean, onBack: () -> Unit) {
    val styles = infoCardStyles()
    val app = LocalContext.current.applicationContext as Application
    val model = viewModel { MeasureModel(app) }
    val all = model.all
    val isRunning = model.isRunning

    val view = LocalView.current
    DisposableEffect(isRunning) {
        view.keepScreenOn = isRunning
        onDispose { view.keepScreenOn = false }
    }
    // Згорнутий застосунок працює на слабших ядрах, а за мить Android його заморожує — разом із чужим профілем, якщо триває порівняння.
    val activity = LocalActivity.current
    LifecycleStartEffect(model) {
        onStopOrDispose { if (activity?.isChangingConfigurations != true) model.leave() }
    }

    var isClearing by rememberSaveable { mutableStateOf(false) }
    if (isClearing) {
        ConfirmDialog(R.string.measure_clear, stringResource(R.string.clear_text), R.string.profile_delete, { isClearing = false }) {
            isClearing = false
            model.clear()
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.measure_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            StyledBlockCard(title = "", styles = styles) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        stringResource(if (model.isComparing) R.string.compare_running else if (isRunning) R.string.measure_running else if (model.wasLeft) R.string.measure_left else R.string.measure_how),
                        color = styles.mutedTextColor,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (isRunning) {
                        SmoothProgress(model.progress, Modifier.fillMaxWidth().padding(top = 16.dp))
                        OutlinedButton(onClick = model::stop, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.measure_stop)) }
                    } else {
                        Button(onClick = model::start, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                            Text(stringResource(if (all.isEmpty()) R.string.measure_start else R.string.measure_again))
                        }
                    }
                }
            }
            if (isRooted) ProfileComparisonCard(isRunning, styles, model::compareProfiles)
            when {
                all.size == 1 -> LastResult(all.single(), styles)
                all.size > 1 -> ComparisonCards(all, styles)
            }
            if (all.isNotEmpty() && !isRunning) {
                StyledBlockCard(title = "", styles = styles) {
                    SettingsNavigationRow(
                        title = stringResource(R.string.measure_clear),
                        subtitle = stringResource(R.string.measure_clear_text),
                        icon = AppIcons.Delete,
                        styles = styles
                    ) { isClearing = true }
                }
            }
        }
    }
}

/** Живе, доки екран відкрито: поворот вимірювання не перериває, а вихід припиняє навантаження. */
internal class MeasureModel(
    private val app: Application,
    private val store: Measurements = Measurements.open(app),
    private val measure: suspend (Context, (Float) -> Unit) -> Measurement? = ::measure,
    private val comparison: ProfileComparison =
        ProfileComparison(TweakPrefs.open(app), AutoProfiles.get(app), TweakProfiles.open(app), { onProgress -> measure(app, onProgress) })
) : ViewModel() {
    var all by mutableStateOf<List<Measurement>>(emptyList())
        private set
    var progress by mutableFloatStateOf(0f)
        private set
    private var job by mutableStateOf<Job?>(null)
    val isRunning: Boolean get() = job != null

    init {
        viewModelScope.launch { all = withContext(Dispatchers.IO) { store.list() } }
    }

    var isComparing by mutableStateOf(false)
        private set

    /** Останнє вимірювання зупинилося, бо застосунок згорнули. */
    var wasLeft by mutableStateOf(false)
        private set

    fun start() = launch {
        val done = measure(app) { progress = it }
        if (done == null) toast(app, R.string.measure_changed) else all = withContext(Dispatchers.IO) { store.add(done) }
    }

    /** Другий профіль стає найновішим вимірюванням, тож картка порівняння одразу показує саме цю пару. */
    fun compareProfiles(first: String, second: String) = launch(comparing = true) {
        val result = withContext(Dispatchers.IO) { comparison.run(first, second) { progress = it } }
        if (result == null) return@launch toast(app, R.string.compare_failed)
        if (result.failed > 0) toast(app, R.string.compare_partly)
        all = withContext(Dispatchers.IO) {
            store.add(result.first)
            // Порядок і вибір у списку тримаються на часі.
            store.add(result.second.copy(timeMs = maxOf(result.second.timeMs, result.first.timeMs + 1_000)))
        }
    }

    private fun launch(comparing: Boolean = false, work: suspend () -> Unit) {
        if (isRunning) return
        progress = 0f
        wasLeft = false
        isComparing = comparing
        val measurement = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(app, R.string.measure_failed)
            } catch (_: OutOfMemoryError) {
                toast(app, R.string.measure_failed)
            } finally {
                isComparing = false
                job = null
            }
        }
        job = measurement
        measurement.start()
    }

    fun stop() { job?.cancel() }

    fun leave() {
        if (!isRunning) return
        wasLeft = true
        stop()
    }

    fun clear() {
        all = emptyList()
        tweakScope.launch(Dispatchers.IO) { store.clear() }
    }
}

/** Для порівняння треба щонайменше два профілі, тож без збережених лишаються вбудовані. */
@Composable
private fun ProfileComparisonCard(isRunning: Boolean, styles: InfoCardStyles, onStart: (String, String) -> Unit) {
    val app = LocalContext.current.applicationContext
    val choices by produceState<List<String>>(emptyList()) {
        value = withContext(Dispatchers.IO) {
            val store = TweakProfiles.open(app)
            val current = store.activeRef(TweakPrefs.open(app), AutoProfiles.get(app))
            // Теперішній — першим: зазвичай порівнюють саме з ним.
            (listOf(current, TweakProfiles.STOCK, TweakProfiles.ECONOMY) + store.list().map { TweakProfiles.refOf(it.name) }).distinct()
        }
    }
    if (choices.size < 2) return
    var chosenFirst by rememberSaveable { mutableStateOf<String?>(null) }
    var chosenSecond by rememberSaveable { mutableStateOf<String?>(null) }
    val first = chosenFirst?.takeIf(choices::contains) ?: choices[0]
    val second = chosenSecond?.takeIf(choices::contains) ?: choices[1]
    val builtIn = listOf(TweakProfiles.STOCK, TweakProfiles.ECONOMY, TweakProfiles.CUSTOM).map(app::profileTitle)
    // Однойменний із вбудованим профіль у списку було б не відрізнити.
    fun title(ref: String) = app.profileTitle(ref).let { if (TweakProfiles.nameOf(ref) != null && it in builtIn) "$it *" else it }
    val titles = choices.associateBy(::title)
    StyledBlockCard(title = stringResource(R.string.compare_title), styles = styles) {
        SettingsRow(stringResource(R.string.compare_how), "", styles = styles)
        SettingsDropdownRow(stringResource(R.string.compare_first), "", title(first), titles.keys.toList(), isRooted = true, styles = styles, isBusy = isRunning) { chosenFirst = titles[it] }
        SettingsDivider(styles)
        SettingsDropdownRow(stringResource(R.string.compare_second), "", title(second), titles.keys.toList(), isRooted = true, styles = styles, isBusy = isRunning) { chosenSecond = titles[it] }
        Button(
            onClick = { onStart(first, second) }, enabled = !isRunning && first != second, shapes = ButtonDefaults.shapes(),
            modifier = Modifier.fillMaxWidth().padding(16.dp)
        ) { Text(stringResource(R.string.compare_start)) }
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
        temperatureC = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f },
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
        val differences = compare(before, after)
        if (before.profile != after.profile && differences.isNotEmpty()) {
            Winner(before.profile, after.profile, differences, styles)
            SettingsDivider(styles)
        }
        differences.forEachIndexed { index, difference ->
            if (index > 0) SettingsDivider(styles)
            DifferenceRow(difference, styles)
        }
    }
}

/** Лише про швидкість: економний профіль тут програє, хоч батарею береже саме він. */
@Composable
private fun Winner(before: String, after: String, differences: List<Difference>, styles: InfoCardStyles) {
    val better = differences.count { it.verdict == Verdict.BETTER }
    val worse = differences.count { it.verdict == Verdict.WORSE }
    val name = LocalContext.current.profileTitle(if (better > worse) after else before)
    SettingsRow(
        title = if (better == worse) stringResource(R.string.compare_draw) else stringResource(R.string.compare_winner, name),
        subtitle = if (better == worse) stringResource(R.string.compare_no_battery)
            else stringResource(R.string.compare_score, maxOf(better, worse), minOf(better, worse), differences.size) + " " + stringResource(R.string.compare_no_battery),
        styles = styles
    )
}

@Composable
private fun Caution(text: String, styles: InfoCardStyles) {
    SettingsRow(title = text, subtitle = "", icon = AppIcons.Warning, styles = styles)
    SettingsDivider(styles)
}

@Composable
private fun DifferenceRow(item: Difference, styles: InfoCardStyles) {
    val (icon, color, verdict) = when (item.verdict) {
        Verdict.BETTER -> Triple(AppIcons.Better, MaterialTheme.colorScheme.tertiary, R.string.measure_better)
        Verdict.WORSE -> Triple(AppIcons.Worse, MaterialTheme.colorScheme.error, R.string.measure_worse)
        Verdict.SAME -> Triple(AppIcons.Same, styles.mutedTextColor, R.string.measure_same)
    }
    SettingsRow(
        title = stringResource(item.metric.title),
        subtitle = "${item.metric.format(item.before)} → ${item.metric.format(item.after)}\n${stringResource(verdict)} (${"%+.0f".format(item.change * 100)}%)",
        modifier = Modifier.semantics(mergeDescendants = true) {},
        styles = styles
    ) { Icon(icon, contentDescription = null, tint = color) }
}
