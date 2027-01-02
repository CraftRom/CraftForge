package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONObject

/**
 * Значення вузлів, які були до першої зміни з цього завантаження. Після перезавантаження ядро саме
 * повертає типові, тож записи з минулого завантаження відкидаємо.
 */
class StockValues internal constructor(
    private val prefs: SharedPreferences,
    private val currentBoot: () -> String?,
    private val zram: ZramManager = ZramManager.default
) {
    data class Restored(val restored: Int, val failed: Int)

    /** Без root його може бути не видно, тож невдалу спробу не запам'ятовуємо. */
    private var knownBoot: String? = null
    private val boot: String? get() = knownBoot ?: currentBoot().also { knownBoot = it }

    @Synchronized
    fun remember(path: String, current: String) {
        val bootId = boot ?: return
        val nodes = load()
        if (nodes.has(path)) return
        nodes.put(path, NodeValues.selected(current))
        // commit: якщо процес зникне після зміни вузла, наступний прийняв би змінене значення за початкове.
        prefs.edit(commit = true) { putString(KEY_BOOT, bootId).putString(KEY_NODES, nodes.toString()) }
    }

    /** JSONObject в Android зберігає порядок додавання: за ним зміни можна скасувати у зворотному. */
    private fun load(): JSONObject {
        val isCurrent = boot != null && prefs.getString(KEY_BOOT, null) == boot
        return prefs.getString(KEY_NODES, null)?.takeIf { isCurrent }
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: JSONObject()
    }

    @Synchronized
    private fun snapshot(): List<Pair<String, String>> = load().let { nodes ->
        nodes.keys().asSequence().map { it to nodes.getString(it) }.toList()
    }

    @Synchronized
    private fun forget(paths: Collection<String>) {
        val nodes = load()
        paths.forEach(nodes::remove)
        prefs.edit { putString(KEY_NODES, nodes.toString()) }
    }

    /**
     * Повертає змінені вузли до початкових значень.
     *
     * @param skipZram не перебудовувати ZRAM, бо новий профіль однаково задасть своє.
     */
    suspend fun restore(skipZram: Boolean = false): Restored {
        val all = snapshot()
        val (memory, nodes) = all.partition { (path, _) -> ZRAM_NODE.matches(path) }
        val pending = restoreNodes(nodes.asReversed())

        // Алгоритм і розмір одного пристрою — однією перебудовою.
        val zramFailed = if (skipZram) emptyList() else memory.groupBy { it.first.substringBeforeLast('/') }.filterNot { (sys, values) ->
            val stock = choice(values)
            zram.rebuild(stock.algorithm, stock.sizeBytes, expectedPath = "$sys/comp_algorithm", recompression = stock.secondary, dedup = stock.dedup).ok
        }.values.flatten()
        val left = (pending + zramFailed + if (skipZram) memory else emptyList()).map { it.first }.toSet()
        val done = all.map { it.first }.filterNot(left::contains)
        forget(done)
        return Restored(done.size, pending.size + zramFailed.size)
    }

    /** Значення, яке було до змін; null, якщо вузла не чіпали. */
    fun original(path: String): String? = snapshot().firstOrNull { it.first == path }?.second

    /** Початкові налаштування ZRAM; null там, де нічого не змінювали. */
    fun zram(): ZramChoice = choice(snapshot().filter { (path, _) -> ZRAM_NODE.matches(path) })

    private fun choice(values: List<Pair<String, String>>) = ZramChoice(
        values.firstOrNull { it.first.endsWith("/comp_algorithm") }?.second,
        values.firstOrNull { it.first.endsWith("/disksize") }?.second?.toLongOrNull(),
        values.firstOrNull { it.first.endsWith("/recomp_algorithm") }?.second,
        values.firstOrNull { it.first.endsWith("/use_dedup") }?.second?.let { it == "1" }
    )

    companion object {
        private val ZRAM_NODE = Regex("/sys/block/zram\\d+/(comp_algorithm|disksize|recomp_algorithm|use_dedup)")
        private const val KEY_BOOT = "boot_id"
        private const val KEY_NODES = "nodes"

        @Volatile
        var default: StockValues? = null

        fun open(context: Context): StockValues = StockValues(
            context.getSharedPreferences("StockValues", Context.MODE_PRIVATE),
            currentBoot = { RootManager.readNode("/proc/sys/kernel/random/boot_id") }
        )
    }
}

internal fun orderedRestore(nodes: List<Pair<String, String>>): List<Pair<String, String>> {
    val ordered = nodes.toMutableList()
    for ((minPath, target) in nodes) {
        if (!FREQUENCY_LIMIT.matches(minPath.substringAfterLast('/')) || "min_" !in minPath.substringAfterLast('/')) continue
        val maxPath = minPath.substringBeforeLast('/') + "/" + minPath.substringAfterLast('/').replace("min_", "max_")
        val minIndex = ordered.indexOfFirst { it.first == minPath }
        val maxIndex = ordered.indexOfFirst { it.first == maxPath }
        if (maxIndex < 0) continue
        val min = target.toLongOrNull() ?: continue
        val max = ordered[maxIndex].second.toLongOrNull() ?: continue
        val currentMin = RootManager.readNode(minPath, true)?.toLongOrNull() ?: continue
        val currentMax = RootManager.readNode(maxPath, true)?.toLongOrNull() ?: continue
        if ((minIndex < maxIndex && currentMax > 0 && min > currentMax) ||
            (maxIndex < minIndex && max > 0 && max < currentMin)) java.util.Collections.swap(ordered, minIndex, maxIndex)
    }
    return ordered
}

private const val PASSES = 2
private val FREQUENCY_LIMIT = Regex(".*(min|max)_(freq|clock)(_mhz)?")

/**
 * Записує значення й повертає ті, які ядро не прийняло. Другий прохід потрібен парам, які воно перевіряє
 * разом: доки не повернулася нижня межа, верхню може бути відхилено.
 */
internal fun restoreNodes(nodes: List<Pair<String, String>>): List<Pair<String, String>> {
    var pending = orderedRestore(nodes)
    repeat(PASSES) { pending = pending.filterNot { (path, value) -> restoreNode(path, value) } }
    return pending
}

/** Вузол, що зник (тюнінги вимкненого governor-а), повертати нікуди. */
private fun restoreNode(path: String, value: String): Boolean {
    if (!RootManager.nodeExists(path, forceRefresh = true)) return RootManager.hasRoot()
    val result = RootManager.writeNode(path, value, skipIfSame = false)
    return result.ok || (result.err == RootManager.ERR_READBACK_MISMATCH && isHeldBySystem(path, value, result.out))
}

/** Межу частоти прийнято, але тепловий захист чи підсилення зараз тримають жорсткішу. */
private fun isHeldBySystem(path: String, value: String, actual: String): Boolean {
    val leaf = path.substringAfterLast('/')
    val wanted = value.toLongOrNull() ?: return false
    val shown = actual.toLongOrNull() ?: return false
    return FREQUENCY_LIMIT.matches(leaf) && if ("max" in leaf) shown in 1 until wanted else shown > wanted
}
