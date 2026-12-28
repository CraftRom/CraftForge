package com.craftforge.app.shell

import com.craftforge.app.util.RootManager
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrivilegedTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val asked get() = File(tmp.root, "asked").run { if (exists()) readLines().size else 0 }

    @After
    fun tearDown() {
        ShizukuAccess.resetForTests(null)
        RootManager.resetForTests(emptyList())
    }

    /** Пауза після відмови минула, тож su дозволено питати знову. */
    private fun waitForRetry() = ReflectionHelpers.setField(RootManager, "lastSuFailureNanos", System.nanoTime() - 60_000_000_000)

    @Test
    fun `refused root is not asked again for every Shizuku command`() {
        val su = File(tmp.root, "su").apply { writeText("#!/bin/sh\necho x >> ${tmp.root}/asked\nexit 1\n"); setExecutable(true) }
        RootManager.resetForTests(listOf(su.path))
        ShizukuAccess.resetForTests { RootManager.CmdResult(0, "shell", "") }
        repeat(3) {
            assertEquals("shell", Privileged.exec("true").out)
            assertEquals(PrivilegeLevel.SHELL, Privileged.level())
            waitForRetry()
        }
        assertEquals(1, asked)

        ShizukuAccess.resetForTests(null)
        assertEquals(PrivilegeLevel.NONE, Privileged.level())
        assertEquals("without Shizuku root is the only way", 2, asked)
    }
}
