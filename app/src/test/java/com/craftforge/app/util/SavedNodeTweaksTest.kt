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

    /** На cgroup v1 саме звідти його беруть застосунки. */
    @Test
    fun `swappiness reaches the memory groups of apps`() {
        val common = node("proc/sys/vm/swappiness", "60")
        prefs.edit { putString("saved_swappiness", "100") }
        assertTrue(SavedNodeTweaks(tmp.root.path).apply(prefs).single().ok)
        assertEquals("100", common.readText())
        assertEquals(listOf(common.path), SavedNodeTweaks(tmp.root.path).targets(prefs).map { it.path })

        RootManager.clearNodeCaches()
        val apps = node("dev/memcg/apps/memory.swappiness", "60")
        val system = node("dev/memcg/system/memory.swappiness", "60")
        assertTrue(SavedNodeTweaks(tmp.root.path).apply(prefs).single().ok)
        assertEquals(listOf("100", "100"), listOf(apps, system).map { it.readText() })
    }

    @Test
    fun `losing root while applying does not reject the choice`() {
        val gone = File(tmp.root, "root-gone")
        // Перший же запис завершує сесію, а нову менеджер уже не дає.
        val prelude = "[ -e ${gone.path} ] && exit 1\n" +
            "printf() { [ \"\$2\" = 30 ] && { touch ${gone.path}; kill -9 \$\$; }; builtin printf \"\$@\"; }; export -f printf"
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, prelude)))
        node("proc/sys/vm/swappiness", "60")
        node("proc/sys/vm/vfs_cache_pressure", "100")
        prefs.edit { putString("saved_swappiness", "30").putString("saved_vfs", "50") }

        val rejected = mutableListOf<String>()
        val results = SavedNodeTweaks(tmp.root.path).apply(prefs) { rejected += it }
        assertEquals(listOf("rollback_failed: shell_dead", "no_su"), results.map { it.err })
        assertEquals(emptyList<String>(), rejected)
    }

    @Test
    fun `a busy zram does not reject its memory limit`() {
        node("proc/swaps", "Filename Type Size Used Priority\n/dev/block/zram0 partition 4194300 1000 -2\n")
        node("sys/block/zram0/disksize", "4294967296")
        node("sys/block/zram0/mem_limit", "0")
        node("sys/block/zram0/mm_stat", "4000000000 2147483600 2147483600 0 2147483600 0 0 0")
        val option = kernelOptions.single { it.path == "zram/mem_limit" }
        prefs.edit { putString(option.key, "2147483648") }
        val rejected = mutableListOf<String>()
        val results = SavedNodeTweaks(tmp.root.path).apply(prefs) { rejected += it }
        assertEquals(listOf("EINVAL"), results.map { it.err })
        assertEquals(emptyList<String>(), rejected)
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
    fun `core parking is set for every cluster that has it`() {
        val clusters = listOf(4, 7).map { node("sys/devices/system/cpu/cpu$it/core_ctl/enable", "1") }
        node("sys/devices/system/cpu/cpu0/online", "1")
        prefs.edit { putString("saved_probe_core_ctl_enable", "0") }
        assertTrue(apply().single().ok)
        assertEquals(listOf("0", "0"), clusters.map { it.readText() })
    }

    @Test
    fun `settings of exynos governors are written for every cluster`() {
        val ratio = listOf(0, 4, 7).map { node("sys/kernel/ems/ego/coregroup$it/ratio", "1000") }
        val idle = node("sys/kernel/ems/energy_step/coregroup0/no_work_press_ratio", "100")
        val dirty = node("proc/sys/vm/dirty_ratio", "20")
        prefs.edit { putString("saved_probe_ego_ratio", "500").putString("saved_probe_esg_no_work_press_ratio", "50") }
        val results = apply()
        assertEquals(results.toString(), listOf(true, true), results.map { it.ok })
        assertEquals(listOf("500", "500", "500", "50"), (ratio + idle).map { it.readText() })
        assertEquals("20", dirty.readText())

        prefs.edit { putString("saved_probe_ego_ratio", "5000") }
        assertEquals(listOf(false, true), apply().map { it.ok })
        assertEquals("500", ratio.first().readText())
    }

    @Test
    fun `write booster is found through the disk behind data`() {
        encryptedDataOnSdc()
        node("sys/block/sdc/queue/nomerges", "0")
        val disk = File(tmp.root, "sys/block/sdc")
        val host = File(tmp.root, "sys/devices/platform/soc/1d84000.ufshc")
        val real = File(host, "host0/target0:0:0/0:0:0:2/block/sdc").apply { parentFile!!.mkdirs() }
        assertTrue(disk.renameTo(real))
        Files.createSymbolicLink(disk.toPath(), real.toPath())
        val booster = File(host, "wb_on").apply { writeText("1") }
        prefs.edit { putString("saved_probe_wb_on", "0") }
        assertTrue(apply().single().ok)
        assertEquals("0", booster.readText())
    }

    /** Як у ядрі: разом із планувальником змінюється каталог його параметрів. */
    private fun diskWithSchedulers(): File {
        val queue = File(tmp.root, "sys/block/sdc/queue")
        val swap = "schedule() { rm -rf ${queue.path}/iosched/*; [ \"$1\" = bfq ] && builtin printf 8 > ${queue.path}/iosched/slice_idle; " +
            "[ \"$1\" = mq-deadline ] && builtin printf 500 > ${queue.path}/iosched/read_expire; builtin printf \"none mq-deadline bfq\" | sed \"s/$1/[$1]/\" > ${queue.path}/scheduler; }; " +
            "printf() { case \"$2\" in bfq|mq-deadline) schedule \"$2\" > /dev/null; builtin printf \"$(cat ${queue.path}/scheduler)\";; *) builtin printf \"$@\";; esac; }; export -f printf schedule"
        RootManager.resetForTests(listOf(createFakeSu(tmp.root, swap)))
        encryptedDataOnSdc()
        node("sys/block/sdc/queue/scheduler", "none [mq-deadline] bfq")
        node("sys/block/sdc/queue/iosched/read_expire", "500")
        return queue
    }

    @Test
    fun `scheduler settings are written after the scheduler itself`() {
        val queue = diskWithSchedulers()
        // Відсутність вузла вже запам'ятали: екран підтримки питає про всі.
        assertTrue(!RootManager.nodeExists("${queue.path}/iosched/slice_idle"))
        prefs.edit { putString("saved_scheduler", "bfq").putString("saved_probe_slice_idle", "0") }
        val results = apply()
        assertEquals(results.toString(), listOf(true, true), results.map { it.ok })
        assertEquals("0", File(queue, "iosched/slice_idle").readText())
    }

    @Test
    fun `settings of another scheduler are reported and not written`() {
        val queue = diskWithSchedulers()
        prefs.edit { putString("saved_probe_slice_idle", "0").putString("saved_probe_read_expire", "200") }
        assertEquals(mapOf("queue/iosched/slice_idle" to "node_missing"), apply().filterNot { it.ok }.associate { it.used to it.err })
        assertEquals("200", File(queue, "iosched/read_expire").readText())
        prefs.edit { putString("saved_probe_read_expire", "150") }
        assertTrue(apply().none { it.ok })
    }

    @Test
    fun `memory frequency is one of those the phone supports`() {
        val ddr = node("sys/devices/system/cpu/bus_dcvs/DDR/boost_freq", "547000")
        node("sys/devices/system/cpu/bus_dcvs/DDR/available_frequencies", "547000 1555000 2092000 4224000\n")
        prefs.edit { putString("saved_probe_ddr_boost_freq", "2092000") }
        assertTrue(apply().single().ok)
        assertEquals("2092000", ddr.readText())
        prefs.edit { putString("saved_probe_ddr_boost_freq", "2000000") }
        assertEquals("EINVAL", apply().single().err)
        assertEquals("2092000", ddr.readText())
        val option = kernelOptions.single { it.path.endsWith("DDR/boost_freq") }
        assertEquals(listOf("547 MHz", "1555 MHz", "2092 MHz", "4224 MHz"), option.choicesFor(ddr.path).map(option::label))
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
