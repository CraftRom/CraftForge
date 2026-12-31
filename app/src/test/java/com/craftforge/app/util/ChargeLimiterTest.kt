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
    private fun limiter(watchSec: Int = 60) = ChargeLimiter(token, saved, tmp.root.path, watchSec)
    private val saved get() = File(tmp.root, "threshold")
    private fun boot(id: String) = File(tmp.root, "proc/sys/kernel/random/boot_id").apply { parentFile!!.mkdirs() }.writeText(id)
    private fun threshold(value: String) = node("charge_control_end_threshold", value)

    /** Замість [value] у вузлі лишається [kept]: драйвер відкинув запис або округлив його. */
    private fun fakeWrite(value: Int, kept: Int) = RootManager.resetForTests(
        listOf(createFakeSu(tmp.newFolder(), "printf() { if [ \"\$2\" = $value ]; then builtin printf $kept; else builtin printf \"\$@\"; fi; }; export -f printf"))
    )

    @Before
    fun setUp() {
        boot("boot-1")
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder())))
    }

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

    /** Ядра Samsung: 0 після завантаження означає «без межі». */
    @Test
    fun `samsung charging stops by its own limit`() {
        val limit = node("batt_full_capacity", "0")
        val slate = node("batt_slate_mode", "0")
        val limiter = limiter()
        assertTrue(limiter.update(50, 80))
        assertEquals("80", limit.readText())
        assertTrue(limiter.release())
        assertEquals("0", limit.readText())

        assertTrue(limiter.update(50, 100))
        assertEquals("0", limit.readText())
        // Захист батареї в налаштуваннях телефона суворіший за межу застосунку.
        limit.writeText("80")
        assertTrue(limiter.update(50, 90))
        assertEquals("80", limit.readText())
        assertEquals("0", slate.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `older kernels and other makers have their own nodes`() {
        val nodes = mapOf(
            "sys/devices/platform/soc/soc:google,charger/charge_stop_level" to listOf("100", "80"),
            "sys/class/power_supply/battery/mmi_charging_enable" to listOf("1", "0"),
            "sys/class/oplus_chg/battery/mmi_charging_enable" to listOf("1", "0"),
            "sys/class/qcom-battery/input_suspend" to listOf("0", "1"),
            "sys/class/power_supply/battery/batt_slate_mode" to listOf("0", "1")
        )
        nodes.forEach { (path, values) ->
            val node = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(values[0]) }
            val limiter = limiter()
            assertTrue(path, limiter.update(80, 80))
            assertEquals(path, values[1], node.readText())
            assertTrue(path, limiter.release())
            assertEquals(path, values[0], node.readText())
            node.delete()
        }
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
        while (token.exists() && System.nanoTime() < deadline) Thread.sleep(50)
        assertEquals("0", node.readText())
        assertFalse(limiter().isActive)
        // The next pause belongs to firmware, even if the app restarts below the limit.
        node.writeText("1")
        val restarted = limiter()
        assertTrue(restarted.update(72, 80))
        assertTrue(restarted.release())
        assertEquals("1", node.readText())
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
        fakeWrite(80, kept = 100)
        val node = node("charging_enabled", "1")
        assertTrue(limiter().update(80, 80))
        assertEquals("0", node.readText())
    }

    @Test
    fun `a firmware pause is never claimed or released by the app`() {
        val switch = node("charging_enabled", "0")
        val limiter = limiter()
        assertTrue(limiter.update(90, 80))
        assertFalse(token.exists())
        assertTrue(limiter.update(70, 80))
        assertTrue(limiter.release())
        assertEquals("0", switch.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `observing a switch below the limit does not authorize a later resume`() {
        val switch = node("input_suspend", "0")
        val limiter = limiter()
        assertTrue(limiter.update(60, 80))
        switch.writeText("1")
        assertTrue(limiter.release())
        assertEquals("1", switch.readText())
    }

    @Test
    fun `a released watchdog leaves later firmware pauses alone`() {
        val switch = node("charging_enabled", "1")
        node("capacity", "83")
        val limiter = limiter(watchSec = 1)
        assertTrue(limiter.update(83, 80))
        assertEquals("0", switch.readText())
        assertTrue(limiter.release())
        assertFalse(limiter.isActive)
        assertEquals("1", switch.readText())
        switch.writeText("0")
        Thread.sleep(1500)
        assertEquals("0", switch.readText())
        assertFalse(limiter().isActive)
    }

    @Test
    fun `the maker threshold comes back instead of 100`() {
        val node = threshold("85")
        val limiter = limiter()
        assertTrue(limiter.update(50, 80))
        assertEquals("80", node.readText())
        assertTrue(limiter.update(50, 70))
        assertEquals("70", node.readText())
        assertTrue(limiter.release())
        assertEquals("85", node.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `a new process still knows the maker threshold`() {
        val node = threshold("85")
        limiter().update(50, 80)
        val next = limiter()
        assertTrue(next.isActive)
        assertTrue(next.update(50, 75))
        assertTrue(limiter().release())
        assertEquals("85", node.readText())
        assertFalse(limiter().isActive)
    }

    @Test
    fun `a stricter threshold set by firmware later is left alone`() {
        val node = threshold("85")
        val limiter = limiter()
        limiter.update(50, 80)
        node.writeText("75")
        assertTrue(limiter.update(50, 80))
        assertEquals("75", node.readText())
        assertTrue(limiter.release())
        assertEquals("75", node.readText())
    }

    @Test
    fun `firmware change right before the release is not overwritten`() {
        val node = threshold("85")
        val limiter = limiter()
        limiter.update(50, 80)
        node.writeText("90")
        assertTrue(limiter.release())
        assertEquals("90", node.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `a looser firmware threshold is limited again and becomes the original`() {
        val node = threshold("85")
        val limiter = limiter()
        limiter.update(50, 80)
        node.writeText("100")
        assertTrue(limiter.update(50, 80))
        assertEquals("80", node.readText())
        assertTrue(limiter.release())
        assertEquals("100", node.readText())
    }

    @Test
    fun `the limit never raises the maker threshold`() {
        val node = threshold("85")
        val limiter = limiter()
        assertTrue(limiter.update(50, 90))
        assertEquals("85", node.readText())
        assertFalse(limiter.isActive)
        limiter.update(50, 70)
        assertTrue(limiter.update(50, 90))
        assertEquals("85", node.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `without root the original waits for the next attempt`() {
        val node = threshold("85")
        val limiter = limiter()
        limiter.update(50, 80)
        RootManager.resetForTests(emptyList())
        assertFalse(limiter.release())
        assertTrue(limiter.isActive)
        assertEquals("80", node.readText())
        RootManager.resetForTests(listOf(createFakeSu(tmp.newFolder())))
        assertTrue(limiter().release())
        assertEquals("85", node.readText())
    }

    @Test
    fun `a rejected restoration stays pending`() {
        val node = threshold("85")
        limiter().update(50, 80)
        fakeWrite(85, kept = 80)
        val limiter = limiter()
        assertFalse(limiter.release())
        assertTrue(limiter.isActive)
        setUp()
        assertTrue(limiter.release())
        assertEquals("85", node.readText())
    }

    @Test
    fun `a record from before the reboot is not applied`() {
        val node = threshold("85")
        limiter().update(50, 80)
        boot("boot-2")
        RootManager.clearNodeCaches()
        // Після перезавантаження такий самий поріг міг задати сам телефон.
        assertTrue(limiter().release())
        assertEquals("80", node.readText())
        assertFalse(limiter().isActive)
    }

    @Test
    fun `a process killed between saving and writing loses nothing`() {
        val node = threshold("85")
        val path = "/sys/class/power_supply/battery/charge_control_end_threshold"
        saved.writeText("boot-1\n$path\n85\n85,80")
        assertTrue(limiter().release())
        assertEquals("85", node.readText())
        // Те саме під час зміни межі з 80 на 70.
        for (value in listOf("80", "70")) {
            node.writeText(value)
            saved.writeText("boot-1\n$path\n85\n80,70")
            assertTrue(limiter().release())
            assertEquals("85", node.readText())
        }
    }

    @Test
    fun `an unknown original or boot leaves the threshold alone`() {
        val node = threshold("0")
        assertFalse(limiter().isSupported())
        assertFalse(limiter().update(90, 80))
        assertEquals("0", node.readText())
        node.writeText("85")
        File(tmp.root, "proc/sys/kernel/random/boot_id").delete()
        RootManager.clearNodeCaches()
        assertFalse(limiter().update(90, 80))
        assertEquals("85", node.readText())
    }

    @Test
    fun `a threshold rounded by the driver is put back`() {
        val node = threshold("85")
        fakeWrite(80, kept = 78)
        val limiter = limiter()
        assertFalse(limiter.update(50, 80))
        assertEquals("85", node.readText())
        assertFalse(limiter.isActive)
    }

    @Test
    fun `a new process resumes the node it paused, not the first one it finds`() {
        val threshold = threshold("100")
        val switch = node("charging_enabled", "1")
        fakeWrite(80, kept = 100)
        assertTrue(limiter().update(80, 80))
        assertEquals("0", switch.readText())
        assertTrue(limiter().release())
        assertEquals("1", switch.readText())
        assertEquals("100", threshold.readText())
    }

    @Test
    fun `a pause left by the previous version is resumed`() {
        val switch = node("charging_enabled", "0")
        token.writeText("123456")
        assertTrue(limiter().release())
        assertEquals("1", switch.readText())
        assertFalse(limiter().isActive)
    }
}
