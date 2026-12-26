package com.craftforge.app.util

import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecommendationsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs by lazy { TweakPrefs.open(RuntimeEnvironment.getApplication()) }
    private val advisor by lazy { Recommendations(tmp.root.path) { cores } }

    /** Redmi 8: ощадні ядра мають більші номери. */
    private val cores = listOf("4-7", "0-7")

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun redmi8() {
        node("sys/devices/system/cpu/online", "0-7")
        node("proc/swaps", "Filename Type Size Used Priority\n/dev/block/zram0 partition 2097148 0 -2")
        node("proc/sys/vm/watermark_scale_factor", "1")
        node("proc/sys/vm/dirty_ratio", "99")
        node("proc/sys/vm/dirty_background_ratio", "50")
        node("proc/sys/vm/dirty_expire_centisecs", "60000")
        node("proc/sys/vm/dirty_writeback_centisecs", "60000")
        node("proc/sys/vm/page-cluster", "0")
        node("proc/sys/kernel/sched_boost", "1")
        node("dev/cpuset/background/cpus", "0-7")
        node("dev/cpuset/system-background/cpus", "0-7")
        prefs.edit { putString("saved_sched_boost", "1") }
    }

    private fun find() = advisor.find(prefs, cores)

    @Test
    fun `values of the Redmi 8 are corrected and then nothing is left`() {
        redmi8()
        val found = find()
        assertEquals(
            mapOf(
                Advice.WATERMARK to "10", Advice.DIRTY_RATIO to "20", Advice.DIRTY_BACKGROUND to "10", Advice.DIRTY_EXPIRE to "3000",
                Advice.DIRTY_WRITEBACK to "500", Advice.SCHED_BOOST to "0", Advice.BACKGROUND_CORES to "4-7", Advice.SYSTEM_CORES to "4-7"
            ),
            found.associate { it.advice to it.value }
        )

        runBlocking { found.forEach { assertTrue(advisor.apply(prefs, it).ok) } }

        assertEquals("20", File(tmp.root, "proc/sys/vm/dirty_ratio").readText().trim())
        assertEquals("0", File(tmp.root, "proc/sys/kernel/sched_boost").readText().trim())
        assertEquals("4-7", prefs.getString("saved_cpuset_bg", null))
        assertFalse("Прискоренням знову керує система", prefs.contains("saved_sched_boost"))
        assertEquals(emptyList<Recommendation>(), find())
    }

    @Test
    fun `boost turned on by the system for a moment is not our business`() {
        node("proc/sys/kernel/sched_boost", "1")
        assertEquals(emptyList<Recommendation>(), find())
    }

    @Test
    fun `values that the user could choose in the app are left alone`() {
        fun better(advice: Advice, value: String) = Recommendations.better(advice, value, cores, hasZram = true)
        listOf("10", "50", "200").forEach { assertNull(better(Advice.WATERMARK, it)) }
        listOf("5", "30").forEach { assertNull(better(Advice.DIRTY_RATIO, it)) }
        assertNull(better(Advice.DIRTY_BACKGROUND, "15"))
        assertNull(better(Advice.DIRTY_EXPIRE, "6000"))
        assertNull(better(Advice.DIRTY_WRITEBACK, "3000"))
        assertNull(better(Advice.BACKGROUND_CORES, "4-7"))
        // 0 означає, що межу задано в байтах або запис вимкнено навмисно.
        assertNull(better(Advice.DIRTY_RATIO, "0"))
    }

    @Test
    fun `advice needs its reason on this very phone`() {
        assertNull(Recommendations.better(Advice.PAGE_CLUSTER, "3", cores, hasZram = false))
        assertEquals("0", Recommendations.better(Advice.PAGE_CLUSTER, "3", cores, hasZram = true))
        assertNull(Recommendations.better(Advice.BACKGROUND_CORES, "0-7", listOf("0-7"), hasZram = true))
        assertNull(Recommendations.better(Advice.BACKGROUND_CORES, "0-7", emptyList(), hasZram = true))
    }

    @Test
    fun `refused value is not saved`() = runBlocking {
        val result = advisor.apply(prefs, Recommendation(Advice.DIRTY_RATIO, "99", "20"))
        assertFalse(result.ok)
        assertFalse(prefs.contains("saved_dirty_ratio"))
    }

    @Test
    fun `stale advice cannot replace a newer user choice`() = runBlocking {
        val ratio = node("proc/sys/vm/dirty_ratio", "99")
        val item = find().single()
        ratio.writeText("25")
        assertEquals(Recommendations.STALE, advisor.apply(prefs, item).err)
        assertEquals("25", ratio.readText())
        assertFalse(prefs.contains(item.advice.key))
    }

    @Test
    fun `page cluster requires exclusively active zram swap even at apply time`() = runBlocking {
        node("proc/sys/vm/page-cluster", "3")
        val swaps = node("proc/swaps", "Filename Type Size Used Priority\n/dev/zram0 partition 100 0 1")
        val item = find().single()
        swaps.appendText("\n/data/zram-swapfile file 200 0 0")
        assertTrue(find().isEmpty())
        assertEquals(Recommendations.STALE, advisor.apply(prefs, item).err)
        assertFalse(prefs.contains(item.advice.key))
    }

    @Test
    fun `do not move all background tasks to offline cores`() = runBlocking {
        node("dev/cpuset/background/cpus", "0-7")
        assertTrue(find().isEmpty())
        val online = node("sys/devices/system/cpu/online", "0-7")
        val item = find().single()
        online.writeText("0-3")
        assertTrue(find().isEmpty())
        assertEquals(Recommendations.STALE, advisor.apply(prefs, item).err)
    }

    @Test
    fun `missing speed or equal performance does not imply efficiency`() {
        val clusters = listOf(listOf(0, 1), listOf(2, 3))
        assertEquals(listOf("0-3"), coreSets(clusters, listOf(0, 1024)))
        assertEquals(listOf("0-3"), coreSets(clusters, listOf(512, 512)))
        assertTrue(coreSets(clusters, listOf(1024)).isEmpty())
        assertEquals(listOf("0-3", "0-5"), coreSets(clusters + listOf(listOf(4, 5)), listOf(512, 512, 1024)))
        assertTrue(NodeValues.parseCpuList("0-2147483647").isEmpty())
        assertTrue(NodeValues.parseCpuList("0-3,bad").isEmpty())
        assertEquals(listOf(300L, 600L), CpuTopology.parseFrequencyTable("600\t300\n600 0 -1"))
    }

    @Test
    fun `an unavailable cluster prevents global governor changes`() = runBlocking {
        val gov = node("policy0/scaling_governor", "schedutil")
        val options = node("policy0/scaling_available_governors", "schedutil\tperformance\n")
        val first = CpuCluster(0, gov.parent!!, listOf(CpuCore(0, null)), null, null, gov.path, options.path, null)
        val second = first.copy(id = 4, govPath = null)
        assertEquals(listOf("schedutil", "performance"), CpuTopology.readClusterAvailableGovernors(first))
        assertFalse(KernelControlEngine.setAllClustersGovernor(listOf(first, second), "performance").single().ok)
        assertEquals("schedutil", gov.readText())
    }

    @Test
    fun `CPU refuses an unreadable minimum without changing the maximum`() = runBlocking {
        val min = node("policy0/scaling_min_freq", "unavailable")
        val max = node("policy0/scaling_max_freq", "1800000")
        val cluster = CpuCluster(0, min.parent!!, listOf(CpuCore(0, null)), min.path, max.path, null, null, null)
        val result = KernelControlEngine.setClusterFreqSafe(cluster, prefs, newMaxKHz = 900000)
        assertFalse(result.single().ok)
        assertEquals("1800000", max.readText())
    }
}
