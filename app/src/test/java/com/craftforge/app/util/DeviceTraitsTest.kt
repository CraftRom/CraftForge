package com.craftforge.app.util

import java.io.File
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

@RunWith(RobolectricTestRunner::class)
class DeviceTraitsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zram = "sys/block/zram0"

    @Before
    fun setUp() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        node("proc/meminfo", "MemTotal:        2893716 kB\nMemFree: 1 kB")
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    private fun zram() {
        node("proc/swaps", "Filename Type Size Used Priority\n/dev/block/zram0 partition 1572860 0 -2")
        node("$zram/comp_algorithm", "lzo lz4 [zstd]")
        node("$zram/disksize", "1610612736")
    }

    private fun detect(isManaged: Boolean = false, original: (String) -> String? = { null }) =
        DeviceTraits.detect(tmp.root.path, "4.19.325", { isManaged }, original)

    @Test
    fun `memory is rounded to what is written on the box`() {
        fun gb(kb: Long) = DeviceTraits(kb).ramGb
        assertEquals(3, detect()!!.ramGb)
        assertEquals(listOf(2, 2, 4, 6, 8, 12, 16, 16), listOf(980_000L, 1_880_000L, 3_750_000L, 5_620_000L, 7_500_000L, 11_300_000L, 15_600_000L, 23_000_000L).map(::gb))
    }

    @Test
    fun `nothing is known without the amount of memory`() {
        File(tmp.root, "proc/meminfo").delete()
        assertNull(detect())
    }

    @Test
    fun `phone without zram has neither its traits nor a fast swap`() {
        val traits = detect()!!
        assertNull(traits.zram)
        assertFalse(traits.onlyZram)
    }

    @Test
    fun `zram managed by the system or written to the disk is left alone`() {
        zram()
        assertEquals(ZramTraits("zstd", listOf("lzo", "lz4", "zstd"), 1610612736), detect()!!.zram)
        assertTrue(detect()!!.onlyZram)
        assertTrue(detect(isManaged = true)!!.zram!!.isLocked)
        RootManager.clearNodeCaches()
        node("$zram/backing_dev", "none")
        assertFalse(detect()!!.zram!!.isLocked)
        node("$zram/backing_dev", "/dev/block/loop5")
        assertTrue(detect()!!.zram!!.isLocked)
    }

    @Test
    fun `hardware compressor of tensor is recognized`() {
        zram()
        node("$zram/comp_algorithm", "lz4 zstd [lz77eh]")
        assertTrue(detect()!!.zram!!.isHardware)
    }

    /** Після схеми вузол уже показує наше значення, а рахувати треба від заводського. */
    @Test
    fun `factory number of parked cores is remembered`() {
        for ((id, cores) in listOf(0 to "0-3", 4 to "4-7")) {
            node("sys/devices/system/cpu/cpufreq/policy$id/related_cpus", cores)
            node("sys/devices/system/cpu/cpufreq/policy$id/cpuinfo_max_freq", "${1_800_000 + id * 100_000}")
        }
        node("sys/devices/system/cpu/cpu4/core_ctl/min_cpus", "4")
        assertEquals(4, detect()!!.parkedCores)
        assertEquals(2, detect { path -> "2".takeIf { path.endsWith("cpu4/core_ctl/min_cpus") } }!!.parkedCores)
    }

    @Test
    fun `android manages zram only when its daemon is enabled`() {
        fun isManaging(vararg props: Pair<String, String>) = Mmd.isManaging { props.toMap()[it].orEmpty() }
        assertTrue(isManaging("mmd.zram.enabled" to "true"))
        assertFalse(isManaging())
        assertFalse(isManaging("mmd.zram.enabled" to "true", "mmd.enabled_aconfig" to "false"))
    }
}
