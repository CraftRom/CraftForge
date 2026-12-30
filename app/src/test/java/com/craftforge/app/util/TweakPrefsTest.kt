package com.craftforge.app.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TweakPrefsTest {
    @Test
    fun legacyThermalOverridesStayInactive() {
        val prefs = TweakPrefs.open(RuntimeEnvironment.getApplication() as Context)
        prefs.edit { putString("saved_thermal", "0") }
        assertFalse(TweakPrefs.isTweakKey("saved_thermal"))
        assertEquals(null, CpuTweak.THERMAL.saved(prefs))
        assertFalse("saved_thermal" in TweakPrefs.saved(prefs))
        for (path in CpuTweak.THERMAL.nodes) {
            assertEquals("false", RootManager.writeCommand(path, "0"))
            assertEquals("thermal_protected", RootManager.writeNode(path, "0").err)
        }
    }


    @Test
    fun `reset forgets tweaks but keeps app settings`() {
        val prefs = TweakPrefs.open(RuntimeEnvironment.getApplication() as Context)
        prefs.edit {
            putString("saved_swappiness", "60")
            putString("cluster_4_max_khz", "1804800")
            putString("core_7_online", "0")
            putString("saved_mc", "2")
            putBoolean(BootGuard.KEY_RUN_ON_BOOT, true)
        }
        assertEquals(2, TweakPrefs.savedCount(prefs))

        TweakPrefs.replaceSaved(prefs, emptyMap())

        assertEquals(0, TweakPrefs.savedCount(prefs))
        assertFalse(prefs.contains("core_7_online"))
        assertTrue(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false))
    }

    @Test
    fun `crossing the other saved limit keeps the last choice after reboot`() {
        val prefs = TweakPrefs.open(org.robolectric.RuntimeEnvironment.getApplication())
        fun save(isMax: Boolean, value: Long) = TweakPrefs.saveFrequencyLimit(prefs, "min", "max", isMax, value)
        fun saved() = prefs.getString("min", null) to prefs.getString("max", null)

        save(isMax = true, 1_000)
        assertEquals(null to "1000", saved())
        save(isMax = false, 1_800)
        assertEquals("1800" to "1800", saved())
        save(isMax = true, 2_400)
        assertEquals("1800" to "2400", saved())
        save(isMax = true, 600)
        assertEquals("600" to "600", saved())
    }

    /** Профіль перемикає служба, поки екран чи віджет читає той самий набір. */
    @Test
    fun `tweaks removed while reading never turn into the word null`() {
        val real = TweakPrefs.open(RuntimeEnvironment.getApplication() as Context)
        real.edit {
            putString("saved_swappiness", "60")
            putString("saved_scheduler", "none")
        }
        val changing = object : SharedPreferences by real {
            override fun getAll(): MutableMap<String, *> = real.all.also { real.edit { remove("saved_swappiness") } }
        }

        assertEquals(mapOf("saved_swappiness" to "60", "saved_scheduler" to "none"), TweakPrefs.saved(changing))
    }
}
