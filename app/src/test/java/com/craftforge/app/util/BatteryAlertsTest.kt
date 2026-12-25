package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryAlertsTest {

    private val alerts = BatteryAlerts()
    private val limits = AlertLimits(chargePercent = 80, temperatureC = 42)
    private fun check(percent: Int, plugged: Boolean = true, heat: Float? = 30f, limits: AlertLimits = this.limits) =
        alerts.check(BatteryNow(percent, plugged, heat), limits)

    @Test
    fun `charge is announced once per charging`() {
        assertTrue(check(79).isEmpty())
        assertEquals(listOf(BatteryAlert.CHARGED), check(80))
        assertTrue(check(81).isEmpty())
        assertTrue(check(81, plugged = false).isEmpty())
        assertEquals(listOf(BatteryAlert.CHARGED), check(81))
    }

    @Test
    fun `heat is announced again only after cooling down`() {
        assertEquals(listOf(BatteryAlert.HOT), check(50, heat = 42f))
        assertTrue(check(50, heat = 41f).isEmpty())
        assertTrue(check(50, heat = 43f).isEmpty())
        assertTrue(check(50, heat = null).isEmpty())
        assertTrue(check(50, heat = 38.9f).isEmpty())
        assertEquals(listOf(BatteryAlert.HOT), check(50, heat = 42f))
    }

    @Test
    fun `nothing is announced when turned off`() = assertTrue(check(100, heat = 60f, limits = AlertLimits()).isEmpty())
}
