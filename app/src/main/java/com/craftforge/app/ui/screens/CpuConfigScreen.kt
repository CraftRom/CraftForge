// CpuConfigScreen.kt
package com.craftforge.app.ui.screens

import android.content.Context
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import com.craftforge.app.R
import com.craftforge.app.ui.theme.*
import com.craftforge.app.util.FrequencyLimits
import com.craftforge.app.util.KernelControlEngine
import com.craftforge.app.util.NodeValues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


private val CPU_SCHED_BOOST_LEVELS = listOf("0 (Disabled)", "1 (Performance)", "2 (Aggressive)", "3 (Max Load)")
private val CPU_MIGRATE_LEVELS = listOf("95 85 (Battery)", "85 75 (Default)", "75 65 (Performance)", "60 50 (Gaming)")
private val CPU_INIT_UTIL_LEVELS = listOf("0 (Max Battery)", "15 (Balanced)", "30 (Performance)", "50 (Gaming)")
private val CPU_CAPACITY_MARGIN_LEVELS = listOf("1024 (Balanced)", "1150 (Smooth)", "1280 (Performance)", "1536 (Gaming)")
private val CPU_TIMING_RATES = listOf("500", "1000", "2000", "4000", "8000", "10000", "20000")

private const val KHZ_PER_MHZ = 1_000L

private fun khzLabel(khz: Long): String = FrequencyLimits.label(khz, KHZ_PER_MHZ)

