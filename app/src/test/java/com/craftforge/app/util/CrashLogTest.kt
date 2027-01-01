package com.craftforge.app.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrashLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `only the latest crashes are kept and system ones are merged`() {
        var now = 1_700_000_000_000
        val log = CrashLog(tmp.root, { listOf(CrashLog.Crash(1_700_000_000_055, "ANR")) }) { now }
        repeat(8) { now += 10; log.add("crash $it") }
        assertEquals(listOf("crash 7", "crash 6", "crash 5", "ANR", "crash 4"), log.list().map { it.text })
        assertEquals(5, tmp.root.listFiles()!!.size)
        log.clear()
        assertEquals(listOf("ANR"), log.list().map { it.text })
    }

    @Test
    fun `uncaught exception is written and passed on`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val passed = mutableListOf<Throwable>()
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, error -> passed += error }
            val log = CrashLog(tmp.root, { emptyList() })
            log.install()
            Thread { error("boom") }.apply { start(); join() }
            assertEquals(1, passed.size)
            assertTrue("boom" in log.list().single().text)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun `background error is written and does not reach the process`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        val passed = mutableListOf<Throwable>()
        var isTold = false
        val log = CrashLog(tmp.root, { emptyList() })
        CrashLog.default = log
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, error -> passed += error }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CrashLog.handler("Test") { isTold = true })
            runBlocking {
                scope.launch { error("boom") }.join()
                scope.launch { }.join()
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
            CrashLog.default = null
        }
        assertTrue(passed.isEmpty())
        assertTrue(isTold)
        assertTrue("Test\njava.lang.IllegalStateException: boom" in log.list().single().text)
    }

    @Test
    fun `failed load gives no data, and leaving the screen still stops it`() = runBlocking {
        val log = CrashLog(tmp.root, { emptyList() })
        CrashLog.default = log
        try {
            assertEquals("data", CrashLog.loadOrNull("Test") { "data" })
            repeat(3) { assertEquals(null, CrashLog.loadOrNull<String>("Load") { error("boom") }) }
            var isOver = false
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                CrashLog.loadOrNull<String>("Test") { awaitCancellation() }
                isOver = true
            }
            job.cancelAndJoin()
            assertEquals(false, isOver)
            assertEquals("cancellation is not an error, and a repeated one is written once", 1, log.list().size)
        } finally {
            CrashLog.default = null
        }
    }

    @Test
    fun `repeated crash is described once`() {
        fun crash(time: Long, id: String) = CrashLog.Crash(time, "CraftForge v1\nat a.b\nSuppressed: g: [q{Cancelling}@$id, Main]")
        val text = CrashLog.describe(listOf(crash(3_000, "4b7ced2"), CrashLog.Crash(2_000, "ANR"), crash(1_000, "849d7a1")))
        assertEquals(2, text.size)
        assertTrue(text[0], text[0].startsWith("1970-01-01T00:00:03Z CraftForge v1"))
        assertTrue(text[0], "the same earlier: 1970-01-01T00:00:01Z" in text[0])
        assertTrue(text[1], "ANR" in text[1])
    }

    @Test
    fun `the exact reason of an exit is named and the rest of the text is left out`() {
        val exit = "ApplicationExitInfo(timestamp=1/1/26, 1:00 AM pid=1 reason=13 (OTHER KILLS BY SYSTEM) subreason=%s status=0 description=other.app state=empty)"
        assertEquals(" (remove task)", CrashLog.detail(exit.format("22 (REMOVE TASK)")))
        assertEquals("", CrashLog.detail(exit.format("0 (UNKNOWN)")))
        assertEquals("", CrashLog.detail("another format"))
    }

    @Test
    fun `memory that was not measured is not shown as zero`() {
        // Android 17 до QPR2 називає причину лише в описі.
        assertTrue(CrashLog.isMemoryLimit(17, null))
        assertTrue(CrashLog.isMemoryLimit(android.app.ApplicationExitInfo.REASON_OTHER, "MemoryLimiter:AnonSwap limit"))
        assertFalse(CrashLog.isMemoryLimit(android.app.ApplicationExitInfo.REASON_OTHER, "stop"))
        assertEquals(", pss 2 MB", CrashLog.memory(2_048, 4_096))
        assertEquals(", rss 4 MB", CrashLog.memory(0, 4_096))
        assertEquals("", CrashLog.memory(0, 0))
    }
}
