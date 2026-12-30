package com.craftforge.app.util

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class CpuCore(val id: Int, val onlinePath: String?)

data class CpuCluster(
    val id: Int,
    val policyPath: String,
    val cores: List<CpuCore>,
    val minFreqPath: String?,
    val maxFreqPath: String?,
    val govPath: String?,
    val availableGovsPath: String?,
    val availableFreqsPath: String?
)

/** Кластери CPU та їхні вузли cpufreq. */
object CpuTopology {

    private const val TAG = "CpuTopology"

    private val governorListCache = ConcurrentHashMap<String, List<String>>()
    private val freqListCache = ConcurrentHashMap<String, List<Long>>()

    @Volatile private var clusterCache: List<CpuCluster>? = null

    private fun read(path: String): String? = RootManager.readNode(path)

    private fun existingNodePath(vararg candidates: String): String? =
        candidates.firstOrNull { RootManager.nodeExists(it) }

    private fun readFirstNonBlank(vararg candidates: String): String? =
        candidates.firstNotNullOfOrNull { candidate -> read(candidate)?.trim()?.takeIf { it.isNotBlank() } }

    private fun readLongCandidate(vararg candidates: String): Long? =
        candidates.firstNotNullOfOrNull { candidate -> read(candidate)?.trim()?.toLongOrNull() }

    private fun parseCpuList(raw: String): List<Int> = NodeValues.parseCpuList(raw)

    internal fun resetForTests() {
        clusterCache = null
        governorListCache.clear()
        freqListCache.clear()
    }

    fun invalidate(cluster: CpuCluster) {
        listOfNotNull(cluster.govPath, cluster.minFreqPath, cluster.maxFreqPath)
            .plus(cluster.cores.mapNotNull { it.onlinePath })
            .forEach(RootManager::invalidateNodeCache)
        governorListCache.clear()
        cluster.availableFreqsPath?.let { freqListCache.remove(it) }
    }

    /** @return null, якщо перелік прочитати не вдалося. */
    private fun listPolicyIds(): List<Int>? {
        val command = "for d in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"${'$'}d\" ] && basename \"${'$'}d\"; done"
        // Каталог зазвичай відкритий усім; root потрібен лише там, де прошивка його сховала.
        val open = File("/sys/devices/system/cpu/cpufreq").takeIf { RootManager.readsDirectly }?.list().orEmpty().filter { it.startsWith("policy") }
        val names = open.ifEmpty { RootManager.execRoot(command).let { if (it.ok) it.out.lines() else return null } }
        return names.asSequence()
            .map { it.trim() }
            .filter { it.startsWith("policy") }
            .mapNotNull { it.removePrefix("policy").toIntOrNull() }
            .distinct()
            .sorted()
            .toList()
    }

    private fun discoverCpuIds(limit: Int): List<Int> {
        return (0 until limit).filter { cpuId -> RootManager.nodeExists("/sys/devices/system/cpu/cpu$cpuId") }
    }

    /** Порожній, якщо всі ядра кластера вимкнено: ядро тоді не показує й переліку. */
    private fun clusterCoreIdsForPolicy(policyPath: String): List<Int> {
        val raw = listOf(
            "$policyPath/related_cpus",
            "$policyPath/affected_cpus"
        ).firstNotNullOfOrNull { candidate ->
            read(candidate)?.trim()?.takeIf { it.isNotBlank() }
        }

        return raw?.let(::parseCpuList).orEmpty()
    }

    /**
     * Ядра, яких немає в жодному кластері, групами поспіль; група починається й там, де починається
     * policy. Без цього вимкнене ядро зникло б з екрана й увімкнути його було б нічим.
     */
    internal fun missingClusters(cpuIds: List<Int>, known: Set<Int>, policyIds: Collection<Int>): List<List<Int>> {
        val groups = mutableListOf<MutableList<Int>>()
        cpuIds.sorted().filterNot(known::contains).forEach { id ->
            val last = groups.lastOrNull()
            if (last != null && last.last() == id - 1 && id !in policyIds) last += id else groups += mutableListOf(id)
        }
        return groups
    }

