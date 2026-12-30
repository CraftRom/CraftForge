package com.craftforge.app.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutManager
import androidx.core.content.edit
import com.craftforge.app.R
import com.craftforge.app.util.RootManager
import com.craftforge.app.util.TweakPrefs
import com.craftforge.app.util.TweakProfile
import com.craftforge.app.util.TweakProfiles
import com.craftforge.app.util.createFakeSu
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "uk")
class ProfileShortcutsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app: Context = RuntimeEnvironment.getApplication()
    private val prefs = TweakPrefs.open(app)
    private val profiles = TweakProfiles.open(app)
    private val manager = app.getSystemService(ShortcutManager::class.java)
    private val game = TweakProfile("Гра", mapOf("saved_test_a" to "9"))
    private val night = TweakProfile("Ніч", mapOf("saved_test_a" to "1"))

    @Before
    fun setUp() {
        RootManager.resetForTests(listOf(createFakeSu(tmp.root)))
        profiles.save(game)
        profiles.save(night)
    }

    @After
    fun tearDown() {
        settle()
        RootManager.resetForTests(emptyList())
    }

    private fun settle() {
        val end = System.currentTimeMillis() + 20_000
        do {
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        } while (ProfileSwitch.isActive && System.currentTimeMillis() < end)
        assertFalse("still switching", ProfileSwitch.isActive)
    }

    private fun open(ref: String?) {
        val intent = Intent(app, ProfileShortcutActivity::class.java).putExtra(ProfileShortcuts.EXTRA_PROFILE, ref)
        assertTrue("NoDisplay demands it", Robolectric.buildActivity(ProfileShortcutActivity::class.java, intent).create().get().isFinishing)
        settle()
    }

    @Test
    fun `icon menu follows the profiles and is empty without root`() {
        ProfileShortcuts.refresh(app, isRooted = true)
        assertEquals(listOf("Заводський", "Економний", "Гра", "Ніч"), manager.dynamicShortcuts.sortedBy { it.rank }.map { it.shortLabel.toString() })
        profiles.delete("Гра")
        ProfileShortcuts.refresh(app, isRooted = true)
        assertEquals(3, manager.dynamicShortcuts.size)
        ProfileShortcuts.refresh(app, isRooted = false)
        assertTrue(manager.dynamicShortcuts.isEmpty())
    }

    @Test
    fun `shortcut applies its profile but never erases unsaved tweaks`() {
        open(TweakProfiles.refOf("Гра"))
        assertEquals(game.tweaks, TweakPrefs.saved(prefs))
        open(TweakProfiles.refOf("Немає"))
        open(null)
        assertEquals(game.tweaks, TweakPrefs.saved(prefs))

        prefs.edit { putString("saved_test_b", "5") }
        open(TweakProfiles.refOf("Ніч"))
        assertEquals(game.tweaks + ("saved_test_b" to "5"), TweakPrefs.saved(prefs))
    }

    @Test
    fun `other apps cannot start the shortcut activity`() {
        assertFalse(app.packageManager.getActivityInfo(ComponentName(app, ProfileShortcutActivity::class.java), 0).exported)
    }

    @Test
    fun `chosen tile turns its profile on and then brings the previous one back`() = runBlocking {
        suspend fun next(current: Map<String, String>) = ChosenProfileTileService.next(app, current)
        assertEquals(ProfileSwitch.Choice.Refuse(R.string.tile_choose_first), next(emptyMap()))

        ChosenProfileTileService.choose(app, TweakProfiles.refOf("Гра"))
        assertEquals(ProfileSwitch.Choice.Apply(game), next(night.tweaks))
        assertEquals(ProfileSwitch.Choice.Apply(night), next(game.tweaks))
        profiles.delete("Ніч")
        assertEquals(ProfileSwitch.Choice.Apply(TweakProfile("Заводський", emptyMap())), next(game.tweaks))
        assertEquals(ProfileSwitch.Choice.Refuse(R.string.profile_unsaved), next(mapOf("saved_test_a" to "2")))
        profiles.delete("Гра")
        assertEquals(ProfileSwitch.Choice.Refuse(R.string.profile_missing), next(emptyMap()))
    }
}
