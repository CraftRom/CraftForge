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
    private val advisor by lazy { Recommendations(tmp.root.path) }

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
}
