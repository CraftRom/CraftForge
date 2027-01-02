package com.craftforge.app.util

import androidx.core.content.edit
import com.craftforge.app.util.SchemeGoal.BALANCED
import com.craftforge.app.util.SchemeGoal.LONG
import com.craftforge.app.util.SchemeGoal.SMOOTH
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
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SchemesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs by lazy { TweakPrefs.open(RuntimeEnvironment.getApplication()) }
    private val schemes by lazy { Schemes(tmp.root.path) }

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    // --- розрахунок ---

    private val all = listOf("lzo", "lzo-rle", "lz4", "zstd")

    private fun phone(
        gb: Int, kernel: String = "5.10.0", algorithms: List<String> = all, disk: String? = "UFS",
        zram: ZramTraits? = ZramTraits("lz4", algorithms, 1L shl 31), clusters: List<CpuPolicy> = emptyList()
    ) = DeviceTraits(gb * 1_048_576L * 94 / 100, kernel, disk, zram, zram != null, clusters)

    private fun zramOf(traits: DeviceTraits): List<String> = SchemeGoal.entries.map { goal ->
        val scheme = Schemes.memory(traits, goal)
        "${scheme["saved_zram_comp"]} ${scheme["saved_zram_size"]!!.toLong() / 1073741824.0} ${scheme["saved_watermark_scale"]}"
    }

    @Test
    fun `zram fits every amount of memory`() {
        val small = listOf("lz4 1.5 100", "zstd 1.5 50", "zstd 2.0 50")
        val expected = mapOf(
            2 to small, 3 to small,
            4 to listOf("lz4 2.0 100", "zstd 2.0 50", "zstd 3.0 50"),
            6 to listOf("lz4 3.0 100", "lzo-rle 3.0 50", "zstd 4.0 50"),
            8 to listOf("lz4 4.0 100", "lzo-rle 4.0 50", "zstd 6.0 50"),
            12 to listOf("lz4 4.0 100", "lzo-rle 4.0 50", "zstd 6.0 50"),
            16 to listOf("lz4 4.0 50", "lzo-rle 4.0 50", "zstd 8.0 50")
        )
        for ((gb, schemes) in expected) assertEquals("$gb GB", schemes, zramOf(phone(gb)))
        // Понад півтора обсягу пам'яті не виділяємо й тут.
        assertEquals(listOf("lz4 1.0 100", "zstd 1.0 50", "zstd 1.0 50"), zramOf(phone(1)))
    }

    @Test
    fun `missing algorithm is replaced by the one every kernel has`() {
        assertEquals(listOf("lz4", "lz4", "zstd"), zramOf(phone(8, algorithms = listOf("lzo", "lz4", "zstd"))).map { it.substringBefore(' ') })
        assertEquals(listOf("lz4", "lz4", "lz4"), zramOf(phone(3, algorithms = listOf("lzo", "lz4"))).map { it.substringBefore(' ') })
        assertFalse("saved_zram_comp" in Schemes.memory(phone(3, algorithms = listOf("lzo")), SMOOTH))
    }

    @Test
    fun `swappiness respects the limit of the kernel`() {
        fun values(kernel: String?) = SchemeGoal.entries.map { Schemes.memory(phone(8).copy(kernel = kernel), it)["saved_swappiness"] }
        for (old in listOf("4.9.337", "4.14.1", "4.19.325", "5.4.0", null)) assertEquals(listOf("100", "100", "100"), values(old))
        for (new in listOf("5.10.1", "5.15.0", "6.1.0", "6.6.0", "6.12.0")) assertEquals(listOf("150", "100", "150"), values(new))
    }

    @Test
    fun `zram of the system stays as it is, the rest still fits`() {
        val zram = ZramTraits("lz4", all, 1L shl 31, dedup = false, secondary = "", isLocked = true)
        val scheme = Schemes.memory(phone(8, zram = zram), BALANCED)
        assertTrue(scheme.keys.none { it in TweakApplier.ZRAM_KEYS })
        assertEquals("100", scheme["saved_swappiness"])
        val tensor = Schemes.memory(phone(8, zram = ZramTraits("lz77eh", all + "lz77eh", 1L shl 31, isHardware = true)), LONG)
        assertFalse("saved_zram_comp" in tensor)
        assertEquals("${6L shl 30}", tensor["saved_zram_size"])
    }

    @Test
    fun `phone with a swap file on the disk keeps its read-ahead of swap`() {
        assertFalse("saved_page_cluster" in Schemes.memory(phone(8).copy(onlyZram = false), BALANCED))
        assertFalse("saved_swappiness" in Schemes.memory(phone(8, zram = null), BALANCED))
    }

    @Test
    fun `recompression and merging of duplicates are used only where they help`() {
        fun values(gb: Int, key: String) = SchemeGoal.entries.map {
            Schemes.memory(phone(gb, zram = ZramTraits("lz4", all, 1L shl 31, dedup = true, secondary = "")), it)[key]
        }
        assertEquals(listOf(null, "zstd", null), values(8, "saved_zram_recomp"))
        // Тут уже основний алгоритм — zstd.
        assertEquals(listOf(null, null, null), values(4, "saved_zram_recomp"))
        assertEquals(listOf("0", "1", "1"), values(8, "saved_zram_dedup"))
        assertFalse("saved_zram_dedup" in Schemes.memory(phone(8), BALANCED))
    }

    @Test
    fun `slow storage flushes sooner and small memory reads less ahead`() {
        fun values(traits: DeviceTraits) = Schemes.memory(traits, BALANCED).let { listOf(it["saved_dirty_ratio"], it["saved_dirty_bg_ratio"], it["saved_readahead"]) }
        assertEquals(listOf("10", "5", "128"), values(phone(3, disk = "eMMC")))
        assertEquals(listOf("10", "5", "512"), values(phone(4, disk = "eMMC")))
        assertEquals(listOf("20", "10", "512"), values(phone(8)))
        assertEquals(listOf(null, null, null), values(phone(8, disk = null)))
    }

    @Test
    fun `background apps are pushed out only when memory is scarce`() {
        fun values(gb: Int) = SchemeGoal.entries.map { Schemes.memory(phone(gb), it)["saved_probe_enable_process_reclaim"] }
        assertEquals(listOf(null, null, "1"), values(4))
        assertEquals(listOf(null, null, null), values(6))
    }

    private fun cluster(id: Int, size: Int, speed: Long) = CpuPolicy(id, (id until id + size).toList(), speed, listOf(speed * 300, speed * 650, speed * 700, speed * 1000))

    private val topologies = mapOf(
        "4+4" to listOf(cluster(0, 4, 400), cluster(4, 4, 1024)),
        "6+2" to listOf(cluster(0, 6, 400), cluster(6, 2, 1024)),
        "4+3+1" to listOf(cluster(0, 4, 300), cluster(4, 3, 800), cluster(7, 1, 1024)),
        "3+4+1" to listOf(cluster(0, 3, 300), cluster(3, 4, 800), cluster(7, 1, 1024)),
        "2+3+3" to listOf(cluster(0, 2, 300), cluster(2, 3, 800), cluster(5, 3, 1024))
    )

    private fun cpu(clusters: List<CpuPolicy>, goal: SchemeGoal) =
        Schemes.cpu(phone(8, clusters = clusters).copy(parkedCores = 2, boostFormat = "0:0 1:0"), goal)

    @Test
    fun `background goes to the efficient cores of every chip`() {
        val expected = mapOf("4+4" to "0-3", "6+2" to "0-5", "4+3+1" to "0-3", "3+4+1" to "0-2", "2+3+3" to "0-1")
        for ((name, clusters) in topologies) for (goal in SchemeGoal.entries) {
            val scheme = cpu(clusters, goal)
            assertEquals(name, expected[name], scheme["saved_cpuset_bg"])
            assertEquals(name, expected[name], scheme["saved_cpuset_restricted"])
        }
    }

    @Test
    fun `fast cores stay awake for smoothness and sleep to save battery`() {
        val expected = mapOf("4+4" to 4, "6+2" to 2, "4+3+1" to 3, "3+4+1" to 4, "2+3+3" to 3)
        for ((name, clusters) in topologies) {
            assertEquals(name, listOf("${expected[name]}", null, "1"), SchemeGoal.entries.map { cpu(clusters, it)["saved_probe_core_ctl_min_cpus"] })
        }
        assertFalse("saved_probe_core_ctl_min_cpus" in Schemes.cpu(phone(8, clusters = topologies.getValue("4+4")), SMOOTH))
    }

    @Test
    fun `only the saving scheme limits fast cores`() {
        for ((name, clusters) in topologies) {
            assertTrue(name, listOf(SMOOTH, BALANCED).all { goal -> cpu(clusters, goal).filterKeys { it.endsWith("_max_khz") }.values.all { it == null } })
            val caps = cpu(clusters, LONG).filterKeys { it.endsWith("_max_khz") }
            assertNull(name, caps["cluster_0_max_khz"])
            assertEquals(name, clusters.drop(1).map { "${it.speed * 700}" }, clusters.drop(1).map { caps["cluster_${it.id}_max_khz"] })
        }
    }

    @Test
    fun `governor is always the one of the vendor`() {
        for (clusters in topologies.values) for (goal in SchemeGoal.entries) {
            val governors = cpu(clusters, goal).filterKeys { it.endsWith("_gov") }
            assertEquals(clusters.size, governors.size)
            assertTrue(governors.values.all { it == null })
        }
    }

    @Test
    fun `timing differs between goals`() {
        val clusters = topologies.getValue("4+4")
        fun values(key: String) = SchemeGoal.entries.map { cpu(clusters, it)[key] }
        assertEquals(listOf("0", null, "500"), values("saved_schedutil_up_rate"))
        assertEquals(listOf("5000 20000", null, "0"), values("saved_schedutil_down_rate"))
        assertEquals(listOf("0:260000", null, null), values("saved_probe_input_boost_freq"))
        assertEquals(listOf("100", null, "140"), values("saved_group_up_migrate"))
        assertEquals(listOf("85", null, "120"), values("saved_group_down_migrate"))
    }

    @Test
    fun `chip with equal cores has nothing to move between`() {
        val scheme = cpu(listOf(cluster(0, 8, 1000)), SMOOTH)
        assertTrue(scheme.keys.none { "migrate" in it || "cpuset" in it || "core_ctl" in it || "rotate" in it })
        assertEquals("5000", scheme["saved_schedutil_down_rate"])
    }

    /** Кожен ключ схеми має знати й застосунок: інакше він зберігся б, але не застосувався. */
    @Test
    fun `every key of the schemes belongs to a control of the app`() {
        val known = SavedNodeTweaks.nodeKeys + kernelOptions.map { it.key } + CpuTweak.entries.flatMap { it.prefKeys } + TweakApplier.ZRAM_KEYS + "saved_readahead"
        val memory = Schemes.memory(phone(4, zram = ZramTraits("lz4", all, 1L shl 31, dedup = true, secondary = "")), LONG)
        val unknown = (memory.keys + cpu(topologies.getValue("4+4"), LONG).keys).filterNot { it in known || it.startsWith("cluster_") }
        assertEquals(emptyList<String>(), unknown)
        assertTrue((memory.keys + cpu(topologies.getValue("4+4"), LONG).keys).all(TweakPrefs::isTweakKey))
    }

    // --- звірка з телефоном ---

    /** Справжні значення Redmi 8 на LineageOS: 3 ГБ, eMMC, ядро 4.19, швидкі ядра мають менші номери. */
    private fun olive(): DeviceTraits {
        val cpu = "sys/devices/system/cpu"
        node("proc/meminfo", "MemTotal:        2896112 kB")
        node("proc/swaps", "Filename Type Size Used Priority\n/dev/block/zram0 partition 1572860 500000 -2")
        node("sys/block/zram0/comp_algorithm", "lzo lz4 [zstd]")
        node("sys/block/zram0/disksize", "1610612736")
        node("proc/sys/vm/swappiness", "100")
        node("proc/sys/vm/page-cluster", "0")
        node("proc/sys/vm/vfs_cache_pressure", "100")
        node("proc/sys/vm/extra_free_kbytes", "12825")
        node("proc/sys/vm/watermark_scale_factor", "10")
        node("proc/sys/vm/dirty_ratio", "20")
        node("proc/sys/vm/dirty_background_ratio", "10")
        node("proc/mounts", "/dev/block/mmcblk0p62 /data f2fs rw 0 0")
        node("dev/block/mmcblk0p62", "")
        node("$cpu/online", "0-7")
        node("$cpu/present", "0-7")
        for ((id, cores, frequencies) in listOf(Triple(0, "0 1 2 3", "960000 1305600 1958400 2016000"), Triple(4, "4 5 6 7", "768000 998400 1305600 1459200"))) {
            val policy = "$cpu/cpufreq/policy$id"
            node("$policy/related_cpus", cores)
            node("$policy/scaling_available_frequencies", frequencies)
            node("$policy/cpuinfo_max_freq", frequencies.substringAfterLast(' '))
            node("$policy/scaling_max_freq", frequencies.substringAfterLast(' '))
            node("$policy/schedutil/up_rate_limit_us", "0")
            node("$policy/schedutil/down_rate_limit_us", "0")
            node("$policy/schedutil/hispeed_load", if (id == 0) "80" else "85")
        }
        node("$cpu/cpu0/core_ctl/min_cpus", "2")
        node("$cpu/cpu4/core_ctl/min_cpus", "1")
        node("$cpu/cpu_boost/input_boost_ms", "40")
        node("$cpu/cpu_boost/input_boost_freq", "0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0 ")
        node("proc/sys/kernel/sched_group_upmigrate", "140")
        node("proc/sys/kernel/sched_group_downmigrate", "120")
        node("proc/sys/kernel/sched_walt_rotate_big_tasks", "0")
        node("proc/sys/kernel/sched_schedstats", "1")
        node("dev/cpuset/background/cpus", "4-7")
        node("dev/cpuset/restricted/cpus", "0-7")
        prefs.edit {
            putString("saved_zram_comp", "zstd").putString("saved_swappiness", "100").putString("saved_cpuset_bg", "4-7")
            putString("saved_watermark_scale", "10").putString("saved_dirty_ratio", "20").putString("saved_dirty_bg_ratio", "10")
        }
        return DeviceTraits.detect(tmp.root.path, "4.19.325", { false }, { null })!!.copy(disk = "eMMC")
    }

    private fun changes(traits: DeviceTraits, kind: SchemeKind, goal: SchemeGoal) =
        schemes.planNow(TweakPrefs.saved(prefs), traits, kind, goal).changes.map { "${it.key.removePrefix("saved_").removePrefix("probe_")}: ${it.current} > ${it.target}" }

    @Test
    fun `balanced scheme changes only what differs on a real phone`() {
        val traits = olive()
        assertEquals(
            listOf("watermark_scale: 10 > 50", "dirty_ratio: 20 > 10", "dirty_bg_ratio: 10 > 5"),
            changes(traits, SchemeKind.MEMORY, BALANCED)
        )
        assertEquals(
            listOf("hispeed_load: 80 > 85", "sched_schedstats: 1 > 0", "sched_walt_rotate_big_tasks: 0 > 1", "cpuset_restricted: 0-7 > 4-7"),
            changes(traits, SchemeKind.CPU, BALANCED)
        )
        val plan = schemes.planNow(TweakPrefs.saved(prefs), traits, SchemeKind.MEMORY, BALANCED)
        assertFalse(plan.needsZramRebuild)
        assertEquals("zstd", plan.tweaks["saved_zram_comp"])
        // Розмір уже такий, як треба, і його ніхто не вибирав: зберігати нічого.
        assertFalse("saved_zram_size" in plan.tweaks)
    }

    @Test
    fun `smooth scheme speeds up the right cluster of a real phone`() {
        val traits = olive()
        assertEquals(
            listOf(
                "schedutil_down_rate: 0 > 5000 20000", "hispeed_load: 85 > 80", "input_boost_ms: 40 > 120",
                "input_boost_freq: 0:0 1:0 2:0 3:0 4:0 5:0 6:0 7:0 > 4:998400", "sched_schedstats: 1 > 0", "core_ctl_min_cpus: 2 > 4",
                "group_up_migrate: 140 > 100", "group_down_migrate: 120 > 85", "sched_walt_rotate_big_tasks: 0 > 1", "cpuset_restricted: 0-7 > 4-7"
            ),
            changes(traits, SchemeKind.CPU, SMOOTH)
        )
        assertTrue(schemes.planNow(TweakPrefs.saved(prefs), traits, SchemeKind.MEMORY, SMOOTH).needsZramRebuild)
    }

    @Test
    fun `saving scheme keeps the limits of a real phone within its table`() {
        val changes = changes(olive(), SchemeKind.CPU, LONG)
        assertTrue("$changes", "cluster_0_max_khz: 2016000 > 1305600" in changes)
        assertTrue("$changes", changes.none { it.startsWith("cluster_4_max") || it.startsWith("group_") })
    }

    @Test
    fun `chosen value returns to the factory one where the scheme has none`() {
        val traits = olive()
        prefs.edit { putString("cluster_0_max_khz", "1305600").putString("saved_schedutil_up_rate", "500") }
        val plan = schemes.planNow(TweakPrefs.saved(prefs), traits, SchemeKind.CPU, BALANCED)
        assertEquals(setOf("cluster_0_max_khz", "saved_schedutil_up_rate"), plan.changes.filter { it.target == null }.map { it.key }.toSet())
        assertTrue(plan.tweaks.keys.none { it == "cluster_0_max_khz" || it == "saved_schedutil_up_rate" })
        assertTrue("cluster_0_max_khz" in plan.keys)
    }

    @Test
    fun `thresholds are left alone where touching them locks the kernel`() {
        val traits = olive()
        node(CpuTweak.GROUP_THRESHOLDS.drop(1), "0")
        RootManager.clearNodeCaches()
        assertTrue(changes(traits, SchemeKind.CPU, SMOOTH).none { it.startsWith("group_") })
    }

    @Test
    fun `read only and refused nodes do not promise a change`() {
        val traits = olive()
        node("proc/sys/vm/watermark_scale_factor", "10").setReadOnly()
        node("proc/sys/vm/dirty_ratio", "0")
        RootManager.clearNodeCaches()
        assertTrue(changes(traits, SchemeKind.MEMORY, BALANCED).none { it.startsWith("watermark") || it.startsWith("dirty_ratio") })
    }

    @Test
    fun `swappiness of app groups counts too`() {
        val traits = olive()
        node("dev/memcg/apps/memory.swappiness", "60")
        RootManager.clearNodeCaches()
        assertTrue("swappiness: 60 > 100" in changes(traits, SchemeKind.MEMORY, BALANCED))
    }
}
