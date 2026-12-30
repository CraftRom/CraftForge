package com.craftforge.app.util

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/** Тимчасовий збій читання не означає, що ядро відхилило вибір користувача чи не має такого вузла. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PassingFailureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val prefs: SharedPreferences by lazy { TweakPrefs.open(RuntimeEnvironment.getApplication()) }
    private val policies = "sys/devices/system/cpu/cpufreq"

    @Before
    fun setUp() {
        for ((id, cores) in listOf(0 to "0 1 2 3", 4 to "4 5 6 7")) {
            node("$policies/policy$id/related_cpus", cores)
            node("$policies/policy$id/scaling_governor", "schedutil")
            node("$policies/policy$id/scaling_available_governors", "schedutil performance")
        }
        useRoot()
    }

    @After
    fun tearDown() {
        KernelControlEngine.resetForTests()
        RootManager.resetForTests(emptyList())
    }

    private fun node(path: String, value: String) = File(tmp.root, path).apply {
        parentFile!!.mkdirs()
        writeText(value)
    }

    /** Рушій шляхів не налаштовує, тож підміняємо їх в оболонці: замість ядра комп'ютера вона бачить теку тесту. */
    private fun useRoot(prelude: String = "") {
        val shell = File(createFakeSu(tmp.root, prelude))
        val rewrite = "sed -u -E 's#(/sys/devices/system/cpu|/proc/sys/kernel/sched_)#${tmp.root.path}\\1#g'"
        val su = File(tmp.root, "su").apply {
            writeText("#!/bin/bash\nif [ \"\$1\" = -c ]; then exec ${shell.path} -c \"\$(printf %s \"\$2\" | $rewrite)\"; fi\n$rewrite | ${shell.path}\n")
            setExecutable(true)
        }
        KernelControlEngine.resetForTests()
        RootManager.resetForTests(listOf(su.path), readsDirectly = false)
    }

    private fun rejectedCpu(): List<String> {
        val rejected = mutableListOf<String>()
        runBlocking { KernelControlEngine.applySavedCpuTweaks(prefs) { rejected += it } }
        return rejected
    }

    @Test
    fun `a sleeping cluster does not lose its governor`() {
        prefs.edit { putString("cluster_4_gov", "performance") }
        runBlocking { assertEquals(listOf(0, 4), CpuTopology.detectCpuClusters().map { it.id }) }
        val governors = File(tmp.root, "$policies/policy4/scaling_available_governors")
        governors.delete()
        RootManager.clearNodeCaches()
        assertEquals(emptyList<String>(), rejectedCpu())

        governors.writeText("schedutil powersave")
        RootManager.clearNodeCaches()
        assertTrue("cluster_4_gov" in rejectedCpu())
    }

    @Test
    fun `a tunable that left with its governor stays chosen`() {
        prefs.edit { putString("saved_schedutil_up_rate", "500") }
        assertEquals(emptyList<String>(), rejectedCpu())
    }

    @Test
    fun `a check that failed once does not hide the tweak`() {
        val boost = node("proc/sys/kernel/sched_boost", "0")
        val broken = File(tmp.root, "broken").apply { createNewFile() }
        useRoot("stat() { [ -e ${broken.path} ] && { rm ${broken.path}; kill -9 \$\$; }; command stat \"\$@\"; }; export -f stat")
        val first = runBlocking { KernelControlEngine.writeTweak(CpuTweak.SCHED_BOOST, "1") }
        assertFalse(first.ok)
        assertFalse(broken.exists())
        val second = runBlocking { KernelControlEngine.writeTweak(CpuTweak.SCHED_BOOST, "1") }
        assertTrue(second.short(), second.ok)
        assertEquals("1", boost.readText())
    }

    @Test
    fun `clusters guessed without root are not kept`() {
        val su = File(tmp.root, "su").path
        RootManager.resetForTests(emptyList(), readsDirectly = false)
        runBlocking { CpuTopology.detectCpuClusters() }
        RootManager.resetForTests(listOf(su), readsDirectly = false)
        // За цими номерами збережено вибір користувача.
        runBlocking { assertEquals(listOf(0, 4), CpuTopology.detectCpuClusters().map { it.id }) }
    }

    @Test
    fun `an unread neighbour does not reject the value`() {
        node("proc/sys/net/ipv4/tcp_congestion_control", "cubic")
        prefs.edit { putString("saved_tcp", "bbr") }
        fun rejected(): List<String> {
            RootManager.clearNodeCaches()
            val rejected = mutableListOf<String>()
            SavedNodeTweaks(tmp.root.path).apply(prefs) { rejected += it }
            return rejected
        }
        assertEquals(emptyList<String>(), rejected())
        node("proc/sys/net/ipv4/tcp_available_congestion_control", "reno cubic")
        assertEquals(listOf("saved_tcp"), rejected())
    }

    @Test
    fun `reasons that pass by themselves keep the choice`() {
        assertTrue(RootManager.isTemporary("storage_changed"))
        listOf("timeout", "no_su", "swapoff: /dev/block/zram0: Cannot allocate memory").forEach { assertTrue(it, ZramManager.isTemporary(it)) }
        listOf("algorithm_not_supported", "swapoff_timeout").forEach { assertFalse(it, ZramManager.isTemporary(it)) }
    }
}
