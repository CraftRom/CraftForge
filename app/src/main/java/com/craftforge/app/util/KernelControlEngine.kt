package com.craftforge.app.util

import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import com.craftforge.app.data.DeviceFacts
import com.craftforge.app.util.CpuTopology.detectCpuClusters
import com.craftforge.app.util.CpuTopology.readClusterAvailableFreqsKHz
import com.craftforge.app.util.CpuTopology.readClusterAvailableGovernors
import com.craftforge.app.util.CpuTopology.readClusterGovernor
import com.craftforge.app.util.CpuTopology.readClusterMaxFreqKHz
import com.craftforge.app.util.CpuTopology.readClusterMinFreqKHz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Запис параметрів CPU та планувальника. Що саме можна змінити, описують [CpuTopology] і [CpuTweak]. */
object KernelControlEngine {

    private const val TAG = "KernelControlEngine"

    data class RuntimeProfile(
        val romFamily: String = "Android",
        val vendorFamily: String = "Generic",
        val socFamily: String = "Generic",
        val kernelFlavor: String = "Unknown",
        val hints: List<String> = emptyList()
    )

    data class ClusterRuntimeSnapshot(
        val clusterId: Int,
        val governor: String,
        val minKHz: Long,
        val maxKHz: Long,
        val availableGovernors: List<String>,
        val availableFreqsKHz: List<Long>,
        val coreStates: List<Pair<Int, Boolean>>
    )

    data class WriteResult(
        val ok: Boolean,
        val key: String,
        val path: String?,
        val value: String,
        val before: String?,
        val after: String?,
        val method: String?,
        val reason: String?,
        /** Прийнято, але зараз система тримає жорсткішу межу. */
        val limited: Boolean = false
    ) {
        /** Ядро відмовило саме в цьому значенні. */
        val isRejected: Boolean get() = !ok && !RootManager.isTemporary(reason.orEmpty())

        fun short(): String {
            if (ok) return "OK key=$key path=$path method=$method"
            return "FAIL key=$key path=$path reason=$reason before=$before after=$after method=$method"
        }
    }

    /** Знайдений вузол твіка; порожній рядок — на цьому ядрі його немає. */
    private val resolved = ConcurrentHashMap<CpuTweak, String>()
    private val writeLocks = ConcurrentHashMap<String, Mutex>()

    @Volatile private var supportCache: Set<CpuTweak>? = null
    @Volatile private var runtimeProfileCache: RuntimeProfile? = null

    suspend fun warmUpBackgroundScan() = withContext(Dispatchers.IO) {
        coroutineScope {
            listOf(
                async { runCatching { getRuntimeProfile() } },
                async { runCatching { detectCpuClusters() } },
                async { runCatching { supportedTweaks() } }
            ).awaitAll()
        }
    }

    private fun read(path: String): String? = RootManager.readNode(path)

    /** Тюнінги governor-а існують, лише поки він активний, тому після зміни шукаємо їх заново. */
    fun invalidateGovernorTunables() {
        CpuTweak.entries.filter { it.dependsOnGovernor }.forEach(resolved::remove)
        RootManager.clearNodeCaches()
        supportCache = null
    }

    internal fun resetForTests() {
        resolved.clear()
        supportCache = null
        CpuTopology.resetForTests()
    }

    private suspend fun writeRaw(
        path: String,
        value: String,
        key: String,
        accepts: (String) -> Boolean = { false }
    ): WriteResult = withContext(Dispatchers.IO) {
        val target = NodeValues.normalize(value)
        if (!RootManager.nodeExists(path)) {
            return@withContext WriteResult(false, key, path, target, null, null, null, "node_missing")
        }

        writeLocks.getOrPut(path) { Mutex() }.withLock {
            val before = RootManager.readNode(path, forceRefresh = true)
            if (before == null) return@withLock WriteResult(false, key, path, target, null, null, null, "node_unreadable")
            val result = RootManager.writeNode(path, target, verify = true)
            val noop = result.ok && result.err == "noop_same_value"
            val ok = result.ok || (result.err == RootManager.ERR_READBACK_MISMATCH && accepts(result.out))
            WriteResult(
                ok = ok,
                key = key,
                path = path,
                value = target,
                before = before,
                after = result.out,
                method = if (noop) "noop_same_value" else "root_write",
                reason = if (ok) null else result.err.ifBlank { "readback_mismatch_or_rejected" }
            )
        }
    }

