package com.craftforge.app.util

import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Формат вузлів з ядра Helio G95 (`ppm_v3`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PpmLimitsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val table = listOf(774_000L, 1_500_000L, 2_050_000L)
    private lateinit var ppmMax: File
    private lateinit var ppmMin: File

    private fun node(path: String, value: String) =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(value) }

    private fun policy(id: Int, min: Long, max: Long) = "sys/devices/system/cpu/cpufreq/policy$id".let {
        node("$it/cpuinfo_min_freq", "$min")
        node("$it/cpuinfo_max_freq", "$max")
        node("$it/scaling_min_freq", "$min") to node("$it/scaling_max_freq", "$max")
    }

    @Before
    fun setUp() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder())))
        ppmMax = node("proc/ppm/policy/hard_userlimit_max_cpu_freq", "")
        ppmMin = node("proc/ppm/policy/hard_userlimit_min_cpu_freq", "")
        node("proc/ppm/dump_cluster_0_dvfs_table", "2000000 1500000 500000 \n")
        node("proc/ppm/dump_cluster_1_dvfs_table", "2050000 1500000 774000 \n")
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun limit(nodes: Pair<File, File>, isMax: Boolean, value: Long) =
        RootManager.writeFrequency(FreqWrite(isMax, value), nodes.first.path, nodes.second.path, table)

    @Test
    fun `limit goes to ppm and to cpufreq and is lifted by the edge of the table`() {
        policy(0, 500_000, 2_000_000)
        val big = policy(6, 774_000, 2_050_000)
        assertTrue(limit(big, isMax = true, 1_500_000).ok)
        assertEquals("1 1500000", ppmMax.readText())
        assertEquals("1500000", big.second.readText())
        assertTrue(limit(big, isMax = false, 1_500_000).ok)
        assertEquals("1 1500000", ppmMin.readText())

        // Так само повертаються початкові значення.
        assertTrue(restoreNodes(listOf(big.first.path to "774000", big.second.path to "2050000")).isEmpty())
        assertEquals("1 -1" to "1 -1", ppmMin.readText() to ppmMax.readText())
    }

    @Test
    fun `ppm is left alone while the cluster is not known for sure`() {
        val big = policy(6, 774_000, 2_050_000)
        assertTrue(limit(big, isMax = true, 1_500_000).ok)
        policy(0, 500_000, 1_800_000)
        val changed = policy(7, 774_000, 2_050_000)
        assertTrue(limit(changed, isMax = true, 1_500_000).ok)
        assertEquals("", ppmMax.readText())
        assertEquals("1500000", changed.second.readText())
    }

    @Test
    fun `failed plan returns the limit of ppm too`() {
        policy(0, 500_000, 2_000_000)
        val (min, max) = policy(6, 774_000, 2_050_000)
        // Нижньої межі ядро не приймає й лишає попередню.
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder(), "printf() { if [ \"\$2\" = 1400000 ]; then builtin printf 774000; else builtin printf \"\$@\"; fi; }; export -f printf")))
        val plan = listOf(FreqWrite(true, 1_500_000), FreqWrite(false, 1_400_000))
        val results = RootManager.writeFrequencyPlan(plan, min.path, max.path, table, 774_000, 2_050_000)
        assertEquals(listOf(true, false), results.map { it.ok })
        assertEquals("1 -1" to "1 -1", ppmMin.readText() to ppmMax.readText())
        assertEquals("2050000", max.readText())
    }
}
