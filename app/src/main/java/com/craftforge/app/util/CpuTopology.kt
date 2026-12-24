package com.craftforge.app.util

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    fun invalidate(cluster: CpuCluster) {
        listOfNotNull(cluster.govPath, cluster.minFreqPath, cluster.maxFreqPath)
            .plus(cluster.cores.mapNotNull { it.onlinePath })
            .forEach(RootManager::invalidateNodeCache)
        governorListCache.clear()
        cluster.availableFreqsPath?.let { freqListCache.remove(it) }
    }

    private fun listPolicyIds(): List<Int> {
        val command = "for d in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"${'$'}d\" ] && basename \"${'$'}d\"; done"
        val raw = RootManager.execRoot(command).out
        return raw.lineSequence()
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

    private fun clusterCoreIdsForPolicy(policyPath: String, fallbackPolicyId: Int): List<Int> {
        val raw = listOf(
            "$policyPath/related_cpus",
            "$policyPath/affected_cpus"
        ).firstNotNullOfOrNull { candidate ->
            read(candidate)?.trim()?.takeIf { it.isNotBlank() }
        }

        val parsed = raw?.let(::parseCpuList).orEmpty()
        if (parsed.isNotEmpty()) return parsed

        return listOf(fallbackPolicyId)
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

        val policies = listPolicyIds().mapNotNull { policyId ->
            val policyPath = "/sys/devices/system/cpu/cpufreq/policy$policyId"
            if (!RootManager.nodeExists(policyPath)) return@mapNotNull null
            CpuCluster(
                id = policyId,
                policyPath = policyPath,
                cores = clusterCoreIdsForPolicy(policyPath, fallbackPolicyId = policyId).map(::cpuCore),
                minFreqPath = existingNodePath("$policyPath/scaling_min_freq", "$policyPath/cpuinfo_min_freq"),
                maxFreqPath = existingNodePath("$policyPath/scaling_max_freq", "$policyPath/cpuinfo_max_freq"),
                govPath = existingNodePath("$policyPath/scaling_governor"),
                availableGovsPath = existingNodePath("$policyPath/scaling_available_governors"),
                availableFreqsPath = existingNodePath("$policyPath/scaling_available_frequencies")
            )
        }

        // Обхідні способи потрібні лише там, де каталогів policy немає або він один на всі ядра.
        val clusters = (if (policies.size > 1) policies else fallbackClusters(policies))
            .map { cluster -> cluster.copy(cores = cluster.cores.distinctBy { it.id }.sortedBy { it.id }) }
            .filter { it.cores.isNotEmpty() }
            .distinctBy { cluster -> cluster.cores.map { it.id } }
            .sortedWith(compareBy<CpuCluster> { it.cores.first().id }.thenBy { it.id })

        if (clusters.isNotEmpty()) clusterCache = clusters
        Log.i(TAG, "clusters: " + clusters.joinToString { "${it.id}=${it.cores.map(CpuCore::id)}" })
        clusters
    }

    private fun fallbackClusters(policies: List<CpuCluster>): List<CpuCluster> {
        val cpuIds = discoverCpuIds(limit = max(Runtime.getRuntime().availableProcessors() * 3, 16))
        val byTopology = buildVendorTopologyClusters(cpuIds)
        if (byTopology.size > policies.size) return byTopology
        val byPath = buildCpuPathClusters(cpuIds)
        return if (byPath.size > policies.size) byPath else policies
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
        val values = read(path)
            ?.split(" ")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        if (values.isNotEmpty()) governorListCache[path] = values
        values
    }

    suspend fun readClusterAvailableFreqsKHz(cluster: CpuCluster): List<Long> = withContext(Dispatchers.IO) {
        val direct = cluster.availableFreqsPath
            ?: "/sys/devices/system/cpu/cpu${cluster.cores.firstOrNull()?.id ?: 0}/cpufreq/scaling_available_frequencies"
        freqListCache[direct]?.let { return@withContext it }
        val parsedDirect = read(direct)?.split(" ")?.mapNotNull { it.trim().toLongOrNull() }?.sorted()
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
                ?.mapNotNull { it.substringBefore(' ').trim().toLongOrNull() }
                ?.toList()
                ?.sorted()
        }.orEmpty()

        if (fromTimeInState.isNotEmpty()) {
            freqListCache[direct] = fromTimeInState
            return@withContext fromTimeInState
        }

        val min = readClusterMinFreqKHz(cluster)
        val max = readClusterMaxFreqKHz(cluster)
        val fallback = if (min > 0 && max >= min) listOf(min, max).distinct().sorted() else emptyList()
        fallback
    }
}
