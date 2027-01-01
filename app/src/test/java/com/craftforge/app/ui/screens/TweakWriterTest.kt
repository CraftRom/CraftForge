package com.craftforge.app.ui.screens

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.content.edit
import com.craftforge.app.util.Advice
import com.craftforge.app.util.IO_SCHEDULER_KEYS
import com.craftforge.app.util.Recommendation
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.createFakeSu
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TweakWriterTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `recommendations write off main and report success on main`() {
        checkRecommendations(listOf(Advice.WATERMARK), null)
    }

    @Test
    fun `recommendations finish the batch and report the first error on main`() {
        checkRecommendations(listOf(Advice.WATERMARK, Advice.DIRTY_RATIO, Advice.DIRTY_BACKGROUND), Advice.DIRTY_RATIO)
    }

    private fun checkRecommendations(advice: List<Advice>, rejected: Advice?) {
        val writes = mutableListOf<Pair<Advice, Boolean>>()
        val result = CompletableDeferred<Pair<Advice, String>?>()
        val onMain = CompletableDeferred<Boolean>()
        // Без вмісту Compose щоразу дві секунди чекав би на нього, і на повільному сервері часу могло не вистачити.
        compose.setContent { }
        compose.runOnUiThread {
            applyRecommendations(advice.map { Recommendation(it, "1", "10") }, { item ->
                writes += item.advice to (Looper.myLooper() == Looper.getMainLooper())
                if (item.advice == rejected) RootManager.CmdResult(1, "", "denied")
                else if (item.advice == Advice.DIRTY_BACKGROUND) RootManager.CmdResult(1, "", "another error")
                else RootManager.CmdResult(0, "", "")
            }) { failure ->
                onMain.complete(Looper.myLooper() == Looper.getMainLooper())
                result.complete(failure)
            }
        }
        compose.waitUntil(5_000) { compose.waitForIdle(); result.isCompleted }
        assertEquals(advice, writes.map { it.first })
        assertFalse(writes.any { it.second })
        runBlocking {
            assertEquals(rejected?.let { it to "denied" }, result.await())
            assertTrue("Toast must be created on the main looper", onMain.await())
        }
    }

    @Test
    fun `value is saved even when the screen is closed during the write`() {
        val finish = CompletableDeferred<Unit>()
        var visible by mutableStateOf(true)
        lateinit var writer: TweakWriter
        compose.setContent { if (visible) writer = rememberTweakWriter() }

        compose.runOnUiThread {
            writer.run("Swappiness", "saved_swappiness", "60", onFailure = {}) {
                finish.await()
                listOf(RootManager.CmdResult(0, "60", ""))
            }
        }
        visible = false
        compose.waitForIdle()
        finish.complete(Unit)

        val prefs = TweakPrefs.open(compose.activity)
        compose.waitUntil(5_000) { compose.waitForIdle(); prefs.contains("saved_swappiness") }
        assertEquals("60", prefs.getString("saved_swappiness", null))
    }

    @Test
    fun `settings of the old scheduler are forgotten only once it is really replaced`() {
        val dir = Files.createTempDirectory("queue").toFile()
        RootManager.resetForTests(listOf(createFakeSu(dir)))
        try {
            val node = File(dir, "node").apply { writeText("10") }
            val prefs = TweakPrefs.open(compose.activity)
            prefs.edit(commit = true) { putString("saved_probe_read_expire", "200").putString("saved_vfs", "50") }
            lateinit var writer: TweakWriter
            compose.setContent { writer = rememberTweakWriter() }
            fun write(path: String) {
                val done = CompletableDeferred<Unit>()
                compose.runOnUiThread { writer.write("Scheduler", listOf(path), "20", "saved_scheduler", IO_SCHEDULER_KEYS) { done.complete(Unit) } }
                compose.waitUntil(5_000) { compose.waitForIdle(); done.isCompleted }
            }

            write(File(dir, "missing").path)
            assertEquals(setOf("saved_probe_read_expire", "saved_vfs"), TweakPrefs.saved(prefs).keys)
            write(node.path)
            assertEquals(mapOf("saved_scheduler" to "20", "saved_vfs" to "50"), TweakPrefs.saved(prefs))
        } finally {
            RootManager.resetForTests(emptyList())
            dir.deleteRecursively()
        }
    }

    @Test
    fun `an exception in a write is reported as a refusal`() {
        lateinit var writer: TweakWriter
        compose.setContent { writer = rememberTweakWriter() }
        var failures = 0
        var successes = 0
        compose.runOnUiThread {
            writer.run("A", "saved_broken", "1", onFailure = { failures++ }) { error("boom") }
            writer.run("B", "saved_whole", "2", onFailure = { failures++ }, onSuccess = { successes++ }) { listOf(RootManager.CmdResult(0, "2", "")) }
        }
        compose.waitUntil(5_000) { compose.waitForIdle(); successes == 1 }
        assertEquals(1, failures)
        val prefs = TweakPrefs.open(compose.activity)
        assertFalse(prefs.contains("saved_broken"))
        assertEquals("2", prefs.getString("saved_whole", null))
    }

    @Test
    fun `an exception in one recommendation does not stop the others`() {
        val written = Collections.synchronizedList(mutableListOf<Advice>())
        var error: Pair<Advice, String>? = null
        compose.setContent { }
        compose.runOnUiThread {
            applyRecommendations(listOf(Advice.WATERMARK, Advice.DIRTY_RATIO).map { Recommendation(it, "1", "10") }, { item ->
                if (item.advice == Advice.WATERMARK) error("boom")
                written += item.advice
                RootManager.CmdResult(0, "", "")
            }) { error = it }
        }
        compose.waitUntil(5_000) { compose.waitForIdle(); error != null }
        assertEquals(Advice.WATERMARK to "boom", error)
        assertEquals(listOf(Advice.DIRTY_RATIO), written.toList())
    }

    @Test
    fun `quick choices are written in the order they were made`() {
        val written = Collections.synchronizedList(mutableListOf<Int>())
        compose.runOnUiThread { repeat(30) { launchTweak { Thread.sleep((30L - it) / 4); written += it } } }
        val deadline = System.nanoTime() + 5_000_000_000
        while (written.size < 30 && System.nanoTime() < deadline) {
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals((0 until 30).toList(), written.toList())
    }
}
