// CpuConfigScreen.kt
package com.craftforge.app.ui.screens

import android.content.SharedPreferences
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.ui.components.InfoSectionCard
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.CpuCluster
import com.craftforge.app.util.CpuTopology
import com.craftforge.app.util.CpuTweak
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.KernelValidation
import com.craftforge.app.util.NodeLoads
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.ThresholdPair
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext


private val CPU_TIMING_RATES = listOf("0", "500", "1000", "2000", "4000", "5000", "8000", "10000", "20000")

private const val KHZ_PER_MHZ = 1_000L
private val UNKNOWN_FAMILIES = setOf("Generic", "Unknown")

private fun khzLabel(khz: Long): String = FrequencyLimits.label(khz, KHZ_PER_MHZ)

@Composable
fun CpuConfigScreen(isRooted: Boolean, onNavigate: (TweaksRoute) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()

    // ----------------------------
    // System state
    // ----------------------------
    var clusters by remember { mutableStateOf<List<CpuCluster>>(emptyList()) }
    var runtimeProfile by remember { mutableStateOf(KernelControlEngine.RuntimeProfile()) }
    var isLoading by remember { mutableStateOf(true) }

    // ----------------------------
    // UI lists
    // ----------------------------
    val schedBoostLevels = listOf(
        stringResource(R.string.cpu_boost_0),
        stringResource(R.string.cpu_boost_1),
        stringResource(R.string.cpu_boost_2),
        stringResource(R.string.cpu_boost_3)
    )
    val migrateLevels = listOf(
        stringResource(R.string.cpu_migrate_battery),
        stringResource(R.string.cpu_migrate_default),
        stringResource(R.string.cpu_migrate_performance),
        stringResource(R.string.cpu_migrate_gaming)
    )
    val earlyMigrateLevels = listOf(
        stringResource(R.string.cpu_early_migrate_default),
        stringResource(R.string.cpu_early_migrate_sooner),
        stringResource(R.string.cpu_migrate_performance),
        stringResource(R.string.cpu_migrate_gaming)
    )
    val groupMigrateLevels = listOf(
        stringResource(R.string.cpu_group_migrate_battery),
        stringResource(R.string.cpu_group_migrate_default),
        stringResource(R.string.cpu_group_migrate_performance)
    )
    val initUtilLevels = listOf(
        stringResource(R.string.cpu_init_util_0),
        stringResource(R.string.cpu_init_util_15),
        stringResource(R.string.cpu_init_util_30),
        stringResource(R.string.cpu_init_util_50)
    )
    val capacityMarginLevels = listOf(
        stringResource(R.string.cpu_margin_1024),
        stringResource(R.string.cpu_margin_1150),
        stringResource(R.string.cpu_margin_1280),
        stringResource(R.string.cpu_margin_1536)
    )

    // ----------------------------
    // Твіки планувальника: лише ті, що є в цьому ядрі
    // ----------------------------
    val tweaks = remember { mutableStateMapOf<CpuTweak, String>() }

    // ----------------------------
    // Per-cluster state maps
    // ----------------------------
    var clusterRanks by remember { mutableStateOf<Map<Int, Long>>(emptyMap()) }
    val clusterGov = remember { mutableStateMapOf<Int, String>() }
    val clusterMin = remember { mutableStateMapOf<Int, String>() }
    val clusterMax = remember { mutableStateMapOf<Int, String>() }
    val clusterGovs = remember { mutableStateMapOf<Int, List<String>>() }
    val clusterFreqs = remember { mutableStateMapOf<Int, List<Long>>() }

    val coreOnline = remember { mutableStateMapOf<Int, Boolean>() }

    val mixedText = stringResource(R.string.cpu_governor_mixed)
    var globalGovernorSelection by remember { mutableStateOf("—") }
    var commonGovernorOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var totalCoreCount by remember { mutableStateOf(0) }

    suspend fun readTweaks(): Map<CpuTweak, String> =
        KernelControlEngine.supportedTweaks().associateWith { KernelControlEngine.readTweak(it) }

    /** Набір тюнінгів governor-а змінюється разом із ним. */
    suspend fun refreshTweaks() {
        val fresh = readTweaks()
        tweaks.keys.retainAll(fresh.keys)
        tweaks.putAll(fresh)
    }

    /** Рушій позначає невизначене сталими словами: вони порівнюються в коді, тож перекладаємо лише тут. */
    fun known(value: String): String = if (value in UNKNOWN_FAMILIES) resources.getString(R.string.common_unknown) else value

    suspend fun reportFailure(label: String, result: KernelControlEngine.WriteResult?) = withContext(Dispatchers.Main) {
        val reason = context.kernelFailure(result?.reason.orEmpty())
        Toast.makeText(context, resources.getString(R.string.tweak_apply_failed, label, reason), Toast.LENGTH_LONG).show()
    }

    /** Запис у спільній черзі; після нього екран завжди показує те, що насправді є в ядрі. */
    fun applyTweak(
        label: String,
        write: suspend () -> KernelControlEngine.WriteResult,
        refresh: suspend () -> Unit,
        save: SharedPreferences.Editor.() -> Unit
    ) = launchTweak {
        val result = write()
        if (result.ok) prefs.edit { save() }
        refresh()
        if (!result.ok) reportFailure(label, result)
    }

    suspend fun reportLimited(label: String, realKHz: Long) = withContext(Dispatchers.Main) {
        Toast.makeText(context, resources.getString(R.string.tweak_limited, label, khzLabel(realKHz)), Toast.LENGTH_LONG).show()
    }

    suspend fun refreshGovernors() {
        clusters.forEach { clusterGov[it.id] = CpuTopology.readClusterGovernor(it) }
        globalGovernorSelection = clusters.map { clusterGov[it.id].orEmpty() }.distinct().singleOrNull() ?: mixedText
        refreshTweaks()
    }

    fun setTweak(tweak: CpuTweak, label: String, value: String) {
        tweaks[tweak] = value
        applyTweak(label, { KernelControlEngine.writeTweak(tweak, value) }, { tweaks[tweak] = KernelControlEngine.readTweak(tweak) }) {
            tweak.save(this, value)
        }
    }

    fun clusterLabel(clusterId: Int, @StringRes parameter: Int): String =
        resources.getString(R.string.cpu_cluster_label, clusterId, resources.getString(parameter))

    fun labelFor(raw: String, options: List<String>): String = when {
        raw.isBlank() -> "—"
        else -> NodeValues.findOption(raw, options) ?: resources.getString(R.string.common_custom_format, raw)
    }

    fun clusterTierLabel(clusterId: Int): String {
        val distinctMax = clusterRanks.values.distinct().sorted()
        if (distinctMax.size < 2 || distinctMax.first() <= 0) return "CPU"
        val current = clusterRanks[clusterId] ?: return "CPU"
        val highest = distinctMax.last()
        return when {
            distinctMax.size >= 3 && current == highest && (clusters.firstOrNull { it.id == clusterId }?.cores?.size == 1) -> "Prime"
            current == highest -> "Big"
            distinctMax.size > 1 && current == distinctMax.first() -> "Little"
            else -> "Mid"
        }
    }

    // ----------------------------
    // Initial probe
    // ----------------------------
    LaunchedEffect(isRooted) {
        if (!isRooted) {
            isLoading = false
            return@LaunchedEffect
        }

        isLoading = true
        NodeLoads.load {
            val snapshot = withContext(Dispatchers.IO) {
                data class ClusterSnapshot(
                    val id: Int,
                    val governor: String,
                    val minDisplay: String,
                    val maxDisplay: String,
                    val governorList: List<String>,
                    val freqList: List<Long>,
                    val coreStates: List<Pair<Int, Boolean>>
                )

                data class ScreenSnapshot(
                    val runtimeProfile: KernelControlEngine.RuntimeProfile,
                    val clusters: List<CpuCluster>,
                    val clusterSnapshots: List<ClusterSnapshot>,
                    val ranks: Map<Int, Long>,
                    val tweaks: Map<CpuTweak, String>
                )

                val detectedClusters = CpuTopology.detectCpuClusters()
                val profile = KernelControlEngine.getRuntimeProfile()

                val clusterSnapshots = coroutineScope {
                    detectedClusters.map { c ->
                        async {
                            val runtime = KernelControlEngine.readClusterRuntimeSnapshot(c)
                            ClusterSnapshot(
                                id = c.id,
                                governor = runtime.governor,
                                minDisplay = khzLabel(runtime.minKHz),
                                maxDisplay = khzLabel(runtime.maxKHz),
                                governorList = runtime.availableGovernors,
                                freqList = runtime.availableFreqsKHz,
                                coreStates = runtime.coreStates
                            )
                        }
                    }.map { it.await() }
                }

                ScreenSnapshot(
                    runtimeProfile = profile,
                    clusters = detectedClusters,
                    clusterSnapshots = clusterSnapshots,
                    ranks = detectedClusters.map { it.id }.zip(CpuTopology.clusterSpeeds(detectedClusters)).toMap(),
                    tweaks = readTweaks()
                )
            }

            runtimeProfile = snapshot.runtimeProfile
            clusters = snapshot.clusters
            clusterRanks = snapshot.ranks
            tweaks.clear()
            tweaks.putAll(snapshot.tweaks)

            clusterGov.clear(); clusterMin.clear(); clusterMax.clear(); clusterGovs.clear(); clusterFreqs.clear(); coreOnline.clear()
            snapshot.clusterSnapshots.forEach { clusterState ->
                clusterGov[clusterState.id] = clusterState.governor
                clusterMin[clusterState.id] = clusterState.minDisplay
                clusterMax[clusterState.id] = clusterState.maxDisplay
                clusterGovs[clusterState.id] = clusterState.governorList
                clusterFreqs[clusterState.id] = clusterState.freqList
                clusterState.coreStates.forEach { (coreId, online) -> coreOnline[coreId] = online }
            }

            totalCoreCount = snapshot.clusters.sumOf { it.cores.size }
            commonGovernorOptions = snapshot.clusterSnapshots
                .map { it.governorList.toSet() }
                .reduceOrNull { acc, set -> acc.intersect(set) }
                ?.toList()
                ?.sorted()
                .orEmpty()
            globalGovernorSelection = snapshot.clusterSnapshots
                .map { it.governor }
                .distinct()
                .singleOrNull()
                ?: mixedText

            isLoading = false

            Log.i("CpuConfigScreen", "Supported tweaks: ${tweaks.keys} | runtime=$runtimeProfile")
        }
    }
    // ----------------------------
    // UI
    // ----------------------------
    ConfigScreenLayout(title = stringResource(R.string.cpu_screen_title), styles = styles, onBack = onBack) {
        if (!isRooted) {
            RootRequiredCard(styles)
            return@ConfigScreenLayout
        }

        if (isLoading) {
            StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_scanning_title)) {
                SettingsBadgeRow(
                    title = stringResource(R.string.cpu_scanning_row),
                    subtitle = stringResource(R.string.cpu_scanning_subtitle),
                    value = stringResource(R.string.common_scanning),
                    isRooted = true,
                    styles = styles
                )
            }
            return@ConfigScreenLayout
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp)
        ) {

            InfoSectionCard(
                title = stringResource(R.string.cpu_profile_title),
                rows = listOf(
                    stringResource(R.string.cpu_profile_rom) to known(runtimeProfile.romFamily),
                    stringResource(R.string.cpu_profile_vendor) to known(runtimeProfile.vendorFamily),
                    stringResource(R.string.cpu_profile_soc) to known(runtimeProfile.socFamily),
                    stringResource(R.string.cpu_profile_kernel) to known(runtimeProfile.kernelFlavor),
                    stringResource(R.string.cpu_profile_features) to "${tweaks.size} / ${CpuTweak.entries.size}",
                    stringResource(R.string.cpu_profile_clusters) to clusters.size.toString(),
                    stringResource(R.string.cpu_profile_hints) to runtimeProfile.hints.filterNot { it in UNKNOWN_FAMILIES }.joinToString().ifBlank { "—" }
                ),
                styles = styles
            )

            if (isRooted) ImprovementsCard(TweaksRoute.CPU_CONFIG, styles, onNavigate)
            ExtraControls("Cpu", styles)
            StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_clusters_section)) {
                SettingsBadgeRow(
                    title = stringResource(R.string.cpu_topology),
                    subtitle = stringResource(R.string.cpu_topology_subtitle, totalCoreCount, clusters.size),
                    value = if (clusters.isEmpty()) stringResource(R.string.common_empty) else stringResource(R.string.common_ready),
                    isRooted = true,
                    styles = styles
                )

                SettingsDivider(styles)

                SettingsDropdownRow(
                    title = stringResource(R.string.cpu_governor_all),
                    subtitle = stringResource(R.string.cpu_governor_all_subtitle),
                    currentValue = known(globalGovernorSelection),
                    availableValues = commonGovernorOptions,
                    isRooted = true,
                    styles = styles,
                    onValueSelected = { selected ->
                        globalGovernorSelection = selected
                        clusters.forEach { clusterGov[it.id] = selected }

                        launchTweak {
                            val failed = KernelControlEngine.setAllClustersGovernor(clusters, selected).firstOrNull { !it.ok }
                            if (failed == null) prefs.edit { clusters.forEach { putString("cluster_${it.id}_gov", selected) } }
                            refreshGovernors()
                            if (failed != null) reportFailure(resources.getString(R.string.cpu_governor_all), failed)
                        }
                    }
                )
            }

            // =================================================
            // SECTION 1: Per-cluster + per-core
            // =================================================
            clusters.forEach { cluster ->
                val cid = cluster.id
                val govValue = clusterGov[cid] ?: stringResource(R.string.common_loading)
                val govList = clusterGovs[cid] ?: emptyList()
                val minValue = clusterMin[cid] ?: stringResource(R.string.common_loading)
                val maxValue = clusterMax[cid] ?: stringResource(R.string.common_loading)
                val freqList = clusterFreqs[cid] ?: emptyList()

                StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_cluster_title, clusterTierLabel(cid), cid, cluster.cores.joinToString { it.id.toString() })) {

                    SettingsDropdownRow(
                        title = stringResource(R.string.cpu_governor),
                        subtitle = stringResource(R.string.cpu_governor_subtitle),
                        currentValue = known(govValue),
                        availableValues = govList,
                        isRooted = true,
                        styles = styles,
                        onValueSelected = { selected ->
                            clusterGov[cid] = selected
                            applyTweak(clusterLabel(cid, R.string.cpu_governor), { KernelControlEngine.setClusterGovernor(cluster, selected) }, { refreshGovernors() }) {
                                putString("cluster_${cid}_gov", selected)
                            }
                        }
                    )

                    if (freqList.isNotEmpty() && cluster.minFreqPath != null && cluster.maxFreqPath != null) {
                        SettingsDivider(styles)

                        SettingsDropdownRow(
                            title = stringResource(R.string.common_max_frequency),
                            subtitle = stringResource(R.string.cpu_max_freq_subtitle),
                            currentValue = maxValue,
                            availableValues = freqList.map(::khzLabel).distinct(),
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val newMax = FrequencyLimits.fromLabel(selected, freqList, KHZ_PER_MHZ) ?: return@SettingsDropdownRow
                                clusterMax[cid] = selected

                                launchTweak {
                                    val rs = KernelControlEngine.setClusterFreqSafe(cluster, prefs, newMaxKHz = newMax)
                                    val allOk = rs.isNotEmpty() && rs.all { it.ok }
                                    val newMinReal = CpuTopology.readClusterMinFreqKHz(cluster)
                                    val newMaxReal = CpuTopology.readClusterMaxFreqKHz(cluster)

                                    // Завжди показуємо реальний стан: частина записів могла пройти.
                                    clusterMin[cid] = khzLabel(newMinReal)
                                    clusterMax[cid] = khzLabel(newMaxReal)
                                    if (allOk) {
                                        TweakPrefs.saveFrequencyLimit(prefs, "cluster_${cid}_min_khz", "cluster_${cid}_max_khz", isMax = true, newMax)
                                        if (rs.any { it.limited }) reportLimited(clusterLabel(cid, R.string.common_max_frequency), newMaxReal)
                                    } else {
                                        reportFailure(clusterLabel(cid, R.string.common_max_frequency), rs.firstOrNull { !it.ok })
                                    }
                                }
                            }
                        )

                        SettingsDivider(styles)

                        SettingsDropdownRow(
                            title = stringResource(R.string.common_min_frequency),
                            subtitle = stringResource(R.string.cpu_min_freq_subtitle),
                            currentValue = minValue,
                            availableValues = freqList.map(::khzLabel).distinct(),
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val newMin = FrequencyLimits.fromLabel(selected, freqList, KHZ_PER_MHZ) ?: return@SettingsDropdownRow
                                clusterMin[cid] = selected

                                launchTweak {
                                    val rs = KernelControlEngine.setClusterFreqSafe(cluster, prefs, newMinKHz = newMin)
                                    val allOk = rs.isNotEmpty() && rs.all { it.ok }
                                    val newMinReal = CpuTopology.readClusterMinFreqKHz(cluster)
                                    val newMaxReal = CpuTopology.readClusterMaxFreqKHz(cluster)

                                    // Завжди показуємо реальний стан: частина записів могла пройти.
                                    clusterMin[cid] = khzLabel(newMinReal)
                                    clusterMax[cid] = khzLabel(newMaxReal)
                                    if (allOk) {
                                        TweakPrefs.saveFrequencyLimit(prefs, "cluster_${cid}_min_khz", "cluster_${cid}_max_khz", isMax = false, newMin)
                                        if (rs.any { it.limited }) reportLimited(clusterLabel(cid, R.string.common_min_frequency), newMinReal)
                                    } else {
                                        reportFailure(clusterLabel(cid, R.string.common_min_frequency), rs.firstOrNull { !it.ok })
                                    }
                                }
                            }
                        )
                    }

                    val togglableCores = cluster.cores.filter { it.onlinePath != null }
                    if (togglableCores.isNotEmpty()) {
                        SettingsDivider(styles)

                        togglableCores.forEach { core ->
                            val online = coreOnline[core.id] ?: true
                            SettingsSwitchRow(
                                title = stringResource(R.string.cpu_core, core.id),
                                subtitle = stringResource(R.string.cpu_core_subtitle),
                                checked = online,
                                styles = styles,
                                onCheckedChange = { enabled ->
                                    coreOnline[core.id] = enabled
                                    applyTweak(
                                        resources.getString(R.string.cpu_core, core.id),
                                        { KernelControlEngine.setCoreOnline(core, enabled) },
                                        { coreOnline[core.id] = KernelControlEngine.readCoreOnline(core) }
                                    ) { /* Не зберігаємо: стан ядер свідомо діє лише до перезавантаження. */ }
                                }
                            )
                        }
                    }
                }

            }

            // =================================================
            // SECTION 2: Планувальник і тюнінги
            // =================================================
            val interactiveFreqs = KernelValidation.commonFrequencies(
                clusters.filter { clusterGov[it.id] == "interactive" }.map { clusterFreqs[it.id].orEmpty() }
            )

            val schedulerRows = buildList<@Composable () -> Unit> {
                if (CpuTweak.EAS in tweaks) add {
                    // Від 6.7 вузол порожній, поки якийсь кластер працює не на schedutil: перемикач тоді нічого не дав би.
                    if (tweaks[CpuTweak.EAS].isNullOrBlank()) SettingsBadgeRow(
                        title = stringResource(R.string.cpu_eas),
                        subtitle = stringResource(R.string.cpu_eas_needs_schedutil),
                        value = "—",
                        isRooted = true,
                        styles = styles
                    ) else SwitchTweak(CpuTweak.EAS, R.string.cpu_eas, R.string.cpu_eas_subtitle, tweaks, styles, ::setTweak)
                }
                if (CpuTweak.SCHED_BOOST in tweaks) add {
                    LevelTweak(CpuTweak.SCHED_BOOST, R.string.cpu_sched_boost, R.string.cpu_sched_boost_subtitle, schedBoostLevels, tweaks, ::labelFor, styles, ::setTweak)
                }
                for (pair in ThresholdPair.entries) if (pair.low in tweaks && pair.high in tweaks) add {
                    val isEarly = pair == ThresholdPair.EARLY
                    val isGroup = pair == ThresholdPair.GROUP
                    val levels = if (isGroup) groupMigrateLevels else if (isEarly) earlyMigrateLevels else migrateLevels
                    val title = stringResource(if (isGroup) R.string.cpu_group_migrate else if (isEarly) R.string.cpu_early_migrate else R.string.cpu_migrate)
                    // Спершу поріг переходу вгору, потім униз.
                    val current = (if (isEarly) listOf(pair.low, pair.high) else listOf(pair.high, pair.low)).joinToString(" ") {
                        val raw = tweaks[it].orEmpty()
                        NodeValues.collapse(if (isEarly) ThresholdPair.percents(raw) else raw)
                    }
                    SettingsDropdownRow(
                        title = title,
                        subtitle = stringResource(if (isGroup) R.string.cpu_group_migrate_subtitle else if (isEarly) R.string.cpu_early_migrate_subtitle else R.string.cpu_migrate_subtitle),
                        currentValue = labelFor(current, levels),
                        availableValues = levels,
                        isRooted = true,
                        styles = styles,
                        onValueSelected = { selected ->
                            val parts = selected.substringBefore(" (").trim().split(" ").filter { it.isNotBlank() }
                            if (parts.size < 2) return@SettingsDropdownRow
                            val (up, down) = parts
                            val (low, high) = if (isEarly) parts.map { ThresholdPair.margin(it.toInt()) } else listOf(down, up)
                            tweaks[pair.low] = low
                            tweaks[pair.high] = high
                            launchTweak {
                                val failed = KernelControlEngine.setThresholds(pair, low, high).firstOrNull { !it.ok }
                                if (failed == null) prefs.edit { pair.low.save(this, low); pair.high.save(this, high) }
                                refreshTweaks()
                                if (failed != null) reportFailure(title, failed)
                            }
                        }
                    )
                }
                if (CpuTweak.INIT_TASK_UTIL in tweaks) add {
                    LevelTweak(CpuTweak.INIT_TASK_UTIL, R.string.cpu_init_util, R.string.cpu_init_util_subtitle, initUtilLevels, tweaks, ::labelFor, styles, ::setTweak)
                }
                if (CpuTweak.AUTOGROUP in tweaks) add { SwitchTweak(CpuTweak.AUTOGROUP, R.string.cpu_autogroup, R.string.cpu_autogroup_subtitle, tweaks, styles, ::setTweak) }
                if (CpuTweak.CAPACITY_MARGIN in tweaks) add {
                    LevelTweak(CpuTweak.CAPACITY_MARGIN, R.string.cpu_capacity_margin, R.string.cpu_capacity_margin_subtitle, capacityMarginLevels, tweaks, ::labelFor, styles, ::setTweak)
                }
            }
            TweakCard(R.string.cpu_scheduler_section, schedulerRows, styles)

            val tunableRows = buildList<@Composable () -> Unit> {
                if (CpuTweak.SHARED_RATE_LIMIT in tweaks) add {
                    LevelTweak(CpuTweak.SHARED_RATE_LIMIT, R.string.cpu_shared_rate, R.string.cpu_shared_rate_help, CPU_TIMING_RATES, tweaks, { raw, _ -> raw.ifBlank { "—" } }, styles, ::setTweak)
                }
                if (CpuTweak.DOWN_RATE_LIMIT in tweaks) add {
                    LevelTweak(CpuTweak.DOWN_RATE_LIMIT, R.string.probe_down_rate, R.string.probe_down_rate_help, CPU_TIMING_RATES, tweaks, { raw, _ -> raw.ifBlank { "—" } }, styles, ::setTweak)
                }
                if (CpuTweak.UP_RATE_LIMIT in tweaks) add {
                    LevelTweak(CpuTweak.UP_RATE_LIMIT, R.string.cpu_schedutil_rate, R.string.cpu_schedutil_rate_subtitle, CPU_TIMING_RATES, tweaks, { raw, _ -> raw.ifBlank { "—" } }, styles, ::setTweak)
                }
                if (CpuTweak.INTERACTIVE_HISPEED in tweaks && interactiveFreqs.isNotEmpty()) add {
                    val title = stringResource(R.string.cpu_hispeed)
                    SettingsDropdownRow(
                        title = title,
                        subtitle = stringResource(R.string.cpu_hispeed_subtitle),
                        currentValue = tweaks[CpuTweak.INTERACTIVE_HISPEED]?.toLongOrNull()?.let { khzLabel(it) } ?: "—",
                        availableValues = interactiveFreqs.map(::khzLabel).distinct(),
                        isRooted = true,
                        styles = styles,
                        onValueSelected = { selected ->
                            FrequencyLimits.fromLabel(selected, interactiveFreqs, KHZ_PER_MHZ)?.let { setTweak(CpuTweak.INTERACTIVE_HISPEED, title, it.toString()) }
                        }
                    )
                }
                if (CpuTweak.TOUCH_BOOST in tweaks) add { SwitchTweak(CpuTweak.TOUCH_BOOST, R.string.cpu_touchboost, R.string.cpu_touchboost_subtitle, tweaks, styles, ::setTweak) }
            }
            TweakCard(R.string.cpu_tunables_section, tunableRows, styles)

            val thermalRows = buildList<@Composable () -> Unit> {
                if (CpuTweak.THERMAL in tweaks) add {
                    SettingsBadgeRow(
                        title = stringResource(R.string.cpu_thermal),
                        subtitle = stringResource(R.string.cpu_thermal_subtitle),
                        value = tweaks[CpuTweak.THERMAL].orEmpty().ifBlank { "—" },
                        isRooted = true,
                        styles = styles
                    )
                }
            }
            TweakCard(R.string.cpu_thermal_section, thermalRows, styles)
        }
    }
}

