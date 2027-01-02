package com.craftforge.app.util

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.craftforge.app.R
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Що радимо змінити. Порядок важливий: зміни, які треба підтвердити за 15 секунд, стоять останніми,
 * тож їхнє скасування не зачіпає решти.
 */
enum class Advice(val key: String, @param:StringRes val title: Int, @param:StringRes val reason: Int) {
    WATERMARK("saved_watermark_scale", R.string.io_watermark_title, R.string.advice_watermark),
    DIRTY_RATIO("saved_dirty_ratio", R.string.io_dirty_ratio_title, R.string.advice_dirty_ratio),
    DIRTY_BACKGROUND("saved_dirty_bg_ratio", R.string.io_dirty_bg_ratio_title, R.string.advice_dirty_bg),
    DIRTY_EXPIRE("saved_dirty_expire", R.string.io_dirty_expire_title, R.string.advice_dirty_expire),
    DIRTY_WRITEBACK("saved_dirty_writeback", R.string.io_dirty_writeback_title, R.string.advice_dirty_writeback),
    PAGE_CLUSTER("saved_page_cluster", R.string.io_page_cluster_title, R.string.advice_page_cluster),
    MIN_FREE("saved_probe_min_free_kbytes", R.string.probe_min_free_kbytes, R.string.advice_min_free),
    ZRAM_LIMIT("saved_probe_mem_limit", R.string.probe_mem_limit, R.string.advice_zram_limit),
    TOP_MIN("saved_uclamp_top_min", R.string.tasks_top_min, R.string.advice_top_min),
    FOREGROUND_MIN("saved_uclamp_fg_min", R.string.tasks_fg_min, R.string.advice_foreground_min),
    SCHED_BOOST("saved_sched_boost", R.string.cpu_sched_boost, R.string.advice_sched_boost),
    BACKGROUND_CORES("saved_cpuset_bg", R.string.tasks_bg_cpus, R.string.advice_background),
    SYSTEM_CORES("saved_cpuset_sysbg", R.string.tasks_sysbg_cpus, R.string.advice_background),
    RESTRICTED_CORES("saved_cpuset_restricted", R.string.tasks_restricted_cpus, R.string.advice_background),
    SLEEP("saved_probe_lpm_sleep_disabled", R.string.advice_sleep_title, R.string.advice_sleep)
}

data class Recommendation(val advice: Advice, val current: String, val value: String)

/**
 * Порівнює налаштування телефона з типовими для Android і радить лише там, де різниця шкодить.
 * Усе, що лежить у розумних межах, вважаємо вибором користувача чи виробника й не чіпаємо.
 */
