package com.craftforge.app.util

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TweakProfilesTest {

    private fun store(name: String, device: String) =
        TweakProfiles(RuntimeEnvironment.getApplication().getSharedPreferences(name, Context.MODE_PRIVATE), device)

    private val gaming = TweakProfile("Ігри", mapOf("cluster_4_max_khz" to "2400000", "saved_swappiness" to "60", "saved_scheduler" to "none"))

    @Test
    fun `profiles are saved replaced and deleted`() {
        val store = store("a", "alpha")
        store.save(gaming)
        store.save(gaming.copy(tweaks = mapOf("saved_swappiness" to "10")))
        assertEquals(listOf(TweakProfile("Ігри", mapOf("saved_swappiness" to "10"))), store.list())
        store.delete("Ігри")
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun `exported profile is imported on the same device`() {
        val store = store("a", "alpha")
        store.save(gaming)
        val imported = store.import(store.export(gaming))!!
        assertFalse(imported.foreign)
        assertEquals("Ігри (2)", imported.profile.name)
        assertEquals(gaming.tweaks, imported.profile.tweaks)
        assertEquals(2, store.list().size)
    }

    @Test
    fun `frequencies of another device are dropped`() {
        val imported = store("b", "beta").import(store("a", "alpha").export(gaming))!!
        assertTrue(imported.foreign)
        assertEquals(setOf("saved_swappiness", "saved_scheduler"), imported.profile.tweaks.keys)
    }

    @Test
    fun `foreign files and unsafe entries are rejected`() {
        val store = store("a", "alpha")
        assertNull(store.import("not json"))
        assertNull(store.import("{\"tweaks\":{\"saved_swappiness\":\"1\"}}"))
        val raw = store.export(
            TweakProfile("x", mapOf("run_on_boot" to "true", "saved_vfs" to "1; reboot", "saved_mc" to "2", "saved_iostats" to "0"))
        )
        assertEquals(mapOf("saved_iostats" to "0"), store.import(raw)!!.profile.tweaks)
    }

    @Test
    fun `economy limits only the performance clusters`() {
        val little = listOf(300_000L, 1_000_000L, 1_800_000L)
        val big = listOf(500_000L, 1_600_000L, 1_700_000L, 2_400_000L)
        assertEquals(mapOf("cluster_4_max_khz" to "1600000"), TweakProfiles.economyLimits(mapOf(0 to little, 4 to big)))
        assertEquals(mapOf("cluster_0_max_khz" to "1000000"), TweakProfiles.economyLimits(mapOf(0 to little)))
        assertTrue(TweakProfiles.economyLimits(mapOf(0 to emptyList())).isEmpty())
        // Потужніші ядра можуть мати нижчу пікову частоту.
        assertEquals(mapOf("cluster_0_max_khz" to "1000000"),
            TweakProfiles.economyLimits(mapOf(0 to little, 4 to big), mapOf(0 to 1024L, 4 to 600L)))
        assertTrue(TweakProfiles.economyLimits(mapOf(0 to little, 4 to emptyList())).isEmpty())
        assertEquals(900L, TweakProfiles.economyCap(listOf(900L, 1000L)))
        assertNull(TweakProfiles.economyCap(listOf(1000L)))
        assertNull("incomplete table", TweakProfiles.economyCap(listOf(300L, 2800L)))
    }
}
