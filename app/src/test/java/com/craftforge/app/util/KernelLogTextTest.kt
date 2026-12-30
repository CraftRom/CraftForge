package com.craftforge.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KernelLogTextTest {

    private val flood = "init: Control message: Could not find 'android.hardware.biometrics.fingerprint@2.1::IBiometricsFingerprint/default' for ctl.interface_start from pid: 526 (/system/system_ext/bin/hwservicemanager)"
    private fun at(index: Int, text: String) = "[%5d.%06d] %s".format(java.util.Locale.ROOT, 4729 + index / 100, index % 100 * 10_000, text)

    @Test
    fun `one message repeated by a broken service does not hide the others`() {
        val lines = (0 until 400).map { at(it, if (it == 250) "init: Service 'vendor.perfservice' (pid 6962) received SIGSYS" else flood) }
        val text = KernelLogText.compact(lines.joinToString("\n"), isDamaged = false)
        assertTrue(text, "vendor.perfservice" in text)
        assertTrue(text, "399 times, 100 per second: init: Control message" in text)
        assertTrue(text, "Covers 4729.0 - 4732.99 s" in text)
        assertTrue(text, "393 more like the previous message" in text)
        assertTrue(text, text.lines().size < 20)
        assertTrue(text, text.endsWith(lines.last()))
    }

    @Test
    fun `a log without a flood stays as it was`() {
        val lines = (0 until 20).map { at(it, "cpu$it: online") } + at(20, "usb 1-1: new device")
        val text = KernelLogText.compact(lines.joinToString("\n"), isDamaged = false)
        assertTrue(text, text.endsWith(lines.joinToString("\n")))
        assertFalse(text, "Repeated" in text)
        assertEquals("", KernelLogText.compact("\n\n", isDamaged = true))
    }

    @Test
    fun `letters damaged in memory do not break the grouping`() {
        val damaged = (0 until 200).map { index ->
            val chars = at(index, flood).toCharArray()
            if (index % 2 == 1) listOf(20, 40 + index % 30, 90 + index % 50, 170).forEach { chars[it] = '\u0007' }
            String(chars)
        }
        val other = at(200, flood.replace("biometrics.fingerprint@2.1::IBiometricsFingerprint", "gnss@2.1::IGnss"))
        val panic = at(201, "Kernel panic - not syncing: Fatal exception")
        val text = KernelLogText.compact((damaged + other).joinToString("\n") + panic, isDamaged = true)
        assertTrue(text, "200 times: init" in text)
        assertTrue("a different message is kept: $text", "IGnss" in text)
        assertTrue("glued lines are split: $text", text.lines().last() == panic)
        assertTrue(text, "Signs of a kernel crash:\n  $panic" in text)
        assertFalse(text, '\u0007' in text)
    }

    @Test
    fun `a cut first line does not name the whole group`() {
        val cut = flood.drop(6)
        val text = KernelLogText.compact((listOf(cut) + (1..50).map { at(it, flood) }).joinToString("\n"), isDamaged = true)
        assertTrue(text, "51 times: $flood" in text)
    }

    @Test
    fun `a sudden end is told from a normal restart`() {
        fun end(last: String) = KernelLogText.compact(at(0, "usb 1-1: new device") + "\n" + at(1, last), isDamaged = true, isWhole = true)
        assertTrue("breaks off suddenly" in end("NVT-ts spi3.1: SPI transfer failed: -5"))
        assertFalse("breaks off suddenly" in end("reboot: Restarting system with command 'userrequested'"))
        assertFalse("breaks off suddenly" in end("Kernel panic - not syncing"))
        assertFalse("the log may end earlier", "breaks off" in KernelLogText.compact(at(0, "usb"), isDamaged = true))
    }

    @Test
    fun `distance is limited`() {
        assertTrue(KernelLogText.isClose("abcdef", "abXdef", 1))
        assertTrue(KernelLogText.isClose("abcdef", "abdef", 1))
        assertFalse(KernelLogText.isClose("abcdef", "aXXdef", 1))
        assertFalse(KernelLogText.isClose("abc", "abcdef", 2))
        assertTrue(KernelLogText.isClose("", "ab", 2))
    }
}
