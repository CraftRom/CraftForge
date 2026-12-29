package com.craftforge.app.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppControlsTest {

    private val app: Context = RuntimeEnvironment.getApplication()
    private val commands = mutableListOf<String>()
    private var level = "10"
    private var uids = "none"
    private var obeys = true
    private val controls = AppControls(app) { command ->
        commands += command
        val out = when {
            "get-standby-bucket" in command -> level
            "set-standby-bucket" in command -> "".also { if (obeys) level = "40" }
            "netpolicy list" in command -> "Restrict background blacklisted UIDs: $uids"
            "netpolicy add" in command -> "".also { if (obeys) uids = "10100 10201" }
            "netpolicy remove" in command -> "".also { uids = "10100" }
            else -> ""
        }
        RootManager.CmdResult(0, out, "")
    }

    @Before
    fun setUp() = listOf("x.game" to 10201, "com.miui.home" to 10202).forEach { (name, id) ->
        shadowOf(app.packageManager).installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                uid = id
                sourceDir = "/data/app/$name"
                flags = ApplicationInfo.FLAG_INSTALLED
            }
        })
    }

    @Test
    fun `changes are read back`() {
        val game = listOf("x.game")
        assertEquals(AppControlState(StandbyBucket.ACTIVE, false), controls.read(game))
        assertNull(controls.setBucket(game, StandbyBucket.RARE))
        assertNull(controls.setDataRestricted(game, true))
        assertEquals(AppControlState(StandbyBucket.RARE, true), controls.read(game))
        assertNull(controls.setDataRestricted(game, false))
        assertNull(controls.stop(game))
        assertTrue(commands.last(), commands.last().startsWith("am force-stop --user 0 "))
        obeys = false
        assertEquals("code 0", controls.setBucket(game, StandbyBucket.RESTRICTED))
        assertEquals("code 0", controls.setDataRestricted(game, true))
    }

    @Test
    fun `apps the phone needs are left alone`() {
        val home = listOf("com.miui.home")
        assertNull(controls.read(home))
        assertEquals("protected", controls.stop(home))
        assertEquals("protected", controls.setBucket(home, StandbyBucket.RARE))
        assertEquals("protected", controls.setDataRestricted(home, true))
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `unknown answers are not taken for a state`() {
        level = "5"
        assertNull(controls.read(listOf("x.game"))!!.bucket)
        assertNull(AppControls.parseUids("Error: unknown list"))
        assertEquals(emptySet<Int>(), AppControls.parseUids("Restrict background blacklisted UIDs: none"))
        assertEquals(setOf(10123, 10200), AppControls.parseUids("Restrict background blacklisted UIDs: 10123 10200 "))
    }
}
