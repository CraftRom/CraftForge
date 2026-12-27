package com.craftforge.app.util

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServiceLogTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `only the latest problems are kept, one line each`() {
        val file = File(tmp.root, "log.txt")
        val log = ServiceLog(file) { 0 }
        assertTrue(log.list().isEmpty())
        log.add("Tweaks", SecurityException("denied\nsecond line"))
        assertEquals(listOf("1970-01-01T00:00:00Z Tweaks: SecurityException denied"), log.list())
        repeat(ServiceLog.MAX_LINES + 5) { log.add("Battery", "problem $it") }
        assertEquals(ServiceLog.MAX_LINES, log.list().size)
        assertTrue(ServiceLog(file).list().last().endsWith("problem ${ServiceLog.MAX_LINES + 4}"))
        log.clear()
        assertTrue(log.list().isEmpty())
    }

    @Test
    fun `a log that cannot be written does not break the service`() {
        val log = ServiceLog(File(tmp.newFile("not-a-folder"), "log.txt"))
        log.add("Tweaks", "stopped")
        assertTrue(log.list().isEmpty())
    }
}
