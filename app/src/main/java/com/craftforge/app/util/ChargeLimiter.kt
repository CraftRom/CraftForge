package com.craftforge.app.util

import android.content.Context
import java.io.File

/**
 * Зупиняє заряджання на вибраному рівні. Там, де ядро вміє це саме, лише задаємо йому поріг. Інакше вимикаємо
 * заряджання й вмикаємо знову, коли рівень спаде на [GAP].
 *
 * Якщо система завершить застосунок саме тоді, коли заряджання вимкнено, телефон розрядився б і з кабелем. Тому
 * кожне вимкнення супроводжує окремий root-процес, який увімкне його сам.
 */
class ChargeLimiter internal constructor(private val token: File, private val root: String = "", private val watchSec: Int = 60) {

    /** @param stop значення, що вимикає заряджання; null — у вузол записують сам поріг. */
    private class Node(val path: String, val run: String, val stop: String?, val isReadable: Boolean = true)

    private var node: Node? = null

    /** Вузли, які є, але записів не приймають. */
    private val rejected = mutableSetOf<Node>()
    private var hasWorked = false

    /** Відколи працює застосунок, межу задавали. */
    @Volatile
    private var isTouched = false

    /** Вимкнене заряджання бачить цей об'єкт; інакше файл міг лишитися від минулого запуску. */
    private var isHeld = false

    /** Чи є що повертати. */
    val isActive: Boolean get() = isTouched || token.exists()

    /** Викликати поза головним потоком. */
    @Synchronized
    fun isSupported(): Boolean = find() != null

    private fun find(): Node? = node ?: NODES.firstOrNull { node ->
        val path = root + node.path
        node !in rejected && RootManager.nodeWritable(path) && (!node.isReadable || RootManager.readNode(path, forceRefresh = true)?.trim()?.toIntOrNull() != null)
    }?.also { node = it }

    /** Викликати на кожну зміну заряду: після під'єднання кабелю ядро може скинути вузол саме. */
    @Synchronized
    fun update(percent: Int, limit: Int): Boolean {
        while (true) {
            val node = find() ?: return false
            if (update(node, percent, limit)) return true
            if (hasWorked || !RootManager.hasRoot()) return false
            rejected += node
            this.node = null
        }
    }

    private fun update(node: Node, percent: Int, limit: Int): Boolean {
        isTouched = true
        if (node.stop == null) return write(node, limit.toString())
        val isStopped = if (node.isReadable) value(node) == node.stop else token.exists()
        return when {
            percent >= limit || (isStopped && percent > limit - GAP) -> if (isStopped && isHeld && token.exists()) true else stop(node, limit - GAP)
            isStopped || token.exists() -> release()
            else -> true
        }
    }

    /** Знову дозволяє заряджання без меж. */
    @Synchronized
    fun release(): Boolean {
        val node = find() ?: return false
        val ok = write(node, node.run)
        // Файлу не видаляємо, доки не ввімкнено: за ним сторожовий процес знає, що робити.
        if (ok) {
            token.delete()
            isHeld = false
            isTouched = false
        }
        return ok
    }

    private fun stop(node: Node, resumeAt: Int): Boolean {
        val id = System.nanoTime().toString()
        if (runCatching { token.writeText(id) }.isFailure) return false
        if (!write(node, node.stop.orEmpty())) {
            release()
            return false
        }
        return startWatchdog(node, id, resumeAt).also { if (it) isHeld = true else release() }
    }

    private fun value(node: Node) = RootManager.readNode(root + node.path, forceRefresh = true)?.trim()

    private fun write(node: Node, value: String): Boolean {
        if (node.isReadable && value(node) == value) return true
        val result = RootManager.execRoot("printf %s ${RootManager.shellQuote(value)} > ${RootManager.shellQuote(root + node.path)}")
        return (result.ok && (!node.isReadable || value(node) == value)).also { if (it) hasWorked = true }
    }

    /** Новий номер у файлі означає, що керує вже інший процес; зниклий файл — що заряджання ввімкнено чи застосунок видалено. */
    private fun startWatchdog(node: Node, id: String, resumeAt: Int): Boolean {
        val file = RootManager.shellQuote(token.path)
        val on = "printf %s ${RootManager.shellQuote(node.run)} > ${RootManager.shellQuote(root + node.path)}"
        return RootManager.execDetached(
            """
            while sleep $watchSec; do
              [ -e $file ] || { $on; exit 0; }
              [ "${'$'}(cat $file)" = $id ] || exit 0
              level=${'$'}(cat ${RootManager.shellQuote("$root$CAPACITY")})
              [ "${'$'}{level:-0}" -gt $resumeAt ] || { $on; exit 0; }
            done
            """.trimIndent(),
            root = root
        ).ok
    }

    companion object {
        const val GAP = 5
        private const val BATTERY = "/sys/class/power_supply/battery"
        private const val CAPACITY = "$BATTERY/capacity"

        /** Від найнадійнішого до найгрубішого: `input_suspend` відключає весь кабель, і телефон живиться від батареї. */
        private val NODES = listOf(
            Node("$BATTERY/charge_control_end_threshold", run = "100", stop = null),
            Node("/sys/devices/platform/google,charger/charge_stop_level", run = "100", stop = null),
            Node("$BATTERY/charging_enabled", run = "1", stop = "0"),
            Node("$BATTERY/battery_charging_enabled", run = "1", stop = "0"),
            Node("$BATTERY/input_suspend", run = "0", stop = "1"),
            Node("/proc/mtk_battery_cmd/current_cmd", run = "0 0", stop = "0 1", isReadable = false)
        )

        internal val PATHS = NODES.map { it.path }

        @Volatile
        private var instance: ChargeLimiter? = null

        fun get(context: Context): ChargeLimiter = instance ?: synchronized(this) {
            instance ?: ChargeLimiter(File(context.applicationContext.filesDir, "charge-limit")).also { instance = it }
        }
    }
}
