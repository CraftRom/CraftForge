package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BatteryHistoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val hour = 3_600_000L
    private fun sample(hours: Double, percent: Int, screen: Boolean = true, profile: String = "stock", charging: Boolean = false, mah: Int? = null, start: Boolean = false) =
        BatterySample((hours * hour).toLong(), percent, charging, screen, profile, mah, start)

    @Test
    fun `samples survive a restart, damaged lines are skipped`() {
        val file = tmp.newFile("h.csv")
        val samples = listOf(sample(1.0, 80, profile = "profile:Гра, ніч", mah = 4000, start = true), sample(2.0, 79, screen = false, charging = true))
        samples.forEach(BatteryHistory(file)::add)
        file.appendText("7200000,7")
        assertEquals(samples, BatteryHistory(file).list(0))
        assertEquals(samples.drop(1), BatteryHistory(file).list(hour + 1))
    }

    @Test
    fun `drain is counted per profile and screen state`() {
        val drain = BatteryHistory.drain(
            listOf(sample(0.0, 90), sample(1.0, 80, screen = false), sample(5.0, 76, profile = "economy"), sample(7.0, 66, profile = "economy"))
        )
        assertEquals(listOf("stock", "economy"), drain.map { it.profile })
        assertEquals(10.0, drain[0].screenOn.perHour!!, 1e-9)
        assertEquals(1.0, drain[0].screenOff.perHour!!, 1e-9)
        assertEquals(5.0, drain[1].screenOn.perHour!!, 1e-9)
        assertNull(drain[1].screenOff.perHour)
    }

    @Test
    fun `charging, gaps and short periods say nothing`() {
        assertTrue(BatteryHistory.drain(listOf(sample(0.0, 50, charging = true), sample(1.0, 80))).isEmpty())
        assertTrue(BatteryHistory.drain(listOf(sample(0.0, 90), sample(9.0, 20, start = true))).isEmpty())
        assertNull(BatteryHistory.drain(listOf(sample(0.0, 90), sample(0.2, 89))).single().screenOn.perHour)
    }

    @Test
    fun `charge counter is more precise than percent`() {
        val drain = BatteryHistory.drain(listOf(sample(0.0, 50, mah = 2500), sample(1.0, 50, mah = 2475)))
        assertEquals(0.5, drain.single().screenOn.perHour!!, 1e-9)
    }

    @Test
    fun `charge counter in wrong units is ignored`() {
        assertEquals(2500, BatteryHistory.chargeMah(2_500_000, 50))
        assertNull(BatteryHistory.chargeMah(2_500, 50))
        assertNull(BatteryHistory.chargeMah(Long.MIN_VALUE, 50))
    }

    @Test
    fun `old samples are dropped when the file grows`() {
        val file = tmp.newFile("h.csv")
        file.writeText("1,50,0,1,0,,stock\n".repeat(60_000))
        val fresh = BatterySample(BatteryHistory.KEEP_MS * 2, 40, false, true, "stock")
        BatteryHistory(file).add(fresh)
        assertEquals(listOf(fresh), BatteryHistory(file).list(0))
    }

    @Test
    fun `an oversized file keeps the latest half`() {
        val file = tmp.newFile("big.csv")
        val history = BatteryHistory(file)
        val name = "profile:" + "ї".repeat(TweakProfiles.MAX_NAME)
        val line = tmp.newFile("line.csv").also { BatteryHistory(it).add(sample(1.0, 50, profile = name)) }.readText().substringAfter(',')
        file.writeText((1..12_000).joinToString("") { "$it,$line" })
        assertTrue(file.length() > BatteryHistory.MAX_BYTES)
        history.add(sample(1.0, 49, profile = name))
        assertTrue(file.length() < BatteryHistory.MAX_BYTES * 2 / 3)
        val left = history.list(0)
        assertEquals(49, left.last().percent)
        assertEquals(12_000L, left[left.size - 2].timeMs)
    }

    @Test
    fun `a partial write cannot swallow the next sample`() {
        val file = tmp.newFile("partial.csv")
        val history = BatteryHistory(file)
        history.add(sample(1.0, 85))
        file.appendText("7200000,7")
        history.add(sample(3.0, 80))
        val samples = history.list(0)
        assertEquals(listOf(85, 80), samples.map { it.percent })
        assertTrue(samples.last().isStart)
        assertTrue(BatteryHistory.drain(samples).isEmpty())
    }

    @Test
    fun `profile names cannot inject a row and malformed flags are skipped`() {
        val file = tmp.newFile("flags.csv")
        val history = BatteryHistory(file)
        history.add(sample(1.0, 80, profile = "night\r1,99,0,1,0,,fake"))
        file.appendText("2,51,?,1,0,,broken\n")
        assertEquals(listOf(80), history.list(0).map { it.percent })
    }

    @Test
    fun `an overflowing charge counter is ignored before narrowing to int`() {
        assertNull(BatteryHistory.chargeMah((4_294_967_296L + 2500L) * 1000, 50))
    }
}
