package com.craftforge.app.util

import android.content.SharedPreferences
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class SchemeKind { MEMORY, CPU }

/** Чому віддати перевагу. Для пам'яті [LONG] — більше відкритих застосунків, для процесора — довша робота від батареї. */
enum class SchemeGoal { SMOOTH, BALANCED, LONG }

/**
 * Що зробить схема з одним параметром.
 *
 * @param current null, якщо прочитати не вдалося.
 * @param target null — повернути заводське: схема свідомо лишає цей параметр виробникові.
 */
data class SchemeChange(val key: String, val current: String?, val target: String?)

/** @param tweaks що зберегти після застосування, зокрема й те, що вже діє. */
data class SchemePlan(val changes: List<SchemeChange>, val tweaks: Map<String, String>, val keys: Set<String>) {
    val needsZramRebuild get() = changes.any { it.key in TweakApplier.ZRAM_KEYS }
}

/**
 * Узгоджені набори налаштувань. Самі значення й звідки вони взялися, описано в docs/SCHEMES.md.
 *
 * [memory] та [cpu] рахують, якими мають бути параметри, а [plan] звіряє це з вузлами: чого ядро не має
 * або не прийме, те до плану не потрапляє.
 */
class Schemes internal constructor(private val root: String) {

    suspend fun plan(prefs: SharedPreferences, traits: DeviceTraits, kind: SchemeKind, goal: SchemeGoal): SchemePlan =
        withContext(Dispatchers.IO) { planNow(prefs, traits, kind, goal) }

    internal fun planNow(prefs: SharedPreferences, traits: DeviceTraits, kind: SchemeKind, goal: SchemeGoal): SchemePlan {
        val wanted = if (kind == SchemeKind.MEMORY) memory(traits, goal) else cpu(traits, goal)
        val saved = TweakPrefs.saved(prefs)
        val changes = mutableListOf<SchemeChange>()
        val kept = mutableMapOf<String, String>()
        for ((key, target) in wanted) {
            val nodes = if (key in TweakApplier.ZRAM_KEYS) emptyList() else nodesOf(key)
            val current = if (key in TweakApplier.ZRAM_KEYS) zramValue(traits.zram, key) else nodes.firstOrNull()?.let { read(key, it) }
            when {
                target == null -> if (key in saved) changes += SchemeChange(key, current, null)
                key !in TweakApplier.ZRAM_KEYS && !accepts(key, nodes, target) -> saved[key]?.let { kept[key] = it }
                isSame(key, nodes, current, target) -> if (key in saved) kept[key] = target
                else -> {
                    // Вузли кластерів можуть різнитися: показуємо той, який справді зміниться.
                    val different = nodes.firstOrNull { !isSame(key, listOf(it), read(key, it), target) }
                    changes += SchemeChange(key, different?.let { read(key, it) } ?: current, target)
                    kept[key] = target
                }
            }
        }
        // Поріг приймається лише разом зі своєю парою.
        for (pair in PAIRS) if (wanted[pair.first] != null && (pair.first in kept) != (pair.second in kept)) {
            for (key in listOf(pair.first, pair.second)) wanted[key]?.let { kept[key] = it }
        }
        return SchemePlan(changes, kept, wanted.keys)
    }

    private fun read(key: String, node: String): String? {
        val raw = RootManager.readNode(node, forceRefresh = true)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if ("uclamp" !in key) return if (key in GROUP_KEYS) NodeValues.collapse(NodeValues.leadingColumns(raw, 1)) else raw
        val scale = KernelValidation.scale(node)
        return KernelValidation.share(raw, scale)?.let { ((it * 100 / scale) + 0.5).toInt().toString() }
    }

    private fun isSame(key: String, nodes: List<String>, current: String?, target: String): Boolean {
        if (current == null) return false
        if (key == TweakApplier.ZRAM_SIZE_KEY) {
            // Ядро вирівнює розмір, а перебудовувати ZRAM через кілька мегабайтів не варто.
            val now = current.toLongOrNull() ?: return false
            return abs(now - target.toLong()) * 50 <= now
        }
        if (nodes.isEmpty()) return current == target
        return nodes.all { node ->
            val value = if (key == DOWN_RATE) valueFor(node, target) { cpuPolicies(root) } else target
            read(key, node)?.let { NodeValues.matches(value, it) } == true
        }
    }

    private fun accepts(key: String, nodes: List<String>, target: String): Boolean {
        if (nodes.isEmpty() || nodes.any { !RootManager.nodeWritable(it, forceRefresh = true) }) return false
        // Їхня сусідня межа зміниться разом із ними, тож поодинці ядро могло б відмовити.
        if (key in DIRTY_KEYS) return nodes.all { (RootManager.readNode(it, forceRefresh = true)?.trim()?.toIntOrNull() ?: 0) > 0 }
        if (key in RATE_KEYS || key in GROUP_KEYS || key == TOUCH_BOOST || LIMIT.matches(key)) return true
        return nodes.all { KernelValidation.target(it, target) != null }
    }

