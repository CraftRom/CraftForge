package com.craftforge.app.data

import com.craftforge.app.util.NodeValues
import kotlin.math.roundToInt

/** Aggregate /proc/stat counters. Guest time is already included in user and nice. */
internal class CpuTicks private constructor(private val ticks: List<Long>) {
    companion object {
        fun parse(line: String?): CpuTicks? {
            val fields = line?.trim()?.split(Regex("\\s+")) ?: return null
            if (fields.size < 9 || fields.first() != "cpu") return null
            return CpuTicks(fields.drop(1).take(8).map {
                it.toLongOrNull()?.takeIf { value -> value >= 0 } ?: return null
            })
        }
    }

    fun usageSince(previous: CpuTicks?): Int? {
        if (previous == null) return null
        val delta = ticks.indices.map { i ->
            (ticks[i] - previous.ticks[i]).takeIf { it >= 0 }?.toDouble() ?: return null
        }
        val total = delta.sum()
        if (total == 0.0) return null
        val idle = delta[3] + delta[4] // idle and I/O wait
        return ((total - idle) * 100 / total).roundToInt()
    }
}

/** Android uptime excludes suspend. This is device-wide, independent of display state. */
internal fun suspendedMs(elapsed: Long, awake: Long): Long =
    (elapsed - awake).coerceAtLeast(0)

/** Only report shared policies confirmed by related_cpus, never infer them from matching MHz. */
internal fun sharedPolicies(ids: List<Int>, read: (Int) -> String?): String? {
    val groups = ids.mapNotNull { id ->
        val group = NodeValues.parseCpuList(read(id).orEmpty())
        group.takeIf { id in it && ids.containsAll(it) }
    }.distinct()
    if (groups.flatten().let { it.size != it.distinct().size }) return null
    return groups.filter { it.size > 1 }.sortedBy { it.first() }
        .joinToString(" · ") { "CPU ${NodeValues.formatCpuList(it)}" }.ifEmpty { null }
}
