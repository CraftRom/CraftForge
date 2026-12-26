package com.craftforge.app.util

import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.core.content.edit
import com.craftforge.app.R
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
    SCHED_BOOST("saved_sched_boost", R.string.cpu_sched_boost, R.string.advice_sched_boost),
    BACKGROUND_CORES("saved_cpuset_bg", R.string.tasks_bg_cpus, R.string.advice_background),
    SYSTEM_CORES("saved_cpuset_sysbg", R.string.tasks_sysbg_cpus, R.string.advice_background)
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
        (if (advice == Advice.SCHED_BOOST) CpuTweak.SCHED_BOOST.nodes else SavedNodeTweaks.nodesOf(advice.key)).map { root + it }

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
        val current = if (advice == Advice.SCHED_BOOST) CpuTweak.SCHED_BOOST.saved(prefs) ?: return null else actual
        val target = better(advice, current, cores, advice == Advice.PAGE_CLUSTER && onlyZram()) ?: return null
        if (advice == Advice.BACKGROUND_CORES || advice == Advice.SYSTEM_CORES) {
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
            Advice.BACKGROUND_CORES, Advice.SYSTEM_CORES -> coreOptions()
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
        const val STALE = "recommendation_changed"
        private val ZRAM_DEVICE = Regex("/dev/(block/)?zram[0-9]+")
        val default = Recommendations(root = "")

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
                Advice.SCHED_BOOST -> above(0, "0")
                Advice.BACKGROUND_CORES, Advice.SYSTEM_CORES -> {
                    val used = NodeValues.parseCpuList(current).toSet()
                    val all = cores.lastOrNull()?.let(NodeValues::parseCpuList).orEmpty().toSet()
                    // Одного ядра для всього фону замало.
                    cores.firstOrNull()?.takeIf { cores.size > 1 && NodeValues.parseCpuList(it).size > 1 && used == all }
                }
            }
        }
    }
}