    private fun nodesOf(key: String): List<String> {
        val cpufreq = "$root/sys/devices/system/cpu/cpufreq"
        LIMIT.matchEntire(key)?.let { match ->
            val leaf = if (match.groupValues[2] == "gov") "scaling_governor" else "scaling_max_freq"
            return listOf("$cpufreq/policy${match.groupValues[1]}/$leaf").filter { RootManager.nodeExists(it) }
        }
        CpuTweak.entries.firstOrNull { it.prefKeys.first() == key }?.let { tweak ->
            val leaf = tweak.governorNodes.firstOrNull()
            if (leaf == null) return tweak.usableNodes(root).map { root + it }.filter { RootManager.nodeWritable(it) }.take(1)
            val base = RootManager.shellQuote(cpufreq)
            return RootManager.execRoot("ls -d $base/policy*/*/$leaf $base/*/$leaf 2>/dev/null").out.lines().filter { it.endsWith("/$leaf") }
        }
        if (key == READ_AHEAD) return DataDisk.detect(root)?.let { disk -> disk.devicesFor(DataDisk.READ_AHEAD).map { "$root/sys/block/$it/queue/${DataDisk.READ_AHEAD}" } }.orEmpty()
        kernelOptions.firstOrNull { it.key == key }?.let { option -> return option.paths(root).filter { RootManager.nodeExists(it) } }
        val found = SavedNodeTweaks.nodesOf(key).map { root + it }.filter { RootManager.nodeExists(it) }
        return if (key.startsWith("saved_cpuset_")) listOfNotNull(found.firstOrNull { RootManager.nodeWritable(it) }) else found
    }