    /** Твік із кількох вузлів діє або весь, або ніяк: інакше екран показував би те, чого в ядрі вже немає. */
    private suspend fun undoIfFailed(results: List<WriteResult>): List<WriteResult> {
        if (results.all { it.ok }) return results
        results.asReversed().forEach { result ->
            if (result.path != null && result.before != null && result.after != result.before) {
                writeRaw(result.path, NodeValues.selected(result.before), result.key)
            }
        }
        return results
    }

    fun getRuntimeProfile(): RuntimeProfile {
        runtimeProfileCache?.let { return it }

        val vendor = Build.MANUFACTURER.orEmpty().ifBlank { Build.BRAND.orEmpty() }.ifBlank { "Generic" }
        val fingerprint = Build.FINGERPRINT.orEmpty().lowercase()
        val kernelVersion = RootManager.readNode("/proc/version")?.lowercase().orEmpty()

        SystemProps.loadHidden()
        val romFamily = DeviceFacts.detectRom(SystemProps::get)?.name ?: when {
            vendor.equals("Google", ignoreCase = true) || fingerprint.contains("pixel") -> "Pixel UI"
            fingerprint.contains("aosp") || SystemProps.get("ro.build.flavor").contains("aosp", ignoreCase = true) -> "AOSP-like"
            else -> vendor.ifBlank { "Android" }
        }

        val socFamily = DeviceFacts.socFamily(Build.SOC_MANUFACTURER.orEmpty(), Build.HARDWARE.orEmpty(), Build.BOARD.orEmpty())

        val kernelFlavor = when {
            kernelVersion.contains("-gki") || DeviceFacts.isAndroidCommonKernel(kernelVersion) -> "GKI-like"
            kernelVersion.isNotBlank() -> kernelVersion.substringBefore("#").take(48)
            else -> "Unknown"
        }

        val hints = buildList {
            add(romFamily)
            add(socFamily)
            if (kernelFlavor == "GKI-like") add("GKI")
            if (romFamily == "HyperOS" || romFamily == "MIUI") add("Xiaomi")
            if (romFamily == "One UI") add("Samsung")
        }.distinct()

        return RuntimeProfile(
            romFamily = romFamily,
            vendorFamily = vendor,
            socFamily = socFamily,
            kernelFlavor = kernelFlavor,
            hints = hints
        ).also { runtimeProfileCache = it }
    }

    suspend fun readCoreOnline(core: CpuCore): Boolean = withContext(Dispatchers.IO) {
        val p = core.onlinePath ?: return@withContext true
        val v = read(p) ?: "1"
        NodeValues.normalize(v) == "1"
    }

    suspend fun readClusterRuntimeSnapshot(cluster: CpuCluster): ClusterRuntimeSnapshot = withContext(Dispatchers.IO) {
        coroutineScope {
            val governorDeferred = async { readClusterGovernor(cluster) }
            val minDeferred = async { readClusterMinFreqKHz(cluster) }
            val maxDeferred = async { readClusterMaxFreqKHz(cluster) }
            val govListDeferred = async { readClusterAvailableGovernors(cluster) }
            val freqListDeferred = async { readClusterAvailableFreqsKHz(cluster) }
            val coreStatesDeferred = async { cluster.cores.map { it.id to readCoreOnline(it) } }

            ClusterRuntimeSnapshot(
                clusterId = cluster.id,
                governor = governorDeferred.await(),
                minKHz = minDeferred.await(),
                maxKHz = maxDeferred.await(),
                availableGovernors = govListDeferred.await(),
                availableFreqsKHz = freqListDeferred.await(),
                coreStates = coreStatesDeferred.await()
            )
        }
    }

