package com.craftforge.app.util

import com.craftforge.app.R
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FeatureSupportTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun emptyAndConfiguredSecondaryCompressorsAreDistinct() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        val sys = tmp.newFolder("zram0")
        assertTrue(ZramManager.canRebuild(sys.path))
        val secondary = File(sys, "recomp_algorithm")
        secondary.writeText("")
        assertTrue(ZramManager.canRebuild(sys.path))
        secondary.writeText("#1: lzo [zstd]")
        assertTrue(ZramManager.canRebuild(sys.path))
        secondary.writeText("unknown format")
        assertTrue(!ZramManager.canRebuild(sys.path))
        // Від 6.12 цей вузол є на кожному ядрі, тож сам по собі нічого не означає.
        secondary.writeText("")
        File(sys, "algorithm_params").writeText("")
        assertTrue(ZramManager.canRebuild(sys.path))
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, "cat() { return 1; }; export -f cat")))
        assertTrue("a failed read is not an empty list", !ZramManager.canRebuild(sys.path))
    }

    @Test
    fun `energy aware scheduling is not promised while the kernel hides it`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        val node = File(root, "proc/sys/kernel/sched_energy_aware").apply { parentFile!!.mkdirs(); writeText("") }
        fun support() = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }.single { it.title == R.string.cpu_eas }.support
        assertEquals(Support.UNVERIFIED, support())
        node.writeText("1")
        RootManager.clearNodeCaches()
        assertEquals(Support.AVAILABLE, support())
    }

    @Test
    fun sharedRateIsNeverUsedAsAnUpOnlyRate() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        val policy = tmp.newFolder("policy0")
        val gov = File(policy, "scaling_governor").apply { writeText("schedutil") }
        val cluster = CpuCluster(0, policy.path, emptyList(), null, null, gov.path, null, null)
        val rate = File(policy, "schedutil/rate_limit_us").apply { parentFile!!.mkdirs(); writeText("500") }
        fun paths(tweak: CpuTweak) = tweak.activePaths(listOf(cluster), tmp.root.path)
        assertEquals(listOf(rate.path), paths(CpuTweak.SHARED_RATE_LIMIT))
        assertTrue(paths(CpuTweak.UP_RATE_LIMIT).isEmpty())
        gov.writeText("performance")
        assertTrue(paths(CpuTweak.SHARED_RATE_LIMIT).isEmpty())
    }

    @Test
    fun `up and down delays are found for any governor of stock and custom kernels`() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        listOf("schedutil", "walt", "sched_pixel", "sugov_ext", "vorpal", "blu_schedutil").forEachIndexed { id, name ->
            val policy = tmp.newFolder("policy$id")
            val gov = File(policy, "scaling_governor").apply { writeText(name) }
            val cluster = CpuCluster(id, policy.path, emptyList(), null, null, gov.path, null, null)
            fun rate(kind: String) = File(policy, "$name/${kind}_rate_limit_us").apply { parentFile!!.mkdirs(); writeText("500") }.path
            val nodes = listOf(rate("up"), rate("down"))
            val found = listOf(CpuTweak.UP_RATE_LIMIT, CpuTweak.DOWN_RATE_LIMIT).flatMap { it.activePaths(listOf(cluster), tmp.root.path) }
            assertEquals(name, nodes, found)
        }
    }

    @Test
    fun `the per-task node of walt is not mistaken for a global setting`() {
        assertFalse(CpuTweak.INIT_TASK_UTIL.nodes.any { it.startsWith("/proc/sys/walt/") })
    }

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `writable, read only and missing nodes are told apart`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        fun node(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("1") }
        node("proc/sys/vm/swappiness")
        node("proc/sys/net/ipv4/tcp_ecn").setReadOnly()

        node("proc/sys/net/core/rmem_max")
        node("proc/sys/vm/min_free_kbytes")
        val features = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }
        fun of(title: Int) = features.single { it.title == title }
        assertEquals(Feature(R.string.io_zram_swappiness_title, Support.AVAILABLE, "/proc/sys/vm/swappiness"), of(R.string.io_zram_swappiness_title))
        assertEquals(Feature(R.string.net_ecn, Support.READ_ONLY, "/proc/sys/net/ipv4/tcp_ecn"), of(R.string.net_ecn))
        assertEquals(Support.AVAILABLE, of(R.string.probe_rmem_max).support)
        assertEquals(Support.UNVERIFIED, of(R.string.probe_min_free_kbytes).support)
        assertEquals(Support.MISSING, of(R.string.probe_dex_min).support)
        assertEquals(Support.MISSING, of(R.string.net_tcp).support)
        assertEquals(Support.MISSING, of(R.string.gpu_governor).support)
    }

    @Test
    fun `global migration thresholds are not offered next to the ones of task groups`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        fun node(path: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText("90") }
        fun support() = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }.filter { it.title == R.string.cpu_migrate || it.title == R.string.cpu_early_migrate }.map { it.support }
        node("proc/sys/walt/sched_upmigrate")
        node("proc/sys/walt/sched_early_upmigrate")
        assertEquals(listOf(Support.AVAILABLE, Support.AVAILABLE), support())
        node("proc/sys/walt/cluster0/sched_topapp_updownmigrate")
        RootManager.clearNodeCaches()
        assertEquals(listOf(Support.MISSING, Support.MISSING), support())
        assertTrue(CpuTweak.DOWN_MIGRATE.usableNodes(root.path).isEmpty())
        assertTrue(CpuTweak.EARLY_DOWN_MIGRATE.usableNodes(root.path).isEmpty())
    }

    @Test
    fun `touch boost of mediatek is found`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        File(root, "proc/touch_boost/enable").apply { parentFile!!.mkdirs(); writeText("1") }
        val found = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }.single { it.title == R.string.cpu_touchboost }
        assertEquals(Feature(R.string.cpu_touchboost, Support.AVAILABLE, "/proc/touch_boost/enable"), found)
    }

    @Test
    fun `schedtune is listed only where the kernel has it`() {
        val root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        fun find() = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }.firstOrNull { it.title == R.string.probe_stune_top }
        assertNull(find())
        File(root, "dev/stune/top-app/schedtune.boost").apply { parentFile!!.mkdirs(); writeText("0") }
        RootManager.clearNodeCaches()
        assertEquals(Feature(R.string.probe_stune_top, Support.AVAILABLE, "/dev/stune/top-app/schedtune.boost"), find())
    }

    @Test
    fun `pelt speed is offered only where the kernel accepts writes`() {
        val root = tmp.newFolder("fs")
        val node = File(root, "proc/sys/kernel/sched_pelt_multiplier").apply { parentFile!!.mkdirs(); writeText("2") }
        fun support() = runBlocking { FeatureSupport(root.path).check() }.flatMap { it.features }.single { it.title == R.string.probe_pelt }.support
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        assertEquals(Support.AVAILABLE, support())
        assertEquals("2", node.readText())
        // Ядро із забороненим записом: дозволи файлу ті самі, але сам запис не вдається.
        val refusing = "printf() { [ \"\$2\" = 2 ] && return 1; builtin printf \"\$@\"; }; export -f printf"
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, refusing)))
        assertEquals(Support.READ_ONLY, support())
    }

    @Test
    fun `every tweak of the app is listed`() {
        // Пороги міграції в застосунку — один рядок.
        assertEquals(CpuTweak.entries.toSet() - CpuTweak.DOWN_MIGRATE - CpuTweak.EARLY_DOWN_MIGRATE - CpuTweak.GROUP_DOWN_MIGRATE, FeatureSupport.CPU_TITLES.keys)
        val listed = FeatureSupport.TASK_TITLES.keys + FeatureSupport.STORAGE_TITLES.keys + FeatureSupport.NETWORK_TITLES.keys
        assertEquals(SavedNodeTweaks.nodeKeys, listed)
        assertTrue(listed.all { SavedNodeTweaks.nodesOf(it).isNotEmpty() })
    }
}
