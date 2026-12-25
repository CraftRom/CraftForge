package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryAlertsTest {

    @Test
    fun `battery level respects custom scales without overflow or false alerts`() {
        assertEquals(0, batteryPercent(0, 255))
        assertEquals(50, batteryPercent(128, 255))
        assertEquals(100, batteryPercent(Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(batteryPercent(101, 100))
        assertNull(batteryPercent(-1, 100))
        assertNull(batteryPercent(0, 0))
    }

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

    @Test
    fun `a missing sample or a one percent dip does not repeat a charge alert`() {
        assertEquals(listOf(BatteryAlert.CHARGED), check(80))
        assertTrue(alerts.check(BatteryNow(null, true, null), limits).isEmpty())
        assertTrue(check(80).isEmpty())
        assertTrue(check(79).isEmpty())
        assertTrue(check(80).isEmpty())
        assertTrue(check(81, limits = limits.copy(chargePercent = 85)).isEmpty())
        assertEquals(listOf(BatteryAlert.CHARGED), check(85, limits = limits.copy(chargePercent = 85)))
    }
}
