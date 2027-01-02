package com.craftforge.app.ui.screens

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.service.LongTasks
import com.craftforge.app.service.TweaksService
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.AppIcons
import com.craftforge.app.ui.theme.InfoCardStyles
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsNavigationRow
import com.craftforge.app.ui.theme.SettingsRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.Advice
import com.craftforge.app.util.AutoProfiles
import com.craftforge.app.util.BootGuard
import com.craftforge.app.util.DeviceTraits
import com.craftforge.app.util.FeatureSupport
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.InputBoost
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.SchemeChange
import com.craftforge.app.util.SchemeGoal
import com.craftforge.app.util.SchemeKind
import com.craftforge.app.util.SchemePlan
import com.craftforge.app.util.Schemes
import com.craftforge.app.util.TweakApplier
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.kernelOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CLUSTER_KEY = Regex("cluster_(\\d+)_(gov|max_khz)")

/** Узгоджені набори для пам'яті та процесора, пораховані саме для цього телефона. */
@Composable
fun SchemesScreen(isRooted: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val resources = LocalResources.current
    val styles = infoCardStyles()
    val prefs = remember { TweakPrefs.open(context) }
    val auto = remember { AutoProfiles.get(context) }
    val saved by rememberFromPrefs(prefs) { auto.base(prefs) }
    val runsOnBoot by rememberFromPrefs(prefs) { prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false) }
    var traits by remember { mutableStateOf<DeviceTraits?>(null) }
    var isUnknown by remember { mutableStateOf(false) }
    var memoryGoal by rememberSaveable { mutableStateOf(SchemeGoal.BALANCED) }
    var cpuGoal by rememberSaveable { mutableStateOf(SchemeGoal.BALANCED) }
    var plans by remember { mutableStateOf(emptyMap<Pair<SchemeKind, SchemeGoal>, SchemePlan>()) }
    var isBusy by remember { mutableStateOf(false) }
    var changes by remember { mutableIntStateOf(0) }

    LaunchedEffect(isRooted, changes) {
        if (!isRooted) return@LaunchedEffect
        NodeLoads.load {
            val found = withContext(Dispatchers.IO) { DeviceTraits.detect() }
            isUnknown = found == null
            traits = found ?: return@load
            // Усі варіанти одразу: перемикання між ними не має чекати на телефон.
            plans = SchemeKind.entries.flatMap { kind -> SchemeGoal.entries.map { kind to it } }
                .associateWith { (kind, goal) -> Schemes.default.plan(auto.base(prefs), found, kind, goal) }
        }
    }

    /** @param isRevert зняти все, чим керує схема, замість застосувати її. */
    fun apply(plan: SchemePlan, isRevert: Boolean) {
        isBusy = true
        tweakScope.launch {
            val summary = try {
                LongTasks.run(app, R.string.profile_applying) {
                    withContext(Dispatchers.IO) {
                        TweakApplier.switchTo(prefs, auto.base(prefs) - plan.keys + if (isRevert) emptyMap() else plan.tweaks, auto)
                    }
                }
            } finally {
                isBusy = false
                changes++
            }
            val text = when {
                summary.rebootNeeded -> resources.getString(R.string.tweaks_reset_done)
                summary.failed > 0 -> resources.getString(R.string.scheme_partly, summary.failed)
                else -> resources.getString(if (isRevert) R.string.scheme_reverted else R.string.scheme_done)
            }
            Toast.makeText(app, text, Toast.LENGTH_LONG).show()
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.schemes_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (!isRooted) return@Column RootRequiredCard(styles)
            if (isUnknown) return@Column StyledBlockCard(title = "", styles = styles) {
                SettingsRow(stringResource(R.string.scheme_unknown), stringResource(R.string.scheme_unknown_text), styles = styles, icon = AppIcons.Warning)
            }
            val found = traits ?: return@Column LoadingCards(styles)
            SchemePhoneCard(found, styles)
            for (kind in SchemeKind.entries) {
                val isMemory = kind == SchemeKind.MEMORY
                val goal = if (isMemory) memoryGoal else cpuGoal
                SchemeCard(
                    kind, goal, plans[kind to goal], found, isBusy, canRevert = plans[kind to goal]?.keys.orEmpty().any { it in saved }, styles = styles,
                    onGoal = { if (isMemory) memoryGoal = it else cpuGoal = it }, onApply = { apply(it, isRevert = false) }, onRevert = { apply(it, isRevert = true) }
                )
            }
            if (saved.isNotEmpty() && !runsOnBoot) StyledBlockCard(title = "", styles = styles) {
                SettingsNavigationRow(stringResource(R.string.advice_boot), stringResource(R.string.auto_boot_hint_subtitle), styles, AppIcons.Reset) {
                    BootGuard(prefs).setRunOnBoot(true, TweaksService.bootCount(context))
                }
            }
        }
    }
}

