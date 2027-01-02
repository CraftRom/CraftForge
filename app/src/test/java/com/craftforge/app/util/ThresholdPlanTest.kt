package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Правила ядра: `sched_updown_migrate_handler` (4.9-6.6) вимагає в кожному стовпчику down <= up, а
 * `sched_updown_early_migrate_handler` (5.15-6.6) — up < down і щонайменше 1024.
 */
class ThresholdPlanTest {

    private fun isAccepted(pair: ThresholdPair, low: List<Int>, high: List<Int>) = when (pair) {
        ThresholdPair.COMMON, ThresholdPair.GROUP -> low.indices.all { low[it] <= high[it] }
        ThresholdPair.EARLY -> low.indices.all { low[it] >= 1024 && low[it] < high[it] }
    }

    private fun plan(pair: ThresholdPair, low: List<Int>, high: List<Int>, newLow: Int, newHigh: Int) =
        KernelControlEngine.thresholdPlan(pair, low.joinToString("\t"), high.joinToString("\t"), "$newLow", "$newHigh")

    private fun checkEveryState(pair: ThresholdPair, values: List<Int>) {
        val pairs = values.flatMap { low -> values.map { low to it } }.filter { (low, high) -> isAccepted(pair, listOf(low), listOf(high)) }
        for (first in pairs) for (second in pairs) for ((newLow, newHigh) in pairs) {
            var low = listOf(first.first, second.first)
            var high = listOf(first.second, second.second)
            val start = "$low $high -> $newLow $newHigh"
            for ((tweak, value) in plan(pair, low, high, newLow, newHigh)) {
                val columns = low.map { value.toInt() }
                if (tweak == pair.low) low = columns else high = columns
                assertTrue("$start: $tweak=$value", isAccepted(pair, low, high))
            }
            assertEquals(start, listOf(listOf(newLow, newLow), listOf(newHigh, newHigh)), listOf(low, high))
        }
    }

    @Test
    fun `every step is accepted from any state of two and three clusters`() {
        checkEveryState(ThresholdPair.COMMON, (50..95 step 9).toList())
        checkEveryState(ThresholdPair.EARLY, listOf(1024, 1025, 1077, 1204, 1365, 2048))
    }

    @Test
    fun `an extra step is made only when no order fits`() {
        fun steps(up: List<Int>, down: List<Int>) = plan(ThresholdPair.COMMON, down, up, 75, 85).size
        assertEquals(2, plan(ThresholdPair.COMMON, listOf(85), listOf(95), 65, 75).size)
        assertEquals(2, steps(up = listOf(71, 95), down = listOf(65, 85)))
        assertEquals(3, steps(up = listOf(65, 95), down = listOf(60, 90)))
        assertEquals(2, KernelControlEngine.thresholdPlan(ThresholdPair.COMMON, "", "", "75", "85").size)
    }

    @Test
    fun `early thresholds are shown in percent and written as the kernel stores them`() {
        // Типові значення WALT.
        assertEquals("1077" to "1204", ThresholdPair.margin(95) to ThresholdPair.margin(85))
        assertEquals("95 85", ThresholdPair.percents("1077\t1204\n"))
        assertEquals("", ThresholdPair.percents(""))
        for (percent in 50..100) assertEquals("$percent", ThresholdPair.percents(ThresholdPair.margin(percent)))
    }
}