    internal fun canOffline(id: Int, mask: String?): Boolean {
        val online = NodeValues.parseCpuList(mask.orEmpty())
        return id > 0 && id in online && online.size >= 3
    }

    suspend fun setCoreOnline(core: CpuCore, enabled: Boolean): WriteResult = withContext(Dispatchers.IO) {
        val p = core.onlinePath
        if (p.isNullOrBlank()) return@withContext WriteResult(false, "core.online", null, if (enabled) "1" else "0", null, null, null, "node_missing")
        if (!enabled && !canOffline(core.id, RootManager.readNode("/sys/devices/system/cpu/online", true))) {
            return@withContext WriteResult(false, "core.online", p, "0", null, null, null, "cpu_protected")
        }
        writeRaw(p, if (enabled) "1" else "0", "core.online")
    }

    suspend fun setClusterGovernor(cluster: CpuCluster, gov: String): WriteResult = withContext(Dispatchers.IO) {
        val p = cluster.govPath
        if (p.isNullOrBlank()) return@withContext WriteResult(false, "cluster.gov", null, gov, null, null, null, "node_missing")
        val governors = readClusterAvailableGovernors(cluster)
        if (gov !in governors) {
            // Поки всі ядра кластера сплять, ядро не показує й переліку: про сам governor це нічого не каже.
            val reason = if (governors.isEmpty()) "node_unreadable" else "governor_unavailable"
            return@withContext WriteResult(false, "cluster.gov", p, gov, null, null, null, reason)
        }
        writeRaw(p, gov, "cluster.gov").also {
            CpuTopology.invalidate(cluster)
            if (it.method != "noop_same_value") invalidateGovernorTunables()
        }
    }

    suspend fun setAllClustersGovernor(clusters: List<CpuCluster>, gov: String): List<WriteResult> = coroutineScope {
        // Спочатку перевіряємо всі кластери, щоб вимкнений кластер не призвів до часткового успіху.
        val unsupported = withContext(Dispatchers.IO) {
            clusters.firstOrNull { cluster ->
                val path = cluster.govPath
                path == null || gov !in readClusterAvailableGovernors(cluster) ||
                    !RootManager.nodeWritable(path, forceRefresh = true) || RootManager.readNode(path, forceRefresh = true) == null
            }
        }
        if (clusters.isEmpty() || unsupported != null) {
            return@coroutineScope listOf(WriteResult(false, "cluster.gov", unsupported?.govPath, gov, null, null, null, "governor_unavailable"))
        }
        val results = undoIfFailed(clusters.map { cluster -> setClusterGovernor(cluster, gov) })
        if (results.any { !it.ok }) {
            clusters.forEach(CpuTopology::invalidate)
            invalidateGovernorTunables()
        }
        results
    }

