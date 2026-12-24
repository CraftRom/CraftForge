package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrequencyLimitsTest {

    /** Поводиться як cpufreq: відхиляє записи, що дають min > max. */
    private fun applyLikeKernel(min: Long, max: Long, writes: List<FreqWrite>): Pair<Long, Long> {
        var state = min to max
        writes.forEach { write ->
            state = if (write.isMax) state.first to write.value else write.value to state.second
            assertTrue("kernel would reject $write -> $state", state.first <= state.second)
        }
        return state
    }

    @Test
    fun `every transition stays valid and reaches the requested limits`() {
        val steps = listOf(300L, 600L, 1200L, 1800L)
        for (curMin in steps) for (curMax in steps.filter { it >= curMin }) {
            for (newMin in steps) for (newMax in steps.filter { it >= newMin }) {
                val result = applyLikeKernel(curMin, curMax, FrequencyLimits.plan(curMin, curMax, newMin, newMax))
                assertEquals(newMin to newMax, result)
            }
        }
    }

    @Test
    fun `saved min survives when the current min is above the saved max`() {
        assertEquals(
            300L to 1000L,
            applyLikeKernel(1200, 1800, FrequencyLimits.plan(1200, 1800, newMin = 300, newMax = 1000))
        )
    }

    @Test
    fun `single limit drags the other one only when they cross`() {
        assertEquals(listOf(FreqWrite(true, 1200)), FrequencyLimits.plan(300, 1800, null, 1200))
        assertEquals(600L to 600L, applyLikeKernel(1200, 1800, FrequencyLimits.plan(1200, 1800, null, 600)))
        assertEquals(1800L to 1800L, applyLikeKernel(300, 1200, FrequencyLimits.plan(300, 1200, 1800, null)))
    }

    @Test
    fun `unknown current max is never lowered`() {
        assertEquals(listOf(FreqWrite(false, 600)), FrequencyLimits.plan(0, 0, newMin = 600, newMax = null))
    }

    @Test
    fun `label resolves to the exact kernel frequency`() {
        val khz = listOf(1_708_800L, 1_804_800L)
        assertEquals("1804 MHz", FrequencyLimits.label(1_804_800, 1_000))
        assertEquals(1_804_800L, FrequencyLimits.fromLabel("1804 MHz", khz, 1_000))
    }

    @Test
    fun `devfreq units are detected`() {
        assertEquals(1_000_000L, FrequencyLimits.devfreqUnitsPerMhz(listOf(180_000_000, 840_000_000)))
        assertEquals(1_000L, FrequencyLimits.devfreqUnitsPerMhz(listOf(151_000, 848_000)))
    }
}
