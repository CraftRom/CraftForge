package com.craftforge.app.util

import androidx.core.content.edit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedNodeTweaksTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs by lazy { TweakPrefs.open(RuntimeEnvironment.getApplication()) }

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.root)))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    @Test
    fun unsafeSavedOptionCannotReachTheNode() {
        val pressure = node("proc/sys/vm/vfs_cache_pressure", "100")
        prefs.edit { putString("saved_vfs", "9000") }
        val rejected = mutableListOf<String>()
        val result = SavedNodeTweaks(tmp.root.path).apply(prefs) { rejected += it }
        assertTrue(!result.single().ok)
        assertEquals(listOf("saved_vfs"), rejected)
        assertEquals("100", pressure.readText())
    }

    private fun apply() = SavedNodeTweaks(tmp.root.path).apply(prefs)

    /** Шифрований /data на другому LUN: dm-0 -> sdc14 -> sdc. */
    private fun encryptedDataOnSdc() {
        node("proc/mounts", "/dev/block/dm-0 /data f2fs rw 0 0\n")
        node("dev/block/dm-0", "")
        node("sys/block/sdc/sdc14/partition", "14")
        node("sys/block/dm-0/slaves/sdc14/x", "")
        File(tmp.root, "sys/class/block").mkdirs()
        Files.createSymbolicLink(File(tmp.root, "sys/class/block/sdc14").toPath(), File(tmp.root, "sys/block/sdc/sdc14").toPath())
    }

    @Test
    fun `touch boost duration is found on kernels of any version`() {
        prefs.edit { putString("saved_probe_input_boost_ms", "80") }
        listOf(
            "sys/module/cpu_boost/parameters/input_boost_ms", "sys/devices/system/cpu/cpu_boost/input_boost_ms",
            "proc/sys/walt/input_boost/input_boost_ms"
        ).forEach { path ->
            val node = node(path, "40")
            RootManager.clearNodeCaches()
            assertTrue(path, apply().single().ok)
            assertEquals(path, "80", node.readText())
            node.delete()
        }
        node("sys/devices/system/cpu/cpu_boost/input_boost_ms", "40")
        prefs.edit { putString("saved_probe_input_boost_ms", "9999") }
        assertTrue(!apply().single().ok)
    }

    @Test
    fun `choices saved on an older kernel move to the nodes of 5_x`() {
        prefs.edit {
            putString("saved_probe_sched_migration_cost_ns", "250000")
            putString("saved_probe_top-app_schedtune_prefer_idle", "1")
        }
        val cost = node("sys/kernel/debug/sched/migration_cost_ns", "500000")
        val idle = node("dev/cpuctl/top-app/cpu.uclamp.latency_sensitive", "0")
        assertTrue(apply().all { it.ok })
        assertEquals(listOf("250000", "1"), listOf(cost.readText(), idle.readText()))
    }

    @Test
    fun `values reach the disk behind data and every node`() {
        encryptedDataOnSdc()
        val sda = node("sys/block/sda/queue/read_ahead_kb", "128")
        val sdc = node("sys/block/sdc/queue/read_ahead_kb", "128")
        val dm = node("sys/block/dm-0/queue/read_ahead_kb", "128")
        val all = node("proc/sys/net/ipv6/conf/all/disable_ipv6", "0")
        val default = node("proc/sys/net/ipv6/conf/default/disable_ipv6", "0")
        prefs.edit {
            putString("saved_readahead", "512")
            putString("saved_disable_ipv6", "1")
        }

        val results = apply()

        assertEquals(2, results.size)
        assertTrue(results.all { it.ok })
        assertEquals(listOf("128", "512", "512", "1", "1"), listOf(sda, sdc, dm, all, default).map { it.readText() })
    }

    @Test
    fun `missing nodes are reported as failures`() {
        node("proc/sys/vm/swappiness", "60")
        prefs.edit {
            putString("saved_swappiness", "100")
            putString("saved_scheduler", "none")
            putString("saved_vfs", "50")
        }

        val results = apply()

        assertEquals(1, results.count { it.ok })
        assertEquals(setOf("scheduler", "/proc/sys/vm/vfs_cache_pressure"), results.filterNot { it.ok }.map { it.used }.toSet())
    }

    @Test
    fun `nothing saved writes nothing`() {
        val node = node("proc/sys/vm/swappiness", "60")
        assertTrue(apply().isEmpty())
        assertEquals("60", node.readText())
    }
}