    private fun policyCluster(policyId: Int, cores: List<Int>): CpuCluster {
        val policyPath = "/sys/devices/system/cpu/cpufreq/policy$policyId"
        return CpuCluster(
            id = policyId,
            policyPath = policyPath,
            cores = cores.map(::cpuCore),
            minFreqPath = existingNodePath("$policyPath/scaling_min_freq", "$policyPath/cpuinfo_min_freq"),
            maxFreqPath = existingNodePath("$policyPath/scaling_max_freq", "$policyPath/cpuinfo_max_freq"),
            govPath = existingNodePath("$policyPath/scaling_governor"),
            availableGovsPath = existingNodePath("$policyPath/scaling_available_governors"),
            availableFreqsPath = existingNodePath("$policyPath/scaling_available_frequencies")
        )
    }

    /** cpu0 (і всі ядра без hotplug) не має вузла `online`, тож перемикач для нього не показуємо. */
    private fun cpuCore(id: Int) = CpuCore(id, existingNodePath("/sys/devices/system/cpu/cpu$id/online"))

    private fun buildCpuPathClusters(cpuIds: List<Int>): List<CpuCluster> {
        val groupedBases = linkedMapOf<String, MutableList<Int>>()
        cpuIds.forEach { cpuId ->
            val base = "/sys/devices/system/cpu/cpu$cpuId/cpufreq"
            if (!RootManager.nodeExists(base)) return@forEach

            val signature = listOf(
                read("$base/related_cpus")?.trim(),
                read("$base/affected_cpus")?.trim(),
                RootManager.execRoot("readlink -f '$base' || echo '$base'").out.trim().ifBlank { base }
            ).firstOrNull { !it.isNullOrBlank() } ?: base

            groupedBases.getOrPut(signature) { mutableListOf() }.add(cpuId)
        }

        return groupedBases.values.mapIndexed { idx, cpuIdsForGroup ->
            val firstCpu = cpuIdsForGroup.minOrNull() ?: idx
            val base = "/sys/devices/system/cpu/cpu$firstCpu/cpufreq"
            val parsedRelated = listOf(
                read("$base/related_cpus")?.trim(),
                read("$base/affected_cpus")?.trim()
            ).firstNotNullOfOrNull { it?.takeIf { s -> s.isNotBlank() } }
                ?.let(::parseCpuList)
                .orEmpty()
                .ifEmpty { cpuIdsForGroup.distinct().sorted() }

            CpuCluster(
                id = idx,
                policyPath = base,
                cores = parsedRelated.map { cpu -> cpuCore(cpu) },
                minFreqPath = existingNodePath("$base/scaling_min_freq", "$base/cpuinfo_min_freq"),
                maxFreqPath = existingNodePath("$base/scaling_max_freq", "$base/cpuinfo_max_freq"),
                govPath = existingNodePath("$base/scaling_governor"),
                availableGovsPath = existingNodePath("$base/scaling_available_governors"),
                availableFreqsPath = existingNodePath("$base/scaling_available_frequencies")
            )
        }
    }

    private fun buildVendorTopologyClusters(cpuIds: List<Int>): List<CpuCluster> {
        if (cpuIds.isEmpty()) return emptyList()

        val grouped = linkedMapOf<String, MutableList<Int>>()
        cpuIds.forEach { cpuId ->
            val cpuBase = "/sys/devices/system/cpu/cpu$cpuId"
            val cpufreqBase = "$cpuBase/cpufreq"
            val explicitClusterId = readFirstNonBlank(
                "$cpuBase/topology/cluster_id",
                "$cpuBase/topology/physical_package_id"
            )
            val relatedCpuSignature = readFirstNonBlank(
                "$cpufreqBase/related_cpus",
                "$cpufreqBase/affected_cpus"
            )?.let(::parseCpuList)?.takeIf { it.isNotEmpty() }?.joinToString(",")
            val capacity = readLongCandidate(
                "$cpuBase/cpu_capacity",
                "$cpuBase/cpu_capacity_max",
                "$cpuBase/topology/core_capacity"
            )
            val maxFreq = readLongCandidate(
                "$cpufreqBase/cpuinfo_max_freq",
                "$cpufreqBase/scaling_max_freq"
            )
            val freqBucket = maxFreq?.let { (it / 100000L).toString() }

            val signature = listOfNotNull(
                explicitClusterId?.let { "cluster:$it" },
                relatedCpuSignature?.let { "related:$it" },
                capacity?.let { "cap:$it" },
                freqBucket?.let { "freq:$it" }
            ).joinToString("|").ifBlank { "cpu:$cpuId" }

            grouped.getOrPut(signature) { mutableListOf() }.add(cpuId)
        }

        return grouped.values.mapIndexed { idx, groupedCpuIds ->
            val orderedCpuIds = groupedCpuIds.distinct().sorted()
            val anchorCpu = orderedCpuIds.first()
            val cpuBase = "/sys/devices/system/cpu/cpu$anchorCpu"
            val cpufreqBase = "$cpuBase/cpufreq"
            CpuCluster(
                id = idx,
                policyPath = cpufreqBase,
                cores = orderedCpuIds.map { cpu -> cpuCore(cpu) },
                minFreqPath = existingNodePath("$cpufreqBase/scaling_min_freq", "$cpufreqBase/cpuinfo_min_freq"),
                maxFreqPath = existingNodePath("$cpufreqBase/scaling_max_freq", "$cpufreqBase/cpuinfo_max_freq"),
                govPath = existingNodePath("$cpufreqBase/scaling_governor"),
                availableGovsPath = existingNodePath("$cpufreqBase/scaling_available_governors"),
                availableFreqsPath = existingNodePath("$cpufreqBase/scaling_available_frequencies")
            )
        }.filter { it.cores.isNotEmpty() }
    }

