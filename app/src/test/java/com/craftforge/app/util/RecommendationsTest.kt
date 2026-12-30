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
    fun `memory limits are corrected only when they hurt`() {
        val gib = 1L shl 30
        val total = 8L * 1024 * 1024
        assertEquals("32768", Recommendations.betterReserve(total / 32 + 1, total))
        assertNull(Recommendations.betterReserve(total / 32, total))
        assertNull(Recommendations.betterReserve(11_000, total))
        assertEquals("65536", Recommendations.betterReserve(1_000_000, 2 * total))
        fun limit(limit: Long, used: Long) = Recommendations.betterZramLimit(limit, used, size = 4 * gib)
        assertNull(limit(0, 3 * gib))
        assertNull(limit(gib, gib / 2))
        assertEquals("0", limit(gib / 2, 0))
        assertEquals("0", limit(2 * gib, 2 * gib - 1))
    }

    @Test
    fun `new advice reads the kernel and is saved under the same key as its own screen`() {
        node("proc/meminfo", "MemTotal:        8388608 kB\nMemFree: 1 kB")
        val reserve = node("proc/sys/vm/min_free_kbytes", "524288")
        // Тут повна частка — 1024, а не 100.
        val top = node("dev/cpuctl/top-app/cpu.uclamp.min", "1024")
        node("dev/cpuctl/top-app/cpu.uclamp.max", "1024")
        node("dev/cpuctl/foreground/cpu.uclamp.min", "50.00")
        node("dev/cpuctl/foreground/cpu.uclamp.max", "max")
        node("proc/swaps", "Filename Type Size Used Priority\n/dev/block/zram0 partition 4194300 0 -2")
        node("sys/block/zram0/disksize", "4294967296")
        val limit = node("sys/block/zram0/mem_limit", "268435456")
        val found = find()
        assertEquals(
            listOf(
                Recommendation(Advice.MIN_FREE, "524288", "32768"), Recommendation(Advice.TOP_MIN, "100", "20")
            ),
            found
        )
        // Без mm_stat не знаємо, скільки зайнято, тож межі не чіпаємо; з ним ядро показує її там само.
        node("sys/block/zram0/mm_stat", "0 0 0 268435456 0 0 0")
        val zram = find().single { it.advice == Advice.ZRAM_LIMIT }
        assertEquals("0", zram.value)

        runBlocking { found.forEach { assertTrue(it.toString(), advisor.apply(prefs, it).ok) } }
        assertEquals("32768", reserve.readText().trim())
        assertEquals("205", top.readText().trim())
        assertEquals("20", prefs.getString("saved_uclamp_top_min", null))
        assertEquals(setOf("saved_probe_min_free_kbytes", "saved_probe_mem_limit"), kernelOptions.map { it.key }.filter { key -> key == Advice.MIN_FREE.key || key == Advice.ZRAM_LIMIT.key }.toSet())
        assertEquals("268435456", limit.readText())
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
