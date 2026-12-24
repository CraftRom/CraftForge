package com.craftforge.app.data

import android.app.Application
import android.content.ComponentName
import android.content.pm.ActivityInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun access(id: String) = HiddenSettingsResolver(app).resolve().firstOrNull { it.setting.id == id }?.access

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
        val found = HiddenSettingsResolver(app).resolve().single { it.setting.id == "shutdown_password" }
        assertEquals(HiddenAccess.DIRECT, found.access)
        assertNull(HiddenSettingsResolver(app).open(found))
        assertEquals(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.settings.ShutDownPasswordActivity"),
            shadowOf(app).nextStartedActivity.component
        )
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
}
