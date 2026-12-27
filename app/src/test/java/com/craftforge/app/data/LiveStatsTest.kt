package com.craftforge.app.data

import com.craftforge.app.ui.components.fittedRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStatsTest {

    @Test
    fun flatFullHistoryNeedsNoAnimationUntilAReadingChanges() {
        val flat = LiveSeries(List(LiveSeries.CAPACITY) { 2016f })
        assertTrue(!flat.hasMotion)
        assertTrue(flat.next(800f).hasMotion)
        assertTrue(!LiveSeries().next(800f).hasMotion)
    }

    @Test
    fun `home readings update gauges without inventing cpu or gpu samples`() {
        val old = LiveStats(cores = listOf(CoreLoad(800, 1600, LiveSeries())), gpuLoad = LiveSeries().next(42f))
        val current = old.nextSummary(512, 2048, 100L to 70L, 65, true, 0f, 40f)
        assertEquals(25, current.ramPercent)
        assertEquals(30, current.storagePercent)
        assertEquals(65, current.batteryPercent)
        assertTrue(current.isCharging)
        assertEquals(0f, current.batteryTemperature.last)
        assertEquals(40f, current.cpuTemperature.last)
        assertTrue(old.cores === current.cores)
        assertTrue(old.gpuLoad === current.gpuLoad)
    }

    @Test
    fun `history keeps the latest samples and counts equal ones`() {
        var series = LiveSeries()
        repeat(LiveSeries.CAPACITY + 5) { series = series.next(it.toFloat()) }
        assertEquals(LiveSeries.CAPACITY, series.points.size)
        assertEquals(64f, series.last)
        assertEquals(series.tick + 1, series.next(64f).tick)
        assertTrue(series === series.next(null))
        assertNull(LiveSeries().last)
    }

    @Test
    fun `scale holds every point and stays put on small changes`() {
        assertEquals(35f..45f, fittedRange(listOf(36.1f, 37.4f)))
        assertEquals(fittedRange(listOf(36.1f, 37.4f)), fittedRange(listOf(36.4f, 37.9f)))
        assertEquals(-5f..5f, fittedRange(listOf(-2f)))
        assertEquals(0f..20f, fittedRange(listOf(17f), startAtZero = true))
    }

    @Test
    fun `shares survive missing totals`() {
        assertEquals(0, LiveStats().ramPercent)
        assertEquals(75, LiveStats(storageFreeBytes = 25, storageTotalBytes = 100).storagePercent)
    }

    @Test
    fun `a chart starts again after a pause and keeps the animation counter`() {
        val series = LiveSeries().next(10f, 1_000).next(20f, 2_000)
        assertEquals(listOf(10f, 20f, 30f), series.next(30f, 2_000 + LiveSeries.MAX_GAP_MS).points)
        val resumed = series.next(30f, 2_001 + LiveSeries.MAX_GAP_MS)
        assertEquals(listOf(30f), resumed.points)
        assertEquals(series.tick + 1, resumed.tick)
        // Один пропуск не прибирає значення, а довге мовчання — так: воно вже не поточне.
        assertEquals(20f, series.next(null, 9_000).last)
        val silent = series.next(null, 2_001 + LiveSeries.MAX_GAP_MS)
        assertEquals(null, silent.last)
        assertEquals(series.tick, silent.tick)
        // Датчик, який не відповідав, теж залишає перерву.
        assertEquals(listOf(5f), series.next(null, 9_000).next(5f, 20_000).points)
    }
}
