package com.craftforge.app.util

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.telecom.TelecomManager
import com.craftforge.app.shell.ShizukuAccess
import java.util.Locale
import org.junit.After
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
import org.robolectric.shadows.ShadowTelephony

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35])
class SystemAppsTest {

    private val app = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(app.packageManager)
    private val apps = SystemApps(app)
    private val commands = mutableListOf<String>()

    @Before
    fun setUp() = RootManager.resetForTests(emptyList())

    @After
    fun tearDown() = ShizukuAccess.resetForTests(null)

    private fun install(name: String, uid: Int = 10_100, flags: Int = 0, isEnabled: Boolean = true) = packages.installPackage(PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply {
            packageName = name
            this.uid = uid
            enabled = isEnabled
            sourceDir = "/product/app/$name.apk"
            this.flags = flags or ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_HAS_CODE or ApplicationInfo.FLAG_INSTALLED
        }
    })

    private fun shell(answer: String, effect: () -> Unit = {}) = ShizukuAccess.resetForTests { command ->
        commands += command
        effect()
        RootManager.CmdResult(0, answer, "")
    }

    @Test
    fun `apps the phone cannot live without are protected`() {
        install("com.miui.analytics")
        install("com.miui.securitycenter")
        install("com.vendor.radio", uid = 1001)
        install("com.vendor.persistent", flags = ApplicationInfo.FLAG_PERSISTENT)
        install("com.android.providers.media")
        val byName = apps.list().associateBy { it.packageName }
        assertEquals(false, byName.getValue("com.miui.analytics").isProtected)
        listOf("com.miui.securitycenter", "com.vendor.radio", "com.vendor.persistent", "com.android.providers.media").forEach {
            assertTrue(it, byName.getValue(it).isProtected)
        }
        shell("")
        assertEquals("protected", apps.change("com.miui.securitycenter", AppAction.DISABLE))
        assertEquals("protected", apps.change("com.miui.securitycenter", AppAction.REMOVE))
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `result is taken from the system and not from the answer`() {
        install("com.miui.analytics")
        shell("Package new state: disabled-user") { install("com.miui.analytics", isEnabled = false) }
        assertNull(apps.change("com.miui.analytics", AppAction.DISABLE))
        assertEquals(listOf("pm disable-user --user 0 'com.miui.analytics' 2>&1"), commands)
        assertEquals(AppState.DISABLED, apps.list().single { it.packageName == "com.miui.analytics" }.state)

        shell("java.lang.SecurityException: not allowed")
        assertEquals("java.lang.SecurityException: not allowed", apps.change("com.miui.analytics", AppAction.ENABLE))
    }

    @Test
    fun `commands do not depend on the language of the phone`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
            assertEquals("pm enable --user 10 'x.y'", AppAction.ENABLE.commandFor(10, "x.y"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `chosen phone and message apps are protected`() {
        install("com.vendor.dialer")
        install("com.vendor.sms")
        shadowOf(app.getSystemService(TelecomManager::class.java)).setDefaultDialerPackage("com.vendor.dialer")
        ShadowTelephony.ShadowSms.setDefaultSmsPackage("com.vendor.sms")
        val byName = apps.list().associateBy { it.packageName }
        assertTrue(byName.getValue("com.vendor.dialer").isProtected)
        assertTrue(byName.getValue("com.vendor.sms").isProtected)
    }
}
