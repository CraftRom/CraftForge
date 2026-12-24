package com.craftforge.app.util

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MeasurementsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun measurement(time: Long, vararg readings: Pair<Metric, Reading>) =
        Measurement(time, TweakProfiles.STOCK, 0, 31.5f, false, readings.toMap())

    @Test
    fun `difference within the spread is not an improvement`() {
        fun verdict(metric: Metric, before: Double, after: Double, spread: Double = 0.0) =
            compare(measurement(1, metric to Reading(before, spread)), measurement(2, metric to Reading(after, spread))).single().verdict
        assertEquals(Verdict.BETTER, verdict(Metric.CPU_ALL, 100.0, 110.0))
        assertEquals(Verdict.SAME, verdict(Metric.CPU_ALL, 100.0, 110.0, spread = 0.06))
        assertEquals(Verdict.SAME, verdict(Metric.CPU_ALL, 100.0, 102.0))
        assertEquals(Verdict.WORSE, verdict(Metric.WAKEUP, 100.0, 150.0))
        assertEquals(Verdict.BETTER, verdict(Metric.WAKEUP, 100.0, 50.0))
    }

    @Test
    fun `missing metrics are skipped`() {
        val cpu = measurement(1, Metric.CPU_ALL to Reading(1.0, 0.0))
        assertTrue(compare(cpu, measurement(2, Metric.MEMORY to Reading(1.0, 0.0))).isEmpty())
    }

    @Test
    fun `middle of the rounds is taken`() {
        val reading = Benchmark.summarize(listOf(90.0, 200.0, 100.0))
        assertEquals(100.0, reading.value, 0.0)
        assertEquals(0.55, reading.spread, 1e-9)
    }

    @Test
    fun `latest measurements are kept, a damaged file is not fatal`() {
        val file = tmp.newFile("m.json")
        file.writeText("{oops")
        val store = Measurements(file)
        assertTrue(store.list().isEmpty())
        val items = (1L..25L).map { measurement(it, Metric.STORAGE to Reading(it.toDouble(), 0.01)) }
        items.forEach(store::add)
        assertEquals(items.reversed().take(20), Measurements(file).list())
        store.clear()
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun `everything is measured and nothing is left behind`() = runBlocking {
        val progress = mutableListOf<Float>()
        val readings = Benchmark(tmp.root, stepMs = 20).run { progress += it }
        assertEquals(Metric.entries.toSet(), readings.keys)
        assertTrue(readings.filterKeys { it != Metric.WAKEUP }.values.all { it.value > 0 })
        assertEquals(progress.sorted(), progress)
        assertTrue(tmp.root.list().orEmpty().isEmpty())
    }
}
