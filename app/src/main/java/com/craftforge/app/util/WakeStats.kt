package com.craftforge.app.util

import android.content.Context
import android.os.Process
import com.craftforge.app.shell.Privileged

/** @param name для застосунку — його назва, null — сама система; для ядра — назва так, як її дав драйвер. */
data class WakeSource(val name: String?, val packageName: String?, val timeMs: Long, val count: Int, val details: List<String> = emptyList())

/**
 * @param screenOffMs скільки телефон пропрацював від батареї з вимкненим екраном; null — система не повідомила.
 * @param awakeMs скільки з цього часу він не спав.
 */
data class WakeReport(val screenOffMs: Long?, val awakeMs: Long?, val apps: List<WakeSource>, val reasons: List<WakeSource>, val kernel: List<WakeSource>)

/** Що не давало телефону спати від останнього заряджання, за підрахунками самого Android. Викликати поза головним потоком. */
class WakeStats internal constructor(private val app: Context, private val exec: (String) -> RootManager.CmdResult) {
    private val packages = app.packageManager

    /** @return null, якщо система не віддала даних. */
    fun read(): WakeReport? {
        val out = exec("dumpsys batterystats --charged | grep -E '^ *(Wake lock |Kernel Wake lock |Wakeup reason |Time on battery)'").out
        val raw = parse(out) ?: return null
        val apps = raw.locks.groupBy { if (it.uid % SystemApps.USER_RANGE < Process.FIRST_APPLICATION_UID) Process.SYSTEM_UID else it.uid }
            .map { (uid, locks) ->
                val name = if (uid == Process.SYSTEM_UID) null else packages.getPackagesForUid(uid)?.minOrNull()
                val label = name?.let { runCatching { packages.getApplicationInfo(it, 0).loadLabel(packages).toString() }.getOrNull() ?: it }
                WakeSource(
                    if (uid == Process.SYSTEM_UID) null else label ?: "UID $uid", name, locks.sumOf { it.timeMs }, locks.sumOf { it.count },
                    locks.sortedByDescending { it.timeMs }.take(MAX_TAGS).map { it.tag }
                )
            }
        fun top(list: List<WakeSource>) = list.filter { it.timeMs >= MIN_MS }.sortedByDescending { it.timeMs }.take(MAX_ROWS)
        return WakeReport(raw.screenOffMs, raw.awakeMs, top(apps), top(raw.reasons), top(raw.kernel))
    }

    internal data class Lock(val uid: Int, val tag: String, val timeMs: Long, val count: Int)
    internal data class Raw(val screenOffMs: Long?, val awakeMs: Long?, val locks: List<Lock>, val reasons: List<WakeSource>, val kernel: List<WakeSource>)

    companion object {
        private const val MAX_ROWS = 15
        private const val MAX_TAGS = 3
        private const val MIN_MS = 1_000L
        private const val TIME = "((?:\\d+(?:ms|[dhms]) ?)+)"

        private val SCREEN_OFF = Regex("^\\s*Time on battery screen off: $TIME\\([^)]*\\) realtime, $TIME(?:\\([^)]*\\) )?uptime")
        /** Рядок окремого застосунку номера не має, тож двічі той самий час не порахуємо. */
        private val APP = Regex("^\\s*Wake lock (?:u(\\d+)a(\\d+)|(\\d+)) (.+): $TIME\\((\\d+) times\\)")
        private val KERNEL = Regex("^\\s*Kernel Wake lock (.+): $TIME\\((\\d+) times\\)")
        private val REASON = Regex("^\\s*Wakeup reason (.+): $TIME\\((\\d+) times\\)")
        private val PART = Regex("(\\d+)(ms|[dhms])")

        fun open(context: Context) = WakeStats(context.applicationContext) { Privileged.execLong(it, timeoutSec = 30) }

        internal fun millis(text: String): Long = PART.findAll(text).sumOf { part ->
            part.groupValues[1].toLong() * when (part.groupValues[2]) {
                "d" -> 86_400_000L
                "h" -> 3_600_000L
                "m" -> 60_000L
                "s" -> 1_000L
                else -> 1L
            }
        }

        internal fun parse(out: String): Raw? {
            val lines = out.lines()
            val off = lines.firstNotNullOfOrNull { SCREEN_OFF.find(it) }?.groupValues
            val locks = lines.mapNotNull { line ->
                val (user, id, plain, tag, time, count) = APP.find(line)?.destructured ?: return@mapNotNull null
                val uid = plain.toIntOrNull() ?: (user.toInt() * SystemApps.USER_RANGE + Process.FIRST_APPLICATION_UID + id.toInt())
                Lock(uid, tag, millis(time), count.toInt())
            }
            fun sources(pattern: Regex) = lines.mapNotNull { pattern.find(it)?.destructured }
                .map { (name, time, count) -> WakeSource(name, null, millis(time), count.toInt()) }.distinctBy { it.name }
            val raw = Raw(off?.get(1)?.let(::millis), off?.get(2)?.let(::millis), locks.distinctBy { it.uid to it.tag }, sources(REASON), sources(KERNEL))
            return raw.takeIf { off != null || it.locks.isNotEmpty() || it.kernel.isNotEmpty() || it.reasons.isNotEmpty() }
        }
    }
}