class Recommendations internal constructor(
    private val root: String,
    private val coreOptions: suspend () -> List<String> = {
        val clusters = CpuTopology.detectCpuClusters()
        coreSets(clusters.map { cluster -> cluster.cores.map { it.id } }, CpuTopology.clusterSpeeds(clusters))
    }
) {

    private fun nodesOf(advice: Advice): List<String> =
        when (advice) {
            Advice.SCHED_BOOST -> CpuTweak.SCHED_BOOST.nodes.map { root + it }
            Advice.MIN_FREE, Advice.ZRAM_LIMIT, Advice.SLEEP -> kernelOptions.first { it.key == advice.key }.paths(root)
            else -> SavedNodeTweaks.nodesOf(advice.key).map { root + it }
        }

    private fun number(path: String): Long? = RootManager.readNode(path, forceRefresh = true)?.trim()?.toLongOrNull()

    private fun totalKb(): Long? = RootManager.readNode("$root/proc/meminfo")?.lineSequence()
        ?.firstOrNull { it.startsWith("MemTotal:") }?.let(NodeValues::options)?.getOrNull(1)?.toLongOrNull()

    /** Скільки RAM займає стиснене: третє поле mm_stat. */
    private fun zramLimit(limitNode: String, limit: Long): String? {
        val folder = limitNode.substringBeforeLast('/')
        val used = RootManager.readNode("$folder/mm_stat", forceRefresh = true)?.let(NodeValues::options)?.getOrNull(2)?.toLongOrNull()
        return betterZramLimit(limit, used ?: return null, number("$folder/disksize") ?: return null)
    }

    /** Частку читаємо у відсотках: деякі ядра рахують до 1024. */
    private fun percent(node: String, raw: String): String? {
        val scale = KernelValidation.scale(node)
        return KernelValidation.share(raw, scale)?.let { (it * 100 / scale).roundToInt().toString() }
    }

    private fun nodeOf(advice: Advice): String? = nodesOf(advice).firstOrNull { RootManager.nodeWritable(it) }

    suspend fun find(prefs: SharedPreferences): List<Recommendation> = withContext(Dispatchers.IO) {
        find(prefs, coreOptions())
    }

    private fun onlyZram(): Boolean {
        val swaps = RootManager.readNode("$root/proc/swaps", forceRefresh = true) ?: return false
        val rows = swaps.lineSequence().drop(1).filter { it.isNotBlank() }.toList()
        return rows.isNotEmpty() && rows.all { row ->
            val fields = NodeValues.options(row)
            fields.size >= 5 && fields[1] == "partition" && fields[0].matches(ZRAM_DEVICE) &&
                (fields[2].toLongOrNull() ?: 0) > 0
        }
    }

    private fun check(prefs: SharedPreferences, advice: Advice, node: String, cores: List<String>): Recommendation? {
        val actual = RootManager.readNode(node, forceRefresh = true)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val current = when (advice) {
            Advice.SCHED_BOOST -> CpuTweak.SCHED_BOOST.saved(prefs)
            Advice.TOP_MIN, Advice.FOREGROUND_MIN -> percent(node, actual)
            else -> actual
        } ?: return null
        val target = when (advice) {
            Advice.MIN_FREE -> betterReserve(current.toLongOrNull() ?: return null, totalKb() ?: return null)
            Advice.ZRAM_LIMIT -> zramLimit(node, current.toLongOrNull() ?: return null)
            else -> better(advice, current, cores, advice == Advice.PAGE_CLUSTER && onlyZram())
        } ?: return null
        if (advice in CORE_ADVICE) {
            val online = RootManager.readNode("$root/sys/devices/system/cpu/online", forceRefresh = true)
            val active = NodeValues.parseCpuList(online ?: return null)
            if (NodeValues.parseCpuList(target).count { it in active } < 2) return null
        }
        return Recommendation(advice, current, target)
    }

    internal fun find(prefs: SharedPreferences, cores: List<String>): List<Recommendation> =
        Advice.entries.mapNotNull { advice -> nodeOf(advice)?.let { check(prefs, advice, it, cores) } }.let { items ->
            val ratio = items.find { it.advice == Advice.DIRTY_RATIO }?.value?.toIntOrNull()
            val background = items.find { it.advice == Advice.DIRTY_BACKGROUND }?.current?.toIntOrNull()
            if (ratio != null && background != null && background >= ratio) {
                items.sortedBy { it.advice != Advice.DIRTY_BACKGROUND }
            } else items
        }

    /** Після відкриття екрана умови могли змінитися. Перевіряємо ще раз усередині черги записів. */
    suspend fun apply(prefs: SharedPreferences, item: Recommendation): RootManager.CmdResult = withContext(Dispatchers.IO) {
        val node = nodesOf(item.advice).firstOrNull { RootManager.nodeWritable(it, forceRefresh = true) }
            ?: return@withContext RootManager.CmdResult(-1, "", "node_missing")
        val cores = when (item.advice) {
            in CORE_ADVICE -> coreOptions()
            else -> emptyList()
        }
        if (check(prefs, item.advice, node, cores) != item) {
            return@withContext RootManager.CmdResult(-1, "", STALE, used = node)
        }
        RootManager.writeGroup(listOf(node to item.value)).first().also { result ->
            if (!result.ok) return@also
            prefs.edit {
                // Без збереженого значення система знову керує прискоренням сама.
                if (item.advice == Advice.SCHED_BOOST) CpuTweak.SCHED_BOOST.prefKeys.forEach(::remove) else putString(item.advice.key, item.value)
            }
        }
    }

    companion object {
        private val CORE_ADVICE = setOf(Advice.BACKGROUND_CORES, Advice.SYSTEM_CORES, Advice.RESTRICTED_CORES)
        const val STALE = "recommendation_changed"
        private val ZRAM_DEVICE = Regex("/dev/(block/)?zram[0-9]+")
        val default = Recommendations(root = "")

        /**
         * Понад 1/32 пам'яті застосунок ставити не дає, тож це не вибір користувача. Радимо найменший
         * резерв, який дозволено для такого обсягу.
         */
        internal fun betterReserve(currentKb: Long, totalKb: Long): String? {
            if (totalKb <= 0 || currentKb <= totalKb / 32) return null
            val allowed = totalKb / 256..totalKb / 32
            return kernelOptions.first { it.key == Advice.MIN_FREE.key }.choices.filter { it in allowed }.minOrNull()?.toString()
        }

        /**
         * Стиснене зазвичай займає третину розміру ZRAM, тож межі, меншої за чверть, не вистачить. Майже
         * вичерпана межа шкодить уже зараз, хай там якою вона є.
         */
        internal fun betterZramLimit(limit: Long, used: Long, size: Long): String? =
            "0".takeIf { limit > 0 && size > 0 && used >= 0 && (limit < size / 4 || used >= limit / 100 * 95) }

        /** @return значення, яке варто поставити, або null, якщо змінювати нічого не треба. */
        internal fun better(advice: Advice, current: String, cores: List<String>, hasZram: Boolean): String? {
            val number = current.toLongOrNull()
            fun above(limit: Long, value: String) = value.takeIf { number != null && number > limit }
            return when (advice) {
                Advice.WATERMARK -> "10".takeIf { number != null && number in 1..9 }
                Advice.DIRTY_RATIO -> above(40, "20")
                Advice.DIRTY_BACKGROUND -> above(20, "10")
                Advice.DIRTY_EXPIRE -> above(6_000, "3000")
                Advice.DIRTY_WRITEBACK -> above(3_000, "500")
                Advice.PAGE_CLUSTER -> if (hasZram) above(0, "0") else null
                Advice.TOP_MIN -> above(50, "20")
                Advice.FOREGROUND_MIN -> above(50, "0")
                // Залежать від обсягу пам'яті: [betterReserve] і [betterZramLimit].
                Advice.MIN_FREE, Advice.ZRAM_LIMIT -> null
                Advice.SCHED_BOOST -> above(0, "0")
                Advice.SLEEP -> "0".takeIf { NodeValues.toBooleanOrNull(current) == true }
                Advice.BACKGROUND_CORES, Advice.SYSTEM_CORES, Advice.RESTRICTED_CORES -> {
                    val used = NodeValues.parseCpuList(current).toSet()
                    val all = cores.lastOrNull()?.let(NodeValues::parseCpuList).orEmpty().toSet()
                    // Одного ядра для всього фону замало.
                    cores.firstOrNull()?.takeIf { cores.size > 1 && NodeValues.parseCpuList(it).size > 1 && used == all }
                }
            }
        }
    }
}
