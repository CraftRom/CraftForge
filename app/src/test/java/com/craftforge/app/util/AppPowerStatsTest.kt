package com.craftforge.app.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppPowerStatsTest {

    private val app: Context = RuntimeEnvironment.getApplication()
    private val restricted = mutableSetOf<String>()
    private var usage = ""
    private var obeys = true
    private val commands = mutableListOf<String>()

    private val stats = AppPowerStats(app) { command ->
        commands += command
        when {
            "query-op" in command -> ok(restricted.joinToString("\n").ifEmpty { "No operations." })
            "appops set" in command -> ok("").also {
                if (obeys) command.split("; ").forEach { part ->
                    val name = part.substringAfter("--user 0 ").substringBefore(' ').trim('\'')
                    if ("ignore" in part) restricted += name else restricted -= name
                }
            }
            "--charged" in command -> ok(usage)
            else -> RootManager.CmdResult(1, "", "Unknown option")
        }
    }

    private fun ok(out: String) = RootManager.CmdResult(0, out, "")

    private fun install(name: String, uid: Int) = shadowOf(app.packageManager).run {
        installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply {
                packageName = name
                this.uid = uid
                this.name = name
                nonLocalizedLabel = name.substringAfterLast('.')
                sourceDir = "/data/app/$name"
                flags = ApplicationInfo.FLAG_INSTALLED
            }
        })
        setPackagesForUid(uid, name)
    }

    @Test
    fun `both report formats are understood`() {
        val new = AppPowerStats.parse("    Capacity: 5000, Computed drain: 1000, actual drain: 900-1100\n    UID u0a123: 45.6 fg: 12.1 ( screen=30 )\n    UID 1000: 156\n    UID u10a5: 3\n    UID u0a123: 9 fg: 1")
        assertEquals(mapOf(10123 to 45.6, 1000 to 156.0, 1010005 to 3.0), new.byUid)
        assertEquals(1000.0, new.total, 0.0)
        val old = AppPowerStats.parse("    Uid u0a7: 20.5 ( cpu=20.5 )\n  Uid 0: 4")
        assertEquals(mapOf(10007 to 20.5, 0 to 4.0), old.byUid)
        assertEquals(24.5, old.total, 0.0)
        assertTrue(AppPowerStats.parse("garbage\nuid x: 5").byUid.isEmpty())
    }

    @Test
    fun `apps are sorted by drain and restricted ones are never lost`() {
        install("x.big", 10201)
        install("x.small", 10202)
        install("x.quiet", 10203)
        restricted += "x.quiet"
        usage = "Capacity: 5000, Computed drain: 200\nUID u0a202: 10\nUID u0a201: 100\nUID 1000: 20\nUID 0: 5\nUID u0a999: 50"
        val list = stats.list()!!
        assertEquals(listOf("big", null, "small", "quiet"), list.map { it.name })
        assertEquals(listOf(0.5, 0.125, 0.05, null), list.map { it.share })
        assertEquals(listOf("x.quiet"), list.filter { it.isRestricted }.map { it.key })
    }

    @Test
    fun `restriction is verified and undone`() {
        install("x.big", 10201)
        usage = "UID u0a201: 100"
        val target = stats.list()!!.single()
        assertNull(stats.setRestricted(target, true))
        assertTrue(stats.list()!!.single().isRestricted)
        assertNull(stats.setRestricted(target, false))
        assertTrue(restricted.isEmpty())
        obeys = false
        assertEquals("code 0", stats.setRestricted(target, true))
    }

    @Test
    fun `apps the phone needs are not restricted`() {
        install("com.miui.home", 10201)
        usage = "UID u0a201: 100"
        val target = stats.list()!!.single()
        assertTrue(target.isProtected)
        assertEquals("protected", stats.setRestricted(target, true))
        assertTrue(commands.none { "appops set" in it })
    }

    @Test
    fun `without access there is no list`() = assertNull(AppPowerStats(app) { RootManager.CmdResult(-1, "", "no_shizuku") }.list())
}
