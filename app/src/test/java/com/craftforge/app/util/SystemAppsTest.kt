package com.craftforge.app.util

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.telecom.TelecomManager
import com.craftforge.app.shell.ShizukuAccess
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun tearDown() = ShizukuAccess.resetForTests(shell = null)

    private fun install(name: String, uid: Int = 10_100, flags: Int = 0, isEnabled: Boolean = true, isSystem: Boolean = true) = packages.installPackage(PackageInfo().apply {
        packageName = name
        applicationInfo = ApplicationInfo().apply {
            packageName = name
            this.uid = uid
            enabled = isEnabled
            sourceDir = "/product/app/$name.apk"
            this.flags = flags or (if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0) or ApplicationInfo.FLAG_HAS_CODE or ApplicationInfo.FLAG_INSTALLED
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
    fun `own apps can be disabled but never removed`() {
        install("x.game", isSystem = false)
        assertEquals(false, apps.list().single { it.packageName == "x.game" }.isSystem)
        shell("") { install("x.game", isEnabled = false, isSystem = false) }
        assertEquals("not a system app", apps.change("x.game", AppAction.REMOVE))
        assertEquals(emptyList<String>(), commands)
        assertNull(apps.change("x.game", AppAction.DISABLE))
        assertEquals(setOf("x.game"), apps.changedHere())
    }

    @Test
    fun `what is left of an uninstalled own app is not shown`() {
        remove("x.game")
        val info = packages.getInternalMutablePackageInfo("x.game").applicationInfo!!
        info.flags = info.flags and ApplicationInfo.FLAG_SYSTEM.inv()
        assertTrue(apps.list().none { it.packageName == "x.game" })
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

    private fun remove(name: String) {
        install(name)
        val info = packages.getInternalMutablePackageInfo(name)
        info.applicationInfo!!.flags = info.applicationInfo!!.flags and ApplicationInfo.FLAG_INSTALLED.inv()
    }

    @Test
    fun `set is removed when the system forbids disabling and comes back at once`() {
        install("com.miui.analytics")
        install("com.miui.msa.global")
        ShizukuAccess.resetForTests { command ->
            commands += command
            val name = command.substringAfter('\'').substringBefore('\'')
            when {
                // Частину застосунків HyperOS вимкнути не дає.
                "disable-user" in command && name == "com.miui.msa.global" -> Unit
                "disable-user" in command -> install(name, isEnabled = false)
                "uninstall" in command -> remove(name)
                else -> install(name)
            }
            RootManager.CmdResult(0, "SecurityException", "")
        }
        assertTrue(apps.turnOff(AppSet.ADS.activeIn(apps.list())).isEmpty())
        val states = apps.list().associate { it.packageName to it.state }
        assertEquals(AppState.DISABLED, states["com.miui.analytics"])
        assertEquals(AppState.REMOVED, states["com.miui.msa.global"])
        assertEquals(setOf("com.miui.analytics", "com.miui.msa.global"), apps.changedHere())
        assertTrue(AppSet.ADS.activeIn(apps.list()).isEmpty())

        assertTrue(apps.restore(apps.list().filter { it.packageName in apps.changedHere() }).isEmpty())
        assertTrue(apps.changedHere().isEmpty())
        assertEquals(2, AppSet.ADS.activeIn(apps.list()).size)
    }

    /** Так поводиться HyperOS 4 із застосунками системного розділу. */
    @Test
    fun `app that can be neither disabled nor removed is kept out of the background`() {
        install("com.miui.analytics")
        val ignored = mutableSetOf<String>()
        var works = true
        ShizukuAccess.resetForTests { command ->
            commands += command
            val name = command.substringAfter('\'').substringBefore('\'')
            when {
                "query-op" in command -> return@resetForTests RootManager.CmdResult(0, ignored.joinToString("\n").ifEmpty { "No operations." }, "")
                works && "START_FOREGROUND ignore" in command -> ignored += name
                works && "START_FOREGROUND default" in command -> ignored -= name
            }
            RootManager.CmdResult(0, "Cannot disable system packages.", "")
        }
        works = false
        assertEquals(1, apps.turnOff(AppSet.ADS.activeIn(apps.list())).size)
        assertFalse(apps.list().single { it.packageName == "com.miui.analytics" }.isQuiet)
        works = true
        assertTrue(apps.turnOff(AppSet.ADS.activeIn(apps.list())).isEmpty())
        assertTrue(commands.any { "am force-stop --user 0 'com.miui.analytics'" in it })
        val quiet = apps.list().single { it.packageName == "com.miui.analytics" }
        assertTrue(quiet.isQuiet && quiet.state == AppState.ENABLED)
        assertTrue(AppSet.ADS.activeIn(apps.list()).isEmpty())

        assertTrue(apps.restore(listOf(quiet)).isEmpty())
        assertTrue(ignored.isEmpty())
        assertFalse(apps.list().single { it.packageName == "com.miui.analytics" }.isQuiet)
    }

    @Test
    fun `sets hold nothing protected`() =
        AppSet.entries.flatMap { it.packages }.forEach { name -> assertTrue(name, name !in SystemApps.PROTECTED && SystemApps.PROTECTED_PREFIXES.none(name::startsWith)) }
}
