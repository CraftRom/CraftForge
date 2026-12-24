package com.craftforge.app.util

import android.content.pm.PackageInfo
import android.os.PowerManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundAccessTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private val access = BackgroundAccess(app)

    @After
    fun tearDown() = RootManager.resetForTests(listOf("su"))

    @Test
    fun `blocked autostart is found and allowed`() {
        val log = File(folder.root, "log")
        val state = File(folder.root, "state").apply { writeText("ignore") }
        val prelude = """
            cmd() {
              echo "${'$'}*" >> ${log.path}
              case "${'$'}*" in
                "appops get "*) echo "MIUIOP(10008): ${'$'}(cat ${state.path})";;
                "appops set "*" 10008 allow") printf allow > ${state.path};;
              esac
            }
            export -f cmd
        """.trimIndent()
        RootManager.resetForTests(listOf(createFakeSu(folder.root, prelude)))
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        assertFalse("not MIUI", access.isLimited(isPrivileged = true))

        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = "com.miui.securitycenter" })
        assertTrue(access.isLimited(isPrivileged = true))
        access.allow()
        assertFalse(access.isLimited(isPrivileged = true))
        assertEquals(1, log.readLines().count { it == "deviceidle whitelist +${app.packageName}" })
    }

    @Test
    fun `battery limit is reported without root`() = assertTrue(access.isLimited(isPrivileged = false))
}
