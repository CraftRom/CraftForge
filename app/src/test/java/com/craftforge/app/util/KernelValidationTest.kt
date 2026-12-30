package com.craftforge.app.util

import org.junit.Assert.*
import org.junit.Test

class KernelValidationTest {
    @Test
    fun offliningRequiresAFreshMaskAndTwoRemainingCpus() {
        assertFalse(KernelControlEngine.canOffline(0, "0-7"))
        assertFalse(KernelControlEngine.canOffline(1, "0-1"))
        assertFalse(KernelControlEngine.canOffline(2, null))
        assertFalse(KernelControlEngine.canOffline(2, "0-1,3-7"))
        assertTrue(KernelControlEngine.canOffline(4, "0-1,4"))
    }

    @Test
    fun normalizeAndVerifyUnits() {
        assertEquals(listOf("lzo", "lz4", "zstd"), NodeValues.options("lzo\t[lz4] zstd\n"))
        assertEquals("lz4", ZramManager.parseCurrentAlgorithm("lzo [lz4] zstd"))
        assertTrue(NodeValues.matches("1048576", " 1 MiB\n"))
        assertTrue(NodeValues.matches("1G", " 1073741824 "))
        assertFalse(NodeValues.matches("0x01", "0x07"))
        assertNull(NodeValues.bytes("9223372036854775807K"))
        assertNull(compressionSummary("0 bad 3"))
        assertTrue(compressionSummary("4096 2048 1048576 0")!!.endsWith("× · 1 MiB"))
    }

    @Test
    fun sharedHispeedRequiresEvidenceOnAllActivePolicies() {
        val little = listOf(300L, 600L, 900L)
        assertEquals(listOf(600L), KernelValidation.commonFrequencies(listOf(little, listOf(600L, 1200L))))
        assertTrue(KernelValidation.commonFrequencies(listOf(little, emptyList())).isEmpty())
        assertTrue(KernelValidation.commonFrequencies(emptyList()).isEmpty())
    }

    @Test
    fun checksBothFrequencyBounds() {
        val table = listOf(300L, 600L, 900L)
        assertTrue(KernelValidation.frequencies(table, 300, 900))
        assertFalse(KernelValidation.frequencies(table, 450, null))
        assertFalse(KernelValidation.frequencies(table, 900, 600))
        assertFalse(KernelValidation.frequencies(emptyList(), null, -1))
    }

    @Test
    fun checksQueueAndNetworkAgainstLiveLists() {
        assertNull(KernelValidation.target("/queue/scheduler", "bfq") { "[none] mq-deadline" })
        assertEquals("bbr", KernelValidation.target("/tcp_congestion_control", "bbr") { "reno bbr" })
        assertNull(KernelValidation.target("/tcp_congestion_control", "foo") { null })
        assertEquals("1027", KernelValidation.target("/tcp_fastopen", "3") { "1025" })
        assertTrue(NodeTarget(TweakGroup.NODES, "/tcp_fastopen", "3").isMetBy("1027"))
    }

    @Test
    fun rejectsUnsafeMemoryAndTaskGroups() {
        assertNull(KernelValidation.target("/swappiness", "201"))
        assertEquals("20", KernelValidation.target("/dev/cpuctl/foreground/cpu.uclamp.min", "20") { "max" })
        assertNull(KernelValidation.target("/dev/cpuctl/dex2oat/cpu.uclamp.min", "20") { "max" })
        assertNull(KernelValidation.target("/dev/cpuctl/system/cpu.uclamp.min", "20") { "max" })
        assertNull(KernelValidation.target("/proc/sys/vm/min_free_kbytes", "131072") { "MemTotal: 1048576 kB" })
        assertNull(KernelValidation.target("/vm/dirty_background_ratio", "20") { "10" })
        assertNull(KernelValidation.target("/dev/cpuset/background/cpus", "0-8") { "0-7" })
        assertEquals("0-3", KernelValidation.target("/dev/cpuset/background/cpuset.cpus", "0-3") { "0-7" })
        assertNull(KernelValidation.target("/dev/cpuset/system/cpus", "1") { "0-7" })
        assertEquals("512", KernelValidation.target("/foreground/cpu.uclamp.min", "50") { "1024" })
        assertNull(KernelValidation.target("/foreground/cpu.uclamp.min", "90") { "80.00" })
    }

    @Test
    fun `swappiness above 100 is not offered to kernels that reject it`() {
        fun max(release: String?, current: Int? = 60) = KernelValidation.maxSwappiness(release, current)
        listOf("4.9.337-perf", "4.14.190", "4.19.157-perf+", "5.4.210-qgki").forEach { assertEquals(it, 100, max(it)) }
        listOf("5.10.66-android12-9", "6.1.75", "6.12.0", null, "weird", "999999999999.4").forEach { assertEquals(it, 200, max(it)) }
        // Виробник підняв межу на старому ядрі.
        assertEquals(200, max("4.19.157-perf+", 160))
    }