@Composable
fun CpuConfigScreen(isRooted: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = context.getSharedPreferences("TweaksPrefs", Context.MODE_PRIVATE)
    val styles = infoCardStyles()
    val scope = rememberCoroutineScope()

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
    val schedBoostLevels = CPU_SCHED_BOOST_LEVELS
    val migrateLevels = CPU_MIGRATE_LEVELS
    val initUtilLevels = CPU_INIT_UTIL_LEVELS
    val capacityMarginLevels = CPU_CAPACITY_MARGIN_LEVELS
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

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun displayFromRawBoost(raw: String): String =
        NodeValues.findOption(raw, schedBoostLevels) ?: "$raw (Custom)"

    fun displayFromRawCapacity(raw: String): String =
        NodeValues.findOption(raw, capacityMarginLevels) ?: "$raw (Custom)"

    fun displayFromRawInit(raw: String): String =
        NodeValues.findOption(raw, initUtilLevels) ?: "$raw (Custom)"

    fun displayFromRawMigrate(up: String, down: String): String {
        val raw = "$up $down"
        return NodeValues.findOption(raw, migrateLevels) ?: "$raw (Custom)"
    }

    fun clusterTierLabel(clusterId: Int): String {
        val maxByCluster = clusters.associate { cluster ->
            cluster.id to (clusterMax[cluster.id]?.substringBefore(" ")?.toLongOrNull() ?: 0L)
        }
        val distinctMax = maxByCluster.values.filter { it > 0L }.distinct().sorted()
        if (distinctMax.isEmpty()) return "Cluster"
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
            ?: "Mixed"

        isEasEnabled = snapshot.eas
        currentSchedBoost = snapshot.schedBoost
        currentUpMigrate = snapshot.upMigrate
        currentDownMigrate = snapshot.downMigrate
        currentMigrateDisplay = if (snapshot.upMigrate.isNotBlank() && snapshot.downMigrate.isNotBlank()) displayFromRawMigrate(snapshot.upMigrate, snapshot.downMigrate) else "—"
        currentInitTaskUtilRaw = snapshot.initTaskUtil
        currentInitTaskUtilDisplay = if (snapshot.initTaskUtil.isNotBlank()) displayFromRawInit(snapshot.initTaskUtil) else "—"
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
    ConfigScreenLayout(title = "CPU Engineering", styles = styles, onBack = onBack) {
        if (!isRooted) {
            StyledBlockCard(styles = styles, title = "LOCKED") {}
            return@ConfigScreenLayout
        }

        if (isLoading) {
            StyledBlockCard(styles = styles, title = "Scanning kernel") {
                SettingsBadgeRow(
                    title = "Preparing profile",
                    subtitle = "Scanning available nodes, CPU topology, and compatible kernel tunables for the current ROM.",
                    value = "SCANNING",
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
                title = "Kernel runtime profile",
                info = listOf(
                    "ROM" to runtimeProfile.romFamily,
                    "Vendor" to runtimeProfile.vendorFamily,
                    "SoC" to runtimeProfile.socFamily,
                    "Kernel" to runtimeProfile.kernelFlavor,
                    "Features" to "$supportCount / 12",
                    "Clusters" to clusters.size.toString(),
                    "Hints" to runtimeProfile.hints.joinToString().ifBlank { "—" }
                ),
                styles = styles
            )

            StyledBlockCard(styles = styles, title = "Cluster control center") {
                SettingsBadgeRow(
                    title = "Topology",
                    subtitle = "Виявлено $totalCoreCount ядер у ${clusters.size} кластерах. Кожен cluster має власні межі частот і governor, тому масові дії йдуть лише по сумісних параметрах.",
                    value = if (clusters.isEmpty()) "EMPTY" else "READY",
                    isRooted = true,
                    styles = styles
                )

                HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                SettingsDropdownRow(
                    title = "Governor для всіх кластерів",
                    subtitle = "Застосовує спільний governor до всіх кластерів, якщо він підтримується на кожному policy. Корисно для швидкого переходу між balanced/performance.",
                    currentValue = globalGovernorSelection,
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
                                globalGovernorSelection = oldGovByCluster.values.distinct().singleOrNull() ?: "Mixed"
                                withContext(Dispatchers.Main) {
                                    toast("All clusters governor: ${results.firstOrNull { !it.ok }?.short() ?: "FAIL"}")
                                }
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
                val govValue = clusterGov[cid] ?: "Loading..."
                val govList = clusterGovs[cid] ?: emptyList()
                val minValue = clusterMin[cid] ?: "Loading..."
                val maxValue = clusterMax[cid] ?: "Loading..."
                val freqList = clusterFreqs[cid] ?: emptyList()

                StyledBlockCard(styles = styles, title = "${clusterTierLabel(cid)} cluster $cid • cores ${cluster.cores.joinToString { it.id.toString() }}") {

                    SettingsDropdownRow(
                        title = "Governor",
                        subtitle = "Режим керування частотою. Performance = швидше, Powersave = економніше.",
                        currentValue = govValue,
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
                                    globalGovernorSelection = clusters.map { clusterGov[it.id] ?: selected }.distinct().singleOrNull() ?: "Mixed"
                                    refreshGovernorTunables()
                                } else {
                                    clusterGov[cid] = old ?: govValue
                                    globalGovernorSelection = clusters.map { clusterGov[it.id] ?: "" }.distinct().singleOrNull() ?: "Mixed"
                                    withContext(Dispatchers.Main) { toast("Cluster $cid governor: ${r.short()}") }
                                }
                            }
                        }
                    )

                    if (freqList.isNotEmpty()) {
                        HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                        SettingsDropdownRow(
                            title = "Max Frequency",
                            subtitle = "Максимальна межа частоти для цього кластера. Вище = більше FPS/швидкодії, але більше нагрів.",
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
                                        prefs.edit().putString("cluster_${cid}_max_khz", newMax.toString()).apply()
                                    } else {
                                        withContext(Dispatchers.Main) { toast("Cluster $cid max: ${rs.firstOrNull { !it.ok }?.short() ?: "FAIL"}") }
                                    }
                                }
                            }
                        )

                        HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))

                        SettingsDropdownRow(
                            title = "Min Frequency",
                            subtitle = "Мінімальна межа частоти. Вище = плавніше (менше просідань), але гірше для батареї.",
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
                                        prefs.edit().putString("cluster_${cid}_min_khz", newMin.toString()).apply()
                                    } else {
                                        withContext(Dispatchers.Main) { toast("Cluster $cid min: ${rs.firstOrNull { !it.ok }?.short() ?: "FAIL"}") }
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
                                title = "Core ${core.id}",
                                subtitle = "Вмик/вимик ядра CPU. Деякі ядра (особливо cpu0) не можна вимкнути.",
                                checked = online,
                                styles = styles,
                                onCheckedChange = { enabled ->
                                    val old = coreOnline[core.id] ?: online
                                    coreOnline[core.id] = enabled

                                    scope.launch(Dispatchers.IO) {
                                        val r = KernelControlEngine.setCoreOnline(core, enabled)
                                        if (r.ok) {
                                            prefs.edit().putString("core_${core.id}_online", if (enabled) "1" else "0").apply()
                                        } else {
                                            coreOnline[core.id] = old
                                            withContext(Dispatchers.Main) { toast("Core ${core.id}: ${r.short()}") }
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
                StyledBlockCard(styles = styles, title = "Scheduler (планувальник задач)") {
                    var schedulerRowShown = false

                    if (support.eas) {
                        SettingsSwitchRow(
                            title = "Enable EAS",
                            subtitle = "Розподіляє навантаження по ядрах з акцентом на економію. Часто добре для батареї.",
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
                                        withContext(Dispatchers.Main) { toast("EAS: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.schedBoost) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = "Scheduler Boost",
                            subtitle = "Підвищує пріоритет/швидкість реакції системи. Вище = швидше, але більше витрат.",
                            currentValue = displayFromRawBoost(currentSchedBoost),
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
                                        withContext(Dispatchers.Main) { toast("sched_boost: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.migrate) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = "Up/Down Migrate",
                            subtitle = "Коли таски перекидаються на “сильні” ядра і назад. Нижче пороги = агресивніша продуктивність.",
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
                                        withContext(Dispatchers.Main) { toast("migrate: ${failed.short()}") }
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.initTaskUtil) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = "Initial Task Util",
                            subtitle = "Наскільки “важкою” планувальник вважає нову задачу. Вище = швидше розганяє CPU.",
                            currentValue = currentInitTaskUtilDisplay,
                            availableValues = initUtilLevels,
                            isRooted = true,
                            styles = styles,
                            onValueSelected = { selected ->
                                val raw = selected.substringBefore(" ").trim()
                                val oldRaw = currentInitTaskUtilRaw
                                val oldDisplay = currentInitTaskUtilDisplay

                                currentInitTaskUtilRaw = raw
                                currentInitTaskUtilDisplay = displayFromRawInit(raw)

                                scope.launch(Dispatchers.IO) {
                                    val r = KernelControlEngine.setInitTaskUtil(raw)
                                    if (r.ok) {
                                        prefs.edit().putString("saved_init_task_util_raw", raw).apply()
                                    } else {
                                        currentInitTaskUtilRaw = oldRaw
                                        currentInitTaskUtilDisplay = oldDisplay
                                        withContext(Dispatchers.Main) { toast("init_task_util: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.autoGroup) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = "Autogroup",
                            subtitle = "Покращує чуйність UI, групуючи процеси. Іноді може впливати на “ровність” навантаження.",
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
                                        withContext(Dispatchers.Main) { toast("autogroup: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        schedulerRowShown = true
                    }

                    if (support.capMarginUp) {
                        if (schedulerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = "Capacity Margin (Up)",
                            subtitle = "Додає “запас” при вирішенні, коли буститись. Вище = агресивніша продуктивність.",
                            currentValue = displayFromRawCapacity(currentCapacityMarginRaw.ifBlank { "—" }),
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
                                        withContext(Dispatchers.Main) { toast("capacity_margin: ${r.short()}") }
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
                StyledBlockCard(styles = styles, title = "Governor tunables") {
                    var tunableRowShown = false

                    if (support.schedutilUpRate) {
                        SettingsDropdownRow(
                            title = "Schedutil Up Rate",
                            subtitle = "Як швидко schedutil може піднімати частоту. Нижче = швидша реакція, але більше споживання.",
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
                                        withContext(Dispatchers.Main) { toast("schedutil: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        tunableRowShown = true
                    }

                    if (support.interactiveHispeed && anyFreqList.isNotEmpty()) {
                        if (tunableRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsDropdownRow(
                            title = "Interactive Hispeed Freq",
                            subtitle = "Частота, на яку governor стрибає при навантаженні. Вище = швидше, але гарячіше.",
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
                                        withContext(Dispatchers.Main) { toast("hispeed: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        tunableRowShown = true
                    }

                    if (support.touchBoost) {
                        if (tunableRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = "TouchBoost",
                            subtitle = "Короткий буст частоти при торканні екрану. Візуально дає чуйніший UI, але трошки їсть батарею.",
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
                                        withContext(Dispatchers.Main) { toast("touchboost: ${r.short()}") }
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
                StyledBlockCard(styles = styles, title = "Power") {
                    var powerRowShown = false

                    if (support.mcSaving) {
                        SettingsSwitchRow(
                            title = "Multicore Power Saving",
                            subtitle = "Обмежує/оптимізує використання багатьох ядер. Може продовжити батарею, але знизити пікову продуктивність.",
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
                                        withContext(Dispatchers.Main) { toast("mc_power: ${r.short()}") }
                                    }
                                }
                            }
                        )
                        powerRowShown = true
                    }

                    if (support.powerCollapse) {
                        if (powerRowShown) HorizontalDivider(color = styles.titleTextColor.copy(alpha = 0.05f), modifier = Modifier.padding(horizontal = 16.dp))
                        SettingsSwitchRow(
                            title = "Power Collapse",
                            subtitle = "Дозволяє глибші стани сну CPU. Краще для standby, інколи може впливати на миттєву чуйність.",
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
                                        withContext(Dispatchers.Main) { toast("power_collapse: ${r.short()}") }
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
                StyledBlockCard(styles = styles, title = "Thermal") {
                    SettingsSwitchRow(
                        title = "Thermal throttling",
                        subtitle = "Захист від перегріву (тротлінг). Вимикати небезпечно: можливі перегрів/вильоти/тротлінг по залізу.",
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
                                    withContext(Dispatchers.Main) { toast("thermal: ${r.short()}") }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}