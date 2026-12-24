// CpuConfigScreen.kt
package com.craftforge.app.ui.screens

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.NodeValues
import com.craftforge.app.util.TweakPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private val CPU_TIMING_RATES = listOf("500", "1000", "2000", "4000", "8000", "10000", "20000")

private const val KHZ_PER_MHZ = 1_000L
private val UNKNOWN_FAMILIES = setOf("Generic", "Unknown")

private fun khzLabel(khz: Long): String = FrequencyLimits.label(khz, KHZ_PER_MHZ)

@Composable
fun CpuConfigScreen(isRooted: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = TweakPrefs.open(context)
    val styles = infoCardStyles()
    val scope = tweakScope

    // ----------------------------
    // System state
    // ----------------------------
    var clusters by remember { mutableStateOf<List<KernelControlEngine.CpuCluster>>(emptyList()) }
    var thermal by remember { mutableStateOf<KernelControlEngine.ThermalInfo?>(null) }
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
    val timingRates = CPU_TIMING_RATES

    // ----------------------------
    // Global states (system defaults first)
    // ----------------------------
    var isEasEnabled by remember { mutableStateOf(false) }
    var currentSchedBoost by remember { mutableStateOf("0") }
    var currentMigrateDisplay by remember { mutableStateOf("—") }
    var currentUpMigrate by remember { mutableStateOf("") }
    var currentDownMigrate by remember { mutableStateOf("") }
    var currentInitTaskUtilDisplay by remember { mutableStateOf("—") }
    var currentInitTaskUtilRaw by remember { mutableStateOf("") }
    var isAutoGroupEnabled by remember { mutableStateOf(false) }
    var currentCapacityMarginRaw by remember { mutableStateOf("") }

    var schedutilUpRate by remember { mutableStateOf("") }
    var interactiveHispeedFreqKHz by remember { mutableStateOf("") }
    var isTouchBoostEnabled by remember { mutableStateOf(false) }

    var isMulticoreSavingEnabled by remember { mutableStateOf(false) }
    var isPowerCollapseEnabled by remember { mutableStateOf(false) }
    var isThermalEnabled by remember { mutableStateOf(true) }

    // ----------------------------
    // Support snapshot (capability gating)
    // ----------------------------
    var support by remember { mutableStateOf(KernelControlEngine.SupportSnapshot()) }

    // ----------------------------
    // Per-cluster state maps
    // ----------------------------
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
    val supportCount by remember(support) {
        mutableIntStateOf(
            listOf(
                support.eas,
                support.schedBoost,
                support.migrate,
                support.initTaskUtil,
                support.autoGroup,
                support.capMarginUp,
                support.schedutilUpRate,
                support.interactiveHispeed,
                support.touchBoost,
                support.mcSaving,
                support.powerCollapse,
                support.thermal
            ).count { it }
        )
    }


    /** Набір тюнінгів governor-а змінюється разом із ним. */
    suspend fun refreshGovernorTunables() {
        val fresh = KernelControlEngine.getSupportSnapshot()
        val rate = if (fresh.schedutilUpRate) KernelControlEngine.readSchedutilUpRateUs() else ""
        val hispeed = if (fresh.interactiveHispeed) KernelControlEngine.readInteractiveHispeedFreqKHz() else ""
        support = fresh
        schedutilUpRate = rate
        interactiveHispeedFreqKHz = hispeed
    }

    /** Рушій позначає невизначене сталими словами: вони порівнюються в коді, тож перекладаємо лише тут. */
    fun known(value: String): String = if (value in UNKNOWN_FAMILIES) resources.getString(R.string.common_unknown) else value

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    suspend fun reportFailure(label: String, result: KernelControlEngine.WriteResult?) = withContext(Dispatchers.Main) {
        val reason = result?.reason ?: resources.getString(R.string.common_unknown)
        Toast.makeText(context, resources.getString(R.string.tweak_apply_failed, label, reason), Toast.LENGTH_LONG).show()
    }

    fun clusterLabel(clusterId: Int, @StringRes parameter: Int): String =
        resources.getString(R.string.cpu_cluster_label, clusterId, resources.getString(parameter))

    fun labelFor(raw: String, options: List<String>): String = when {
        raw.isBlank() -> "—"
        else -> NodeValues.findOption(raw, options) ?: resources.getString(R.string.common_custom_format, raw)
    }

    fun displayFromRawMigrate(up: String, down: String): String = labelFor("$up $down", migrateLevels)

    fun clusterTierLabel(clusterId: Int): String {
        val maxByCluster = clusters.associate { cluster ->
            // Найвища можлива частота, а не поточна межа: інакше обмежений Big став би Little.
            cluster.id to (clusterFreqs[cluster.id]?.maxOrNull() ?: 0L)
        }
        val distinctMax = maxByCluster.values.filter { it > 0L }.distinct().sorted()
        if (distinctMax.isEmpty()) return "CPU"
        val current = maxByCluster[clusterId] ?: 0L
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
            toast(resources.getString(R.string.common_root_locked_toast))
            return@LaunchedEffect
        }

        isLoading = true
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
                val clusters: List<KernelControlEngine.CpuCluster>,
                val thermal: KernelControlEngine.ThermalInfo?,
                val support: KernelControlEngine.SupportSnapshot,
                val clusterSnapshots: List<ClusterSnapshot>,
                val eas: Boolean,
                val schedBoost: String,
                val upMigrate: String,
                val downMigrate: String,
                val initTaskUtil: String,
                val autoGroup: Boolean,
                val capacityMargin: String,
                val schedutilUpRate: String,
                val interactiveHispeed: String,
                val touchBoost: Boolean,
                val multicoreSaving: Boolean,
                val powerCollapse: Boolean,
                val thermalEnabled: Boolean
            )

            val detectedClusters = KernelControlEngine.detectCpuClusters()
            val detectedThermal = KernelControlEngine.detectThermal()
            val detectedSupport = KernelControlEngine.getSupportSnapshot(forceRefresh = false)
            val profile = KernelControlEngine.getRuntimeProfile(forceRefresh = false)

            val clusterSnapshots = coroutineScope {
                detectedClusters.map { c ->
                    async {
                        val runtime = KernelControlEngine.readClusterRuntimeSnapshot(c, forceRefresh = true)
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
                thermal = detectedThermal,
                support = detectedSupport,
                clusterSnapshots = clusterSnapshots,
                eas = if (detectedSupport.eas) KernelControlEngine.readEasEnabled() else false,
                schedBoost = if (detectedSupport.schedBoost) KernelControlEngine.readSchedBoost().ifBlank { "0" } else "0",
                upMigrate = if (detectedSupport.migrate) KernelControlEngine.readUpMigrate().ifBlank { "" } else "",
                downMigrate = if (detectedSupport.migrate) KernelControlEngine.readDownMigrate().ifBlank { "" } else "",
                initTaskUtil = if (detectedSupport.initTaskUtil) KernelControlEngine.readInitTaskUtil().ifBlank { "" } else "",
                autoGroup = if (detectedSupport.autoGroup) KernelControlEngine.readAutoGroup() else false,
                capacityMargin = if (detectedSupport.capMarginUp) KernelControlEngine.readCapacityMarginUp().ifBlank { "" } else "",
                schedutilUpRate = if (detectedSupport.schedutilUpRate) KernelControlEngine.readSchedutilUpRateUs().ifBlank { "" } else "",
                interactiveHispeed = if (detectedSupport.interactiveHispeed) KernelControlEngine.readInteractiveHispeedFreqKHz().ifBlank { "" } else "",
                touchBoost = if (detectedSupport.touchBoost) KernelControlEngine.readTouchBoost() else false,
                multicoreSaving = if (detectedSupport.mcSaving) KernelControlEngine.readMulticorePowerSaving() else false,
                powerCollapse = if (detectedSupport.powerCollapse) KernelControlEngine.readPowerCollapse() else false,
                thermalEnabled = if (detectedSupport.thermal) KernelControlEngine.readThermalEnabled() else true
            )
        }

        runtimeProfile = snapshot.runtimeProfile
        clusters = snapshot.clusters
        thermal = snapshot.thermal
        support = snapshot.support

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

        isEasEnabled = snapshot.eas
        currentSchedBoost = snapshot.schedBoost
        currentUpMigrate = snapshot.upMigrate
        currentDownMigrate = snapshot.downMigrate
        currentMigrateDisplay = if (snapshot.upMigrate.isNotBlank() && snapshot.downMigrate.isNotBlank()) displayFromRawMigrate(snapshot.upMigrate, snapshot.downMigrate) else "—"
        currentInitTaskUtilRaw = snapshot.initTaskUtil
        currentInitTaskUtilDisplay = if (snapshot.initTaskUtil.isNotBlank()) labelFor(snapshot.initTaskUtil, initUtilLevels) else "—"
        isAutoGroupEnabled = snapshot.autoGroup
        currentCapacityMarginRaw = snapshot.capacityMargin
        schedutilUpRate = snapshot.schedutilUpRate
        interactiveHispeedFreqKHz = snapshot.interactiveHispeed
        isTouchBoostEnabled = snapshot.touchBoost
        isMulticoreSavingEnabled = snapshot.multicoreSaving
        isPowerCollapseEnabled = snapshot.powerCollapse
        isThermalEnabled = snapshot.thermalEnabled
        isLoading = false

        Log.i("CpuConfigScreen", "Support snapshot: $support | runtime=$runtimeProfile")
    }
    // ----------------------------
    // UI
    // ----------------------------
    ConfigScreenLayout(title = stringResource(R.string.cpu_screen_title), styles = styles, onBack = onBack) {
        if (!isRooted) {
            StyledBlockCard(styles = styles, title = stringResource(R.string.common_locked)) {}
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

            InfoCardUniversal(
                title = stringResource(R.string.cpu_profile_title),
                info = listOf(
                    stringResource(R.string.cpu_profile_rom) to known(runtimeProfile.romFamily),
                    stringResource(R.string.cpu_profile_vendor) to known(runtimeProfile.vendorFamily),
                    stringResource(R.string.cpu_profile_soc) to known(runtimeProfile.socFamily),
                    stringResource(R.string.cpu_profile_kernel) to known(runtimeProfile.kernelFlavor),
                    stringResource(R.string.cpu_profile_features) to "$supportCount / 12",
                    stringResource(R.string.cpu_profile_clusters) to clusters.size.toString(),
                    stringResource(R.string.cpu_profile_hints) to runtimeProfile.hints.filterNot { it in UNKNOWN_FAMILIES }.joinToString().ifBlank { "—" }
                ),
                styles = styles
            )

            StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_clusters_section)) {
                SettingsBadgeRow(
                    title = stringResource(R.string.cpu_topology),
                    subtitle = stringResource(R.string.cpu_topology_subtitle, totalCoreCount, clusters.size),
                    value = if (clusters.isEmpty()) stringResource(R.string.common_empty) else stringResource(R.string.common_ready),
                    isRooted = true,
                    styles = styles
                )

                HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                SettingsDropdownRow(
                    title = stringResource(R.string.cpu_governor_all),
                    subtitle = stringResource(R.string.cpu_governor_all_subtitle),
                    currentValue = known(globalGovernorSelection),
                    availableValues = commonGovernorOptions,
                    isRooted = true,
                    styles = styles,
                    onValueSelected = { selected ->
                        val oldGovByCluster = clusters.associate { it.id to (clusterGov[it.id] ?: "") }
                        globalGovernorSelection = selected
                        clusters.forEach { clusterGov[it.id] = selected }

                        scope.launch(Dispatchers.IO) {
                            val results = KernelControlEngine.setAllClustersGovernor(clusters, selected)
                            if (results.all { it.ok }) {
                                val editor = prefs.edit()
                                clusters.forEach { editor.putString("cluster_${it.id}_gov", selected) }
                                editor.apply()
                                refreshGovernorTunables()
                            } else {
                                oldGovByCluster.forEach { (id, value) -> clusterGov[id] = value }
                                globalGovernorSelection = oldGovByCluster.values.distinct().singleOrNull() ?: mixedText
                                reportFailure(resources.getString(R.string.cpu_governor_all), results.firstOrNull { !it.ok })
                            }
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
                            val old = clusterGov[cid]
                            clusterGov[cid] = selected

                            scope.launch(Dispatchers.IO) {
                                val r = KernelControlEngine.setClusterGovernor(cluster, selected)
                                if (r.ok) {
                                    prefs.edit().putString("cluster_${cid}_gov", selected).apply()
                                    globalGovernorSelection = clusters.map { clusterGov[it.id] ?: selected }.distinct().singleOrNull() ?: mixedText
                                    refreshGovernorTunables()
                                } else {
                                    clusterGov[cid] = old ?: govValue
                                    globalGovernorSelection = clusters.map { clusterGov[it.id] ?: "" }.distinct().singleOrNull() ?: mixedText
                                    reportFailure(clusterLabel(cid, R.string.cpu_governor), r)
                                }
                            }
                        }
                    )

                    if (freqList.isNotEmpty()) {
                        HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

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

                                scope.launch(Dispatchers.IO) {
                                    val rs = KernelControlEngine.setClusterFreqSafe(cluster, newMaxKHz = newMax)
                                    val allOk = rs.isNotEmpty() && rs.all { it.ok }
                                    val newMinReal = KernelControlEngine.readClusterMinFreqKHz(cluster)
                                    val newMaxReal = KernelControlEngine.readClusterMaxFreqKHz(cluster)

                                    // Завжди показуємо реальний стан: частина записів могла пройти.
                                    clusterMin[cid] = khzLabel(newMinReal)
                                    clusterMax[cid] = khzLabel(newMaxReal)
                                    if (allOk) {
                                        TweakPrefs.saveFrequencyLimit(prefs, "cluster_${cid}_min_khz", "cluster_${cid}_max_khz", isMax = true, newMax)
                                    } else {
                                        reportFailure(clusterLabel(cid, R.string.common_max_frequency), rs.firstOrNull { !it.ok })
                                    }
                                }
                            }
                        )

                        HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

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

                                scope.launch(Dispatchers.IO) {
                                    val rs = KernelControlEngine.setClusterFreqSafe(cluster, newMinKHz = newMin)
                                    val allOk = rs.isNotEmpty() && rs.all { it.ok }
                                    val newMinReal = KernelControlEngine.readClusterMinFreqKHz(cluster)
                                    val newMaxReal = KernelControlEngine.readClusterMaxFreqKHz(cluster)

                                    // Завжди показуємо реальний стан: частина записів могла пройти.
                                    clusterMin[cid] = khzLabel(newMinReal)
                                    clusterMax[cid] = khzLabel(newMaxReal)
                                    if (allOk) {
                                        TweakPrefs.saveFrequencyLimit(prefs, "cluster_${cid}_min_khz", "cluster_${cid}_max_khz", isMax = false, newMin)
                                    } else {
                                        reportFailure(clusterLabel(cid, R.string.common_min_frequency), rs.firstOrNull { !it.ok })
                                    }
                                }
                            }
                        )
                    }

                    val togglableCores = cluster.cores.filter { it.onlinePath != null }
                    if (togglableCores.isNotEmpty()) {
                        HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                        togglableCores.forEach { core ->
                            val online = coreOnline[core.id] ?: true
                            SettingsSwitchRow(
                                title = stringResource(R.string.cpu_core, core.id),
                                subtitle = stringResource(R.string.cpu_core_subtitle),
                                checked = online,
                                styles = styles,
                                onCheckedChange = { enabled ->
                                    val old = coreOnline[core.id] ?: online
                                    coreOnline[core.id] = enabled

                                    scope.launch(Dispatchers.IO) {
                                        val r = KernelControlEngine.setCoreOnline(core, enabled)
                                        // Не зберігаємо: стан ядер свідомо діє лише до перезавантаження.
                                        if (!r.ok) {
                                            coreOnline[core.id] = old
                                            reportFailure(resources.getString(R.string.cpu_core, core.id), r)
                                        }
                                    }
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // =================================================
            // SECTION 2: EAS / Scheduler
            // =================================================
            val showSchedulerSection = support.eas || support.schedBoost || support.migrate || support.initTaskUtil || support.autoGroup || support.capMarginUp
            if (showSchedulerSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_scheduler_section)) {
                    var schedulerRowShown = false

                    if (support.eas) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.cpu_eas),
                            subtitle = stringResource(R.string.cpu_eas_subtitle),
                            checked = isEasEnabled,
                            styles = styles,
                            onCheckedChange = { checked ->
                                val old = isEasEnabled
                                isEasEnabled = checked
                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setEasEnabled(checked)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_eas_enable", if (checked) "1" else "0").apply()
                                    } else {
                                        isEasEnabled = old
                                        reportFailure(resources.getString(R.string.cpu_eas), r)
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.schedBoost) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_sched_boost),
                            subtitle = stringResource(R.string.cpu_sched_boost_subtitle),
                            currentValue = labelFor(currentSchedBoost, schedBoostLevels),
                            availableValues = schedBoostLevels,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val raw = selected.substringBefore(" ").trim()
                                val old = currentSchedBoost
                                currentSchedBoost = raw

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setSchedBoost(raw)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_sched_boost", raw).apply()
                                    } else {
                                        currentSchedBoost = old
                                        reportFailure(resources.getString(R.string.cpu_sched_boost), r)
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.migrate) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_migrate),
                            subtitle = stringResource(R.string.cpu_migrate_subtitle),
                            currentValue = currentMigrateDisplay,
                            availableValues = migrateLevels,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val raw = selected.substringBefore(" (").trim()
                                val parts = raw.split(" ").filter { it.isNotBlank() }
                                if (parts.size < 2) return@SettingsDropdownRow
                                val up = parts[0]
                                val down = parts[1]

                                val oldUp = currentUpMigrate
                                val oldDown = currentDownMigrate
                                val oldDisplay = currentMigrateDisplay

                                currentUpMigrate = up
                                currentDownMigrate = down
                                currentMigrateDisplay = displayFromRawMigrate(up, down)

                                scope.launch(Dispatchers.IO) {
                                    val failed = KernelControlEngine.setMigrateThresholds(up, down).firstOrNull { !it.ok }

                                    if (failed == null) {
                                        prefs.edit().putString("saved_up_migrate", up).putString("saved_down_migrate", down).apply()
                                    } else {
                                        currentUpMigrate = oldUp
                                        currentDownMigrate = oldDown
                                        currentMigrateDisplay = oldDisplay
                                        reportFailure(resources.getString(R.string.cpu_migrate), failed)
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.initTaskUtil) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_init_util),
                            subtitle = stringResource(R.string.cpu_init_util_subtitle),
                            currentValue = currentInitTaskUtilDisplay,
                            availableValues = initUtilLevels,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val raw = selected.substringBefore(" ").trim()
                                val oldRaw = currentInitTaskUtilRaw
                                val oldDisplay = currentInitTaskUtilDisplay

                                currentInitTaskUtilRaw = raw
                                currentInitTaskUtilDisplay = labelFor(raw, initUtilLevels)

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setInitTaskUtil(raw)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_init_task_util_raw", raw).apply()
                                    } else {
                                        currentInitTaskUtilRaw = oldRaw
                                        currentInitTaskUtilDisplay = oldDisplay
                                        reportFailure(resources.getString(R.string.cpu_init_util), r)
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.autoGroup) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = stringResource(R.string.cpu_autogroup),
                            subtitle = stringResource(R.string.cpu_autogroup_subtitle),
                            checked = isAutoGroupEnabled,
                            styles = styles,
                            onCheckedChange = { checked ->
                                val old = isAutoGroupEnabled
                                isAutoGroupEnabled = checked

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setAutoGroup(checked)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_autogroup", if (checked) "1" else "0").apply()
                                    } else {
                                        isAutoGroupEnabled = old
                                        reportFailure(resources.getString(R.string.cpu_autogroup), r)
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.capMarginUp) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_capacity_margin),
                            subtitle = stringResource(R.string.cpu_capacity_margin_subtitle),
                            currentValue = labelFor(currentCapacityMarginRaw, capacityMarginLevels),
                            availableValues = capacityMarginLevels,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val raw = selected.substringBefore(" ").trim()
                                val old = currentCapacityMarginRaw
                                currentCapacityMarginRaw = raw

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setCapacityMargin(raw)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_capacity_margin", raw).apply()
                                    } else {
                                        currentCapacityMarginRaw = old
                                        reportFailure(resources.getString(R.string.cpu_capacity_margin), r)
                                    }
                                }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // =================================================
            // SECTION 3: Tunables
            // =================================================
            val anyFreqList = clusters.firstOrNull()?.let { c -> clusterFreqs[c.id] } ?: emptyList()
            val showTunablesSection = support.schedutilUpRate || (support.interactiveHispeed && anyFreqList.isNotEmpty()) || support.touchBoost
            if (showTunablesSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_tunables_section)) {
                    var tunableRowShown = false

                    if (support.schedutilUpRate) {
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_schedutil_rate),
                            subtitle = stringResource(R.string.cpu_schedutil_rate_subtitle),
                            currentValue = if (schedutilUpRate.isBlank()) "—" else schedutilUpRate,
                            availableValues = timingRates,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val old = schedutilUpRate
                                schedutilUpRate = selected

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setSchedutilUpRateUs(selected)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_schedutil_up_rate", selected).apply()
                                    } else {
                                        schedutilUpRate = old
                                        reportFailure(resources.getString(R.string.cpu_schedutil_rate), r)
                                    }
                                }
                            }
                        )
                        tunableRowShown = true
                    }

                    if (support.interactiveHispeed && anyFreqList.isNotEmpty()) {
                        if (tunableRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = stringResource(R.string.cpu_hispeed),
                            subtitle = stringResource(R.string.cpu_hispeed_subtitle),
                            currentValue = interactiveHispeedFreqKHz.toLongOrNull()?.let { khzLabel(it) } ?: "—",
                            availableValues = anyFreqList.map(::khzLabel).distinct(),
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val khz = FrequencyLimits.fromLabel(selected, anyFreqList, KHZ_PER_MHZ)?.toString() ?: return@SettingsDropdownRow
                                val old = interactiveHispeedFreqKHz
                                interactiveHispeedFreqKHz = khz

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setInteractiveHispeedFreqKHz(khz)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_interactive_hispeed_khz", khz).apply()
                                    } else {
                                        interactiveHispeedFreqKHz = old
                                        reportFailure(resources.getString(R.string.cpu_hispeed), r)
                                    }
                                }
                            }
                        )
                        tunableRowShown = true
                    }

                    if (support.touchBoost) {
                        if (tunableRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = stringResource(R.string.cpu_touchboost),
                            subtitle = stringResource(R.string.cpu_touchboost_subtitle),
                            checked = isTouchBoostEnabled,
                            styles = styles,
                            onCheckedChange = { checked ->
                                val old = isTouchBoostEnabled
                                isTouchBoostEnabled = checked

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setTouchBoost(checked)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_touchboost", if (checked) "1" else "0").apply()
                                    } else {
                                        isTouchBoostEnabled = old
                                        reportFailure(resources.getString(R.string.cpu_touchboost), r)
                                    }
                                }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // =================================================
            // SECTION 4: Power
            // =================================================
            val showPowerSection = support.mcSaving || support.powerCollapse
            if (showPowerSection) {
                StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_power_section)) {
                    var powerRowShown = false

                    if (support.mcSaving) {
                        SettingsSwitchRow(
                            title = stringResource(R.string.cpu_mc_saving),
                            subtitle = stringResource(R.string.cpu_mc_saving_subtitle),
                            checked = isMulticoreSavingEnabled,
                            styles = styles,
                            onCheckedChange = { checked ->
                                val old = isMulticoreSavingEnabled
                                isMulticoreSavingEnabled = checked

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setMulticorePowerSaving(checked)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_mc", if (checked) "1" else "0").apply()
                                    } else {
                                        isMulticoreSavingEnabled = old
                                        reportFailure(resources.getString(R.string.cpu_mc_saving), r)
                                    }
                                }
                            }
                        )
                        powerRowShown = true
                    }

                    if (support.powerCollapse) {
                        if (powerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = stringResource(R.string.cpu_power_collapse),
                            subtitle = stringResource(R.string.cpu_power_collapse_subtitle),
                            checked = isPowerCollapseEnabled,
                            styles = styles,
                            onCheckedChange = { checked ->
                                val old = isPowerCollapseEnabled
                                isPowerCollapseEnabled = checked

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setPowerCollapse(checked)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_pc", if (checked) "1" else "0").apply()
                                    } else {
                                        isPowerCollapseEnabled = old
                                        reportFailure(resources.getString(R.string.cpu_power_collapse), r)
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // =================================================
            // SECTION 5: Thermal
            // =================================================
            if (thermal != null && support.thermal) {
                Spacer(modifier = Modifier.height(12.dp))
                StyledBlockCard(styles = styles, title = stringResource(R.string.cpu_thermal_section)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.cpu_thermal),
                        subtitle = stringResource(R.string.cpu_thermal_subtitle),
                        checked = isThermalEnabled,
                        styles = styles,
                        onCheckedChange = { enabled ->
                            val old = isThermalEnabled
                            isThermalEnabled = enabled

                            scope.launch(Dispatchers.IO) {
                                val r = KernelControlEngine.setThermalEnabled(enabled)
                                if (r.ok) {
                                    prefs.edit().putString("saved_thermal", if (enabled) "1" else "0").apply()
                                } else {
                                    isThermalEnabled = old
                                    reportFailure(resources.getString(R.string.cpu_thermal), r)
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}