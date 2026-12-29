package com.craftforge.app.shell

import com.craftforge.app.util.RootManager
import com.craftforge.app.util.createFakeSu
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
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

    @Test
    fun `long command does not hold the shared root session`() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        assertEquals("1", Privileged.exec("echo 1").out)
        val started = File(tmp.root, "started")
        val finish = File(tmp.root, "finish")
        val long = CompletableFuture.supplyAsync { Privileged.execLong("touch $started; while [ ! -e $finish ]; do sleep 0.05; done; echo done", 20) }
        val deadline = System.nanoTime() + 10_000_000_000
        while (!started.exists() && System.nanoTime() < deadline) Thread.sleep(5)
        // Поки перша ще триває, інші мають отримувати відповідь.
        assertEquals("2", Privileged.exec("echo 2", timeoutSec = 5).out)
        finish.createNewFile()
        assertEquals("done", long.get(10, TimeUnit.SECONDS).out)
    }
}
