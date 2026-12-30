package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class TweakTrialTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private val tweaks: SharedPreferences = app.getSharedPreferences("trial-tweaks", Context.MODE_PRIVATE)
    private val store: SharedPreferences = app.getSharedPreferences("trial-store", Context.MODE_PRIVATE)
    private var boot = 1
    private var limits = emptyMap<String, String>()
    private lateinit var root: File

    private fun open(durationMs: Long = 60_000, alive: Boolean = true) = TweakTrial(
        tweaks, store, File(root, "token"), { boot }, { limits }, { durationMs },
        // Зі скасованою областю застосунок ніби завершено: власний відлік не спрацює.
        CoroutineScope(Dispatchers.IO + Job().apply { if (!alive) cancel() }), root.path
    ).also { RootManager.onChange = it::record }

    private fun node(path: String, value: String) = File(root, path).apply { parentFile!!.mkdirs(); writeText(value) }
    private fun governor() = node("sys/devices/system/cpu/cpufreq/policy0/scaling_governor", "walt")

    private fun TweakTrial.change(file: File, value: String, key: String? = null) = runBlocking {
        TweakQueue.run {
            guard {
                assertTrue(RootManager.writeNode(file.path, value).ok)
                key?.let { tweaks.edit { putString(it, value) } }
            }
        }
    }

    private fun await(message: String, condition: () -> Boolean) = runBlocking {
        runCatching { withTimeout(15_000) { while (!condition()) delay(20) } }.onFailure { throw AssertionError(message) }
    }

    @Before
    fun setUp() {
        root = tmp.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
    }

    @After
    fun tearDown() {
        RootManager.onChange = null
        RootManager.resetForTests(emptyList())
    }

    @Test
    fun `unconfirmed changes return together with the saved choice`() {
        tweaks.edit { putString("cluster_0_gov", "schedutil") }
        val trial = open(durationMs = 1_500)
        val governor = governor()
        val core = node("sys/devices/system/cpu/cpu3/online", "1")
        trial.change(governor, "performance", "cluster_0_gov")
        trial.change(governor, "powersave", "cluster_0_gov")
        trial.change(core, "0")
        assertNotNull(trial.pending.value)

        await("not reverted") { trial.reverts.value == 1 }
        assertEquals(listOf("walt", "1"), listOf(governor.readText(), core.readText()))
        assertEquals(mapOf("cluster_0_gov" to "schedutil"), TweakPrefs.saved(tweaks))
        assertNull(trial.pending.value)
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun `confirmed change stays`() {
        val trial = open()
        val governor = governor()
        trial.change(governor, "performance", "cluster_0_gov")
        trial.keep()
        await("journal is still there") { store.all.isEmpty() }
        assertNull(trial.pending.value)
        assertFalse(open().recover())
        assertEquals("performance", governor.readText())
        assertEquals("performance", tweaks.getString("cluster_0_gov", null))
    }

    @Test
    fun `restart before the answer drops the saved choice`() {
        open(alive = false).change(governor(), "performance", "cluster_0_gov")
        boot = 2
        assertTrue(open().recover())
        assertTrue(TweakPrefs.saved(tweaks).isEmpty())
        assertFalse(open().recover())
    }

    @Test
    fun `restart in the middle of a write drops the choice too`() {
        val trial = open(alive = false)
        val governor = governor()
        runBlocking {
            trial.guard {
                RootManager.writeNode(governor.path, "performance")
                tweaks.edit { putString("cluster_0_gov", "performance") }
                boot = 2
                assertTrue(open().recover())
            }
        }
        assertTrue(TweakPrefs.saved(tweaks).isEmpty())
    }

    @Test
    fun `app that was closed returns the values on the next start`() {
        val governor = governor()
        open(alive = false).change(governor, "performance", "cluster_0_gov")
        val next = open()
        assertFalse(next.recover())
        await("not reverted") { next.reverts.value == 1 }
        assertEquals("walt", governor.readText())
    }

    @Test
    fun `separate process returns the values when the app is gone`() {
        val governor = governor()
        open(durationMs = 100, alive = false).change(governor, "performance")
        await("watchdog did not work") { governor.readText() == "walt" }
    }

    @Test
    fun `frequency limit returns to the saved one or to the edge of the table`() {
        val min = node("sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq", "300")
        val max = node("sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq", "1200")
        val table = listOf(300L, 1200L, 1800L, 2400L)
        fun limitTo(trial: TweakTrial) = runBlocking {
            trial.guard { RootManager.writeFrequency(FreqWrite(isMax = true, value = 300), min.path, max.path, table) }
            trial.revert()
            await("not reverted") { trial.reverts.value == 1 }
        }
        // 1200 — тимчасова межа від нагріву.
        limitTo(open())
        assertEquals("2400", max.readText())

        max.writeText("1200")
        tweaks.edit { putString("cluster_0_max_khz", "1800") }
        limits = mapOf(max.path to "1800")
        limitTo(open())
        assertEquals("1800", max.readText())
    }

    @Test
    fun `safe tweaks, equal values and a disabled timer ask nothing`() {
        val trial = open()
        trial.change(node("proc/sys/vm/swappiness", "60"), "100", "saved_swappiness")
        val governor = governor()
        trial.change(governor, "walt")
        assertNull(trial.pending.value)

        trial.isEnabled = false
        trial.change(governor, "performance")
        assertNull(trial.pending.value)
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun `boost of task groups on old kernels asks for an answer too`() {
        val trial = open()
        val boost = node("dev/stune/top-app/schedtune.boost", "10")
        trial.change(boost, "50")
        assertNotNull(trial.pending.value)
        trial.revert()
        await("not reverted") { boost.readText() == "10" }
    }

    @Test
    fun `answer survives when the app is closed before the journal is cleared`() {
        val trial = open(alive = false)
        val governor = governor()
        trial.change(governor, "performance", "cluster_0_gov")
        trial.keep()
        boot = 2
        assertFalse(open().recover())
        assertEquals("performance", tweaks.getString("cluster_0_gov", null))
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun `answer about one change does not confirm the next one`() {
        val trial = open(alive = false)
        val governor = governor()
        trial.change(governor, "performance", "cluster_0_gov")
        trial.keep()
        runBlocking {
            TweakQueue.run {
                trial.guard {
                    assertTrue(RootManager.writeNode(governor.path, "powersave").ok)
                    tweaks.edit(commit = true) { putString("cluster_0_gov", "powersave") }
                    // Телефон перезавантажився посеред дії.
                    boot = 2
                    assertTrue(open().recover())
                }
            }
        }
        assertNull(tweaks.getString("cluster_0_gov", null))
    }
}
