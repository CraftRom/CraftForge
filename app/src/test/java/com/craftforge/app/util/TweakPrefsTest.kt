package com.craftforge.app.util

import android.content.Context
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
    fun `reset forgets tweaks but keeps app settings`() {
        val prefs = TweakPrefs.open(RuntimeEnvironment.getApplication() as Context)
        prefs.edit {
            putString("saved_swappiness", "60")
            putString("cluster_4_max_khz", "1804800")
            putString("core_7_online", "0")
            putBoolean(BootGuard.KEY_RUN_ON_BOOT, true)
        }
        assertEquals(2, TweakPrefs.savedCount(prefs))

        TweakPrefs.clearSaved(prefs)

        assertEquals(0, TweakPrefs.savedCount(prefs))
        assertFalse(prefs.contains("core_7_online"))
        assertTrue(prefs.getBoolean(BootGuard.KEY_RUN_ON_BOOT, false))
    }
}
