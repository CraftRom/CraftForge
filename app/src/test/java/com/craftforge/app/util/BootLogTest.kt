package com.craftforge.app.util

import com.craftforge.app.shell.PrivilegeLevel
import com.craftforge.app.shell.ShellService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BootLogTest {

    @Test
    fun `reasons of different vendors are recognized`() {
        val expected = mapOf(
            "reboot,userrequested" to BootCause.USER, "reboot,adb" to BootCause.USER, "kernel_panic,sysrq" to BootCause.PANIC,
            "watchdog,apps" to BootCause.WATCHDOG, "shutdown,thermal,battery" to BootCause.HEAT, "shutdown,battery" to BootCause.LOW_BATTERY,
            "reboot,ota" to BootCause.UPDATE, "cold,powerkey" to BootCause.POWER_ON, "hard,longkey" to BootCause.HARD_RESET,
            "strange" to BootCause.UNKNOWN, "reboot" to BootCause.UNKNOWN, null to BootCause.UNKNOWN
        )
        expected.forEach { (reason, cause) -> assertEquals(reason, cause, BootLog.causeOf(reason)) }
    }

    /** Назви з bootstat: коли Android причини не впізнає, він ставить `reboot,` перед назвою від завантажувача. */
    @Test
    fun `a fault is not called a normal restart`() {
        val expected = mapOf(
            "reboot,undervoltage" to BootCause.POWER_LOSS, "reboot,uvlo,pmic,main" to BootCause.POWER_LOSS,
            "reboot,powerloss" to BootCause.POWER_LOSS, "reboot,smpl_timeout,pmic,main" to BootCause.POWER_LOSS,
            "reboot,tsd,pmic,sub" to BootCause.HEAT,
            "reboot,ocp,pmic,if" to BootCause.UNKNOWN, "reboot,rescueparty" to BootCause.UNKNOWN,
            "reboot,dm-verity_device_corrupted" to BootCause.UNKNOWN, "reboot,userspace_failed,shutdown_aborted" to BootCause.UNKNOWN,
            "reboot,unknown12" to BootCause.UNKNOWN, "reboot,kernel_power_off_charging__reboot_system" to BootCause.UNKNOWN,
            "reboot,changed" to BootCause.UNKNOWN,
            "reboot,bootloader" to BootCause.USER, "reboot,factory_reset" to BootCause.USER, "shutdown,userrequested" to BootCause.USER,
            "reboot,userspace_failed,watchdog_triggered" to BootCause.WATCHDOG, "reboot,unattended,ota" to BootCause.UPDATE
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

    @Test
    fun `a kernel log kept as a system failure is shortened too`() {
        val flood = (0 until 300).joinToString("\n") { "[65708.%06d] init: Could not find the service".format(java.util.Locale.ROOT, it) }
        val out = "Drop box contents: 5 entries\n========================================\n2026-12-30 16:27:19 SYSTEM_LAST_KMSG (compressed text, 3346 bytes)\n" +
            "isPrevious: true\nKernel: Linux version 4.19.325\n\n[[TRUNCATED]]\nnd the service\n$flood\n[65709.074741] NVT-ts spi3.1: SPI transfer failed: -5\n\nBoot info:\nLast boot reason: reboot"
        val log = BootLog({ RootManager.CmdResult(0, out, "") }, { PrivilegeLevel.ROOT })
        val text = log.details(BootLog.Event("2026-12-30 16:27:19", "SYSTEM_LAST_KMSG"))
        assertTrue(text, text.startsWith("2026-12-30 16:27:19 SYSTEM_LAST_KMSG"))
        listOf("300 times", "breaks off suddenly", "Linux version 4.19.325", "SPI transfer failed", "Last boot reason: reboot").forEach { assertTrue(it, it in text) }
        assertTrue(text, text.lines().size < 30)
        assertTrue(log.details(BootLog.Event("2026-12-30 16:27:19", "SYSTEM_TOMBSTONE")).lines().size > 300)
    }

    @get:Rule
    val tmp = TemporaryFolder()

    /** Відповідь Shizuku обрізається з кінця, тож усі файли разом мають у неї вміститися. */
    @Test
    fun `the end of every crash file survives the Shizuku limit`() {
        val folder = tmp.newFolder("sys", "fs", "pstore")
        listOf("console-ramoops-0", "dmesg-ramoops-0").forEach { name ->
            java.io.File(folder, name).writeText("[    1.000000] old\n".repeat(20_000) + "[    2.000000] last of $name\n")
        }
        var length = 0
        val log = BootLog(
            { command -> RootManager.execPlain(command, 10).let { length = it.out.length; it.copy(out = it.out.take(ShellService.MAX_CHARS)) } },
            { PrivilegeLevel.ROOT }, tmp.root.path, { BootLog.SHIZUKU_BYTES }
        )
        val crash = log.crash()
        assertTrue("$length", length in 100_000..ShellService.MAX_CHARS)
        listOf("console", "dmesg").forEach { assertTrue(crash.takeLast(300), "last of $it-ramoops-0" in crash) }
    }

    @Test
    fun `failure details are asked by time and tag and cleaned`() {
        var asked = ""
        val out = "Drop box contents: 5 entries\nMax entries: 1000\n\n========================================\n2026-12-25 09:00:00 system_server_watchdog (text, 5 bytes)\nSubject: Blocked in handler\nserial=ab12cd"
        val log = BootLog({ asked = it; RootManager.CmdResult(0, out, "") }, { PrivilegeLevel.SHELL })
        val text = log.details(BootLog.Event("2026-12-25 09:00:00", "system_server_watchdog"))
        assertTrue(asked, asked.startsWith("dumpsys dropbox --print 2026-12-25 09:00:00 "))
        assertTrue(text, text.startsWith("2026-12-25 09:00:00 system_server_watchdog"))
        assertTrue(text, "Blocked in handler" in text && "ab12cd" !in text)
    }
}
