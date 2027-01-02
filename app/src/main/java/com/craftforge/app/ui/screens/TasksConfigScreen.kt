package com.craftforge.app.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.components.LoadingCards
import com.craftforge.app.ui.theme.RootRequiredCard
import com.craftforge.app.ui.theme.SettingsDivider
import com.craftforge.app.ui.theme.SettingsDropdownRow
import com.craftforge.app.ui.theme.StyledBlockCard
import com.craftforge.app.ui.theme.infoCardStyles
import com.craftforge.app.util.CpuTopology
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.SavedNodeTweaks
import com.craftforge.app.util.coreSets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SHARES = listOf("0", "10", "20", "30", "50", "100")

private data class TaskTweak(val key: String, @param:StringRes val title: Int, @param:StringRes val subtitle: Int, val isShare: Boolean)

private val TASK_TWEAKS = listOf(
    TaskTweak("saved_uclamp_top_min", R.string.tasks_top_min, R.string.tasks_top_min_subtitle, true),
    TaskTweak("saved_uclamp_fg_min", R.string.tasks_fg_min, R.string.tasks_fg_min_subtitle, true),
    TaskTweak("saved_uclamp_bg_max", R.string.tasks_bg_max, R.string.tasks_bg_max_subtitle, true),
    TaskTweak("saved_cpuset_fg", R.string.tasks_fg_cpus, R.string.tasks_fg_cpus_subtitle, false),
    TaskTweak("saved_cpuset_bg", R.string.tasks_bg_cpus, R.string.tasks_bg_cpus_subtitle, false),
    TaskTweak("saved_cpuset_sysbg", R.string.tasks_sysbg_cpus, R.string.tasks_sysbg_cpus_subtitle, false),
    TaskTweak("saved_cpuset_restricted", R.string.tasks_restricted_cpus, R.string.tasks_restricted_cpus_subtitle, false)
)

/** `20.00` -> `20`, `max` -> `100`. */
internal fun shareOf(raw: String): String =
    if (raw.trim() == "max") "100" else raw.trim().toDoubleOrNull()?.let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() } ?: raw.trim()

/** Скільки потужності та які ядра дістаються видимому застосунку, а які — фону. */
@Composable
fun TasksConfigScreen(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val styles = infoCardStyles()
    var paths by remember { mutableStateOf(emptyMap<String, String>()) }
    var scales by remember { mutableStateOf(emptyMap<String, Int>()) }
    val writer = rememberTweakWriter()
    val resources = LocalResources.current
    var values by remember { mutableStateOf<Map<String, String>?>(null) }
    var cores by remember { mutableStateOf<List<String>>(emptyList()) }

    LaunchedEffect(isRooted) {
        if (!isRooted) return@LaunchedEffect
        NodeLoads.load {
            withContext(Dispatchers.IO) {
                val clusters = CpuTopology.detectCpuClusters()
                cores = coreSets(clusters.map { cluster -> cluster.cores.map { it.id } }, CpuTopology.clusterSpeeds(clusters))
                values = TASK_TWEAKS.mapNotNull { tweak ->
                    val path = SavedNodeTweaks.nodesOf(tweak.key).firstOrNull { RootManager.nodeWritable(it) } ?: return@mapNotNull null
                    paths = paths + (tweak.key to path)
                    if (tweak.isShare) scales = scales + (tweak.key to com.craftforge.app.util.KernelValidation.scale(path))
                    if (RootManager.nodeWritable(path)) RootManager.readNode(path, forceRefresh = true)?.let { tweak.key to it } else null
                }.toMap()
            }
        }
    }

    ConfigScreenLayout(title = stringResource(R.string.tasks_title), styles = styles, onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            if (!isRooted) return@Column RootRequiredCard(styles)
            val found = values ?: return@Column LoadingCards(styles)
            ImprovementsCard(TweaksRoute.TASKS_CONFIG, styles, onNavigate)
            if (isRooted) ExtraControls("Tasks", styles)
            TASK_TWEAKS.filter { it.key in found }.groupBy { it.isShare }.forEach { (isShare, tweaks) ->
                StyledBlockCard(stringResource(if (isShare) R.string.tasks_power else R.string.tasks_cores), styles = styles) {
                    tweaks.forEachIndexed { index, tweak ->
                        if (index > 0) SettingsDivider(styles)
                        val title = stringResource(tweak.title)
                        val actualValue = found.getValue(tweak.key)
                        val raw = if (scales[tweak.key] == 1024) actualValue.toIntOrNull()?.let { ((it * 100 + 512) / 1024).toString() } ?: actualValue else actualValue
                        SettingsDropdownRow(
                            title = title,
                            subtitle = stringResource(tweak.subtitle),
                            currentValue = if (isShare) shareOf(raw) + "%" else raw,
                            availableValues = if (isShare) SHARES.map { "$it%" } else cores,
                            isRooted = true,
                            styles = styles
                        ) { chosen ->
                            writer.write(resources.getString(tweak.title), listOf(paths.getValue(tweak.key)), chosen.removeSuffix("%"), tweak.key) { actual ->
                                values = values.orEmpty() + (tweak.key to actual)
                            }
                        }
                    }
                }
            }
        }
    }
}
