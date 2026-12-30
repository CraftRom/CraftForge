package com.craftforge.app.util

import android.content.Context
import androidx.core.content.edit
import com.craftforge.app.service.BatteryHistoryService
import com.craftforge.app.ui.theme.Appearance
import com.craftforge.app.ui.theme.AppearanceStore
import com.craftforge.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsBackupTest {

    private val app = RuntimeEnvironment.getApplication()

    private inner class Phone(private val name: String, device: String = "alpha", val tweaks: Map<String, String> = emptyMap()) {
        private fun file(part: String) = app.getSharedPreferences("$name-$part", Context.MODE_PRIVATE)
        val profiles = TweakProfiles(file("profiles"), device)
        val auto = AutoProfiles(file("auto")) { 1 }
        val look = AppearanceStore(file("look")) {}
        val rates = RefreshRates(file("rates"), { true }) { RootManager.CmdResult(-1, "", "") }
        val modes = SystemModes(file("modes")) { RootManager.CmdResult(-1, "", "") }
        val backup = SettingsBackup(app, { tweaks }, profiles, auto, look, rates, modes)
    }

    private val game = TweakProfile("Гра", mapOf("saved_swappiness" to "10", "cluster_0_max_khz" to "2000000"))
    private val old = Phone("old", tweaks = mapOf("saved_swappiness" to "60")).apply {
        profiles.save(game)
        auto.setRules(AutoRules(true, screenOff = TweakProfiles.ECONOMY, charging = TweakProfiles.refOf("Гра"), lowLevel = 30, apps = mapOf("x.game" to TweakProfiles.refOf("Гра")), hot = TweakProfiles.ECONOMY, hotLevel = 45, time = TweakProfiles.refOf("Гра"), timeFrom = 60, timeTo = 90))
        rates.setRules(RateRules(true, mapOf("x.reader" to 60)))
        modes.setRules(ModeRules(true, mapOf(SystemMode.POWER_SAVE to AutoTrigger.LOW_BATTERY), 30))
        look.set(Appearance(ThemeMode.DARK, wallpaperColors = true, blackBackground = true))
    }

    @Before
    fun setUp() = BatteryHistoryService.prefs(app).edit(commit = true) { clear() }

    @Test
    fun `everything returns but nothing turns on by itself`() {
        BatteryHistoryService.setLimits(app, AlertLimits(80, 42))
        val copy = old.backup.create()
        BatteryHistoryService.setLimits(app, AlertLimits())

        val new = Phone("new")
        val restored = new.backup.restore(copy, "З копії")!!
        assertEquals(SettingsBackup.Restored(1, "З копії", hasRules = true, foreign = false, isServiceRefused = false, hasRates = true, hasModes = true), restored)
        assertEquals(old.modes.rules.value.copy(enabled = false), new.modes.rules.value)
        assertEquals(RateRules(false, mapOf("x.reader" to 60)), new.rates.rules.value)
        assertEquals(listOf(game, TweakProfile("З копії", old.tweaks)), new.profiles.list())
        assertEquals(old.auto.rules.value.copy(enabled = false), new.auto.rules.value)
        assertEquals(old.look.state.value, new.look.state.value)
        assertEquals(AlertLimits(80, 42), BatteryHistoryService.limits(BatteryHistoryService.prefs(app)))

        // Повторне відновлення нічого не дублює.
        assertEquals(0, new.backup.restore(copy, "З копії")!!.profiles)
        assertEquals(2, new.profiles.list().size)
    }

    @Test
    fun `own profile with the same name stays and rules follow the added one`() {
        val new = Phone("busy")
        val mine = TweakProfile("Гра", mapOf("saved_swappiness" to "100"))
        new.profiles.save(mine)
        new.backup.restore(old.backup.create(), "З копії")
        assertTrue(mine in new.profiles.list())
        assertEquals(game.tweaks, new.profiles.resolve(new.auto.rules.value.charging!!))
        assertEquals(TweakProfiles.refOf("Гра (2)"), new.auto.rules.value.apps["x.game"])
    }

    @Test
    fun `frequencies of another device are skipped`() {
        val new = Phone("other", device = "beta")
        assertTrue(new.backup.restore(old.backup.create(), "З копії")!!.foreign)
        assertEquals(mapOf("saved_swappiness" to "10"), new.profiles.resolve(TweakProfiles.refOf("Гра")))
    }

    @Test
    fun `foreign and broken files change nothing`() {
        val new = Phone("broken")
        val copy = old.backup.create()
        for (raw in listOf("", "[]", "{}", copy.dropLast(20), copy.replace("\"version\": 1", "\"version\": 2"), old.profiles.export(game))) {
            assertNull(raw, new.backup.restore(raw, "З копії"))
        }
        assertTrue(new.profiles.list().isEmpty())
        assertEquals(AutoRules(), new.auto.rules.value)
    }

    @Test
    fun `unsafe values are dropped`() {
        val new = Phone("unsafe")
        val raw = """{"format":"craftforge-backup","version":1,"device":"alpha","tweaks":{"saved_swappiness":"1; reboot","run_on_boot":"true"},
            "profiles":[{"name":"x","tweaks":{"saved_a":"${'$'}(id)"}},5],"battery":{"charge":5,"heat":900},
            "rates":{"enabled":true,"apps":{"a;b":60,"x.y":0}},"modes":{"enabled":true,"modes":{"POWER_SAVE":"CHARGING","REBOOT":"SCREEN_OFF"}},"rules":{"enabled":true,"charging":"profile:none","apps":{"a b;c":"stock"}}}"""
        val restored = new.backup.restore(raw, "З копії")!!
        assertNull(restored.tweaksProfile)
        assertTrue(new.profiles.list().isEmpty())
        assertEquals(AlertLimits(), BatteryHistoryService.limits(BatteryHistoryService.prefs(app)))
        assertEquals(RateRules(), new.rates.rules.value)
        assertEquals(ModeRules(), new.modes.rules.value)
        assertFalse(new.auto.rules.value.isAny)
        assertFalse(new.auto.rules.value.enabled)
    }
}