/** Від чого відштовхувалися: так видно, чи правильно застосунок зрозумів телефон. */
@Composable
internal fun SchemePhoneCard(traits: DeviceTraits, styles: InfoCardStyles) {
    val clusters = traits.clusters.joinToString(" + ") { "${it.cores.size}" }
    val parts = listOfNotNull(
        stringResource(R.string.io_zram_size_format, "${traits.ramGb}") + " RAM",
        traits.kernel?.let { "Linux ${it.substringBefore('-')}" }, traits.disk,
        traits.zram?.let { "ZRAM ${it.algorithm} · ${stringResource(R.string.io_zram_size_format, gibibytes(it.sizeBytes))}" },
        clusters.takeIf { it.isNotEmpty() }?.let { "CPU $it" }
    )
    StyledBlockCard(title = stringResource(R.string.scheme_phone), styles = styles) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(parts.joinToString("\n"), style = MaterialTheme.typography.bodyLarge, color = styles.titleTextColor)
            Text(stringResource(R.string.scheme_intro), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

@StringRes
private fun goalTitle(kind: SchemeKind, goal: SchemeGoal) = when (goal) {
    SchemeGoal.SMOOTH -> R.string.scheme_smooth
    SchemeGoal.BALANCED -> R.string.scheme_balanced
    SchemeGoal.LONG -> if (kind == SchemeKind.MEMORY) R.string.scheme_more_apps else R.string.scheme_battery
}

@StringRes
private fun goalText(kind: SchemeKind, goal: SchemeGoal) = when (goal) {
    SchemeGoal.SMOOTH -> if (kind == SchemeKind.MEMORY) R.string.scheme_memory_smooth_text else R.string.scheme_cpu_smooth_text
    SchemeGoal.BALANCED -> if (kind == SchemeKind.MEMORY) R.string.scheme_memory_balanced_text else R.string.scheme_cpu_balanced_text
    SchemeGoal.LONG -> if (kind == SchemeKind.MEMORY) R.string.scheme_more_apps_text else R.string.scheme_battery_text
}

/** @param plan null, доки рахується. */
@Composable
internal fun SchemeCard(
    kind: SchemeKind, goal: SchemeGoal, plan: SchemePlan?, traits: DeviceTraits, isBusy: Boolean, canRevert: Boolean, styles: InfoCardStyles,
    onGoal: (SchemeGoal) -> Unit, onApply: (SchemePlan) -> Unit, onRevert: (SchemePlan) -> Unit
) {
    StyledBlockCard(title = stringResource(if (kind == SchemeKind.MEMORY) R.string.scheme_memory else R.string.scheme_cpu), styles = styles) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
            SchemeGoal.entries.forEachIndexed { index, item ->
                SegmentedButton(
                    selected = goal == item, onClick = { onGoal(item) }, enabled = !isBusy, modifier = Modifier.fillMaxHeight(),
                    shape = SegmentedButtonDefaults.itemShape(index, SchemeGoal.entries.size), icon = {}
                ) {
                    // На вузькому екрані довга назва займає два рядки: обрізана втратила б зміст.
                    Text(stringResource(goalTitle(kind, item)), textAlign = TextAlign.Center)
                }
            }
        }
        Text(stringResource(goalText(kind, goal)), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(16.dp))
        SettingsDivider(styles)
        if (plan == null) return@StyledBlockCard Text(stringResource(R.string.scheme_counting), color = styles.mutedTextColor, modifier = Modifier.padding(16.dp))
        if (plan.changes.isEmpty()) {
            SettingsRow(stringResource(R.string.scheme_same), stringResource(R.string.scheme_same_text), styles = styles, icon = AppIcons.Check)
        }
        plan.changes.forEachIndexed { index, change ->
            if (index > 0) SettingsDivider(styles)
            SchemeChangeRow(change, traits, styles)
        }
        if (plan.changes.isEmpty() && !canRevert) return@StyledBlockCard
        SettingsDivider(styles)
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            if (plan.needsZramRebuild) {
                Text(stringResource(R.string.scheme_zram_note), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(bottom = 12.dp))
            }
            if (plan.changes.isNotEmpty()) Button(onClick = { onApply(plan) }, shapes = ButtonDefaults.shapes(), enabled = !isBusy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (isBusy) R.string.profile_applying else R.string.scheme_apply))
            }
            if (canRevert) OutlinedButton(onClick = { onRevert(plan) }, shapes = ButtonDefaults.shapes(), enabled = !isBusy, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(R.string.scheme_revert))
            }
        }
    }
}

@Composable
private fun SchemeChangeRow(change: SchemeChange, traits: DeviceTraits, styles: InfoCardStyles) {
    val (title, help) = describe(change.key)
    val cluster = CLUSTER_KEY.matchEntire(change.key)?.groupValues?.get(1)?.toIntOrNull()?.let { id -> traits.clusters.firstOrNull { it.id == id } }
    val before = change.current?.let { shown(change.key, it) } ?: "—"
    val after = change.target?.let { shown(change.key, it) } ?: stringResource(R.string.scheme_factory)
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            stringResource(title) + cluster?.let { " · CPU ${NodeValues.formatCpuList(it.cores)}" }.orEmpty(),
            style = MaterialTheme.typography.titleMedium, color = styles.titleTextColor
        )
        Text(stringResource(R.string.scheme_change, before, after), style = MaterialTheme.typography.bodyMedium, color = styles.accentColor, modifier = Modifier.padding(top = 2.dp))
        Text(stringResource(help), style = MaterialTheme.typography.bodyMedium, color = styles.mutedTextColor, modifier = Modifier.padding(top = 4.dp))
    }
}

