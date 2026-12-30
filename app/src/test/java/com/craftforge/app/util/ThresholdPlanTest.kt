package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Правило ядра (`sched_updown_migrate_handler`, 4.9-6.6): кожен стовпчик downmigrate не більший за upmigrate. */
class ThresholdPlanTest {

    private fun isAccepted(up: List<Int>, down: List<Int>) = up.indices.all { down[it] <= up[it] }

    private fun plan(up: List<Int>, down: List<Int>, newUp: Int, newDown: Int) =
        KernelControlEngine.thresholdPlan(up.joinToString("\t"), down.joinToString("\t"), "$newUp", "$newDown")

    @Test
    fun `every step is accepted from any state of two and three clusters`() {
        val values = 50..95 step 9
        val pairs = values.flatMap { up -> values.filter { it <= up }.map { up to it } }
        for (first in pairs) for (second in pairs) for ((newUp, newDown) in pairs) {
            var up = listOf(first.first, second.first)
            var down = listOf(first.second, second.second)
            val start = "$up $down -> $newUp $newDown"
            for ((tweak, value) in plan(up, down, newUp, newDown)) {
                val columns = up.map { value.toInt() }
                if (tweak == CpuTweak.UP_MIGRATE) up = columns else down = columns
                assertTrue("$start: $tweak=$value", isAccepted(up, down))
            }
            assertEquals(start, listOf(listOf(newUp, newUp), listOf(newDown, newDown)), listOf(up, down))
        }
    }

    @Test
    fun `an extra step is made only when no order fits`() {
        assertEquals(2, plan(listOf(95), listOf(85), 75, 65).size)
        assertEquals(2, plan(listOf(71, 95), listOf(65, 85), 85, 75).size)
        assertEquals(3, plan(listOf(65, 95), listOf(60, 90), 85, 75).size)
        assertEquals(2, KernelControlEngine.thresholdPlan("", "", "85", "75").size)
    }
}
