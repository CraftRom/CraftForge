package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BootLogTest {

    @Test
    fun `reasons of different vendors are recognized`() {
        val expected = mapOf(
            "reboot,userrequested" to BootCause.USER, "reboot,adb" to BootCause.USER, "kernel_panic,sysrq" to BootCause.PANIC,
            "watchdog,apps" to BootCause.WATCHDOG, "shutdown,thermal,battery" to BootCause.HEAT, "shutdown,battery" to BootCause.LOW_BATTERY,
            "reboot,ota" to BootCause.UPDATE, "cold,powerkey" to BootCause.POWER_ON, "hard,longkey" to BootCause.HARD_RESET,
            "strange" to BootCause.UNKNOWN, null to BootCause.UNKNOWN
        )
        expected.forEach { (reason, cause) -> assertEquals(reason, cause, BootLog.causeOf(reason)) }
    }

    @Test
    fun `only system failures are listed, newest first`() {
        val out = """
            Drop box contents: 5 entries
            2026-12-24 10:00:00 SYSTEM_TOMBSTONE (compressed text, 900 bytes)
            2026-12-24 11:00:00 data_app_crash (text, 100 bytes)
                Process: com.private.app
            2026-12-25 09:00:00 system_server_watchdog (compressed text, 5 bytes)
            2026-12-25 08:00:00 SYSTEM_BOOT (text, 5 bytes)
        """.trimIndent()
        assertEquals(
            listOf(BootLog.Event("2026-12-25 09:00:00", "system_server_watchdog"), BootLog.Event("2026-12-24 10:00:00", "SYSTEM_TOMBSTONE")),
            BootLog.parseEvents(out)
        )
    }

    @Test
    fun `personal identifiers are hidden`() {
        val text = BootLog.clean("androidboot.serialno=ab12cd mac 00:1A:2b:3c:4d:5e imei 123456789012345 at [   12.345678] cpu0")
        listOf("ab12cd", "2b:3c", "123456789012345").forEach { assertFalse(text, it in text) }
        assertTrue("12.345678" in text)
    }

    @Test
    fun `without access the failures are unknown, not absent`() {
        val report = BootLog({ error("must not run: $it") }, { PrivilegeLevel.NONE }).read()
        assertNull(report.events)
        assertFalse(report.canReadKernel)
    }

    @Test
    fun `kernel logs are shortened one by one and cleaned`() {
        val flood = (0 until 100).joinToString("\n") { "[  100.%06d] init: same message $it".format(java.util.Locale.ROOT, it) }
        var out = "== console-ramoops-0 ==\n$flood\n[  101.000000] serialno=ab12cd\n\n== dmesg-ramoops-0 ==\n[  102.000000] Kernel panic - not syncing\n"
        val log = BootLog({ RootManager.CmdResult(0, out, "") }, { PrivilegeLevel.ROOT })
        val crash = log.crash()
        assertTrue(crash, crash.startsWith("== console-ramoops-0 ==\nNo signs of a kernel crash"))
        assertTrue(crash, "== dmesg-ramoops-0 ==\nSigns of a kernel crash:" in crash)
        assertTrue(crash, "100 times" in crash && "serialno=***" in crash)

        out = "cut line\n$flood"
        val kernel = log.kernel()
        assertFalse(kernel, "cut line" in kernel)
        assertTrue(kernel, kernel.lines().size < 15)
        out = ""
        assertEquals("", log.kernel() + log.crash())
    }
}