    suspend fun setClusterFreqSafe(
        cluster: CpuCluster, prefs: SharedPreferences, newMinKHz: Long? = null, newMaxKHz: Long? = null
    ): List<WriteResult> = withContext(Dispatchers.IO) {
        if (newMinKHz == null && newMaxKHz == null) return@withContext emptyList()
        fun unavailable(path: String?) = listOf(WriteResult(false, "cluster.freq", path, "", null, null, null, "node_unreadable"))
        val minPath = cluster.minFreqPath ?: return@withContext unavailable(null)
        val maxPath = cluster.maxFreqPath ?: return@withContext unavailable(null)
        fun current(path: String) = RootManager.readNode(path, forceRefresh = true)?.toLongOrNull()?.takeIf { it > 0 }
        val currentMin = current(minPath) ?: return@withContext unavailable(minPath)
        val currentMax = current(maxPath) ?: return@withContext unavailable(maxPath)
        val table = readClusterAvailableFreqsKHz(cluster)
        val advertised = cluster.availableFreqsPath?.let { RootManager.readNode(it, true) }
            ?.let(CpuTopology::parseFrequencyTable)?.takeIf { it.isNotEmpty() }
            ?: table.takeIf { it.size > 2 }.orEmpty()
        if (!KernelValidation.frequencies(advertised, newMinKHz, newMaxKHz)) {
            return@withContext listOf(WriteResult(false, "cluster.freq", maxPath, "", null, null, null, "unknown_frequency"))
        }
        val (savedMin, savedMax) = savedLimits(prefs, cluster)
        val writes = FrequencyLimits.plan(
            currentMin = currentMin,
            currentMax = currentMax,
            newMin = newMinKHz,
            newMax = newMaxKHz,
            ownMin = savedMin ?: table.minOrNull() ?: currentMin,
            ownMax = savedMax ?: table.maxOrNull() ?: currentMax
        )
        val results = RootManager.writeFrequencyPlan(writes, minPath, maxPath, table, currentMin, currentMax)
        CpuTopology.invalidate(cluster)
        results.mapIndexed { index, result ->
            val write = writes[index]
            WriteResult(
                ok = result.ok,
                key = if (write.isMax) "cluster.maxfreq" else "cluster.minfreq",
                path = if (write.isMax) maxPath else minPath,
                value = write.value.toString(),
                before = (if (write.isMax) currentMax else currentMin).toString(),
                after = result.out,
                method = "root_write",
                reason = if (result.ok) null else result.err,
                limited = result.limited
            )
        }
    }

    /** Вузли, у які треба записати твік: один спільний або по одному на кожен кластер. */
    private suspend fun nodesOf(tweak: CpuTweak): List<String> = findNodes(tweak).orEmpty()

    /** @return null, якщо перевірити не вдалося: вважати твік відсутнім і запам'ятовувати це не можна. */
    private suspend fun findNodes(tweak: CpuTweak): List<String>? = withContext(Dispatchers.IO) {
        if (tweak.dependsOnGovernor) {
            val writable = tweak.activePaths(detectCpuClusters()).associateWith { RootManager.nodeWritableOrNull(it, true) }
            return@withContext if (null in writable.values || !RootManager.hasRoot()) null else writable.filterValues { it == true }.keys.toList()
        }
        if (tweak == CpuTweak.THERMAL) return@withContext listOfNotNull(
            tweak.nodes.firstOrNull { RootManager.readNode(it, true) != null }
        )
        resolved[tweak]?.let { return@withContext listOf(it).filter(String::isNotEmpty) }
        for (node in tweak.usableNodes()) {
            if (RootManager.nodeWritableOrNull(node) ?: return@withContext null) {
                resolved[tweak] = node
                return@withContext listOf(node)
            }
        }
        resolved[tweak] = ""
        emptyList()
    }

    suspend fun supportedTweaks(): Set<CpuTweak> = withContext(Dispatchers.IO) {
        supportCache?.let { return@withContext it }
        val found = coroutineScope {
            CpuTweak.entries.map { tweak -> async { tweak to findNodes(tweak) } }.awaitAll()
        }.toMap()
        found.filterValues { !it.isNullOrEmpty() }.keys.also { if (null !in found.values) supportCache = it }
    }

    /**
     * Вузол порогів завжди показує стовпчики під найбільшу можливу кількість кластерів, але на двох
     * кластерах ядро приймає й використовує лише перший.
     */
    private suspend fun activeThresholds(): Int = (detectCpuClusters().size - 1).coerceAtLeast(1)

    suspend fun readTweak(tweak: CpuTweak): String = withContext(Dispatchers.IO) {
        val raw = nodesOf(tweak).firstNotNullOfOrNull { read(it) }.orEmpty()
        if (tweak.isThreshold) NodeValues.leadingColumns(raw, activeThresholds()) else raw
    }