private val ADVICE_TITLES = Advice.entries.associate { it.key to it.title }

private val TEXTS: Map<String, Pair<Int, Int>> = mapOf(
    TweakApplier.ZRAM_KEY to (R.string.io_zram_title to R.string.scheme_zram_help),
    TweakApplier.ZRAM_SIZE_KEY to (R.string.io_zram_size_title to R.string.io_zram_size_subtitle),
    TweakApplier.ZRAM_RECOMPRESSION_KEY to (R.string.io_zram_recomp_title to R.string.io_zram_recomp_subtitle),
    TweakApplier.ZRAM_DEDUP_KEY to (R.string.zram_dedup to R.string.zram_dedup_help),
    "saved_swappiness" to (R.string.io_zram_swappiness_title to R.string.io_zram_swappiness_subtitle),
    "saved_page_cluster" to (R.string.io_page_cluster_title to R.string.io_page_cluster_subtitle),
    "saved_vfs" to (R.string.io_vfs_title to R.string.io_vfs_subtitle),
    "saved_mglru" to (R.string.io_mglru_title to R.string.io_mglru_subtitle),
    "saved_watermark_scale" to (R.string.io_watermark_title to R.string.io_watermark_subtitle),
    "saved_dirty_ratio" to (R.string.io_dirty_ratio_title to R.string.io_dirty_ratio_subtitle),
    "saved_dirty_bg_ratio" to (R.string.io_dirty_bg_ratio_title to R.string.io_dirty_bg_ratio_subtitle),
    "saved_readahead" to (R.string.io_readahead_title to R.string.io_readahead_subtitle),
    "saved_schedutil_up_rate" to (R.string.cpu_schedutil_rate to R.string.cpu_schedutil_rate_subtitle),
    "saved_schedutil_down_rate" to (R.string.probe_down_rate to R.string.probe_down_rate_help),
    "saved_touchboost" to (R.string.cpu_touchboost to R.string.cpu_touchboost_subtitle),
    "saved_group_up_migrate" to (R.string.cpu_group_migrate to R.string.cpu_group_migrate_subtitle),
    "saved_group_down_migrate" to (R.string.scheme_group_down to R.string.scheme_group_down_help),
    "saved_uclamp_top_min" to (R.string.tasks_top_min to R.string.tasks_top_min_subtitle),
    "saved_cpuset_bg" to (R.string.tasks_bg_cpus to R.string.tasks_bg_cpus_subtitle),
    "saved_cpuset_restricted" to (R.string.tasks_restricted_cpus to R.string.tasks_restricted_cpus_subtitle)
)

/** Назва й пояснення ті самі, що й на екрані самого параметра. */
internal fun describe(key: String): Pair<Int, Int> =
    TEXTS[key]
        ?: CLUSTER_KEY.matchEntire(key)?.let { if (it.groupValues[2] == "gov") R.string.cpu_governor to R.string.cpu_governor_subtitle else R.string.common_max_frequency to R.string.cpu_max_freq_subtitle }
        ?: kernelOptions.first { it.key == key }.let { it.title to it.help }

@StringRes
internal fun titleOf(key: String): Int = if (key in ADVICE_TITLES) ADVICE_TITLES.getValue(key) else describe(key).first

/** Чи має екран назву для цього ключа: для тесту, що жодного параметра не забуто. */
internal fun isDescribed(key: String): Boolean = runCatching { describe(key) }.isSuccess

@Composable
private fun shown(key: String, value: String): String {
    val state = when (key) {
        "saved_mglru", TweakApplier.ZRAM_DEDUP_KEY -> NodeValues.toBooleanOrNull(value)
        else -> null
    }
    return when {
        state != null -> stringResource(if (state) R.string.scheme_on else R.string.scheme_off)
        key == TweakApplier.ZRAM_SIZE_KEY -> stringResource(R.string.io_zram_size_format, gibibytes(value.toLong()))
        key == TweakApplier.ZRAM_RECOMPRESSION_KEY && value.isEmpty() -> stringResource(R.string.io_zram_recomp_none)
        key.endsWith("_max_khz") || key == "saved_probe_input_boost_freq" -> InputBoost.frequencyOf(value)?.let { FrequencyLimits.label(it, 1_000L) } ?: value
        "uclamp" in key -> "$value%"
        key == "saved_schedutil_down_rate" -> value.replace(" ", " / ")
        else -> NodeValues.collapse(value)
    }
}