/** Картка з рядками через роздільник; без жодного рядка не показується. */
@Composable
private fun TweakCard(@StringRes title: Int, rows: List<@Composable () -> Unit>, styles: InfoCardStyles) {
    if (rows.isEmpty()) return
    StyledBlockCard(styles = styles, title = stringResource(title)) {
        rows.forEachIndexed { index, row ->
            if (index > 0) SettingsDivider(styles)
            row()
        }
    }
}

@Composable
private fun SwitchTweak(
    tweak: CpuTweak,
    @StringRes title: Int,
    @StringRes subtitle: Int,
    values: Map<CpuTweak, String>,
    styles: InfoCardStyles,
    onChange: (CpuTweak, String, String) -> Unit
) {
    val label = stringResource(title)
    SettingsSwitchRow(
        title = label,
        subtitle = stringResource(subtitle),
        checked = NodeValues.toBooleanOrNull(values[tweak]) == true,
        styles = styles,
        onCheckedChange = { onChange(tweak, label, if (it) "1" else "0") }
    )
}

@Composable
private fun LevelTweak(
    tweak: CpuTweak,
    @StringRes title: Int,
    @StringRes subtitle: Int,
    levels: List<String>,
    values: Map<CpuTweak, String>,
    display: (String, List<String>) -> String,
    styles: InfoCardStyles,
    onChange: (CpuTweak, String, String) -> Unit
) {
    val label = stringResource(title)
    SettingsDropdownRow(
        title = label,
        subtitle = stringResource(subtitle),
        currentValue = display(values[tweak].orEmpty(), levels),
        availableValues = levels,
        isRooted = true,
        styles = styles,
        onValueSelected = { onChange(tweak, label, it.substringBefore(" ").trim()) }
    )
}