    /** Записує в усі вузли твіка; якщо один відмовив, повертає решту до попередніх значень. */
    suspend fun writeTweak(tweak: CpuTweak, value: String): WriteResult = withContext(Dispatchers.IO) {
        if (tweak == CpuTweak.THERMAL) {
            return@withContext WriteResult(false, tweak.name, null, value, null, null, null, "thermal_protected")
        }
        if (tweak in setOf(CpuTweak.DOWN_RATE_LIMIT, CpuTweak.UP_RATE_LIMIT, CpuTweak.SHARED_RATE_LIMIT) && value.split(' ').let { parts -> parts.size > 2 || parts.any { it.toIntOrNull() !in 0..1000000 } })
            return@withContext WriteResult(false, tweak.name, null, value, null, null, null, "EINVAL")
        val nodes = nodesOf(tweak)
        // Тюнінг зникає разом зі своїм governor-ом, а той міг змінитися лише на час.
        if (nodes.isEmpty()) return@withContext WriteResult(false, tweak.name, null, value, null, null, null, "node_missing")
        if (tweak == CpuTweak.INTERACTIVE_HISPEED) {
            val policies = detectCpuClusters().filter { cluster ->
                cluster.govPath?.let { RootManager.readNode(it, true) } == "interactive"
            }
            val tables = policies.map { cluster ->
                cluster.availableFreqsPath?.let { RootManager.readNode(it, true) }?.let(CpuTopology::parseFrequencyTable)
                    ?: readClusterAvailableFreqsKHz(cluster)
            }
            if (tables.isEmpty() || tables.any { it.isEmpty() }) return@withContext WriteResult(false, tweak.name, null, value, null, null, null, "node_unreadable")
            val active = tweak.activePaths(policies)
            if (value.toLongOrNull() !in KernelValidation.commonFrequencies(tables) ||
                nodes.any { it !in active }) {
                return@withContext WriteResult(false, tweak.name, null, value, null, null, null, "unknown_frequency")
            }
        }
        val columns = if (tweak.isThreshold) activeThresholds() else 0
        val policies by lazy { cpuPolicies() }
        val results = undoIfFailed(
            nodes.map { node ->
                val target = if (tweak.isThreshold) NodeValues.broadcast(value, read(node)) else if (tweak == CpuTweak.DOWN_RATE_LIMIT) valueFor(node, value) { policies } else value
                writeRaw(node, target, tweak.name) { tweak.isThreshold && NodeValues.leadingColumnsMatch(target, it, columns) }
            }
        )
        val result = results.firstOrNull { !it.ok } ?: results.first()
        result.also { Log.i(TAG, it.short()) }
    }

