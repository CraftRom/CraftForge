package com.craftforge.app.util

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.CAMERA
import android.Manifest.permission.INTERNET
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class AppAccessListTest {

    private val app = RuntimeEnvironment.getApplication()
    private val commands = mutableListOf<String>()
    private var works = true

    private val list = AppAccessList(app) { command ->
        commands += command
        if (works) command.split("; ").forEach { part ->
            val words = part.split(' ')
            val info = shadowOf(app.packageManager).getInternalMutablePackageInfo(words[4].trim('\''))
            info.requestedPermissionsFlags!![info.requestedPermissions!!.indexOf(words[5])] = 0
        }
        RootManager.CmdResult(0, if (works) "" else "SecurityException: not allowed\n at x", "")
    }

    private fun install(name: String, vararg granted: String, denied: List<String> = emptyList()) = shadowOf(app.packageManager).installPackage(PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply { packageName = name; uid = 10_100; flags = ApplicationInfo.FLAG_INSTALLED }
        requestedPermissions = arrayOf(*granted, *denied.toTypedArray())
        requestedPermissionsFlags = IntArray(granted.size + denied.size) { if (it < granted.size) PackageInfo.REQUESTED_PERMISSION_GRANTED else 0 }
    })

    private fun find(name: String) = list.read().firstOrNull { it.packageName == name }

    @Test
    fun `only granted access is listed`() {
        install("x.maps", ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION, INTERNET, denied = listOf(CAMERA))
        install("x.plain", INTERNET, denied = listOf(CAMERA))
        val maps = find("x.maps")!!
        assertTrue(maps.has(AccessGroup.LOCATION) && maps.seesLocationInBackground)
        assertFalse(maps.has(AccessGroup.CAMERA))
        assertNull(find("x.plain"))
    }

    @Test
    fun `background location can be taken away alone`() {
        install("x.maps", ACCESS_FINE_LOCATION, ACCESS_BACKGROUND_LOCATION)
        assertNull(list.revoke(find("x.maps")!!, AccessGroup.LOCATION, backgroundOnly = true))
        assertEquals(listOf("pm revoke --user 0 'x.maps' $ACCESS_BACKGROUND_LOCATION 2>&1"), commands)
        assertEquals(setOf(ACCESS_FINE_LOCATION), find("x.maps")!!.granted)
        assertNull(list.revoke(find("x.maps")!!, AccessGroup.LOCATION))
        assertNull(find("x.maps"))
    }

    @Test
    fun `refusal is reported and protected apps are not touched`() {
        install("x.cam", CAMERA)
        install("com.miui.securitycenter", CAMERA)
        works = false
        assertEquals("SecurityException: not allowed", list.revoke(find("x.cam")!!, AccessGroup.CAMERA))
        commands.clear()
        val center = find("com.miui.securitycenter")!!
        assertTrue(center.isProtected)
        assertEquals("protected", list.revoke(center, AccessGroup.CAMERA))
        assertTrue(commands.isEmpty())
    }
}
