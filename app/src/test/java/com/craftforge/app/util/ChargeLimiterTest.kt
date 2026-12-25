package com.craftforge.app.util

import java.io.File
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
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChargeLimiterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val battery get() = File(tmp.root, "sys/class/power_supply/battery").apply { mkdirs() }
    private val token get() = File(tmp.root, "token")
    private fun node(name: String, value: String) = File(battery, name).apply { writeText(value) }
    private fun limiter(watchSec: Int = 60) = ChargeLimiter(token, tmp.root.path, watchSec)

    @Before
    fun setUp() = RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder())))

    @After
    fun tearDown() = RootManager.resetForTests(emptyList())

    @Test
    fun `charging stops at the limit and resumes lower`() {
        val node = node("charging_enabled", "1")
        val limiter = limiter()
        fun at(percent: Int) = node.apply { assertTrue(limiter.update(percent, 80)) }.readText()
        assertEquals(listOf("1", "0", "0", "0", "1", "1", "0"), listOf(79, 80, 79, 76, 75, 79, 80).map(::at))
        assertTrue(limiter.isActive)
        assertTrue(limiter.release())
        assertEquals("1", node.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `kernel that knows the threshold gets only it`() {
        val threshold = node("charge_control_end_threshold", "100")
        val switch = node("charging_enabled", "1")
        val limiter = limiter()
        assertTrue(limiter.update(95, 80))
        assertEquals("80", threshold.readText())
        assertEquals("1", switch.readText())
        limiter.release()
        assertEquals("100", threshold.readText())
    }

    @Test
    fun `charging returns without the app when the level drops`() {
        val node = node("input_suspend", "0")
        val capacity = node("capacity", "80")
        assertTrue(limiter(watchSec = 1).update(80, 80))
        assertEquals("1", node.readText())
        Thread.sleep(1_500)
        assertEquals("1", node.readText())
        capacity.writeText("75")
        val deadline = System.nanoTime() + 10_000_000_000
        while (node.readText() != "0" && System.nanoTime() < deadline) Thread.sleep(50)
        assertEquals("0", node.readText())
    }

    @Test
    fun `new app process takes over the stopped charging`() {
        val node = node("charging_enabled", "1")
        limiter().update(80, 80)
        val next = limiter()
        assertTrue(next.isActive)
        assertTrue(next.update(78, 80))
        assertEquals("0", node.readText())
        next.update(75, 80)
        assertEquals("1", node.readText())
    }

    @Test
    fun `nothing is offered without a node`() {
        node("capacity", "80")
        assertFalse(limiter().isSupported())
        assertFalse(limiter().update(90, 80))
    }

    @Test
    fun `node that rejects writes gives way to the next one`() {
        // Ядро приймає запис, але лишає своє значення.
        File(battery, "charge_control_end_threshold").apply { writeText("100") }
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder(), "printf() { [ \"\$2\" = 80 ] || builtin printf \"\$@\"; }; export -f printf")))
        val node = node("charging_enabled", "1")
        assertTrue(limiter().update(80, 80))
        assertEquals("0", node.readText())
    }
}
