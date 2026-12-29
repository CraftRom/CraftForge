package com.craftforge.app.util

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsShellTest {

    private val resolver = RuntimeEnvironment.getApplication().contentResolver
    private val viaShell = mutableListOf<String>()
    private var isGranted = true
    private val settings = SettingsShell(resolver, { isGranted }) { viaShell += it; RootManager.CmdResult(0, "shell", "") }

    @Test
    fun `secure and global settings need no shell`() {
        assertEquals("null", settings("settings get secure miui_refresh_rate").out)
        assertTrue(settings("settings put secure miui_refresh_rate 60; settings put global hide_gesture_line '1'").ok)
        assertEquals("60", Settings.Secure.getString(resolver, "miui_refresh_rate"))
        assertEquals("60\n1", settings("settings get secure miui_refresh_rate; settings get global hide_gesture_line").out)
        assertTrue(viaShell.isEmpty())
    }

    @Test
    fun `everything else still goes to the shell`() {
        val others = listOf("settings put system peak_refresh_rate 60", "settings put secure a 1; settings put system b 1", "getprop ro.x", "settings put global a \$(id)")
        others.forEach { assertEquals("shell", settings(it).out) }
        isGranted = false
        settings("settings get secure a")
        assertEquals(others + "settings get secure a", viaShell)
        assertNull("nothing is written halfway", Settings.Secure.getString(resolver, "a"))
    }

    @Test
    fun `refresh rate survives without a shell only when it is not a system key`() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("shell", 0)
        assertTrue(RefreshRates(prefs, { true }, settings).worksWithoutShell())
        Settings.System.putString(resolver, "user_refresh_rate", "120")
        assertTrue(!RefreshRates(prefs, { true }, settings).worksWithoutShell())
        assertTrue(!RefreshRates(prefs, { false }, settings).worksWithoutShell())
    }
}
