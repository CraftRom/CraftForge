package com.craftforge.app.util

import org.junit.Assert.assertEquals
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
}
