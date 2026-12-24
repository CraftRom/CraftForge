package com.craftforge.app.data

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.craftforge.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HiddenSettingsResolverTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun install(className: String, exported: Boolean, permission: String? = null) {
        shadowOf(app.packageManager).addOrUpdateActivity(ActivityInfo().apply {
            packageName = "com.miui.securitycenter"
            name = className
            this.exported = exported
            this.permission = permission
        })
    }

    private fun resolver(sdk: Int = 35, isXiaomi: Boolean = true) = HiddenSettingsResolver(app, sdk, isXiaomi)

    private fun installAction(action: String, packageName: String, className: String, isSystem: Boolean = true) {
        val component = ComponentName(packageName, className)
        val packages = shadowOf(app.packageManager)
        packages.addOrUpdateActivity(ActivityInfo().apply {
            this.packageName = packageName
            name = className
            exported = true
            applicationInfo = ApplicationInfo().apply {
                this.packageName = packageName
                flags = if (isSystem) ApplicationInfo.FLAG_SYSTEM else 0
            }
        })
        packages.addIntentFilterForActivity(component, IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) })
    }

    private fun access(id: String) = resolver().resolve().firstOrNull { it.setting.id == id }?.access

    @Test
    fun `access is decided by what the device allows`() {
        install("com.miui.permcenter.autostart.AutoStartManagementActivity", exported = true)
        install("com.miui.permcenter.wakepath.WakePathManagerActivity", exported = true, permission = "com.miui.CLOSED")
        install("com.miui.permcenter.privacymanager.SpecialPermissionInterceptActivity", exported = false)

        assertEquals(HiddenAccess.DIRECT, access("autostart"))
        assertEquals(HiddenAccess.ROOT, access("wake_path"))
        assertEquals(HiddenAccess.ROOT, access("special_permissions"))
        assertNull(access("game_turbo"))
    }

    @Test
    fun `an older open screen is preferred over a newer closed one`() {
        install("com.miui.permcenter.shutdown.ShutDownPasswordActivity", exported = true, permission = "com.miui.CLOSED")
        install("com.miui.permcenter.settings.ShutDownPasswordActivity", exported = true)
        val found = resolver().resolve().single { it.setting.id == "shutdown_password" }
        assertEquals(HiddenAccess.DIRECT, found.access)
        assertNull(resolver().open(found))
        assertEquals(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.settings.ShutDownPasswordActivity"),
            shadowOf(app).nextStartedActivity.component
        )
    }

    @Test
    fun `screens of xiaomi are hidden on other firmware`() {
        install("com.miui.permcenter.autostart.AutoStartManagementActivity", exported = true)
        installAction("android.settings.DARK_THEME_SETTINGS", "com.android.settings", "com.android.settings.Dark")

        assertEquals(listOf("autostart", "dark_theme"), resolver(isXiaomi = true).resolve().map { it.setting.id })
        assertEquals(listOf("dark_theme"), resolver(isXiaomi = false).resolve().map { it.setting.id })
        assertTrue(resolver(isXiaomi = false).codes.all { it.origin == HiddenOrigin.ANDROID })
        assertTrue(resolver(isXiaomi = true).codes.size > resolver(isXiaomi = false).codes.size)
    }

    @Test
    fun `each android version gets its own screen`() {
        installAction("com.android.settings.NAVIGATION_MODE_SETTINGS", "com.android.settings", "com.android.settings.Mode")
        installAction("com.android.settings.GESTURE_NAVIGATION_SETTINGS", "com.android.settings", "com.android.settings.Gesture")
        installAction("android.settings.COLOR_MODE_SETTINGS", "com.android.settings", "com.android.settings.Color")
        fun found(sdk: Int) = resolver(sdk).resolve().associate { it.setting.id to it.component.shortClassName }

        assertEquals(mapOf("navigation" to ".Gesture"), found(33))
        assertEquals(mapOf("navigation" to ".Mode"), found(34))
        assertEquals(mapOf("navigation" to ".Mode", "color_mode" to ".Color"), found(36))
    }

    @Test
    fun `only system apps can offer a screen`() {
        installAction("android.settings.DARK_THEME_SETTINGS", "com.example.fake", "com.example.fake.Main", isSystem = false)
        assertTrue(resolver().resolve().isEmpty())
    }

    @Test
    fun `the needed item is highlighted`() {
        installAction("android.settings.WIRELESS_SETTINGS", "com.android.settings", "com.android.settings.Network")
        val found = resolver().resolve().single()
        assertEquals("private_dns", found.setting.id)
        assertNull(resolver().open(found))
        val started = shadowOf(app).nextStartedActivity
        assertEquals("android.settings.WIRELESS_SETTINGS", started.action)
        assertEquals("private_dns_settings", started.getStringExtra(":settings:fragment_args_key"))
    }

    @Test
    fun `failure to open is reported, not thrown`() {
        installAction("android.settings.DARK_THEME_SETTINGS", "com.android.settings", "com.android.settings.Dark")
        val target = resolver().resolve().single()
        fun failing(error: RuntimeException) = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun startActivity(intent: Intent?) = throw error
        }
        listOf(
            ActivityNotFoundException() to app.getString(R.string.hidden_error_missing),
            SecurityException("denied") to app.getString(R.string.hidden_error_denied),
            IllegalStateException("busy") to "busy"
        ).forEach { (error, text) -> assertEquals(text, HiddenSettingsResolver(failing(error), 35, true).open(target)) }
    }

    @Test
    fun `firmware decides, not the phone brand`() {
        fun isXiaomi(vararg props: Pair<String, String>, packages: Boolean = false) =
            DeviceFacts.isXiaomiRom(DeviceFacts.detectRom { props.toMap()[it].orEmpty() }) { packages }
        assertTrue(isXiaomi("ro.miui.ui.version.name" to "V140"))
        assertTrue(isXiaomi("ro.mi.os.version.name" to "OS3.0"))
        assertTrue(isXiaomi(packages = true))
        assertFalse(isXiaomi())
        assertFalse(isXiaomi("ro.lineage.version" to "23.0", "ro.miui.ui.version.name" to "V140", packages = true))
        assertFalse(isXiaomi("ro.build.version.oneui" to "80000", packages = true))
    }

    @Test
    fun `every package is declared for visibility`() {
        val declared = java.io.File("src/main/AndroidManifest.xml").readText()
        HiddenSettingsCatalog.settings.flatMap { it.targets }.forEach { target ->
            val name = when (target) {
                is HiddenTarget.Component -> target.packageName
                is HiddenTarget.Action -> target.action
            }
            assert("\"$name\"" in declared) { name }
        }
        val ids = HiddenSettingsCatalog.settings.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `screens the phone cannot use are not offered`() {
        installAction("android.settings.ADVANCED_MEMORY_PROTECTION_SETTINGS", "com.android.settings", "com.android.settings.Memtag")
        fun found(value: String) = HiddenSettingsResolver(app, 36, true) { if (it == "ro.arm64.memtag.bootctl_settings_toggle") value else "" }.resolve()
        assertTrue(found("").isEmpty())
        assertTrue(found("0").isEmpty())
        assertEquals("memory_protection", found("1").single().setting.id)
    }

    @Test
    fun `an item is offered only where the page has it`() {
        installAction("android.intent.action.POWER_USAGE_SUMMARY", "com.miui.securitycenter", "com.miui.powercenter.PowerMainActivity")
        assertTrue(resolver().resolve().isEmpty())
        installAction("android.intent.action.POWER_USAGE_SUMMARY", "com.android.settings", "com.android.settings.Power")
        assertEquals("adaptive_battery", resolver().resolve().single().setting.id)
    }
}
