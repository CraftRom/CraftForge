package com.craftforge.app.util

import android.content.Context
import java.io.File

/**
 * Зупиняє заряджання на вибраному рівні. Там, де ядро вміє це саме, лише задаємо йому поріг. Інакше вимикаємо
 * заряджання й вмикаємо знову, коли рівень спаде на [GAP].
 *
 * Якщо система завершить застосунок саме тоді, коли заряджання вимкнено, телефон розрядився б і з кабелем. Тому
 * кожне вимкнення супроводжує окремий root-процес, який увімкне його сам.
 *
 * Поріг лишається в ядрі й після завершення застосунку, а виробник міг задати свій. Тому початкове значення
 * записуємо у файл [thresholdFile] ще до зміни й повертаємо саме його, а не 100.
 */
class ChargeLimiter internal constructor(
    private val token: File,
    private val thresholdFile: File,
    private val root: String = "",
    private val watchSec: Int = 60
) {

    /** @param stop значення, що вимикає заряджання; null — у вузол записують сам поріг. */
    private class Node(val path: String, val run: String, val stop: String?, val isReadable: Boolean = true)

    /** @param ours значення, які міг записати застосунок. Якщо у вузлі щось інше, його змінила прошивка. */
    private class Threshold(val boot: String, val path: String, val original: Int, val ours: Set<Int>)

    private var node: Node? = null

    /** Вузли, які є, але записів не приймають. */
    private val rejected = mutableSetOf<Node>()
    private var hasWorked = false

    /** Вимкнене заряджання бачить цей об'єкт; інакше файл міг лишитися від минулого запуску. */
    private var isHeld = false

    // Порожній файл означає, що застосунок уже відновив заряджання.
    private val hasToken: Boolean get() = token.length() > 0

    /** Чи є що повертати. */
    val isActive: Boolean get() = thresholdFile.length() > 0 || hasToken

    /** Викликати поза головним потоком. */
    @Synchronized
    fun isSupported(): Boolean = find() != null

    private fun find(): Node? = node ?: (held() ?: NODES.firstOrNull { it !in rejected && isUsable(it) })?.also { node = it }

    private fun isUsable(node: Node): Boolean = RootManager.nodeWritable(root + node.path) && when {
        node.stop == null -> threshold(node) != null
        node.isReadable -> value(node)?.toIntOrNull() != null
        else -> true
    }

    /** Вузол, який уже змінено, можливо, ще минулим процесом: повертати треба саме його, а не перший придатний. */
    private fun held(): Node? = when {
        hasToken -> {
            // До версії з назвою вузла у файлі був лише номер.
            val path = runCatching { token.readText() }.getOrNull()?.substringAfter(' ', "").orEmpty()
            NODES.firstOrNull { it.path == path } ?: NODES.firstOrNull { it.stop != null && it !in rejected && isUsable(it) }
        }
        else -> savedThreshold()?.let { saved -> NODES.firstOrNull { it.path == saved.path } }
    }

    /** Викликати на кожну зміну заряду: після під'єднання кабелю ядро може скинути вузол саме. */
    @Synchronized
    fun update(percent: Int, limit: Int): Boolean {
        while (true) {
            val node = find() ?: return false
            if (update(node, percent, limit)) return true
            if (hasWorked || isActive || !RootManager.hasRoot()) return false
            rejected += node
            this.node = null
        }
    }

    private fun update(node: Node, percent: Int, limit: Int): Boolean {
        if (node.stop == null) return updateThreshold(node, limit)
        val owned = hasToken
        if (!owned) isHeld = false
        val isStopped = if (node.isReadable) value(node) == node.stop else owned
        // Прошивка могла призупинити заряджання через нагрів. Не беремо під контроль чужу паузу.
        if (isStopped && !owned) return true
        return when {
            percent >= limit || (isStopped && percent > limit - GAP) -> if (isStopped && isHeld) true else stop(node, limit - GAP)
            owned -> resume()
            else -> true
        }
    }

    /** Поріг виробника діє й далі: обмеження застосунку може бути лише суворішим за нього. */
    private fun updateThreshold(node: Node, limit: Int): Boolean {
        val current = threshold(node) ?: return false
        val saved = savedThreshold()?.takeIf { current in it.ours }
        // Не наше значення задала прошивка, тож тепер початкове саме воно.
        val original = saved?.original ?: current
        val target = if (limit < (original.takeIf { it > 0 } ?: 100)) limit else original
        if (current != target) {
            val boot = boot() ?: return false
            // Зберігаємо до запису: застосунок можуть завершити між ними.
            if (!save(Threshold(boot, node.path, original, setOf(current, target)))) return false
            if (!write(node, target.toString())) {
                val actual = threshold(node) ?: return false
                if (actual == current) {
                    if (saved != null) save(saved) else thresholdFile.delete()
                } else {
                    // Драйвер округлив значення. Такий поріг не той, про який просили, тож повертаємо початковий.
                    save(Threshold(boot, node.path, original, setOf(actual)))
                    restoreThreshold()
                }
                return false
            }
            save(Threshold(boot, node.path, original, setOf(target)))
        }
        if (target == original) thresholdFile.delete()
        return true
    }

    /** Повертає все, як було до застосунку. @return false, якщо поки не вдалося; початкове значення лишається збереженим. */
    @Synchronized
    fun release(): Boolean {
        val isRestored = restoreThreshold()
        return resume() && isRestored
    }

    private fun restoreThreshold(): Boolean {
        val saved = savedThreshold() ?: return true
        val node = NODES.first { it.path == saved.path }
        val current = threshold(node)
        if (current == null) {
            // Вузол зник, а не просто недоступний без root.
            if (!RootManager.hasRoot() || RootManager.nodeExists(root + node.path, forceRefresh = true)) return false
        } else if (current in saved.ours && !write(node, saved.original.toString())) {
            return false
        }
        thresholdFile.delete()
        return true
    }

    private fun resume(): Boolean {
        if (!hasToken) return true
        val node = held() ?: return false
        if (!write(node, node.run)) return false
        // Порожній файл скасовує сторожа. Зникнення каталогу означає деінсталяцію.
        // Старий сторож не повинен скасовувати пізнішу паузу від прошивки.
        runCatching { token.writeText("") }.onFailure { token.delete() }
        isHeld = false
        return true
    }

    private fun stop(node: Node, resumeAt: Int): Boolean {
        val wasHeld = isHeld || hasToken
        val id = "${System.nanoTime()} ${node.path}"
        if (runCatching { token.writeText(id) }.isFailure) return false
        if (!startWatchdog(node, id, resumeAt)) {
            if (wasHeld) resume() else runCatching { token.writeText("") }
            return false
        }
        if (!write(node, node.stop.orEmpty())) {
            resume()
            return false
        }
        isHeld = true
        return true
    }

    private fun value(node: Node) = RootManager.readNode(root + node.path, forceRefresh = true)?.trim()

    /** null — значення невідоме, а отже, його не можна й змінювати: повернути було б нічого. */
    private fun threshold(node: Node): Int? =
        value(node)?.toIntOrNull()?.takeIf { it in 1..100 || (it == 0 && node.path == SAMSUNG_LIMIT) }

    private fun boot(): String? = RootManager.readNode("$root/proc/sys/kernel/random/boot_id")

    /** Після перезавантаження ядро саме повертає свій поріг, тож запис із минулого завантаження відкидаємо. */
    private fun savedThreshold(): Threshold? {
        if (thresholdFile.length() == 0L) return null
        val lines = runCatching { thresholdFile.readLines() }.getOrNull() ?: return null
        val saved = runCatching {
            Threshold(lines[0], NODES.first { it.path == lines[1] && it.stop == null }.path, lines[2].toInt(), lines[3].split(',').map(String::toInt).toSet())
        }.getOrNull()
        val boot = boot()
        if (saved != null && (boot == null || saved.boot == boot)) return saved
        thresholdFile.delete()
        return null
    }

    private fun save(threshold: Threshold): Boolean = with(threshold) {
        runCatching { thresholdFile.replaceText(listOf(boot, path, original, ours.joinToString(",")).joinToString("\n")) }.isSuccess
    }

    private fun write(node: Node, value: String): Boolean {
        if (node.isReadable && value(node) == value) return true
        val result = RootManager.execRoot("printf %s ${RootManager.shellQuote(value)} > ${RootManager.shellQuote(root + node.path)}")
        return (result.ok && (!node.isReadable || value(node) == value)).also { if (it) hasWorked = true }
    }

    /** Новий номер у файлі означає, що керує вже інший процес; зниклий каталог — що застосунок видалено. */
    private fun startWatchdog(node: Node, id: String, resumeAt: Int): Boolean {
        val file = RootManager.shellQuote(token.path)
        val on = "printf %s ${RootManager.shellQuote(node.run)} > ${RootManager.shellQuote(root + node.path)}"
        return RootManager.execDetached(
            """
            resume() {
              $on || return 1
              ${if (node.isReadable) "[ \"\$(cat ${RootManager.shellQuote(root + node.path)})\" = ${RootManager.shellQuote(node.run)} ]" else "true"}
            }
            mine() { [ "${'$'}(cat $file 2>/dev/null)" = ${RootManager.shellQuote(id)} ]; }
            while sleep $watchSec; do
              if [ ! -e $file ]; then
                [ -d ${RootManager.shellQuote(token.absoluteFile.parent.orEmpty())} ] && exit 0
                resume && exit 0
                continue
              fi
              mine || exit 0
              level=${'$'}(cat ${RootManager.shellQuote("$root$CAPACITY")})
              [ "${'$'}{level:-0}" -gt $resumeAt ] && continue
              mine || exit 0
              resume || continue
              mine && rm -f $file
              exit 0
            done
            """.trimIndent(),
            root = root
        ).ok
    }

    companion object {
        const val GAP = 5
        private const val BATTERY = "/sys/class/power_supply/battery"
        private const val CAPACITY = "$BATTERY/capacity"

        /** Драйвер сам зупиняє заряджання на цьому рівні; 0 тут, як і 100, означає «без межі». */
        private const val SAMSUNG_LIMIT = "$BATTERY/batt_full_capacity"

        /** Від найнадійнішого до найгрубішого: `input_suspend` відключає весь кабель, і телефон живиться від батареї. */
        private val NODES = listOf(
            Node("$BATTERY/charge_control_end_threshold", run = "100", stop = null),
            Node("/sys/devices/platform/google,charger/charge_stop_level", run = "100", stop = null),
            // Pixel із ядрами 4.9–4.19.
            Node("/sys/devices/platform/soc/soc:google,charger/charge_stop_level", run = "100", stop = null),
            Node(SAMSUNG_LIMIT, run = "100", stop = null),
            Node("$BATTERY/charging_enabled", run = "1", stop = "0"),
            Node("$BATTERY/battery_charging_enabled", run = "1", stop = "0"),
            Node("$BATTERY/mmi_charging_enable", run = "1", stop = "0"),
            // OnePlus, OPPO та realme тримають керування заряджанням у власному класі.
            Node("/sys/class/oplus_chg/battery/mmi_charging_enable", run = "1", stop = "0"),
            Node("$BATTERY/input_suspend", run = "0", stop = "1"),
            Node("/sys/class/qcom-battery/input_suspend", run = "0", stop = "1"),
            Node("$BATTERY/batt_slate_mode", run = "0", stop = "1"),
            Node("/proc/mtk_battery_cmd/current_cmd", run = "0 0", stop = "0 1", isReadable = false)
        )

        internal val PATHS = NODES.map { it.path }

        @Volatile
        private var instance: ChargeLimiter? = null

        internal fun resetForTests() { instance = null }

        fun get(context: Context): ChargeLimiter = instance ?: synchronized(this) {
            instance ?: context.applicationContext.filesDir.let { ChargeLimiter(File(it, "charge-limit"), File(it, "charge-threshold")) }.also { instance = it }
        }
    }
}
