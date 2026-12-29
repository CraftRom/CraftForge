package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightStatsTest {
    private val hour = 3_600_000L

    /** @param day скільки діб тому була ніч. */
    private fun night(day: Int, perHour: Double, hours: Int = 8, sleep: Double? = 0.8, profile: String? = "stock"): Night {
        val to = 1_000 * BatteryHistory.DAY_MS - day * BatteryHistory.DAY_MS
        return Night(to - hours * hour, to, 80, 70, perHour, 0.1, sleep?.let { (it * hours * hour).toLong() }, 0, profile)
    }

    @Test
    fun `the average counts hours, not nights`() {
        assertNull(NightStats.of(emptyList()))
        val stats = NightStats.of(listOf(night(0, 1.0, hours = 9), night(1, 3.0, hours = 3, sleep = null)))!!
        assertEquals(1.5, stats.average, 1e-9)
        assertEquals(9.0, stats.perNight, 1e-9)
        assertEquals(1.0 to 3.0, stats.best.perHour to stats.worst.perHour)
        assertEquals(80, stats.sleepPercent)
        assertNull(NightStats.of(listOf(night(0, 1.0, sleep = null)))!!.sleepPercent)
    }

    @Test
    fun `a change is named only when it is larger than the usual spread`() {
        fun trend(recent: List<Double>, earlier: List<Double>) =
            NightStats.of(recent.mapIndexed { i, v -> night(i, v) } + earlier.mapIndexed { i, v -> night(i + 7, v) })!!.trend
        assertNull(trend(listOf(1.0, 1.0), listOf(2.0, 2.0, 2.0)))
        assertEquals(false, trend(listOf(0.8, 0.9, 0.7), listOf(1.5, 1.6, 1.4))!!.isMore)
        assertEquals(true, trend(listOf(1.5, 1.6, 1.4), listOf(0.8, 0.9, 0.7))!!.isMore)
        assertNull(trend(listOf(0.5, 1.5, 1.0), listOf(0.6, 1.9, 1.1))!!.isMore)
    }

    @Test
    fun `profiles need two whole nights each`() {
        val stock = listOf(night(0, 1.0), night(1, 1.2))
        assertTrue(NightStats.of(stock + night(2, 0.5, profile = "economy") + night(3, 0.5, profile = null))!!.profiles.isEmpty())
        val both = NightStats.of(stock + night(2, 0.5, profile = "economy") + night(3, 0.7, profile = "economy"))!!.profiles
        assertEquals(listOf("economy", "stock"), both.map { it.profile })
        assertEquals(0.6, both.first().perHour, 1e-9)
    }

    @Test
    fun `an unusual night is marked, with less sleep as the reason only when it is so`() {
        val usual = listOf(night(0, 1.0), night(1, 1.1), night(2, 0.9), night(3, 1.0))
        val (awake, other, slight) = listOf(night(4, 2.5, sleep = 0.4), night(5, 2.5), night(6, 1.3))
        val stats = NightStats.of(usual + awake + other + slight)!!
        assertEquals(NightExcess.SLEEP, stats.excess(awake))
        assertEquals(NightExcess.UNKNOWN, stats.excess(other))
        assertNull(stats.excess(slight))
        assertNull("three nights do not show what is usual", NightStats.of(usual.take(2) + awake)!!.excess(awake))
    }
}