    internal suspend fun setThresholds(pair: ThresholdPair, low: String, high: String): List<WriteResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<WriteResult>()
        for ((tweak, value) in thresholdPlan(pair, readTweak(pair.low), readTweak(pair.high), low, high)) {
            results += writeTweak(tweak, value)
            if (!results.last().ok) break
        }
        undoIfFailed(results)
    }

    /**
     * Ядро звіряє пороги після кожного запису, причому окремо для кожного переходу між кластерами. На трьох
     * кластерах (`71 95` та `65 85`) нові значення можуть не підходити в жодному порядку; тоді менший поріг
     * спершу опускаємо під найменший стовпчик більшого.
     */
    internal fun thresholdPlan(
        pair: ThresholdPair, currentLow: String, currentHigh: String, low: String, high: String
    ): List<Pair<CpuTweak, String>> {
        fun columns(raw: String) = NodeValues.normalize(raw).split(' ').mapNotNull { it.toIntOrNull() }
        val lowestHigh = columns(currentHigh).minOrNull()
        val highestLow = columns(currentLow).maxOrNull()
        val setHigh = pair.high to high
        val setLow = pair.low to low
        return when {
            highestLow == null || (columns(high).minOrNull() ?: 0) >= highestLow + pair.gap -> listOf(setHigh, setLow)
            lowestHigh == null || (columns(low).maxOrNull() ?: 0) + pair.gap <= lowestHigh -> listOf(setLow, setHigh)
            else -> listOf(pair.low to (lowestHigh - pair.gap).toString(), setHigh, setLow)
        }
    }

    /** Старі версії зберігали частоту, округлену до МГц; повертаємо точне значення з таблиці ядра. */
    private suspend fun exactFreq(cluster: CpuCluster, savedKHz: Long): Long {
        val label = FrequencyLimits.label(savedKHz, 1_000L)
        return FrequencyLimits.fromLabel(label, readClusterAvailableFreqsKHz(cluster), 1_000L) ?: savedKHz
    }

    private suspend fun savedLimits(prefs: SharedPreferences, cluster: CpuCluster): Pair<Long?, Long?> {
        suspend fun limit(key: String, oldKey: String): Long? =
            (prefs.getString(key, null) ?: prefs.getString(oldKey, null))?.trim()?.toLongOrNull()?.let { exactFreq(cluster, it) }
        return limit("cluster_${cluster.id}_min_khz", "saved_min_freq") to limit("cluster_${cluster.id}_max_khz", "saved_max_freq")
    }

    private fun savedGovernor(prefs: SharedPreferences, cluster: CpuCluster): String? =
        (prefs.getString("cluster_${cluster.id}_gov", null) ?: prefs.getString("saved_governor", null))
            ?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun applySavedCpuTweaks(
        prefs: SharedPreferences, onRejected: (String) -> Unit = {}
    ): List<WriteResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<WriteResult>()
        detectCpuClusters().forEach { cluster ->
            savedGovernor(prefs, cluster)?.let {
                val result = setClusterGovernor(cluster, it)
                results += result
                if (result.isRejected) {
                    onRejected("cluster_${cluster.id}_gov")
                    onRejected("saved_governor")
                }
            }
            val (min, max) = savedLimits(prefs, cluster)
            if (min != null || max != null) {
                val plan = setClusterFreqSafe(cluster, prefs, newMinKHz = min, newMaxKHz = max)
                results += plan
                if (plan.any { it.isRejected }) {
                    for (bound in listOf("min", "max")) {
                        onRejected("cluster_${cluster.id}_${bound}_khz")
                        onRejected("saved_${bound}_freq")
                    }
                }
            }
        }

        // Після governor-ів: від них залежить, які тюнінги взагалі існують.
        val saved = CpuTweak.entries.mapNotNull { tweak -> tweak.saved(prefs)?.let { tweak to it } }.toMap()
        val paired = ThresholdPair.entries.filter { it.low in saved && it.high in saved }
        for (pair in paired) {
            val written = setThresholds(pair, saved.getValue(pair.low), saved.getValue(pair.high))
            results += written
            if (written.any { it.isRejected }) (pair.low.prefKeys + pair.high.prefKeys).forEach(onRejected)
        }
        saved.forEach { (tweak, value) ->
            if (paired.none { tweak == it.low || tweak == it.high }) {
                val result = writeTweak(tweak, value)
                results += result
                if (result.isRejected) tweak.prefKeys.forEach(onRejected)
            }
        }
        results
    }

    /** Вузли, за якими стежить служба. */
    suspend fun savedTargets(prefs: SharedPreferences): List<NodeTarget> = withContext(Dispatchers.IO) {
        fun target(path: String?, value: Any?, columns: Int? = null) =
            if (path != null && value != null) NodeTarget(TweakGroup.CPU, path, value.toString(), columns) else null

        val clusters = detectCpuClusters().flatMap { cluster ->
            val (min, max) = savedLimits(prefs, cluster)
            listOf(target(cluster.govPath, savedGovernor(prefs, cluster)), target(cluster.minFreqPath, min), target(cluster.maxFreqPath, max))
        }
        val columns = activeThresholds()
        val tweaks = supportedTweaks().flatMap { tweak ->
            val value = tweak.saved(prefs) ?: return@flatMap emptyList()
            val policies by lazy { cpuPolicies() }
            nodesOf(tweak).map { target(it, if (tweak == CpuTweak.DOWN_RATE_LIMIT) valueFor(it, value) { policies } else value, columns.takeIf { tweak.isThreshold }) }
        }
        (clusters + tweaks).filterNotNull()
    }
}