    @Test
    fun `memory and real-time options of 5_x stay inside the kernel limits`() {
        fun target(path: String, value: String) = KernelValidation.target(path, value) { "0" }
        assertEquals("0", target("/proc/sys/vm/compaction_proactiveness", "0"))
        assertNull(target("/proc/sys/vm/compaction_proactiveness", "101"))
        assertEquals("15000", target("/proc/sys/vm/watermark_boost_factor", "15000"))
        assertEquals("256", target("/proc/sys/kernel/sched_util_clamp_min_rt_default", "256"))
        assertNull(target("/proc/sys/kernel/sched_util_clamp_min_rt_default", "2048"))
        assertEquals("4", target("/proc/sys/kernel/sched_pelt_multiplier", "4"))
        assertNull(target("/proc/sys/kernel/sched_pelt_multiplier", "3"))
        assertEquals("1", target("/dev/cpuctl/top-app/cpu.uclamp.latency_sensitive", "1"))
    }

    @Test
    fun `task ceilings never go below the floor and queue options take only presets`() {
        fun ceiling(group: String, value: String, min: String = "0.00") =
            KernelValidation.target("/dev/cpuctl/$group/cpu.uclamp.max", value) { if (it.endsWith(".min")) min else "max" }
        assertEquals("75", ceiling("top-app", "75"))
        assertNull(ceiling("top-app", "60", min = "70.00"))
        assertEquals("30", ceiling("system-background", "30"))
        assertNull(ceiling("system-background", "10"))
        assertEquals("0", KernelValidation.target("/sys/block/sda/queue/wbt_lat_usec", "0") { "2000" })
        assertNull(KernelValidation.target("/sys/block/sda/queue/wbt_lat_usec", "-1") { "2000" })
        assertEquals("0", KernelValidation.target("/proc/sys/net/ipv4/tcp_slow_start_after_idle", "0") { "1" })
        assertNull(KernelValidation.target("/proc/sys/net/ipv4/tcp_slow_start_after_idle", "2") { "1" })
    }

    @Test
    fun `idle governor is changed only between the two standard ones`() {
        val dir = "/sys/devices/system/cpu/cpuidle"
        fun target(current: String, value: String, available: String = "menu teo qcom-cpu-lpm") =
            KernelValidation.target("$dir/current_governor", value) { if (it.endsWith("available_governors")) available else current }
        assertEquals("teo", target("menu", "teo"))
        assertNull(target("qcom-cpu-lpm", "teo"))
        assertNull(target("menu", "teo", available = "menu"))
        assertNull(target("menu", "qcom-cpu-lpm"))
    }

    @Test
    fun `huge pages take only the words of the kernel`() {
        val path = "/sys/kernel/mm/transparent_hugepage/enabled"
        fun target(value: String) = KernelValidation.target(path, value) { "always [madvise] never" }
        assertEquals("never", target("never"))
        assertNull(target("1"))
        val option = kernelOptions.single { it.path == path }
        assertEquals("madvise", option.shown("always [madvise] never"))
        assertEquals("1", kernelOptions.single { "damon" in it.path }.shown("Y"))
    }

    @Test
    fun `kernels without uclamp offer schedtune under keys of its own`() {
        val boost = "/dev/stune/top-app/schedtune.boost"
        assertEquals("10", KernelValidation.target(boost, "10") { "0" })
        assertNull(KernelValidation.target(boost, "-10") { "0" })
        assertNull(KernelValidation.target("/dev/stune/top-app/schedtune.prefer_idle", "2") { "0" })
        val keys = kernelOptions.map { it.key }
        assertEquals(keys.distinct(), keys)
        assertTrue("saved_probe_top-app_schedtune_boost" in keys)
        // Ключі вже збережених твіків змінювати не можна.
        assertTrue("saved_probe_foreground_cpu_uclamp_max" in keys)
    }

    @Test
    fun legacyZramUsesMemUsedTotalOnlyWhenMmStatIsAbsent() {
        val dir = "/sys/block/zram0"
        val nodes = mutableMapOf(
            "/proc/swaps" to "Filename Type Size Used Priority\n/dev/zram0 partition 1048572 65536 -1",
            "$dir/disksize" to "1073741824", "$dir/mem_used_total" to "33554432"
        )
        fun target() = KernelValidation.target("$dir/mem_limit", "536870912", nodes::get)
        assertEquals("536870912", target())
        nodes["$dir/mm_stat"] = "0 0 520000000 0 0 0 0"
        assertNull(target())
        nodes["$dir/mm_stat"] = "0 0 -1"
        assertNull(target())
        nodes.remove("$dir/mm_stat")
        nodes["$dir/mem_used_total"] = "520000000"
        assertNull(target())
        nodes.remove("$dir/mem_used_total")
        assertNull(target())
    }
}