    suspend fun detectCpuClusters(): List<CpuCluster> = withContext(Dispatchers.IO) {
        clusterCache?.let { return@withContext it }

        val listed = listPolicyIds()
        val policyIds = listed.orEmpty()
        val coresByPolicy = policyIds.associateWith { clusterCoreIdsForPolicy("/sys/devices/system/cpu/cpufreq/policy$it") }
        val known = coresByPolicy.values.flatten().toSet()
        val cpuIds = CpuInventory.present(::read).ifEmpty {
            discoverCpuIds(limit = max(Runtime.getRuntime().availableProcessors() * 3, 16))
        }
        val offline = cpuIds.filter { it !in known && RootManager.readNode("/sys/devices/system/cpu/cpu$it/online", forceRefresh = true) == "0" }
        val policies = coresByPolicy.filterValues { it.isNotEmpty() }.map { (id, cores) -> policyCluster(id, cores) } +
            if (known.isEmpty()) emptyList() else missingClusters(offline, known, policyIds).map { policyCluster(it.first(), it) }

        // Обхідні способи потрібні лише там, де каталогів policy немає або він один на всі ядра.
        val clusters = (if (policies.size > 1) policies else fallbackClusters(policies, cpuIds))
            .map { cluster -> cluster.copy(cores = cluster.cores.distinctBy { it.id }.sortedBy { it.id }) }
            .filter { it.cores.isNotEmpty() }
            .distinctBy { cluster -> cluster.cores.map { it.id } }
            .sortedWith(compareBy<CpuCluster> { it.cores.first().id }.thenBy { it.id })

        // Із вимкненими ядрами картина неповна: коли їх увімкнуть, визначаємо знову. Без переліку policy кластери мають
        // інші номери, а за номерами збережено вибір користувача.
        if (clusters.isNotEmpty() && offline.isEmpty() && listed != null) clusterCache = clusters
        Log.i(TAG, "clusters: " + clusters.joinToString { "${it.id}=${it.cores.map(CpuCore::id)}" })
        clusters
    }

    private fun fallbackClusters(policies: List<CpuCluster>, cpuIds: List<Int>): List<CpuCluster> {
        val byTopology = buildVendorTopologyClusters(cpuIds)
        if (byTopology.size > policies.size) return byTopology
        val byPath = buildCpuPathClusters(cpuIds)
        return if (byPath.size > policies.size) byPath else policies
    }

    /** Потужність кластера для порівняння: на частині чипів Snapdragon швидкі ядра мають менші номери. */
    suspend fun clusterSpeeds(clusters: List<CpuCluster>): List<Long> = withContext(Dispatchers.IO) {
        val capacities = clusters.map { read("/sys/devices/system/cpu/cpu${it.cores.first().id}/cpu_capacity")?.trim()?.toLongOrNull() }
        // Однакові значення означають, що ядро потужності не знає.
        if (capacities.all { it != null && it > 0 } && capacities.distinct().size > 1) capacities.filterNotNull()
        else clusters.map {
            // Поточний scaling_max_freq може бути знижено тепловим захистом або профілем.
            read("${it.policyPath}/cpuinfo_max_freq")?.toLongOrNull()?.takeIf { max -> max > 0 }
                ?: it.availableFreqsPath?.let(::read)?.let(::parseFrequencyTable)?.maxOrNull() ?: 0L
        }
    }

