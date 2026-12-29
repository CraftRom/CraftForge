package com.craftforge.app.util

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenDensityTest {

    private val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("density", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(Dispatchers.IO)

    @Volatile
    private var override: Int? = null

    private var size = "Physical size: 1080x2400"
    private var panel = 440

    @Volatile
    private var hasAccess = true

    private fun store(trialMs: Long = 60_000) = ScreenDensity(prefs, trialMs) { command ->
        if (!hasAccess) return@ScreenDensity RootManager.CmdResult(-1, "", "no_shizuku")
        when (val value = command.substringAfter("wm density").trim()) {
            "" -> Unit
            "reset" -> override = null
            else -> override = value.toInt()
        }
        RootManager.CmdResult(0, "$size\nPhysical density: $panel" + (override?.let { "\nOverride density: $it" } ?: ""), "")
    }

    @Test
    fun `change without an answer is undone`() {
        override = 420
        val store = store(trialMs = 50)
        assertTrue(store.change(396, scope))
        val deadline = System.nanoTime() + 10_000_000_000
        while (store.isInterrupted && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals("the value before, not the factory one", 420, override)
        assertNull(store.state.value.until)
    }

    @Test
    fun `confirmed change stays`() {
        val store = store()
        store.change(396, scope)
        assertTrue(store.state.value.until != null)
        store.keep()
        assertFalse(store.isInterrupted)
        store().recover()
        assertEquals(396, override)
        assertTrue(store.change(null, scope))
        assertNull(override)
    }

    @Test
    fun `interrupted change is undone at the next start`() {
        store().change(396, scope)
        hasAccess = false
        val next = store()
        next.recover()
        assertTrue("still remembered", next.isInterrupted)
        hasAccess = true
        next.recover()
        assertNull(override)
        assertFalse(next.isInterrupted)
    }

    @Test
    fun `second change before an answer keeps the first original`() {
        val store = store()
        store.change(396, scope)
        store.change(374, scope)
        assertTrue(store.revert())
        assertNull(override)
        hasAccess = false
        assertFalse(store.change(396, scope))
    }

    @Test
    fun `lowered resolution keeps its own factory density`() {
        // Панель QHD+, яка показує FHD+: так роблять One UI та HyperOS.
        size = "Physical size: 1440x3088\nOverride size: 1080x2316"
        panel = 600
        override = 450
        val store = store()
        assertEquals(Density(600, 450, stock = 450), store.read())
        assertTrue(store.change(405, scope))
        store.keep()
        assertTrue(store.change(null, scope))
        assertEquals("not the density of the panel", 450, override)
        store.keep()
        assertTrue(store.change(null, scope))
        assertFalse("nothing to confirm", store.isInterrupted)
    }

    @Test
    fun `extreme sizes are not offered`() {
        // 1080 px, 440 dpi: ширина 392 dp.
        val phone = ScreenDensity.options(440, 1080)
        assertTrue(phone.isNotEmpty() && phone.all { 1080 * 160 / it in 320..599 })
        assertTrue(ScreenDensity.options(320, 1600).all { 1600 * 160 / it >= 320 })
    }
}
