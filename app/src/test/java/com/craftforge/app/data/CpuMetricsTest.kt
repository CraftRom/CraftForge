package com.craftforge.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuMetricsTest {
    private val baseline = CpuTicks.parse("cpu  10 0 10 100 2 0 0 0 0 0")!!

    @Test
    fun usageExcludesIdleAndIoWaitAndDoesNotCountGuestTwice() {
        val next = CpuTicks.parse("cpu  20 0 15 170 12 2 3 0 5 0")!!
        assertEquals(20, next.usageSince(baseline))
        assertEquals(0, CpuTicks.parse("cpu 10 0 10 110 2 0 0 0")!!.usageSince(baseline))
        assertEquals(100, CpuTicks.parse("cpu 20 0 10 100 2 0 0 0")!!.usageSince(baseline))
    }

    @Test
    fun missingMalformedOrResetCountersDoNotProduceUsage() {
        assertNull(CpuTicks.parse(null))
        assertNull(CpuTicks.parse("cpu0 1 2 3 4 5 6 7 8"))
        assertNull(CpuTicks.parse("cpu 1 2 3"))
        assertNull(CpuTicks.parse("cpu 1 2 3 -4 5 6 7 8"))
        assertNull(baseline.usageSince(null))
        assertNull(baseline.usageSince(baseline))
        assertNull(CpuTicks.parse("cpu 9 0 10 110 2 0 0 0")!!.usageSince(baseline))
    }

    @Test
    fun suspendIsSinceBootAndToleratesClockReadSkew() {
        assertEquals(3_600_000L, suspendedMs(7_200_000L, 3_600_000L))
        assertEquals(0L, suspendedMs(999L, 1_000L))
    }

    @Test
    fun sharedPoliciesRequireConsistentKernelEvidence() {
        val ids = (0..7).toList()
        assertEquals("CPU 0-5 · CPU 6-7", sharedPolicies(ids) { if (it < 6) "0 1 2 3 4 5" else "6-7" })
        assertNull(sharedPolicies(ids) { null })
        assertNull(sharedPolicies(ids) { it.toString() })
        assertNull(sharedPolicies(ids) { if (it < 6) "0-5" else "5-7" })
        assertNull(sharedPolicies(ids) { "0-99" })
    }
}
