package com.craftforge.app.util

import com.craftforge.app.R
import com.craftforge.app.util.LogNotes.Crash
import com.craftforge.app.util.LogNotes.CrashReason
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogNotesTest {

    private val resources = RuntimeEnvironment.getApplication().resources
    private val notes = LogNotes(resources, "com.craftforge.app")
    private fun text(id: Int, vararg args: Any) = resources.getString(id, *args)

    /** Уривок справжнього журналу після оновлення: частина літер зіпсована. */
    private val update = """
        2026-12-30 21:32:31 SYSTEM_LAST_KMSG (compressed text, 17580 bytes)
        No signs of a kernel crash in the kept part.

        [786584.703230][    T1] init: Shutdown service� Ue�entd
        ['86584.861918]Z    T1] init� Reboop ending, ju-`ing to kerneL
        [786585.062718][    C5] VendorHooks: CPU5: stopping
        [786585.062901][    C5] Call trace:

        Boot info:
        Last boot reason: reboot,ota
    """.trimIndent()

    private fun kernel(log: String) = notes.event("SYSTEM_LAST_KMSG", log)

    @Test
    fun `a planned restart is named and stopped cores are explained`() {
        assertEquals(listOf(text(R.string.note_restart_update), text(R.string.note_stopped_cores)), kernel(update))
        assertEquals(text(R.string.note_restart_user), kernel(update.replace("reboot,ota", "reboot,userrequested")).first())
        assertEquals(text(R.string.note_restart_user), notes.restart("[    1.000000] reboot: Restarting system", BootCause.USER).single())
    }

    @Test
    fun `a restart is not called planned without proof`() {
        val none = emptyList<String>()
        assertEquals(none, kernel(update.replace("reboot,ota", "reboot")))
        assertEquals(none, kernel(update.replace("reboot,ota", "watchdog,apps")))
        assertEquals(none, kernel(update.replace("Call trace:", "Kernel panic - not syncing")))
        // Журнал обривається, а слово shutdown є лише в назві причини.
        assertEquals(none, kernel("[    1.000000] init: working\nLast boot reason: shutdown,userrequested"))
    }

    @Test
    fun `a crash of another app is told apart from ours`() {
        fun crash(process: String) = notes.event("system_app_crash", """
            2026-12-30 21:47:25 system_app_crash (text, 2224 bytes)
            Process: $process
            PID: 13947
            Crash-Handler: com.android.internal.os.RuntimeInit${'$'}KillApplicationHandler

            android.content.ActivityNotFoundException: No Activity found to handle Intent { act=x }
            	at android.app.Instrumentation.checkStartActivityResult(Instrumentation.java:2523)
        """.trimIndent())
        val terminal = "com.android.virtualization.terminal"
        assertEquals(listOf(text(R.string.note_other_app, terminal), text(R.string.note_no_handler)), crash(terminal))
        assertEquals(listOf(text(R.string.note_no_handler)), crash("com.craftforge.app:service"))
        assertEquals(emptyList<String>(), notes.event("SYSTEM_TOMBSTONE", "Process: x"))
    }

    private val logcat = listOf(
        "FATAL EXCEPTION: main", "Process: com.first, PID: 10",
        "java.lang.RuntimeException: Unable to start: java.lang.OutOfMemoryError", "\tat a.b.SecurityException.c(X.java:1)",
        "Caused by: java.lang.SecurityException: Permission Denial", "\t... 11 more",
        "*** FATAL EXCEPTION IN SYSTEM PROCESS: main", "java.lang.OutOfMemoryError: Failed to allocate",
        "FATAL EXCEPTION: main", "Process: com.second, PID: 12", "java.lang.IllegalStateException: SecurityException in text",
        "pid: 5, tid: 5, name: third  >>> com.third <<<"
    ).joinToString("\n", prefix = "--------- beginning of crash\n") { "12-30 21:47:25.785 E/AndroidRuntime(13947): $it" }

    @Test
    fun `each crash of logcat gets its own reason`() {
        assertEquals(
            listOf(Crash("com.first", CrashReason.PERMISSION), Crash("com.second", null), Crash("com.third", CrashReason.NATIVE)),
            LogNotes.crashes(logcat)
        )
        assertEquals(
            listOf(
                text(R.string.note_own_absent), "com.third: " + text(R.string.note_native), "com.second",
                "com.first: " + text(R.string.note_permission)
            ),
            notes.appCrashes(logcat)
        )
        assertEquals(text(R.string.note_own_among), notes.appCrashes(logcat.replace("com.first", "com.craftforge.app")).first())
        assertEquals(emptyList<String>(), notes.appCrashes("--------- beginning of crash"))
    }

    @Test
    fun `an exception inside another class is recognized`() {
        val log = "Process: a.b\nandroid.app.RemoteServiceException\$ForegroundServiceDidNotStartInTimeException: Context.startForegroundService()"
        assertEquals(CrashReason.SERVICE, LogNotes.crashes(log).single().reason)
    }
}
