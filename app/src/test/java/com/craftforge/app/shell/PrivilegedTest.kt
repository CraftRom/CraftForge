package com.craftforge.app.shell

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.pm.PermissionInfo
import androidx.test.core.app.ApplicationProvider
import com.craftforge.app.R
import com.craftforge.app.util.AutoTrigger
import com.craftforge.app.util.BootLog
import com.craftforge.app.util.KernelOperationNotifier
import com.craftforge.app.util.ModeRules
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.ShizukuNeeds
import com.craftforge.app.util.SystemMode
import com.craftforge.app.util.SystemModes
import com.craftforge.app.util.createFakeSu
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
        ShizukuAccess.resetForTests(shell = null)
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

        ShizukuAccess.resetForTests(shell = null)
        assertEquals(PrivilegeLevel.NONE, Privileged.level())
        assertEquals("without Shizuku root is the only way", 2, asked)
    }

    private fun shell(command: String) = RootManager.execPlain(command, 5)

    /** [RootManager] питає про права командою `id -u`. */
    private fun rootShell(command: String) = if (command == "id -u") RootManager.CmdResult(0, "0", "") else shell(command)

    private fun startShizuku(uid: Int, shell: (String) -> RootManager.CmdResult) {
        RootManager.shizukuRoot = ShizukuAccess::execAsRoot
        ShizukuAccess.resetForTests(uid, shell)
    }

    @Test
    fun `Shizuku started with root gives kernel access when su is refused`() {
        val node = File(tmp.root, "node").apply { writeText("1") }
        RootManager.resetForTests(emptyList())
        assertFalse(RootManager.hasRoot())
        startShizuku(0, ::rootShell)
        assertTrue(RootManager.adoptShizukuRoot())
        assertEquals("a longer answer would lose its end", BootLog.SHIZUKU_BYTES, BootLog.answerLimit())
        assertEquals(PrivilegeLevel.ROOT, Privileged.level())
        assertTrue(RootManager.writeNode(node.path, "5").ok)
        assertEquals("5", node.readText())

        ShizukuAccess.resetForTests(shell = null)
        RootManager.forgetShizukuRoot()
        assertEquals(false, RootManager.rootState)
    }

    @Test
    fun `Shizuku without root does not pass for root`() {
        RootManager.resetForTests(emptyList())
        startShizuku(2000, ::rootShell)
        assertFalse(RootManager.hasRoot())
        assertFalse(RootManager.adoptShizukuRoot())
        assertEquals(PrivilegeLevel.SHELL, Privileged.level())
    }

    @Test
    fun `su is preferred and lost Shizuku is noticed by the next command`() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        startShizuku(0, ::rootShell)
        assertTrue(RootManager.hasRoot())
        assertFalse(RootManager.adoptShizukuRoot())
        assertEquals(BootLog.ROOT_BYTES, BootLog.answerLimit())

        RootManager.resetForTests(emptyList())
        startShizuku(0, ::rootShell)
        assertTrue(RootManager.hasRoot())
        ShizukuAccess.resetForTests(shell = null)
        val result = RootManager.execRoot("true")
        assertFalse(result.ok)
        assertTrue("the choice of the user must survive", RootManager.isTemporary(result.err))
        assertEquals(false, RootManager.rootState)
    }

    @Test
    fun `broken connection is not a refusal of the kernel`() {
        RootManager.resetForTests(emptyList())
        startShizuku(0) { RootManager.CmdResult(-1, "", "android.os.DeadObjectException") }
        assertTrue(RootManager.isTemporary(ShizukuAccess.execAsRoot("true", 5)!!.err))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `renamed Shizuku is found by the permission it declares`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertNull(ShizukuAccess.managerPackage(app))
        shadowOf(app.packageManager).addPermissionInfo(PermissionInfo().apply { name = "moe.shizuku.manager.permission.API_V23"; packageName = "com.example.fork" })
        assertEquals("com.example.fork", ShizukuAccess.managerPackage(app))
    }

    @Test
    fun `only old Shizuku cannot grant access on Android 17`() {
        assertTrue(listOf("13.6.0.r1086.2650830c", "13.5.4", "12.9.9").all(ShizukuAccess::isBefore17))
        assertFalse(listOf("13.6.1", "13.7.0.r11", "14.0.0", "", "debug").any(ShizukuAccess::isBefore17))
    }

    @Test
    fun `features that stopped with Shizuku are named`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        RootManager.resetForTests(emptyList())
        RootManager.hasRoot()
        val modes = SystemModes.get(app)
        try {
            assertEquals(emptyList<Int>(), ShizukuNeeds.missing(app))
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            modes.setRules(ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.SCREEN_OFF)))
            assertEquals(listOf(R.string.modes_title), ShizukuNeeds.missing(app))
            assertTrue(ShizukuNeeds.isNeededAfterBoot(app))
            val notifications = app.getSystemService(NotificationManager::class.java)
            runBlocking { ShizukuNeeds.remindAfterBoot(app, waitMs = 0) }
            assertEquals(1, notifications.activeNotifications.size)
            KernelOperationNotifier.hideShizukuNeeded(app)
            assertEquals(0, notifications.activeNotifications.size)
            // Із цим дозволом енергозбереження працює й саме, а темна тема — ні.
            shadowOf(app).grantPermissions(Manifest.permission.WRITE_SECURE_SETTINGS)
            assertEquals(emptyList<Int>(), ShizukuNeeds.missing(app))
            modes.setRules(ModeRules(true, mapOf(SystemMode.DARK_THEME to AutoTrigger.SCREEN_OFF)))
            assertEquals(listOf(R.string.modes_title), ShizukuNeeds.missing(app))
            ShizukuAccess.resetForTests { RootManager.CmdResult(0, "", "") }
            assertEquals(emptyList<Int>(), ShizukuNeeds.missing(app))
        } finally {
            modes.setRules(ModeRules())
        }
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
