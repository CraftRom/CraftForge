package com.craftforge.app.util

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.provider.Settings
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.craftforge.app.shell.ShizukuAccess
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsReportTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var root: File

    private fun node(path: String, value: String) =
        File(root, path).apply { parentFile!!.mkdirs(); writeText(value) }

    @Before
    fun setUp() {
        root = folder.newFolder("fs")
        RootManager.resetForTests(listOf(createFakeSu(folder.root)))
    }

    @After
    fun tearDown() = RootManager.resetForTests(listOf("su"))

    @Test
    fun `report lists nodes with modes and the disk behind data`() {
        node("sys/devices/system/cpu/cpufreq/policy4/scaling_governor", "walt\n")
        node("proc/sys/walt/sched_upmigrate", "95\t85\n")
        node("proc/mounts", "/dev/block/dm-52 /data f2fs rw 0 0\n/dev/x /cache ext4 rw 0 0\n")
        node("sys/block/sdc/size", "100\n")
        node("sys/block/loop0/size", "1\n")
        TweakPrefs.open(app).edit { putString("saved_swappiness", "60"); putBoolean("run_on_boot", true) }

        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, Regex("6\\d\\d /sys/devices/system/cpu/cpufreq/policy4/scaling_governor = walt").containsMatchIn(report))
        assertTrue(report, "/proc/sys/walt/sched_upmigrate = 95 85" in report)
        assertTrue(report, "/dev/block/dm-52 /data" in report)
        assertFalse(report, "/cache" in report)
        assertTrue(report, "sdc sectors=100" in report)
        assertFalse(report, "loop0" in report)
        assertTrue(report, "data disk:" in report)
        assertTrue(report, "gpu driver: -" in report)
        assertTrue(report, "saved_swappiness = 60" in report)
        assertFalse(report, "run_on_boot" in report)
    }

    /** Без них не зрозуміти, чому схема запропонувала саме таке. */
    @Test
    fun `report explains what the schemes were calculated from`() {
        node("proc/meminfo", "MemTotal: 2896112 kB")
        node("dev/memcg/apps/memory.swappiness", "60")
        node("sys/module/process_reclaim/parameters/pressure_max", "70")
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "schemes: DeviceTraits(ramKb=2896112" in report)
        assertTrue(report, "/dev/memcg/apps/memory.swappiness = 60" in report)
        assertTrue(report, "pressure_max = 70" in report)
    }

    @Test
    fun `report does not touch thresholds that lock the ones of task groups`() {
        node("proc/sys/walt/sched_upmigrate", "95\n")
        node("proc/sys/walt/sched_early_upmigrate", "90\n")
        node("proc/sys/walt/sched_boost", "0\n")
        node("proc/sys/walt/cluster0/sched_topapp_updownmigrate", "80\t70\n")
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "/proc/sys/walt/sched_upmigrate: skipped" in report)
        assertTrue(report, "/proc/sys/walt/sched_early_upmigrate: skipped" in report)
        assertTrue(report, "/proc/sys/walt/sched_boost = 0" in report)
    }

    @Test
    fun `report without root says why and still lists readable nodes`() {
        val su = File(folder.root, "denied").apply { writeText("#!/bin/sh\necho 'Permission denied' >&2\nexit 1\n"); setExecutable(true) }
        RootManager.resetForTests(listOf(su.path))
        node("sys/devices/system/cpu/cpufreq/policy4/scaling_governor", "walt\n")
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "denied: refused, Permission denied" in report)
        assertTrue(report, "policy4/scaling_governor = walt" in report)
        assertTrue(report, "service: stopped" in report)
    }

    @Test
    fun `report works without root and does not contain the user given name`() {
        RootManager.resetForTests(listOf("/nonexistent/su"))
        Settings.Global.putString(app.contentResolver, Settings.Global.DEVICE_NAME, "Private name")
        // Не "/": на машині збірки є власні диски, і звіт показав би їх.
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue("no root access" in report)
        assertTrue(report, "/nonexistent/su: not found" in report)
        assertTrue(report, "data disk: needs root" in report)
        node("sys/block/sda/queue/scheduler", "none\n")
        assertTrue("data disk: needs root" in DiagnosticsReport(root.path).build(app))
        assertFalse("Private name" in report)
    }

    @Test
    fun `empty and closed places are named instead of looking absent`() {
        RootManager.resetForTests(listOf("/nonexistent/su"))
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "== Saved tweaks ==\n-\n" in report)
        assertTrue(report, "== Crashes ==\n-\n" in report)
        assertTrue(report, "use by apps: needs root or Shizuku" in report)
        assertTrue(report, "/sys/block: nothing to list" in report)
        assertFalse(report, "sectors=" in report)
    }

    @Test
    fun `a folder that cannot be listed is told from an absent one`() {
        RootManager.resetForTests(listOf("/nonexistent/su"))
        node("sys/class/power_supply/battery/type", "Battery\n")
        val folder = File(root, "sys/class/power_supply")
        folder.setReadable(false, false)
        // Для root заборон немає, тож відтворити це може лише звичайний користувач.
        assumeTrue(folder.list() == null)
        try {
            val report = DiagnosticsReport(root.path).build(app)
            assertTrue(report, "- /sys/class/power_supply/*/type: not listed" in report)
            assertFalse(report, "/sys/class/thermal/thermal_zone*" in report)
        } finally {
            folder.setReadable(true, false)
        }
    }

    @Test
    fun `a closed disk does not hide the ones after it`() {
        node("sys/block/sda/size", "100\n")
        // Посилання в нікуди тут поводиться так само, як диск, закритий SELinux.
        Files.createSymbolicLink(File(root, "sys/block/dm-1").toPath(), File(root, "closed").toPath())
        File(root, "sys/block/dm-2").mkdirs()
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "sda sectors=100" in report)
        assertTrue(report, "denied: dm-1 dm-2\n" in report)
        assertFalse(report, "nothing to list" in report)
    }

    @Test
    fun `apps without internet are counted but not named`() {
        // Заборону для невстановленого застосунку прибрав би запуск самого CraftForge, який триває у фоні.
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = "private.app"
            applicationInfo = ApplicationInfo().apply { packageName = "private.app" }
        })
        app.getSharedPreferences("NetBlocks", Context.MODE_PRIVATE).edit { putStringSet("blocked", setOf("private.app")) }
        assertEquals(setOf("private.app"), NetBlocks.get(app).blocked())
        val report = DiagnosticsReport(root.path).build(app)
        assertTrue(report, "== Internet blocks ==\napps 1\n" in report)
        assertFalse(report, "private.app" in report)
    }

    @Test
    fun `an error in one section does not lose the others`() {
        val broken = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getSystemService(name: String): Any? = if (name == POWER_SERVICE) error("private.name") else super.getSystemService(name)
        }
        val report = DiagnosticsReport(root.path).build(broken)
        assertTrue(report, "failed: IllegalStateException" in report)
        assertFalse(report, "private.name" in report)
        assertTrue(report, "== Block devices ==" in report)
    }

    @Test
    fun `shizuku adds what the app cannot read`() {
        RootManager.resetForTests(listOf("/nonexistent/su"))
        node("proc/sys/vm/swappiness", "60\n")
        val commands = mutableListOf<String>()
        ShizukuAccess.resetForTests { command ->
            commands += command
            val out = if ("swappiness" in command) "644 ${root.path}/proc/sys/vm/swappiness: denied\n444 ${root.path}/proc/swaps = zram0" else ""
            RootManager.CmdResult(0, out, "")
        }
        try {
            val report = DiagnosticsReport(root.path).build(app)
            assertTrue(report, "as shell and as the app" in report)
            assertTrue(report, "/proc/sys/vm/swappiness = 60" in report)
            assertTrue(report, "444 /proc/swaps = zram0" in report)
            assertFalse(report, "swappiness: denied" in report)
            assertTrue(commands.isNotEmpty())
        } finally {
            ShizukuAccess.resetForTests(shell = null)
        }
    }
}