    companion object {
        val default = Schemes(root = "")

        private const val GIB = 1L shl 30
        private const val READ_AHEAD = "saved_readahead"
        private const val SWAPPINESS = "saved_swappiness"
        private const val PROCESS_RECLAIM = "saved_probe_enable_process_reclaim"
        private const val TOUCH_BOOST = "saved_touchboost"
        private val UP_RATE = CpuTweak.UP_RATE_LIMIT.prefKeys.first()
        private val DOWN_RATE = CpuTweak.DOWN_RATE_LIMIT.prefKeys.first()
        private val RATE_KEYS = setOf(UP_RATE, DOWN_RATE)
        private val GROUP_UP = CpuTweak.GROUP_UP_MIGRATE.prefKeys.first()
        private val GROUP_DOWN = CpuTweak.GROUP_DOWN_MIGRATE.prefKeys.first()
        private val GROUP_KEYS = setOf(GROUP_UP, GROUP_DOWN)
        private val DIRTY_KEYS = setOf("saved_dirty_ratio", "saved_dirty_bg_ratio")
        private val PAIRS = listOf(GROUP_UP to GROUP_DOWN)
        private val LIMIT = Regex("cluster_(\\d+)_(gov|max_khz)")

        private fun zramValue(zram: ZramTraits?, key: String): String? = when (key) {
            TweakApplier.ZRAM_KEY -> zram?.algorithm
            TweakApplier.ZRAM_SIZE_KEY -> zram?.sizeBytes?.toString()
            TweakApplier.ZRAM_RECOMPRESSION_KEY -> zram?.secondary
            else -> zram?.dedup?.let { if (it) "1" else "0" }
        }

        /** Алгоритм і розмір ZRAM у половинках гігабайта: [обсяг пам'яті][мета]. */
        private val ZRAM = mapOf(
            2 to listOf("lz4" to 3, "zstd" to 3, "zstd" to 4),
            3 to listOf("lz4" to 3, "zstd" to 3, "zstd" to 4),
            4 to listOf("lz4" to 4, "zstd" to 4, "zstd" to 6),
            6 to listOf("lz4" to 6, "lzo-rle" to 6, "zstd" to 8),
            8 to listOf("lz4" to 8, "lzo-rle" to 8, "zstd" to 12),
            12 to listOf("lz4" to 8, "lzo-rle" to 8, "zstd" to 12),
            16 to listOf("lz4" to 8, "lzo-rle" to 8, "zstd" to 16)
        )

        /** Значення за ключами збережених твіків; null — заводське. */
        internal fun memory(traits: DeviceTraits, goal: SchemeGoal): Map<String, String?> = buildMap {
            val ram = traits.ramGb
            val isSmooth = goal == SchemeGoal.SMOOTH
            traits.zram?.let { zram ->
                if (!zram.isLocked) {
                    val (wanted, halves) = ZRAM.getValue(ram)[goal.ordinal]
                    val algorithm = listOf(wanted, "lz4").firstOrNull { it in zram.algorithms }?.takeUnless { zram.isHardware }
                    if (algorithm != null) put(TweakApplier.ZRAM_KEY, algorithm)
                    val size = halves * GIB / 2
                    ZramManager.sizeOptions(traits.ramKb).lastOrNull { it <= size }?.let { put(TweakApplier.ZRAM_SIZE_KEY, it.toString()) }
                    if (zram.dedup != null) put(TweakApplier.ZRAM_DEDUP_KEY, if (isSmooth) "0" else "1")
                    if (zram.secondary != null) {
                        val isUseful = goal == SchemeGoal.BALANCED && "zstd" in zram.algorithms && (algorithm ?: zram.algorithm) != "zstd" && !zram.isHardware
                        put(TweakApplier.ZRAM_RECOMPRESSION_KEY, if (isUseful) "zstd" else null)
                    }
                }
                // До 5.8 понад 100 ядро не приймає; там 100 уже означає «стискати нарівні з файлами».
                val isOld = NodeValues.kernelBefore(traits.kernel, 5, 8) != false
                put(SWAPPINESS, if (isOld || goal == SchemeGoal.BALANCED) "100" else "150")
            }
            if (traits.onlyZram) put("saved_page_cluster", "0")
            put("saved_vfs", "100")
            put("saved_mglru", "y")
            // Додатковий запас виробника робить те саме, тож удруге багато пам'яті не відкладаємо.
            put("saved_watermark_scale", if (isSmooth && ram < 16 && !traits.hasExtraFree) "100" else "50")
            when (traits.disk) {
                null -> Unit
                "eMMC" -> {
                    put("saved_dirty_ratio", "10")
                    put("saved_dirty_bg_ratio", "5")
                }
                else -> {
                    put("saved_dirty_ratio", "20")
                    put("saved_dirty_bg_ratio", "10")
                }
            }
            if (traits.disk != null) put(READ_AHEAD, if (ram <= 3) "128" else "512")
            put("saved_probe_reap_mem_on_sigkill", "1")
            put(PROCESS_RECLAIM, if (goal == SchemeGoal.LONG && ram <= 4) "1" else null)
        }

        /** Значення за ключами збережених твіків; null — заводське. */
        internal fun cpu(traits: DeviceTraits, goal: SchemeGoal): Map<String, String?> = buildMap {
            val clusters = traits.clusters
            fun by(smooth: String?, balanced: String?, long: String?) = listOf(smooth, balanced, long)[goal.ordinal]
            for (cluster in clusters) put("cluster_${cluster.id}_gov", null)
            val caps = if (goal == SchemeGoal.LONG) TweakProfiles.economyLimits(clusters.associate { it.id to it.frequencies }, clusters.associate { it.id to it.speed }) else emptyMap()
            for (cluster in clusters) "cluster_${cluster.id}_max_khz".let { put(it, caps[it]) }
            put(UP_RATE, by("0", null, "500"))
            put(DOWN_RATE, by(if (clusters.size > 1) "5000 20000" else "5000", null, "0"))
            put("saved_probe_hispeed_load", by("80", "85", "90"))
            put("saved_probe_input_boost_ms", by("120", "40", "0"))
            val boost = traits.boostFormat?.let { format -> InputBoost.frequency(clusters, BOOST_PERCENT)?.let { InputBoost.value(it, format, clusters) } }
            put("saved_probe_input_boost_freq", by(boost, null, null))
            put(TOUCH_BOOST, by("1", null, "0"))
            put("saved_uclamp_top_min", by("20", "0", "0"))
            put("saved_probe_sched_schedstats", "0")
            put("saved_probe_stat_interval", by("1", "1", "10"))
            if (clusters.size < 2) return@buildMap
            val big = clusters.drop(1).lastOrNull { it.cores.size > 1 }
            if (big != null && traits.parkedCores != null) {
                put("saved_probe_core_ctl_min_cpus", by("${big.cores.size}", null, "${(traits.parkedCores - 1).coerceAtLeast(1)}"))
            }
            put(GROUP_UP, by("100", null, "140"))
            put(GROUP_DOWN, by("85", null, "120"))
            put("saved_probe_sched_walt_rotate_big_tasks", "1")
            // Одного ядра для всього фону замало.
            coreSets(clusters.map { it.cores }, clusters.map { it.speed }).firstOrNull()?.takeIf { NodeValues.parseCpuList(it).size > 1 }?.let { little ->
                put("saved_cpuset_bg", little)
                put("saved_cpuset_restricted", little)
            }
        }

        private const val BOOST_PERCENT = 65
    }
}
