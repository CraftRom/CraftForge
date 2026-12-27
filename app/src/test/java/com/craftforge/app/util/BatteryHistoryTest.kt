package com.craftforge.app.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val day = 24 * hour
    private var now = 10 * hour
    private fun history(file: File) = BatteryHistory(file) { now }
    private fun sample(hours: Double, percent: Int, screen: Boolean = true, profile: String = "stock", charging: Boolean = false, mah: Int? = null, start: Boolean = false) =
        BatterySample((hours * hour).toLong(), percent, charging, screen, profile, mah, start)

    @Test
    fun `samples survive a restart, damaged lines are skipped`() {
        val file = tmp.newFile("h.csv")
        val samples = listOf(sample(1.0, 80, profile = "profile:Гра, ніч", mah = 4000, start = true), sample(2.0, 79, screen = false, charging = true))
        samples.forEach(history(file)::add)
        file.appendText("7200000,7")
        assertEquals(samples, history(file).list(0))
        assertEquals(samples.drop(1), history(file).list(hour + 1))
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
        now = fresh.timeMs
        history(file).add(fresh)
        assertEquals(listOf(fresh), history(file).list(0))
    }

    @Test
    fun `an oversized file keeps the latest half`() {
        val file = tmp.newFile("big.csv")
        val history = history(file)
        val name = "profile:" + "ї".repeat(TweakProfiles.MAX_NAME)
        val line = tmp.newFile("line.csv").also { history(it).add(sample(1.0, 50, profile = name)) }.readText().substringAfter(',')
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
        val history = history(file)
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
        val history = history(file)
        history.add(sample(1.0, 80, profile = "night\r1,99,0,1,0,,fake"))
        file.appendText("2,51,?,1,0,,broken\n")
        assertEquals(listOf(80), history.list(0).map { it.percent })
    }

    @Test
    fun `an overflowing charge counter is ignored before narrowing to int`() {
        assertNull(BatteryHistory.chargeMah((4_294_967_296L + 2500L) * 1000, 50))
    }

    @Test
    fun `a small file does not keep samples longer than a week`() {
        val file = tmp.newFile("week.csv")
        now = 20 * day
        file.writeText("${now - 8 * day},60,0,1,0,,stock\n${now - 6 * day},50,0,1,0,,stock\n")
        assertEquals(listOf(50), history(file).list(0).map { it.percent })
        assertEquals(1, file.readLines().size)
        now += 2 * day
        val fresh = BatterySample(now, 40, false, true, "stock")
        history(file).add(fresh)
        assertEquals(listOf(fresh), history(file).list(0))
        assertEquals(1, file.readLines().size)
    }

    @Test
    fun `the file is cleaned at most once an hour`() {
        val file = tmp.newFile("rare.csv")
        now = 20 * day
        file.writeText("${now - BatteryHistory.KEEP_MS},60,0,1,0,,stock\n${now - day},50,0,1,0,,stock\n")
        val history = history(file)
        history.list(0)
        now += BatteryHistory.PRUNE_MS - 1
        history.list(0)
        assertEquals(2, file.readLines().size)
        now += 1
        history.list(0)
        assertEquals(1, file.readLines().size)
    }

    @Test
    fun `cleaning does not hide an interrupted write`() {
        val file = tmp.newFile("tail.csv")
        now = 20 * day
        file.writeText("${now - 8 * day},90,0,1,0,,stock\n${now - 2 * hour},80,0,1,0,,stock\n${now - hour},7")
        val history = history(file)
        assertEquals(listOf(80), history.list(0).map { it.percent })
        history.add(BatterySample(now, 70, false, true, "stock"))
        assertTrue(history.list(0).last().isStart)
        assertTrue(BatteryHistory.drain(history.list(0)).isEmpty())
    }

    @Test
    fun `clearing leaves nothing on the disk`() {
        val file = tmp.newFile("clear.csv")
        val history = history(file)
        history.add(sample(1.0, 80))
        history.clear()
        assertFalse(file.exists())
        assertTrue(history.period(day, true).samples.isEmpty())
        assertNull(history.period(day, true).current)
    }

    private fun period(samples: List<BatterySample>, now: Double, isRecording: Boolean = true) =
        BatteryHistory.period(samples, (now * hour).toLong() - day, (now * hour).toLong(), isRecording)

    @Test
    fun `a sample before the window describes its beginning`() {
        // Ніч без жодного запису: від 0:00 до 8:00, а межа доби припадає на 2:00.
        val period = period(listOf(sample(0.0, 88, screen = false), sample(8.0, 80, screen = false)), now = 26.0, isRecording = false)
        assertEquals(listOf(2 * hour to 86, 8 * hour to 80), period.samples.map { it.timeMs to it.percent })
        assertEquals(2 * hour, period.from)
        val drain = period.drain.single().screenOff
        assertEquals(6 * hour, drain.timeMs)
        assertEquals(1.0, drain.perHour!!, 1e-9)
    }

    @Test
    fun `nothing is assumed before the first sample after a gap`() {
        val period = period(listOf(sample(0.0, 88), sample(8.0, 80, start = true), sample(9.0, 75)), now = 26.0, isRecording = false)
        assertEquals(listOf(80, 75), period.samples.map { it.percent })
        assertEquals(hour, period.drain.single().screenOn.timeMs)
        assertTrue(period(listOf(sample(0.0, 88)), now = 26.0, isRecording = false).samples.isEmpty())
    }

    @Test
    fun `the unfinished interval is shown but not counted as zero drain`() {
        val samples = listOf(sample(0.0, 90, screen = false), sample(1.0, 88, screen = false))
        val period = period(samples, now = 6.0)
        assertEquals(6 * hour, period.samples.last().timeMs)
        assertEquals(2.0, period.drain.single().screenOff.perHour!!, 1e-9)
        assertEquals(hour, period.drain.single().screenOff.timeMs)
        assertEquals(CurrentState(isCharging = false, isScreenOn = false, timeMs = 6 * hour, pendingMs = 5 * hour), period.current)
        val stopped = period(samples, now = 6.0, isRecording = false)
        assertNull(stopped.current)
        assertEquals(hour, stopped.samples.last().timeMs)
    }

    @Test
    fun `a quiet day without new samples still has a chart`() {
        val period = period(listOf(sample(0.0, 90)), now = 30.0)
        assertEquals(listOf(6 * hour, 30 * hour), period.samples.map { it.timeMs })
        assertTrue(period.drain.isEmpty())
        assertEquals(30 * hour, period.current!!.pendingMs)
    }

    @Test
    fun `the current state starts at its own change or at the service restart`() {
        val samples = listOf(sample(0.0, 90), sample(1.0, 89, screen = false), sample(2.0, 88, screen = false, start = true), sample(3.0, 87, screen = false))
        assertEquals(2 * hour, period(samples, now = 4.0).current!!.timeMs)
        assertEquals(3 * hour, period(samples.map { it.copy(isStart = false) }, now = 4.0).current!!.timeMs)
    }

    @Test
    fun `half an hour is enough and 29 minutes is not`() {
        fun rate(minutes: Int) = BatteryHistory.drain(listOf(sample(0.0, 90), sample(minutes / 60.0, 89))).single().screenOn.perHour
        assertNull(rate(29))
        assertEquals(2.0, rate(30)!!, 1e-9)
    }

    @Test
    fun `profile switched while charging adds no drain`() {
        val drain = BatteryHistory.drain(listOf(
            sample(0.0, 50, charging = true), sample(1.0, 70, charging = true, profile = "economy"), sample(2.0, 80, profile = "economy"), sample(3.0, 76, profile = "economy")
        ))
        assertEquals("economy", drain.single().profile)
        assertEquals(4.0, drain.single().screenOn.perHour!!, 1e-9)
        assertEquals(hour, drain.single().screenOn.timeMs)
    }

    @Test
    fun `clock moved back does not join unrelated samples`() {
        val history = history(tmp.newFile("clock.csv"))
        // О 5:00 годинник перевели на 1:30.
        listOf(sample(1.0, 90), sample(5.0, 70), sample(1.5, 69), sample(2.5, 67)).forEach(history::add)
        val samples = history.list(0)
        assertEquals(listOf(90, 69, 67, 70), samples.map { it.percent })
        assertEquals(listOf(false, true, false, true), samples.map { it.isStart })
        assertEquals(2.0, BatteryHistory.drain(samples).single().screenOn.perHour!!, 1e-9)
    }

    @Test
    fun `an unchanged history is read once and a change is seen at once`() {
        val file = tmp.newFile("cache.csv")
        val history = history(file)
        now = 30 * hour
        listOf(sample(1.0, 95), sample(2.0, 90), sample(8.0, 80)).forEach(history::add)
        val first = history.period(day, true)
        file.writeText("")
        now += hour
        val next = history.period(day, true)
        assertEquals(now, next.samples.last().timeMs)
        assertEquals(first.samples.filter { it.timeMs in 8 * hour until 30 * hour }, next.samples.filter { it.timeMs in 8 * hour until now })
        assertEquals(BatteryHistory.period(listOf(sample(2.0, 90), sample(8.0, 80)), now - day, now, true), next)
        // Ширший проміжок із прочитаного за добу не скласти.
        assertTrue(history.period(7 * day, true).samples.isEmpty())

        history.add(sample(31.0, 70))
        assertEquals(70, history.period(day, true).samples.last().percent)
        history.clear()
        assertTrue(history.period(day, true).samples.isEmpty())
    }

    @Test
    fun `expired records leave the file even when the history is already read`() {
        val file = tmp.newFile("expire.csv")
        val history = history(file)
        history.add(sample(1.0, 95))
        history.period(day, false)
        now += 8 * day
        history.period(day, false)
        assertEquals(0L, file.length())
    }
}
