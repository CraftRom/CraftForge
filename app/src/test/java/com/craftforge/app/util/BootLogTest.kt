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
}