    suspend fun readClusterGovernor(cluster: CpuCluster): String = withContext(Dispatchers.IO) {
        cluster.govPath?.let { read(it) } ?: "Unknown"
    }

    suspend fun readClusterMinFreqKHz(cluster: CpuCluster): Long = withContext(Dispatchers.IO) {
        cluster.minFreqPath?.let { read(it)?.toLongOrNull() } ?: 0L
    }

    suspend fun readClusterMaxFreqKHz(cluster: CpuCluster): Long = withContext(Dispatchers.IO) {
        cluster.maxFreqPath?.let { read(it)?.toLongOrNull() } ?: 0L
    }

    suspend fun readClusterAvailableGovernors(cluster: CpuCluster): List<String> = withContext(Dispatchers.IO) {
        val path = cluster.availableGovsPath
            ?: "/sys/devices/system/cpu/cpu${cluster.cores.firstOrNull()?.id ?: 0}/cpufreq/scaling_available_governors"
        governorListCache[path]?.let { return@withContext it }
        val values = NodeValues.options(read(path).orEmpty()).distinct()
        if (values.isNotEmpty()) governorListCache[path] = values
        values
    }

    internal fun parseFrequencyTable(raw: String) = NodeValues.options(raw)
        .mapNotNull { it.toLongOrNull()?.takeIf { value -> value > 0 } }.distinct().sorted()

    suspend fun readClusterAvailableFreqsKHz(cluster: CpuCluster): List<Long> = withContext(Dispatchers.IO) {
        val direct = cluster.availableFreqsPath
            ?: "/sys/devices/system/cpu/cpu${cluster.cores.firstOrNull()?.id ?: 0}/cpufreq/scaling_available_frequencies"
        freqListCache[direct]?.let { return@withContext it }
        val parsedDirect = read(direct)?.let(::parseFrequencyTable)
        if (!parsedDirect.isNullOrEmpty()) {
            freqListCache[direct] = parsedDirect
            return@withContext parsedDirect
        }

        val timeInState = listOf(
            "${cluster.policyPath}/stats/time_in_state",
            "/sys/devices/system/cpu/cpu${cluster.cores.firstOrNull()?.id ?: 0}/cpufreq/stats/time_in_state"
        ).firstOrNull { RootManager.nodeExists(it) }

        val fromTimeInState = timeInState?.let { path ->
            RootManager.readNode(path)
                ?.lineSequence()
                ?.mapNotNull { NodeValues.options(it).firstOrNull()?.toLongOrNull()?.takeIf { value -> value > 0 } }
                ?.distinct()
                ?.toList()
                ?.sorted()
        }.orEmpty()

        if (fromTimeInState.isNotEmpty()) {
            freqListCache[direct] = fromTimeInState
            return@withContext fromTimeInState
        }

        // Саме можливості процесора: за поточними межами вибрану частоту вже не можна було б підвищити.
        val min = read("${cluster.policyPath}/cpuinfo_min_freq")?.toLongOrNull() ?: readClusterMinFreqKHz(cluster)
        val max = read("${cluster.policyPath}/cpuinfo_max_freq")?.toLongOrNull() ?: readClusterMaxFreqKHz(cluster)
        val fallback = if (min > 0 && max >= min) listOf(min, max).distinct().sorted() else emptyList()
        fallback
    }
}

/** Набори ядер від найощаднішого кластера до всіх: `[[0-3], [4-6], [7]]` -> `0-3`, `0-6`, `0-7`. */
internal fun coreSets(clusters: List<List<Int>>, speeds: List<Long>): List<String> {
    val all = clusters.flatten()
    if (all.isEmpty() || all.distinct().size != all.size || clusters.size != speeds.size) return emptyList()
    // За неповної топології немає підстав називати кластер з меншим номером ощадним.
    if (speeds.any { it <= 0 } || clusters.any { it.isEmpty() }) return listOf(NodeValues.formatCpuList(all))
    return clusters.zip(speeds).groupBy({ it.second }, { it.first }).toSortedMap().values
        .runningFold(emptyList<Int>()) { cores, tier -> cores + tier.flatten() }.drop(1).map(NodeValues::formatCpuList)
}
